package com.smnexstudio.panelglass.core.engine

import com.smnexstudio.panelglass.core.engine.llm.CustomOpenAiEngine
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.EngineException
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.maySwitchKey
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.RegionItem
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TranslateRequest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * Claude through its own API, at the wire. Anthropic does not speak Chat Completions, so the request this engine builds
 * for it is checked against what Anthropic documents: POST {base}/messages, the key in x-api-key, the version header,
 * max_tokens, the system prompt in its own field, and the turns as messages of text blocks. The reply's blocks become
 * our text, a cut at the cap and the documented errors map to the failures the app already has, and the model list
 * parses from its own endpoint.
 *
 * No real key exists here: this proves the shape, not the live path.
 */
class AnthropicProtocolTest {
    private lateinit var server: MockWebServer
    private val ds = MemoryDataStore()
    private val keys = testKeyStore(ds)
    private val settings = testSettings(ds)
    private val items = listOf(
        RegionItem(0, "img", RegionKind.ENCLOSED, "こんにちは"),
        RegionItem(1, "img", RegionKind.ENCLOSED, "ありがとう"),
    )
    private val req = TranslateRequest(items, Lang.JA, Lang.EN)

    /** A Messages reply, its text being the JSON array the translator asks for. */
    private val messagesReply = """
        {"id":"msg_1","type":"message","role":"assistant","model":"claude-sonnet-5-5",
         "content":[{"type":"text","text":"[{\"i\":0,\"text\":\"Hello\"},"},
                    {"type":"text","text":"{\"i\":1,\"text\":\"Thanks\"}]"}],
         "stop_reason":"end_turn","usage":{"input_tokens":10,"output_tokens":20}}
    """.trimIndent()

    @BeforeEach fun start() { server = MockWebServer(); server.start() }
    @AfterEach fun stop() { server.shutdown() }

    /**
     * One entry on the test server with its key. [anthropic] makes the engine treat that address as Anthropic's own, so
     * the Messages path is the one under test while the requests land on the local server.
     */
    private suspend fun engine(anthropic: Boolean): CustomOpenAiEngine {
        val base = server.url("/v1").toString().trimEnd('/')
        settings.setCustomKeys(listOf(CustomAiEntry("c1", base, "claude-sonnet-5-5", 1)))
        settings.setCustomSelectedKey("c1")
        keys.setCustom("c1", "sk-ant-test")
        return CustomOpenAiEngine(testSupport(), keys, settings).apply {
            allowHttpForTests = true
            if (anthropic) anthropicBaseForTests = server.url("/").toString()
        }
    }

    private suspend fun engineOnAnthropicAddress(): CustomOpenAiEngine = engine(anthropic = true)

