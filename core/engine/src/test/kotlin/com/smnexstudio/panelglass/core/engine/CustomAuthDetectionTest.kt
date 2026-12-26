package com.smnexstudio.panelglass.core.engine

import com.smnexstudio.panelglass.core.engine.llm.CustomOpenAiEngine
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.CustomAuth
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
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * Which header a Custom AI server takes the key in, learned from its own answer.
 *
 * The app asks the entry's model list with Bearer first, because that is the OpenAI convention and what every server
 * it has met so far takes, then `x-api-key`, then Azure OpenAI's `api-key`. Only a 401 or a 403 - the two answers that
 * mean the key rather than the request - sends the same request again with the next header, and never two headers in one
 * request: a server that wants one is entitled to refuse a request carrying another.
 */
class CustomAuthDetectionTest {
    private lateinit var server: MockWebServer
    private val ds = MemoryDataStore()
    private val keys = testKeyStore(ds)
    private val settings = testSettings(ds)

    @BeforeEach fun start() { server = MockWebServer(); server.start() }
    @AfterEach fun stop() { server.shutdown() }

    private fun engine() = CustomOpenAiEngine(testSupport(), keys, settings).apply { allowHttpForTests = true }

    private fun entry(base: String = server.url("/v1").toString(), auth: CustomAuth = CustomAuth.BEARER) =
        CustomAiEntry("c1", base, "my-model", 1, auth = auth)

    private val list = """{"data":[{"id":"my-model"}]}"""

    /** Bearer is the default, and a server that takes it is asked once. */
    @Test
    fun aServerThatTakesBearerIsLearnedAsBearerInOneRequest() = runBlocking {
        server.enqueue(MockResponse().setBody(list))
        val learned = engine().detectAuth(entry(), "sk-1")
        assertEquals(CustomAuth.BEARER, learned)
        assertEquals(1, server.requestCount)
        val sent = server.takeRequest()
        assertEquals("/v1/models", sent.path)
        assertEquals("Bearer sk-1", sent.getHeader("Authorization"))
        assertNull(sent.getHeader("x-api-key"), "the second header must not be sent beside the first")
    }

    /** A server that refuses Bearer and takes x-api-key is learned as such, in that order. */
    @Test
    fun aServerThatRefusesBearerIsLearnedAsXApiKey() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setBody(list))
        val learned = engine().detectAuth(entry(), "sk-1")
        assertEquals(CustomAuth.X_API_KEY, learned)
        assertEquals(2, server.requestCount)
        val first = server.takeRequest()
        assertEquals("Bearer sk-1", first.getHeader("Authorization"))
        val second = server.takeRequest()
        assertEquals("sk-1", second.getHeader("x-api-key"))
        assertNull(second.getHeader("Authorization"), "a refused header must not be sent beside the one that replaced it")
    }

    /** Both refused: nothing is learned, so the entry keeps the header it had and the key is reported as refused. */
    @Test
    fun aServerThatRefusesBothTeachesNothing() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setResponseCode(403))
        assertNull(engine().detectAuth(entry(), "sk-1"))
        assertEquals(2, server.requestCount)
    }

    /** A gateway that refuses the first two takes Azure OpenAI's `api-key`, which is the third and last shape asked. */
    @Test
    fun aServerThatRefusesBothFirstHeadersIsLearnedAsApiKey() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setResponseCode(403))
        server.enqueue(MockResponse().setBody(list))
        val learned = engine().detectAuth(entry(), "sk-1")
        assertEquals(CustomAuth.API_KEY, learned)
        assertEquals(3, server.requestCount, "the three shapes are asked once each, in order")
        val first = server.takeRequest()
        assertEquals("Bearer sk-1", first.getHeader("Authorization"))
        assertNull(first.getHeader("x-api-key"))
        assertNull(first.getHeader("api-key"))
        val second = server.takeRequest()
        assertEquals("sk-1", second.getHeader("x-api-key"))
        assertNull(second.getHeader("Authorization"), "a refused header must not be sent beside the one that replaced it")
        assertNull(second.getHeader("api-key"))
        val third = server.takeRequest()
        assertEquals("sk-1", third.getHeader("api-key"))
        assertNull(third.getHeader("Authorization"))
        assertNull(third.getHeader("x-api-key"), "three headers must never travel together")
    }

    /** All three refused: nothing is learned, and no fourth attempt is invented. */
    @Test
    fun aServerThatRefusesAllThreeTeachesNothing() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setResponseCode(403))
        server.enqueue(MockResponse().setResponseCode(401))
        assertNull(engine().detectAuth(entry(), "sk-1"))
        assertEquals(3, server.requestCount)
    }

    /** An answer that is not about the key teaches nothing, and the second header is never tried on a guess. */
    @Test
    fun aServerThatFailsForAnotherReasonTeachesNothing() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500))
        assertNull(engine().detectAuth(entry(), "sk-1"))
        assertEquals(1, server.requestCount)
    }

    /** Once learned, every call to that entry sends the header that worked: here the translation itself. */
    @Test
    fun theTranslationSendsTheLearnedHeader() = runBlocking {
        keys.set(EngineId.CUSTOM, "sk-1")
        settings.setCustomBaseUrl(server.url("/v1").toString())
        settings.setModel(EngineId.CUSTOM, "my-model")
        settings.setCustomKeys(listOf(entry(auth = CustomAuth.X_API_KEY)))
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"[{\"i\":0,\"text\":\"Hello\"}]"}}]}"""))
        val items = listOf(RegionItem(0, "img", RegionKind.ENCLOSED, "こんにちは"))

        engine().translate(TranslateRequest(items, Lang.JA, Lang.EN))

        val sent = server.takeRequest()
        assertEquals("sk-1", sent.getHeader("x-api-key"))
        assertNull(sent.getHeader("Authorization"), "the refused header must not travel beside the learned one")
    }

    /** The Azure shape travels the same way: the learned `api-key` header and neither of the other two. */
    @Test
    fun theTranslationSendsTheApiKeyHeader() = runBlocking {
        keys.set(EngineId.CUSTOM, "sk-1")
        settings.setCustomBaseUrl(server.url("/v1").toString())
        settings.setModel(EngineId.CUSTOM, "my-model")
        settings.setCustomKeys(listOf(entry(auth = CustomAuth.API_KEY)))
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"[{\"i\":0,\"text\":\"Hello\"}]"}}]}"""))
        val items = listOf(RegionItem(0, "img", RegionKind.ENCLOSED, "こんにちは"))

        engine().translate(TranslateRequest(items, Lang.JA, Lang.EN))

        val sent = server.takeRequest()
        assertEquals("sk-1", sent.getHeader("api-key"))
        assertNull(sent.getHeader("Authorization"))
        assertNull(sent.getHeader("x-api-key"))
    }
}
