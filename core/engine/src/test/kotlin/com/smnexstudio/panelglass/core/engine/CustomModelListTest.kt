package com.smnexstudio.panelglass.core.engine

import com.smnexstudio.panelglass.core.engine.llm.CustomOpenAiEngine
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.EngineException
import com.smnexstudio.panelglass.core.model.EngineFailure
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * One entry's model list and its test call, at the wire.
 *
 * What matters here is not the parsing but the two promises: the key goes to that entry's own address and no other, and
 * a failure comes back typed the way the rest of the app decides failures, so a sheet and the ring cannot disagree.
 */
class CustomModelListTest {
    private lateinit var server: MockWebServer
    private lateinit var other: MockWebServer
    private val ds = MemoryDataStore()
    private val keys = testKeyStore(ds)
    private val settings = testSettings(ds)

    @BeforeEach fun start() { server = MockWebServer(); server.start(); other = MockWebServer(); other.start() }
    @AfterEach fun stop() { server.shutdown(); other.shutdown() }

    private fun engine() = CustomOpenAiEngine(testSupport(), keys, settings).apply { allowHttpForTests = true }

    private fun entry(id: String, base: String) = CustomAiEntry(id, base, "m-one")

    @Test
    fun theEntrysOwnModelsAreListedInOrder() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"data":[{"id":"z-model"},{"id":"a-model"},{"id":"z-model"}]}"""))

        val models = engine().listModels(entry("c1", server.url("/v1").toString()), "k-one")

        assertEquals(listOf("a-model", "z-model"), models.map { it.id })
        val sent = server.takeRequest()
        assertEquals("/v1/models", sent.path)
        assertEquals("Bearer k-one", sent.getHeader("Authorization"))
    }

    @Test
    fun theKeyGoesToTheEntrysOwnAddressAndNoOther() = runBlocking {
        val engine = engine()
        val first = entry("c1", server.url("/v1").toString())
        val second = entry("c2", other.url("/v1").toString())
        server.enqueue(MockResponse().setBody("""{"data":[{"id":"one"}]}"""))
        other.enqueue(MockResponse().setBody("""{"data":[{"id":"two"}]}"""))

        assertEquals(listOf("one"), engine.listModels(first, "k-one").map { it.id })
        assertEquals(listOf("two"), engine.listModels(second, "k-two").map { it.id })

        // Each request went to its own entry's server, with that entry's key, and nowhere else.
        assertEquals("Bearer k-one", server.takeRequest().getHeader("Authorization"))
        assertEquals("Bearer k-two", other.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun aServerWithoutAListSaysSoInsteadOfPretending() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"models":[]}"""))

        val e = assertThrows(EngineException::class.java) {
            runBlocking { engine().listModels(entry("c1", server.url("/v1").toString()), "k-one") }
        }

        assertTrue((e.failure as? EngineFailure.Unavailable)?.reason?.contains("no model list") == true, "${e.failure}")
    }

    @Test
    fun aRefusedKeyIsTheSameFailureTheRingSwitchesOn() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"message":"bad key"}}"""))

        val e = assertThrows(EngineException::class.java) {
            runBlocking { engine().listModels(entry("c1", server.url("/v1").toString()), "k-one") }
        }

        assertTrue(e.failure is EngineFailure.MissingKey, "${e.failure}")
    }

    @Test
    fun theTestCallIsOneSmallRequestAndReportsHowLongItTook() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"OK"}}]}"""))

        val ms = engine().testModel(entry("c1", server.url("/v1").toString()), "k-one", "m-one")

        assertTrue(ms >= 0, "took $ms ms")
        val sent = server.takeRequest()
        assertEquals("/v1/chat/completions", sent.path)
        assertEquals("Bearer k-one", sent.getHeader("Authorization"))
        val body = sent.body.readUtf8()
        assertTrue(body.contains("\"max_tokens\":8"), body)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun aTestFailureIsTypedLikeEveryOtherFailure() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(503).setBody("""{"error":"overloaded"}"""))

        val e = assertThrows(EngineException::class.java) {
            runBlocking { engine().testModel(entry("c1", server.url("/v1").toString()), "k-one", "m-one") }
        }

        assertTrue(e.failure is EngineFailure.Overloaded, "${e.failure}")
    }

    @Test
    fun aTestWithNoModelChangesNothingAndSaysWhy() = runBlocking {
        val e = assertThrows(EngineException::class.java) {
            runBlocking { engine().testModel(entry("c1", server.url("/v1").toString()), "k-one", "") }
        }

        assertTrue((e.failure as? EngineFailure.Unavailable)?.reason?.contains("No model configured") == true, "${e.failure}")
        assertEquals(0, server.requestCount)
    }
}
