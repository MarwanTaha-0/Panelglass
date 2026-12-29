package com.smnexstudio.panelglass.core.engine.llm

import com.smnexstudio.panelglass.core.engine.MemoryDataStore
import com.smnexstudio.panelglass.core.engine.testKeyStore
import com.smnexstudio.panelglass.core.engine.testSettings
import com.smnexstudio.panelglass.core.engine.testSupport
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.EngineException
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.RegionItem
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TranslateRequest
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * The one fallback after a refusal: what he gave us goes first, always, and only a provider that refused that exact
 * string is asked again with the route's addressing segment taken off.
 */
class PrefixFallbackTest {

    private lateinit var server: MockWebServer
    private val ds = MemoryDataStore()
    private val keys = testKeyStore(ds)
    private val settings = testSettings(ds)
    private val items = listOf(RegionItem(0, "img", RegionKind.ENCLOSED, "Hello there"))
    private val req = TranslateRequest(items, Lang.EN, Lang.AR)

    @BeforeEach fun start() { server = MockWebServer(); server.start() }
    @AfterEach fun stop() { server.shutdown() }

    private fun ok() = MockResponse().setBody("""{"choices":[{"message":{"content":"[{\"i\":0,\"text\":\"مرحبا\"}]"}}]}""")
    private fun refused() = MockResponse().setResponseCode(400).setBody("""{"error":{"message":"Unknown model"}}""")

    private suspend fun engine(model: String): CustomOpenAiEngine {
        val base = server.url("/v1").toString()
        settings.setCustomBaseUrl(base)
        settings.setModel(EngineId.CUSTOM, model)
        settings.setCustomKeys(listOf(CustomAiEntry("c1", base, model, 1)))
        settings.setCustomSelectedKey("c1")
        keys.setCustom("c1", "k")
        return CustomOpenAiEngine(testSupport(), keys, settings).apply { allowHttpForTests = true }
    }

    private fun bodies(): List<String> = buildList {
        while (true) {
            val r = server.takeRequest(200, java.util.concurrent.TimeUnit.MILLISECONDS) ?: break
            add(r.body.readUtf8())
        }
    }

    @Test
    fun theStoredIdIsAlwaysAskedFirstAndAnAcceptedCallIsTheOnlyOne() = runBlocking {
        settings.setCustomRoutePrefix(server.url("/v1").toString(), "models/")
        server.enqueue(ok())
        val out = engine("models/alpha").translate(req)

        assertEquals(1, out.size)
        val bodies = bodies()
        assertEquals(1, bodies.size, "one request, the id he stored")
        assertTrue("\"models/alpha\"" in bodies.first(), "the stored id was not the one asked: ${bodies.first()}")
    }

    @Test
    fun aRefusedPrefixedIdIsAskedOnceMoreInItsBaseForm() = runBlocking {
        settings.setCustomRoutePrefix(server.url("/v1").toString(), "models/")
        server.enqueue(refused())
        server.enqueue(ok())
        val out = engine("models/alpha").translate(req)

        assertEquals(1, out.size, "the fallback did not answer the page")
        val bodies = bodies()
        assertEquals(2, bodies.size, "one refusal and exactly one fallback")
        assertTrue("\"models/alpha\"" in bodies[0], "the stored id was not tried first: ${bodies[0]}")
        assertTrue("\"alpha\"" in bodies[1] && "\"models/alpha\"" !in bodies[1], "the fallback did not use the base form: ${bodies[1]}")
        // And nothing is remembered from it: the stored id is what the next call asks first.
        assertEquals("models/alpha", settings.current().customKeyInUse()?.model)
    }

    /**
     * The fallback after a refusal is the page's own entry, not the one the reader is on.
     *
     * A batch page names the entry it belongs to. The base form of the refused id was computed from the entry the app
     * keeps for reading, so a 400 on a batch page took another entry's addressing segment - and asked the batch's
     * server for a model it never had.
     */
    @Test
    fun aRefusedBatchPageFallsBackOnItsOwnEntryNotTheReaders() = runBlocking {
        val readers = server
        val batch = MockWebServer().also { it.start() }
        try {
            val readersBase = readers.url("/v1").toString()
            val batchBase = batch.url("/v1").toString()
            // Two routes that taught two different segments, and two entries that live on them.
            settings.setCustomRoutePrefix(readersBase, "models/")
            settings.setCustomRoutePrefix(batchBase, "v2/")
            settings.setCustomKeys(
                listOf(
                    CustomAiEntry("c1", readersBase, "models/alpha", 1),
                    CustomAiEntry("c2", batchBase, "v2/beta", 2),
                ),
            )
            // The app keeps the reader on the head of his order; the page names the batch's entry.
            settings.setCustomSelectedKey("c1")
            keys.setCustom("c1", "k1")
            keys.setCustom("c2", "k2")
            batch.enqueue(refused())
            batch.enqueue(ok())
            val engine = CustomOpenAiEngine(testSupport(), keys, settings).apply { allowHttpForTests = true }

            engine.translate(TranslateRequest(items, Lang.EN, Lang.AR, customEntryId = "c2"))

            val asked = buildList {
                while (true) {
                    val r = batch.takeRequest(200, java.util.concurrent.TimeUnit.MILLISECONDS) ?: break
                    add(r.body.readUtf8())
                }
            }
            assertEquals(2, asked.size, "the refusal was not asked again: $asked")
            assertTrue(
                "the fallback took the reader's entry's segment: ${asked.last()}",
                asked.last().contains("\"beta\""),
            )
            assertTrue(
                "the reader's model was asked on the batch's server: ${asked.last()}",
                !asked.last().contains("alpha"),
            )
            assertEquals(0, readers.requestCount, "the batch's page was sent to the reader's entry")
        } finally {
            batch.shutdown()
        }
    }

    @Test
    fun aRefusalOnARouteThatTaughtNothingIsNotRetried() = runBlocking {
        server.enqueue(refused())
        val e = runCatching { engine("models/alpha").translate(req) }.exceptionOrNull()

        assertTrue(e is EngineException && (e.failure as EngineFailure.Unavailable).reason.startsWith("HTTP 400"), "got $e")
        assertEquals(1, bodies().size, "a route that taught no segment must not be asked twice")
    }

    @Test
    fun aBareIdTheRouteAlsoListsIsADifferentModelAndIsNotSwappedTo() = runBlocking {
        val route = server.url("/v1").toString()
        settings.setCustomRoutePrefix(route, "models/")
        // The route lists both forms: they are two models, not one addressed twice.
        settings.setCustomModelList("c1", listOf("models/alpha", "alpha"))
        server.enqueue(refused())
        val e = runCatching { engine("models/alpha").translate(req) }.exceptionOrNull()

        assertTrue(e is EngineException, "got $e")
        assertEquals(1, bodies().size, "the app swapped to a model he did not choose")
    }

    @Test
    fun aSecondRefusalFailsWithTheProvidersOwnMessage() = runBlocking {
        settings.setCustomRoutePrefix(server.url("/v1").toString(), "models/")
        server.enqueue(refused())
        server.enqueue(refused())
        val e = runCatching { engine("models/alpha").translate(req) }.exceptionOrNull()

        assertTrue(e is EngineException, "got $e")
        val reason = ((e as EngineException).failure as EngineFailure.Unavailable).reason
        assertTrue(reason.startsWith("HTTP 400"), "the provider's own message was lost: $reason")
        assertEquals(2, bodies().size, "the fallback ran more than once")
    }
}
