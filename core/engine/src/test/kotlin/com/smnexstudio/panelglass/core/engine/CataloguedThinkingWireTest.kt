package com.smnexstudio.panelglass.core.engine

import com.smnexstudio.panelglass.core.engine.llm.CustomOpenAiEngine
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.EngineException
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.RegionItem
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TranslateRequest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * A model whose control the catalogue already answers is sent that control, once.
 *
 * The point of the catalogue is that the app stops working through formats: one documented field goes out, or none at
 * all where the provider documents no control, and a server that refuses it gets the ordinary retry without the field
 * rather than another syntax. Nothing here is a probe, so nothing here is written down on the entry either - a fact
 * remembered for one model must never be sent to the next one he picks.
 */
class CataloguedThinkingWireTest {
    private lateinit var server: MockWebServer
    private val ds = MemoryDataStore()
    private val keys = testKeyStore(ds)
    private val settings = testSettings(ds)
    private val items = listOf(RegionItem(0, "img", RegionKind.ENCLOSED, "こんにちは"))
    private val req = TranslateRequest(items, Lang.JA, Lang.EN)
    private val ok = """{"choices":[{"message":{"content":"[{\"i\":0,\"text\":\"Hello\"}]"},"finish_reason":"stop"}]}"""

    @BeforeEach fun start() { server = MockWebServer(); server.start() }
    @AfterEach fun stop() { server.shutdown() }

    private suspend fun engine(model: String = "vendor/model", allowThinking: Boolean = false): CustomOpenAiEngine {
        val base = server.url("/v1").toString()
        settings.setCustomBaseUrl(base)
        settings.setModel(com.smnexstudio.panelglass.core.model.EngineId.CUSTOM, model)
        settings.setCustomKeys(listOf(CustomAiEntry("c1", base, model, 1, allowThinking = allowThinking)))
        keys.setCustom("c1", "sk-custom")
        return CustomOpenAiEngine(testSupport(), keys, settings).apply { allowHttpForTests = true }
    }

    private fun bodyOf(request: okhttp3.mockwebserver.RecordedRequest): JsonObject =
        Json.parseToJsonElement(request.body.readUtf8()).jsonObject

    private fun effort(body: JsonObject): String? = body["reasoning_effort"]?.jsonPrimitive?.content

    @Test
    fun theDocumentedDisableIsTheOnlyThingSentAndItIsSentOnce() = runBlocking {
        val e = engine()
        settings.setCustomThinkingCaps("c1", mapOf("vendor/model" to "off"))
        server.enqueue(MockResponse().setBody(ok))
        assertEquals(listOf("Hello"), e.translate(req).map { it.text })
        assertEquals("none", effort(bodyOf(server.takeRequest())))
        assertEquals(1, server.requestCount, "a documented control was tried more than once")
        assertNull(settings.current().customKeys.first { it.id == "c1" }.thinkingMode, "a documented row was written down as a probe")
    }

    @Test
    fun aDocumentedReductionIsSentAsItStands() = runBlocking {
        val e = engine()
        settings.setCustomThinkingCaps("c1", mapOf("vendor/model" to "reduce:low"))
        server.enqueue(MockResponse().setBody(ok))
        e.translate(req)
        assertEquals("low", effort(bodyOf(server.takeRequest())))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun aModelWithNoDocumentedControlIsSentNothingAboutThinking() = runBlocking {
        val e = engine()
        settings.setCustomThinkingCaps("c1", mapOf("vendor/model" to "default"))
        server.enqueue(MockResponse().setBody(ok))
        e.translate(req)
        val sent = bodyOf(server.takeRequest())
        assertNull(effort(sent), "a field went out for a model documented as having no control")
        assertNull(sent["chat_template_kwargs"])
        assertNull(sent["enable_thinking"])
        assertEquals(1, server.requestCount)
    }

    @Test
    fun aMechanismRememberedForAnotherModelIsNotSentForThisOne() = runBlocking {
        // The entry carries what an earlier model on it accepted. The catalogue answers this model, so its answer wins.
        val e = engine()
        settings.setCustomThinkingMode("c1", "reasoning_effort=\"minimal\"", null)
        settings.setCustomThinkingCaps("c1", mapOf("vendor/model" to "off"))
        server.enqueue(MockResponse().setBody(ok))
        e.translate(req)
        assertEquals("none", effort(bodyOf(server.takeRequest())), "the entry's remembered field was sent instead of the documented one")
        assertEquals(1, server.requestCount)
    }

    @Test
    fun aRefusedDocumentedFieldIsDroppedRatherThanReplacedByAnotherSyntax() = runBlocking {
        val e = engine()
        settings.setCustomThinkingCaps("c1", mapOf("vendor/model" to "off"))
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"Unknown field: reasoning_effort"}}"""))
        server.enqueue(MockResponse().setBody(ok))
        assertEquals(listOf("Hello"), e.translate(req).map { it.text })
        val first = bodyOf(server.takeRequest())
        val second = bodyOf(server.takeRequest())
        assertEquals("none", effort(first))
        assertNull(effort(second), "the refused field was sent again")
        assertNull(second["chat_template_kwargs"], "another thinking syntax was tried after the documented one was refused")
        assertNull(second["enable_thinking"])
        assertEquals(2, server.requestCount, "more than the ordinary retry without the field was spent")
        assertNull(settings.current().customKeys.first { it.id == "c1" }.thinkingMode, "a refusal of a documented row was remembered as a probe result")
    }

    @Test
    fun aDocumentedControlIsNotJudgedByTheReplysTokenCount() = runBlocking {
        // The probe keeps looking when the reply says the model thought anyway. A documented row does not: the field the
        // provider documents was sent, and the reply is the answer.
        val e = engine()
        settings.setCustomThinkingCaps("c1", mapOf("vendor/model" to "off"))
        server.enqueue(
            MockResponse().setBody(
                """{"choices":[{"message":{"content":"[{\"i\":0,\"text\":\"Hello\"}]"},"finish_reason":"stop"}],""" +
                    """"usage":{"completion_tokens_details":{"reasoning_tokens":50}}}""",
            ),
        )
        assertEquals(listOf("Hello"), e.translate(req).map { it.text })
        assertEquals(1, server.requestCount, "the documented row was probed again after the reply")
    }

    @Test
    fun a400AboutTheCallItselfIsNotRetriedWithoutTheField() = runBlocking {
        val e = engine()
        settings.setCustomThinkingCaps("c1", mapOf("vendor/model" to "off"))
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"invalid model: vendor/model"}}"""))
        val err = assertThrows(EngineException::class.java) { runBlocking { e.translate(req) } }
        assertTrue((err.failure as EngineFailure.Unavailable).reason.contains("invalid model"), err.failure.toString())
        assertEquals(1, server.requestCount, "an unrelated 400 was met with another request without the field")
    }

    @Test
    fun aRouteWithNoCatalogueStillProbesAsItAlwaysDid() = runBlocking {
        // Nothing stored, nothing documented: the measured ladder is tried, and the entry keeps the result.
        val e = engine()
        server.enqueue(MockResponse().setBody(ok))
        e.translate(req)
        assertEquals("none", effort(bodyOf(server.takeRequest())))
        assertTrue(server.requestCount == 1)
    }
}
