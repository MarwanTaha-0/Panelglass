package com.smnexstudio.panelglass.core.engine

import com.smnexstudio.panelglass.core.engine.llm.CustomOpenAiEngine
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.CustomAuth
import com.smnexstudio.panelglass.core.model.EngineException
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
import org.junit.jupiter.api.Assertions.assertTrue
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

    private fun entry(
        base: String = server.url("/v1").toString(),
        auth: CustomAuth = CustomAuth.BEARER,
        authLocked: Boolean = false,
    ) = CustomAiEntry("c1", base, "my-model", 1, auth = auth, authLocked = authLocked)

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
        // The entry's own key, which is the one its calls read: the single-engine slot is a different store.
        keys.setCustom("c1", "sk-1")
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

    /**
     * A locked header is not asked about: the server is not asked which header it takes at all, because the answer would
     * be the app choosing over his own setting.
     */
    @Test
    fun aLockedHeaderIsNeverProbed() = runBlocking {
        assertNull(engine().detectAuth(entry(auth = CustomAuth.X_API_KEY, authLocked = true), "sk-1"))
        assertEquals(0, server.requestCount, "a locked header must not put a single question to the server")
    }

    /**
     * And a locked header that is refused is refused: the call fails, and not one request goes out in another header to
     * look for one that answers. The other two headers are what an unlocked entry would have tried.
     */
    @Test
    fun aRefusedLockedHeaderIsNotSwitchedForAnother() = runBlocking {
        keys.setCustom("c1", "sk-1")
        settings.setCustomBaseUrl(server.url("/v1").toString())
        settings.setModel(EngineId.CUSTOM, "my-model")
        settings.setCustomKeys(listOf(entry(auth = CustomAuth.X_API_KEY, authLocked = true)))
        val refused = """{"error":{"message":"no"}}"""
        repeat(4) { server.enqueue(MockResponse().setResponseCode(401).setBody(refused)) }
        val items = listOf(RegionItem(0, "img", RegionKind.ENCLOSED, "こんにちは"))

        val failure = runCatching { engine().translate(TranslateRequest(items, Lang.JA, Lang.EN)) }.exceptionOrNull()

        assertTrue(failure is EngineException, "a refused locked header must fail the call")
        assertTrue(server.requestCount > 0, "the key has to be sent in the locked header")
        val sent = (1..server.requestCount).map { server.takeRequest() }
        sent.forEach {
            assertEquals("sk-1", it.getHeader("x-api-key"), "every request carries the locked header")
            assertNull(it.getHeader("Authorization"), "the locked entry must not try Bearer")
            assertNull(it.getHeader("api-key"), "the locked entry must not try api-key")
        }
    }

    /** The Azure shape travels the same way: the learned `api-key` header and neither of the other two. */
    @Test
    fun theTranslationSendsTheApiKeyHeader() = runBlocking {
        // The entry's own key, which is the one its calls read: the single-engine slot is a different store.
        keys.setCustom("c1", "sk-1")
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
