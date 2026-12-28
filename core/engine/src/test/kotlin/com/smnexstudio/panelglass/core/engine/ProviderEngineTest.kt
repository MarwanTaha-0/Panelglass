package com.smnexstudio.panelglass.core.engine

import com.smnexstudio.panelglass.core.engine.llm.GeminiEngine
import com.smnexstudio.panelglass.core.engine.llm.OpenRouterEngine
import com.smnexstudio.panelglass.core.model.EngineException
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.RegionItem
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TranslateRequest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/** Wire-level checks for the HTTP providers against a MockWebServer. */
class ProviderEngineTest {
    private lateinit var server: MockWebServer
    private val ds = MemoryDataStore()
    private val keys = testKeyStore(ds)
    private val settings = testSettings(ds)
    private val items = listOf(
        RegionItem(0, "img", RegionKind.ENCLOSED, "こんにちは"),
        RegionItem(1, "img", RegionKind.ENCLOSED, "ありがとう"),
    )
    private val req = TranslateRequest(items, Lang.JA, Lang.EN)

    @BeforeEach fun start() { server = MockWebServer(); server.start() }
    @AfterEach fun stop() { server.shutdown() }

    @Test
    fun openRouterSendsUsersModelAndBearerKey() = runBlocking {
        keys.set(EngineId.OPENROUTER, "or-secret")
        settings.setModel(EngineId.OPENROUTER, "anthropic/claude-3.5-haiku")
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"[{\"i\":0,\"text\":\"Hello\"},{\"i\":1,\"text\":\"Thanks\"}]"}}]}"""))
        val engine = OpenRouterEngine(testSupport(), keys, settings).apply { endpoint = server.url("/api/v1/chat/completions").toString() }

        val out = engine.translate(req)

        assertEquals(listOf("Hello", "Thanks"), out.sortedBy { it.i }.map { it.text })
        val sent = server.takeRequest()
        assertEquals("Bearer or-secret", sent.getHeader("Authorization"))
        assertEquals("Panelglass", sent.getHeader("X-Title"))
        val body = Json.parseToJsonElement(sent.body.readUtf8()).jsonObject
        assertEquals("anthropic/claude-3.5-haiku", body["model"]!!.jsonPrimitive.content)
        assertEquals("system", body["messages"]!!.jsonArray[0].jsonObject["role"]!!.jsonPrimitive.content)
    }

    @Test
    fun openRouterWithoutModelIsUnavailable() = runBlocking {
        keys.set(EngineId.OPENROUTER, "or-secret")
        settings.setModel(EngineId.OPENROUTER, "")
        val engine = OpenRouterEngine(testSupport(), keys, settings).apply { endpoint = server.url("/x").toString() }
        val e = assertThrows(EngineException::class.java) { runBlocking { engine.translate(req) } }
        assertTrue(e.failure is EngineFailure.Unavailable)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun missingKeyNeverHitsTheNetwork() = runBlocking {
        settings.setModel(EngineId.OPENROUTER, "openai/gpt-4o-mini")
        val engine = OpenRouterEngine(testSupport(), keys, settings).apply { endpoint = server.url("/x").toString() }
        val e = assertThrows(EngineException::class.java) { runBlocking { engine.translate(req) } }
        assertTrue(e.failure is EngineFailure.MissingKey)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun geminiResolvesADisplayNameAndSendsGemmaWithoutGeminiOnlyOptions() = runBlocking {
        keys.set(EngineId.GEMINI, "g-key")
        settings.setModel(EngineId.GEMINI, "Gemma 4 26B")
        server.enqueue(MockResponse().setBody("""{"models":[
            {"name":"models/gemini-flash-latest","displayName":"Gemini Flash Latest","supportedGenerationMethods":["generateContent"]},
            {"name":"models/gemma-4-26b-a4b-it","displayName":"Gemma 4 26B A4B IT","supportedGenerationMethods":["generateContent"]},
            {"name":"models/text-embedding-004","displayName":"Text Embedding 004","supportedGenerationMethods":["embedContent"]}]}"""))
        val reply = """{"candidates":[{"content":{"parts":[{"text":"thinking...","thought":true},{"text":"```json\n[{\"i\":0,\"text\":\"Hello\"},{\"i\":1,\"text\":\"Thanks\"}]\n```"}]}}]}"""
        server.enqueue(MockResponse().setBody(reply))
        server.enqueue(MockResponse().setBody(reply))
        val engine = GeminiEngine(testSupport(), keys, settings).apply { baseUrl = server.url("/v1beta").toString() }

        val out = engine.translate(req)

        assertEquals(listOf("Hello", "Thanks"), out.sortedBy { it.i }.map { it.text })
        val list = server.takeRequest()
        assertTrue(list.path!!.startsWith("/v1beta/models?"))
        assertEquals("g-key", list.getHeader("x-goog-api-key"))
        val gen = server.takeRequest()
        assertEquals("/v1beta/models/gemma-4-26b-a4b-it:generateContent", gen.path)
        val body = Json.parseToJsonElement(gen.body.readUtf8()).jsonObject
        assertTrue("system_instruction" !in body)
        val cfg = body["generationConfig"]!!.jsonObject
        assertTrue("responseMimeType" !in cfg && "thinkingConfig" !in cfg)
        val firstText = body["contents"]!!.jsonArray[0].jsonObject["parts"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
        assertTrue(firstText.contains("こんにちは") && firstText.length > 200) // the system prompt rides in the first turn

        // Resolved once per run: the next call goes straight to generateContent.
        engine.translate(req)
        assertEquals("/v1beta/models/gemma-4-26b-a4b-it:generateContent", server.takeRequest().path)
    }

    @Test
    fun geminiStepsDownPastAnOptionTheModelRefusesAndRemembersIt() = runBlocking {
        keys.set(EngineId.GEMINI, "g-key")
        settings.setModel(EngineId.GEMINI, "gemini-3.5-flash-lite")
        val invalid = """{"error":{"code":400,"message":"Request contains an invalid argument.","status":"INVALID_ARGUMENT"}}"""
        val ok = """{"candidates":[{"content":{"parts":[{"text":"[{\"i\":0,\"text\":\"Hello\"},{\"i\":1,\"text\":\"Thanks\"}]"}]}}]}"""
        server.enqueue(MockResponse().setResponseCode(400).setBody(invalid))   // thinkingLevel minimal refused
        server.enqueue(MockResponse().setResponseCode(400).setBody(invalid))   // thinkingLevel low refused
        server.enqueue(MockResponse().setBody(ok))                             // JSON mode, no thinking config
        server.enqueue(MockResponse().setBody(ok))
        val engine = GeminiEngine(testSupport(), keys, settings).apply { baseUrl = server.url("/v1beta").toString() }

        assertEquals(listOf("Hello", "Thanks"), engine.translate(req).sortedBy { it.i }.map { it.text })
        val cfgs = List(3) { Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject["generationConfig"]!!.jsonObject }
        // A Gemini 3 id starts at a thinking level, never at the 2.5-style budget (a 400 there).
        assertEquals("minimal", cfgs[0]["thinkingConfig"]!!.jsonObject["thinkingLevel"]!!.jsonPrimitive.content)
        assertEquals("low", cfgs[1]["thinkingConfig"]!!.jsonObject["thinkingLevel"]!!.jsonPrimitive.content)
        assertTrue("thinkingConfig" !in cfgs[2] && "responseMimeType" in cfgs[2])

        // The level that worked is reused: one request, straight to it.
        engine.translate(req)
        assertTrue("thinkingConfig" !in Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject["generationConfig"]!!.jsonObject)
        assertEquals(4, server.requestCount)

        // A new run (fresh engine, same settings store) starts from the saved level: no refused call after launch.
        assertEquals("JSON_ONLY", settings.requestProfile(EngineId.GEMINI, "gemini-3.5-flash-lite|v2"))
        server.enqueue(MockResponse().setBody(ok))
        GeminiEngine(testSupport(), keys, settings).apply { baseUrl = server.url("/v1beta").toString() }.translate(req)
        val cfg = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject["generationConfig"]!!.jsonObject
        assertTrue("thinkingConfig" !in cfg && "responseMimeType" in cfg)
        assertEquals(5, server.requestCount)
    }

    /** A blocked reply is the page's own outcome, not an unusable one: no repair call, and the reason is said. */
    @Test
    fun geminiNamesABlockedReplyInsteadOfAskingAgain() = runBlocking {
        keys.set(EngineId.GEMINI, "g-key")
        settings.setModel(EngineId.GEMINI, "gemini-3.5-flash-lite")
        server.enqueue(MockResponse().setBody("""{"candidates":[{"finishReason":"SAFETY","content":{"parts":[]}}]}"""))
        val engine = GeminiEngine(testSupport(), keys, settings).apply { baseUrl = server.url("/v1beta").toString() }

        val e = assertThrows(EngineException::class.java) { runBlocking { engine.translate(req) } }

        val failure = e.failure as EngineFailure.Unavailable
        assertTrue(failure.reason.contains("SAFETY"))
        assertEquals(1, server.requestCount)
    }

    /** A reply cut at the output cap says so too: asking again would cut it in the same place. */
    @Test
    fun geminiNamesAReplyCutAtTheCap() = runBlocking {
        keys.set(EngineId.GEMINI, "g-key")
        settings.setModel(EngineId.GEMINI, "gemini-3.5-flash-lite")
        server.enqueue(MockResponse().setBody("""{"candidates":[{"finishReason":"MAX_TOKENS","content":{"parts":[{"text":"[{\"i\":0,\"text\":\"Hel"}]}}]}"""))
        val engine = GeminiEngine(testSupport(), keys, settings).apply { baseUrl = server.url("/v1beta").toString() }

        val e = assertThrows(EngineException::class.java) { runBlocking { engine.translate(req) } }

        assertTrue((e.failure as EngineFailure.Unavailable).reason.contains("MAX_TOKENS"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun geminiModelListKeepsTextModelsGeminiFirst() = runBlocking {
        keys.set(EngineId.GEMINI, "g-key")
        server.enqueue(MockResponse().setBody("""{"models":[
            {"name":"models/gemma-4-26b-a4b-it","displayName":"Gemma 4 26B","supportedGenerationMethods":["generateContent"]},
            {"name":"models/gemini-3.5-flash-lite","displayName":"Gemini 3.5 Flash-Lite","supportedGenerationMethods":["generateContent"]},
            {"name":"models/gemini-2.5-flash-image","displayName":"Nano Banana","supportedGenerationMethods":["generateContent"]},
            {"name":"models/gemini-2.5-flash-preview-tts","displayName":"TTS","supportedGenerationMethods":["generateContent"]},
            {"name":"models/gemini-embedding-001","displayName":"Embedding","supportedGenerationMethods":["embedContent"]}]}"""))
        val engine = GeminiEngine(testSupport(), keys, settings).apply { baseUrl = server.url("/v1beta").toString() }
        assertEquals(listOf("gemini-3.5-flash-lite", "gemma-4-26b-a4b-it"), engine.listModels().map { it.id })
    }

    @Test
    fun geminiIdsPassThroughAndUnknownNamesSaySo() = runBlocking {
        assertEquals("gemma-4-26b-a4b-it", GeminiEngine.matchModel("gemma 4 26b a4b it", listOf("gemma-4-26b-a4b-it" to "Gemma 4 26B A4B IT")))
        assertEquals("gemma-4-26b-a4b-it", GeminiEngine.matchModel("Gemma 4 26B", listOf("gemma-4-26b-a4b-it" to "x", "gemma-4-26b-a4b-it-extended" to "y")))
        assertEquals(null, GeminiEngine.matchModel("Gemma 9", listOf("gemma-4-26b-a4b-it" to "Gemma 4 26B")))

        keys.set(EngineId.GEMINI, "g-key")
        settings.setModel(EngineId.GEMINI, "Gemma 9 Ultra")
        server.enqueue(MockResponse().setBody("""{"models":[{"name":"models/gemma-4-26b-a4b-it","displayName":"Gemma 4 26B A4B IT"}]}"""))
        val engine = GeminiEngine(testSupport(), keys, settings).apply { baseUrl = server.url("/v1beta").toString() }
        val e = assertThrows(EngineException::class.java) { runBlocking { engine.translate(req) } }
        val f = e.failure as EngineFailure.Unavailable
        assertTrue(f.reason.contains("Gemma 9 Ultra") && f.reason.contains("gemma-4-26b-a4b-it"))
    }

    @Test
    fun unauthorizedMapsToMissingKey() = runBlocking {
        keys.set(EngineId.OPENROUTER, "bad")
        settings.setModel(EngineId.OPENROUTER, "openai/gpt-4o-mini")
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"message":"Incorrect API key provided"}}"""))
        val engine = OpenRouterEngine(testSupport(), keys, settings).apply { endpoint = server.url("/x").toString() }
        val e = assertThrows(EngineException::class.java) { runBlocking { engine.translate(req) } }
        assertTrue(e.failure is EngineFailure.MissingKey)
    }

    /**
     * The same cap the Gemini test above covers, in the Chat Completions shape: `finish_reason: "length"` is the
     * provider saying it stopped writing, and the content behind it is a cut array. Read before the parse, so the cut
     * costs one call and not a repair call that is cut in the same place.
     */
    @Test
    fun openRouterNamesAReplyCutAtTheCap() = runBlocking {
        keys.set(EngineId.OPENROUTER, "or-secret")
        settings.setModel(EngineId.OPENROUTER, "anthropic/claude-3.5-haiku")
        server.enqueue(
            MockResponse().setBody(
                """{"choices":[{"finish_reason":"length","message":{"content":"[{\"i\":0,\"text\":\"Hel"}}]}""",
            ),
        )
        val engine = OpenRouterEngine(testSupport(), keys, settings).apply { endpoint = server.url("/api/v1/chat/completions").toString() }

        val e = assertThrows(EngineException::class.java) { runBlocking { engine.translate(req) } }

        val failure = e.failure as EngineFailure.Unavailable
        assertTrue(failure.reason.contains("anthropic/claude-3.5-haiku"), failure.reason)
        assertTrue(failure.reason.contains("reply cap"), failure.reason)
        assertEquals(1, server.requestCount)
    }

    /**
     * A partly bad reply asks for the missing items only.
     *
     * Gemini used to be told again with the whole page, its own bad reply and a repair note: about twice the page's
     * input to be told which two bubbles were missing. The retry now stands on its own and carries just those items.
     */
    @Test
    fun geminiAsksAgainOnlyForTheItemsItMissed() = runBlocking {
        keys.set(EngineId.GEMINI, "g-key")
        settings.setModel(EngineId.GEMINI, "gemini-3.5-flash-lite")
        server.enqueue(MockResponse().setBody("""{"candidates":[{"content":{"parts":[{"text":"[{\"i\":0,\"text\":\"Hello\"}]"}]}}]}"""))
        server.enqueue(MockResponse().setBody("""{"candidates":[{"content":{"parts":[{"text":"[{\"i\":1,\"text\":\"Thanks\"}]"}]}}]}"""))
        val engine = GeminiEngine(testSupport(), keys, settings).apply { baseUrl = server.url("/v1beta").toString() }

        assertEquals(listOf("Hello", "Thanks"), engine.translate(req).sortedBy { it.i }.map { it.text })
        server.takeRequest()
        val retry = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        val turns = retry["contents"]!!.jsonArray
        assertEquals(1, turns.size, "one fresh user turn, no assistant turn")
        assertEquals("user", turns[0].jsonObject["role"]!!.jsonPrimitive.content)
        val text = turns[0].jsonObject["parts"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
        assertTrue("\"i\":1" in text, text)
        assertFalse("\"i\":0" in text, "the item that came back right is not paid for again: $text")
        assertEquals(2, server.requestCount)
    }


    /** The row names the id the request was addressed at, even when a display name is what he typed. */
    @Test
    fun theModelReportedIsTheResolvedIdAndNotWhatHeTyped() = runBlocking {
        keys.set(EngineId.GEMINI, "g-key")
        settings.setModel(EngineId.GEMINI, "Gemma 4 26B")
        server.enqueue(MockResponse().setBody("""{"models":[{"name":"models/gemma-4-26b-a4b-it","displayName":"Gemma 4 26B","supportedGenerationMethods":["generateContent"]}]}"""))
        server.enqueue(MockResponse().setBody("""{"candidates":[{"finishReason":"STOP","content":{"parts":[{"text":"[{\"i\":0,\"text\":\"Hello\"},{\"i\":1,\"text\":\"Thanks\"}]"}]}}],"usageMetadata":{"promptTokenCount":40,"candidatesTokenCount":12}}"""))
        val support = testSupport()
        var reported: String? = null
        support.onUsage = { _, model, _, _, _ -> reported = model }
        val engine = GeminiEngine(support, keys, settings).apply { baseUrl = server.url("/v1beta").toString() }

        engine.translate(req)

        assertEquals("gemma-4-26b-a4b-it", reported)
    }

    /** An image model whose id says nothing about images answers `generateContent`, so the method cannot keep it out. */
    @Test
    fun anImageModelWhoseNameSaysNothingAboutImagesIsNotOffered() = runBlocking {
        keys.set(EngineId.GEMINI, "g-key")
        server.enqueue(MockResponse().setBody("""{"models":[
            {"name":"models/gemini-3.6-flash","displayName":"Gemini 3.6 Flash","supportedGenerationMethods":["generateContent"]},
            {"name":"models/gemini-nano-banana-3","displayName":"Nano Banana 3","supportedGenerationMethods":["generateContent"]},
            {"name":"models/gemini-nano-banana-2.1","displayName":"Nano Banana 2.1","supportedGenerationMethods":["generateContent"]}]}"""))
        val engine = GeminiEngine(testSupport(), keys, settings).apply { baseUrl = server.url("/v1beta").toString() }

        assertEquals(listOf("gemini-3.6-flash"), engine.listModels().map { it.id })
    }

    @Test
    fun aTranscribeModelIsNotOffered() = runBlocking {
        keys.set(EngineId.GEMINI, "g-key")
        server.enqueue(MockResponse().setBody("""{"models":[
            {"name":"models/gemini-3.6-flash","displayName":"Gemini 3.6 Flash","supportedGenerationMethods":["generateContent"]},
            {"name":"models/gemini-3.5-transcribe","displayName":"Gemini 3.5 Transcribe","supportedGenerationMethods":["generateContent"]},
            {"name":"models/gemini-transcribe-1","displayName":"Gemini Transcribe 1","supportedGenerationMethods":["generateContent"]}]}"""))
        val engine = GeminiEngine(testSupport(), keys, settings).apply { baseUrl = server.url("/v1beta").toString() }

        assertEquals(listOf("gemini-3.6-flash"), engine.listModels().map { it.id })
    }

    @Test
    fun aDecisionModelIsNotOffered() = runBlocking {
        keys.set(EngineId.GEMINI, "g-key")
        server.enqueue(MockResponse().setBody("""{"models":[
            {"name":"models/gemini-3.6-flash","displayName":"Gemini 3.6 Flash","supportedGenerationMethods":["generateContent"]},
            {"name":"models/gemini-decision-1","displayName":"Gemini Decision 1","supportedGenerationMethods":["generateContent"]},
            {"name":"models/gemini-decision-2","displayName":"Gemini Decision 2","supportedGenerationMethods":["generateContent"]}]}"""))
        val engine = GeminiEngine(testSupport(), keys, settings).apply { baseUrl = server.url("/v1beta").toString() }

        assertEquals(listOf("gemini-3.6-flash"), engine.listModels().map { it.id })
    }

    /** The guard on a word list: the models that do translate must all still be offered. */
    @Test
    fun theTextModelsTheKeyCanCallAreStillOffered() = runBlocking {
        keys.set(EngineId.GEMINI, "g-key")
        server.enqueue(MockResponse().setBody("""{"models":[
            {"name":"models/gemini-3.1-flash-lite","displayName":"Gemini 3.1 Flash-Lite","supportedGenerationMethods":["generateContent"]},
            {"name":"models/gemini-3.5-flash-lite","displayName":"Gemini 3.5 Flash-Lite","supportedGenerationMethods":["generateContent"]},
            {"name":"models/gemini-flash-lite-latest","displayName":"Gemini Flash-Lite Latest","supportedGenerationMethods":["generateContent"]},
            {"name":"models/gemini-3-flash-preview","displayName":"Gemini 3 Flash Preview","supportedGenerationMethods":["generateContent"]},
            {"name":"models/gemini-3.5-flash","displayName":"Gemini 3.5 Flash","supportedGenerationMethods":["generateContent"]},
            {"name":"models/gemini-omni-flash-preview","displayName":"Gemini Omni Flash","supportedGenerationMethods":["generateContent"]},
            {"name":"models/gemma-4-26b-a4b-it","displayName":"Gemma 4 26B","supportedGenerationMethods":["generateContent"]}]}"""))
        val engine = GeminiEngine(testSupport(), keys, settings).apply { baseUrl = server.url("/v1beta").toString() }

        assertEquals(
            listOf(
                "gemini-3.1-flash-lite", "gemini-3.5-flash-lite", "gemini-flash-lite-latest", "gemini-3-flash-preview",
                "gemini-3.5-flash", "gemini-omni-flash-preview", "gemma-4-26b-a4b-it",
            ).sorted(),
            engine.listModels().map { it.id }.sorted(),
        )
    }

    /** A retired model a key still lists is not offered: picking it would be swapped for the default without a word. */
    @Test
    fun aRetiredModelIsNotOfferedInTheDropdown() = runBlocking {
        keys.set(EngineId.GEMINI, "g-key")
        server.enqueue(MockResponse().setBody("""{"models":[
            {"name":"models/gemini-3.6-flash","displayName":"Gemini 3.6 Flash","supportedGenerationMethods":["generateContent"]},
            {"name":"models/gemini-2.5-flash","displayName":"Gemini 2.5 Flash","supportedGenerationMethods":["generateContent"]}]}"""))
        val engine = GeminiEngine(testSupport(), keys, settings).apply { baseUrl = server.url("/v1beta").toString() }

        assertEquals(listOf("gemini-3.6-flash"), engine.listModels().map { it.id })
    }

    /** The fallback stays for a value stored before the list hid it: a retired model must not read as "none configured". */
    @Test
    fun aStoredRetiredModelStillFallsBackToTheDefault() = runBlocking {
        settings.setModel(EngineId.GEMINI, "gemini-2.5-flash")
        assertEquals("gemini-flash-latest", settings.current().modelFor(EngineId.GEMINI))
    }

    /** A stop that means "no translation" is named instead of being repaired as if it were a bad answer. */
    @Test
    fun aLanguageStopIsNamedNotTreatedAsAReply() = runBlocking {
        keys.set(EngineId.GEMINI, "g-key")
        settings.setModel(EngineId.GEMINI, "gemini-3.6-flash")
        server.enqueue(MockResponse().setBody("""{"candidates":[{"finishReason":"LANGUAGE","content":{"parts":[]}}]}"""))
        val engine = GeminiEngine(testSupport(), keys, settings).apply { baseUrl = server.url("/v1beta").toString() }

        val e = assertThrows(EngineException::class.java) { runBlocking { engine.translate(req) } }

        assertTrue((e.failure as EngineFailure.Unavailable).reason.contains("LANGUAGE"))
        assertEquals(1, server.requestCount)
    }

    /** A reason nobody has seen yet is left to the contract, which is the judge of whether a reply is a translation. */
    @Test
    fun anUnknownStopReasonStillLetsTheContractDecide() = runBlocking {
        keys.set(EngineId.GEMINI, "g-key")
        settings.setModel(EngineId.GEMINI, "gemini-3.6-flash")
        server.enqueue(MockResponse().setBody("""{"candidates":[{"finishReason":"SOMETHING_NEW","content":{"parts":[{"text":"[{\"i\":0,\"text\":\"Hello\"},{\"i\":1,\"text\":\"Thanks\"}]"}]}}]}"""))
        val engine = GeminiEngine(testSupport(), keys, settings).apply { baseUrl = server.url("/v1beta").toString() }

        assertEquals(listOf("Hello", "Thanks"), engine.translate(req).sortedBy { it.i }.map { it.text })
    }
}