    private fun bodyOf(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    /** The request is the documented shape: path, headers, max_tokens, system in its own field, text blocks. */
    @Test
    fun theRequestIsTheDocumentedMessagesShape() = runBlocking {
        val engine = engineOnAnthropicAddress()
        server.enqueue(MockResponse().setBody(messagesReply))

        val out = engine.translate(req)
        assertEquals(listOf("Hello", "Thanks"), out.sortedBy { it.i }.map { it.text })

        val sent = server.takeRequest()
        assertEquals("/v1/messages", sent.path)
        assertEquals("sk-ant-test", sent.getHeader("x-api-key"))
        assertEquals("2023-06-01", sent.getHeader("anthropic-version"))
        val body = bodyOf(sent.body.readUtf8())
        assertEquals("claude-sonnet-5-5", body["model"]?.jsonPrimitive?.content)
        assertNotNull(body["max_tokens"], "max_tokens is required by the Messages API and was not sent")
        assertTrue(body["system"]?.jsonPrimitive?.content?.isNotBlank() == true, "the system prompt is not in its own field")
        val messages = body["messages"]?.jsonArray ?: error("no messages")
        assertTrue(messages.isNotEmpty())
        for (m in messages) {
            val role = m.jsonObject["role"]?.jsonPrimitive?.content
            assertTrue(role == "user" || role == "assistant", "a system turn was sent in messages: $role")
            val block = m.jsonObject["content"]?.jsonArray?.first()?.jsonObject
            assertEquals("text", block?.get("type")?.jsonPrimitive?.content)
            assertNotNull(block?.get("text"))
        }
    }

    /** A reply cut at the cap says so in stop_reason, and is reported as the app reports any cut reply. */
    @Test
    fun aReplyCutAtTheCapIsReported() = runBlocking {
        val engine = engineOnAnthropicAddress()
        server.enqueue(
            MockResponse().setBody(
                """{"type":"message","content":[{"type":"text","text":"[{\"i\":0,\"text\":\"Hel"}],"stop_reason":"max_tokens"}""",
            ),
        )
        val e: EngineException = assertThrows(EngineException::class.java) { runBlocking { engine.translate(req) } }
        assertTrue(e.failure is EngineFailure.Unavailable, "${e.failure}")
        assertTrue((e.failure as EngineFailure.Unavailable).reason.contains("cap"), "${e.failure}")
    }

    /** A refused key is the failure that hands over, exactly as it is for every other provider. */
    @Test
    fun aRefusedKeyIsTheFailureThatHandsOver() = runBlocking {
        val engine = engineOnAnthropicAddress()
        server.enqueue(
            MockResponse().setResponseCode(401)
                .setBody("""{"type":"error","error":{"type":"authentication_error","message":"invalid x-api-key"}}"""),
        )
        val e: EngineException = assertThrows(EngineException::class.java) { runBlocking { engine.translate(req) } }
        assertTrue(e.failure is EngineFailure.MissingKey, "${e.failure}")
        assertTrue(e.failure.maySwitchKey, "a refused key must hand over to the next one")
    }

    /** A rate limit is transient: it is reported, and it never walks his keys. */
    /**
     * A rate limit on the Anthropic path is classified like any other provider's: it is not the key, so the first one
     * never hands over on its own. The walk only moves once the engine layer's waits are spent, which is the ring's rule
     * and not this engine's.
     */
    @Test
    fun aRateLimitIsClassifiedLikeAnyOtherProviders() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(429).setBody("""{"type":"error","error":{"type":"rate_limit_error","message":"Number of requests exceeded"}}"""),
        )
        val e = assertThrows(EngineException::class.java) { runBlocking { engine(anthropic = true).translate(req) } }
        assertTrue(e.failure is EngineFailure.RateLimited, "got ${e.failure}")
    }

    /** The model list comes from its own endpoint, with the same headers, and every model in it is usable. */
    @Test
    fun theModelListParsesFromItsOwnEndpoint() = runBlocking {
        val engine = engineOnAnthropicAddress()
        server.enqueue(
            MockResponse().setBody(
                """{"data":[{"type":"model","id":"claude-opus-5-5"},{"type":"model","id":"claude-haiku-5-5"}],"has_more":false}""",
            ),
        )
        val models = engine.listModels(CustomAiEntry("c1", server.url("/v1").toString().trimEnd('/'), "claude-sonnet-5-5", 1), "sk-ant-test")
        assertEquals(listOf("claude-haiku-5-5", "claude-opus-5-5"), models.map { it.id })
        assertTrue(models.all { it.canChat == true }, "an Anthropic model was marked as unable to chat")

        val sent = server.takeRequest()
        assertEquals("/v1/models", sent.path)
        assertEquals("sk-ant-test", sent.getHeader("x-api-key"))
        assertEquals("2023-06-01", sent.getHeader("anthropic-version"))
    }

    /** A Chat Completions address still gets the Chat Completions shape: the branch is by address, not by chance. */
    @Test
    fun anOpenAiCompatibleAddressKeepsItsOwnShape() = runBlocking {
        val engine = engine(anthropic = false)
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"[{\"i\":0,\"text\":\"Hello\"},{\"i\":1,\"text\":\"Thanks\"}]"}}]}"""))
        engine.translate(req)
        val sent = server.takeRequest()
        assertTrue(sent.path!!.endsWith("/chat/completions"), sent.path!!)
        assertEquals("Bearer sk-ant-test", sent.getHeader("Authorization"))
    }
}
