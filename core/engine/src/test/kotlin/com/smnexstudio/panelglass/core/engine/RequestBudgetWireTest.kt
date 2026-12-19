package com.smnexstudio.panelglass.core.engine

import com.smnexstudio.panelglass.core.engine.http.HttpEngineSupport
import com.smnexstudio.panelglass.core.engine.llm.CustomOpenAiEngine
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.RegionItem
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TranslateRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * The per-minute budget counts requests, not calls.
 *
 * One page can issue several requests: a probe, a thinking mechanism, a contract step, a line at a time. Counting at
 * the call meant all of them but the first were free, which is not what the provider sees. The budget is taken in the
 * one place every engine request passes through, so each of them costs one unit.
 */
class RequestBudgetWireTest {

    private lateinit var server: MockWebServer

    @BeforeEach fun start() { server = MockWebServer(); server.start() }
    @AfterEach fun stop() { server.shutdown() }

    private fun okReply(text: String) =
        MockResponse().setBody("""{"choices":[{"message":{"content":"${text.replace("\n", "\\n")}"},"finish_reason":"stop"}]}""")

    private fun support(counted: AtomicInteger, throttle: CallThrottle?) = HttpEngineSupport(
        OkHttpClient(),
        Json { ignoreUnknownKeys = true; isLenient = true },
        httpsOnly = false,
        beforeRequest = {
            counted.incrementAndGet()
            throttle?.acquire(1)
        },
    )

    @Test
    fun everyRequestIsCountedAndTheWaitComesBeforeTheRequest() = runBlocking {
        repeat(2) { server.enqueue(MockResponse().setBody("""{"ok":true}""")) }
        val counted = AtomicInteger()
        // One request a minute, on a window short enough to watch: the second one has to wait for it to open.
        val throttle = CallThrottle().apply { windowMs = 400 }
        val http = support(counted, throttle)
        val url = server.url("/a").toString()

        http.post(EngineId.GEMINI, url, emptyMap(), JsonObject(emptyMap()))
        val firstIn = System.currentTimeMillis()
        val waited = AtomicBoolean(false)
        val sampler = launch { while (isActive) { if (CallThrottle.isWaiting) waited.set(true); delay(5) } }
        http.post(EngineId.GEMINI, url, emptyMap(), JsonObject(emptyMap()))
        val secondIn = System.currentTimeMillis()
        sampler.cancel()

        assertEquals(2, counted.get(), "two requests were sent, so two units were spent")
        assertTrue(waited.get(), "the budget was spent, so the wait was in progress while the second call held")
        assertTrue(secondIn - firstIn >= 350, "the second request went out after ${secondIn - firstIn}ms, not after the window")
        assertFalse(CallThrottle.isWaiting, "the wait outlived the request it was holding")
        assertEquals(2, server.requestCount, "both requests reached the server")
    }

    @Test
    fun aBudgetThatIsOffNeverWaits() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        val counted = AtomicInteger()
        val http = support(counted, null)
        val started = System.currentTimeMillis()
        http.post(EngineId.GEMINI, server.url("/a").toString(), emptyMap(), JsonObject(emptyMap()))
        assertEquals(1, counted.get())
        assertTrue(System.currentTimeMillis() - started < 1_000, "a request with no limit in force waited")
        assertFalse(CallThrottle.isWaiting)
    }

    /**
     * Learning a route's shape is a list read, not a translation: it must not spend the per-minute budget he set for
     * requests to the model.
     */
    @Test
    fun learningARoutesShapeIsAListReadAndSpendsNoBudget() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"data":[{"id":"models/alpha"},{"id":"models/beta"}]}"""))
        val ds = MemoryDataStore()
        val keys = testKeyStore(ds)
        val settings = testSettings(ds)
        val counted = AtomicInteger()
        val engine = CustomOpenAiEngine(support(counted, null), keys, settings).apply { allowHttpForTests = true }
        val entry = CustomAiEntry("c1", server.url("/v1").toString(), "alpha", 1)

        val learned = engine.routePrefix(entry, "k")

        assertEquals("models/", learned)
        assertEquals(0, counted.get(), "the list read was charged to the per-minute budget")
        assertEquals(1, server.requestCount)
    }

    /**
     * The case the change is for: a page whose model fails the JSON contract walks to the numbered list, which is a
     * probe plus the page itself. Three requests reach the provider, so three units are spent, not one.
     */
    @Test
    fun aPageThatWalksAProbeSpendsItsRealCount() = runBlocking {
        val ds = MemoryDataStore()
        val keys = testKeyStore(ds)
        val settings = testSettings(ds)
        val base = server.url("/v1").toString()
        settings.setCustomBaseUrl(base)
        settings.setModel(EngineId.CUSTOM, "some-model-nobody-listed")
        settings.setCustomKeys(listOf(CustomAiEntry("c1", base, "some-model-nobody-listed", 1)))
        settings.setCustomSelectedKey("c1")
        keys.setCustom("c1", "k")

        val counted = AtomicInteger()
        val engine = CustomOpenAiEngine(support(counted, null), keys, settings).apply { allowHttpForTests = true }

        // 1. the JSON contract answers in Latin for an Arabic page: not a translation, so the shape is refused.
        server.enqueue(okReply("""[{"i":0,"text":"Hello there"},{"i":1,"text":"See you"}]"""))
        // 2. the four-word probe of the numbered list, answered in Arabic: the shape holds.
        server.enqueue(okReply("مرحبا بك"))
        // 3. the page itself, numbered, in Arabic.
        server.enqueue(okReply("مرحبا بك\nإلى اللقاء"))

        val items = listOf(
            RegionItem(0, "img", RegionKind.ENCLOSED, "Hello there"),
            RegionItem(1, "img", RegionKind.ENCLOSED, "See you"),
        )
        val out = engine.translate(TranslateRequest(items, Lang.EN, Lang.AR))

        assertEquals(2, out.size, "the page was translated")
        assertEquals(3, counted.get(), "three requests reached the provider, so three units were spent")
        assertEquals(3, server.requestCount, "the probe and the page went out, not one call")
        server.takeRequest(1, TimeUnit.SECONDS)
    }
}
