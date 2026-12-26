package com.smnexstudio.panelglass.core.engine

import com.smnexstudio.panelglass.core.engine.llm.CustomOpenAiEngine
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.RegionItem
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TranslateRequest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * A vendor id survives the whole path byte for byte: the list the server answers, the id the sheet shows and saves, and
 * the model the request carries.
 *
 * The only thing the app takes off an id is a leading `models/`, which is Gemini's addressing and not part of a name
 * (LlmEngines and CustomOpenAiEngine use String.removePrefix, a literal prefix test that cannot touch a slash
 * elsewhere). This test is the proof: an id like `nvidia/llama-3.1-nemoguard-8b-topic-control` comes back from the list,
 * is saved as itself, and goes out as itself.
 */
class CustomVendorIdTest {
    private lateinit var server: MockWebServer
    private val ds = MemoryDataStore()
    private val keys = testKeyStore(ds)
    private val settings = testSettings(ds)
    private val items = listOf(RegionItem(0, "img", RegionKind.ENCLOSED, "こんにちは"))
    private val req = TranslateRequest(items, Lang.JA, Lang.EN)
    private val ok = """{"choices":[{"message":{"content":"[{\"i\":0,\"text\":\"Hello\"}]"},"finish_reason":"stop"}]}"""

    private val vendorIds = listOf(
        "nvidia/llama-3.1-nemoguard-8b-topic-control",
        "google/gemma-3-12b-it",
        "minimaxai/minimax-m3.1-flash",
        "moonshotai/kimi-k2-instruct",
        "models/gemini-3.6-flash",
    )

    @BeforeEach fun start() { server = MockWebServer(); server.start() }
    @AfterEach fun stop() { server.shutdown() }

    private suspend fun engine(): CustomOpenAiEngine {
        val base = server.url("/v1").toString()
        settings.setCustomBaseUrl(base)
        settings.setModel(EngineId.CUSTOM, "nvidia/llama-3.1-nemoguard-8b-topic-control")
        settings.setCustomKeys(listOf(CustomAiEntry("c1", base, "nvidia/llama-3.1-nemoguard-8b-topic-control", 1)))
        keys.setCustom("c1", "nvapi-test")
        return CustomOpenAiEngine(testSupport(), keys, settings).apply { allowHttpForTests = true }
    }

    /**
     * A mixed list is shown exactly as the server wrote it: one id without the prefix, and no id is edited.
     *
     * The prefix is decided per list and never per id, so "models/gemini-3.6-flash" keeps its prefix here - the list
     * around it is a vendor list, and editing that one id would make the shown id differ from the sent one.
     */
    @Test
    fun aMixedListIsShownExactlyAsTheServerWroteIt() = runBlocking {
        val body = """{"data":[${vendorIds.joinToString(",") { """{"id":"$it","object":"model"}""" }}]}"""
        server.enqueue(MockResponse().setBody(body))
        val ids = engine().listModels(CustomAiEntry("c1", server.url("/v1").toString(), "x", 1), "nvapi-test").map { it.id }
        assertEquals(vendorIds.toSet(), ids.toSet(), "a mixed list was edited; it must be shown as it came")
    }

    /** A list where every id carries the prefix is shown without it - and every id, not the ones that happen to. */
    @Test
    fun aPrefixedListIsShownWithoutItsPrefix() = runBlocking {
        val prefixed = listOf("models/gemini-3.6-flash", "models/gemma-4-26b-a4b-it")
        val body = """{"data":[${prefixed.joinToString(",") { """{"id":"$it","object":"model"}""" }}]}"""
        server.enqueue(MockResponse().setBody(body))
        val choices = engine().listModels(CustomAiEntry("c1", server.url("/v1").toString(), "x", 1), "nvapi-test")
        // The name is what he reads; the id is what the provider gave and what a pick stores and the wire sends.
        assertEquals(setOf("gemini-3.6-flash", "gemma-4-26b-a4b-it"), choices.map { it.name }.toSet())
        assertEquals(
            setOf("models/gemini-3.6-flash", "models/gemma-4-26b-a4b-it"), choices.map { it.id }.toSet(),
            "the id handed back must be the provider's own, or a pick would store an id the route never listed",
        )
    }

    /** And a vendor list is untouched, prefix or not. */
    @Test
    fun aVendorListIsShownExactlyAsTheServerWroteIt() = runBlocking {
        val vendor = listOf("nvidia/llama-3.1-nemoguard-8b-topic-control", "google/gemma-3-12b-it")
        val body = """{"data":[${vendor.joinToString(",") { """{"id":"$it","object":"model"}""" }}]}"""
        server.enqueue(MockResponse().setBody(body))
        val ids = engine().listModels(CustomAiEntry("c1", server.url("/v1").toString(), "x", 1), "nvapi-test").map { it.id }
        assertEquals(vendor.toSet(), ids.toSet())
    }

    /** The request sends what the list showed: a bare id from a prefixed list, untouched. */
    @Test
    fun theRequestSendsTheIdTheListShowed() = runBlocking {
        val prefixed = listOf("models/gemini-3.6-flash")
        val body = """{"data":[${prefixed.joinToString(",") { """{"id":"$it","object":"model"}""" }}]}"""
        server.enqueue(MockResponse().setBody(body))
        val e = engine()
        val shown = e.listModels(CustomAiEntry("c1", server.url("/v1").toString(), "x", 1), "nvapi-test").single().id
        // The list's own request is taken first, so the next one read is the translation's.
        server.takeRequest()
        settings.setCustomKeys(listOf(CustomAiEntry("c1", server.url("/v1").toString(), shown, 1)))
        server.enqueue(MockResponse().setBody(ok))
        e.translate(req)
        val sent = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertEquals(shown, sent["model"]!!.jsonPrimitive.content)
    }

    @Test
    fun theRequestCarriesTheVendorIdExactlyAsItWasSaved() = runBlocking {
        server.enqueue(MockResponse().setBody(ok))
        engine().translate(req)
        val sent = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertEquals("nvidia/llama-3.1-nemoguard-8b-topic-control", sent["model"]!!.jsonPrimitive.content)
    }
}
