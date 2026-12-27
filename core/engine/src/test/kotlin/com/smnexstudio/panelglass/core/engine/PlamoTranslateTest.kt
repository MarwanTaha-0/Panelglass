package com.smnexstudio.panelglass.core.engine

import com.smnexstudio.panelglass.core.engine.llm.CustomOpenAiEngine
import com.smnexstudio.panelglass.core.engine.llm.PROBE_TEXT
import com.smnexstudio.panelglass.core.engine.llm.REASON_LINE_COUNT
import com.smnexstudio.panelglass.core.model.ContextPair
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.EngineException
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.RegionItem
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TranslateRequest
import com.smnexstudio.panelglass.core.model.TranslationContract
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * PreferredAI's PLaMo Translate models, which are translation engines behind a chat endpoint.
 *
 * They refuse every shape this app asks a chat model in: any system message is answered with HTTP 400 ("Provide
 * source/translation pairs followed by one user message"), and a request without `chat_template_kwargs.target_lang` with
 * HTTP 400 "target_lang is required". What they take is one user turn holding the page's lines separated by newlines,
 * with the pair in the template's own fields and the plain codes (`ar`, not `ar-EG`), and what they give back is one
 * translated line per line, in order.
 */
class PlamoTranslateTest {
    private lateinit var server: MockWebServer
    private val ds = MemoryDataStore()
    private val keys = testKeyStore(ds)
    private val settings = testSettings(ds)

    @BeforeEach fun start() { server = MockWebServer(); server.start() }
    @AfterEach fun stop() { server.shutdown() }

    private fun engine() = CustomOpenAiEngine(testSupport(), keys, settings).apply { allowHttpForTests = true }

    private fun entry(model: String = MODEL) = CustomAiEntry(
        "c1", server.url("/v1").toString(), model, 1,
    )

    /** A saved entry with its key, which is what a call reads. Suspend, as the three setters are. */
    private suspend fun saved(model: String = MODEL) {
        keys.setCustom("c1", "sk-1")
        settings.setCustomBaseUrl(server.url("/v1").toString())
        settings.setModel(EngineId.CUSTOM, model)
        settings.setCustomKeys(listOf(entry(model)))
    }

    private fun items(vararg texts: String) =
        texts.mapIndexed { index, text -> RegionItem(index, "img", RegionKind.ENCLOSED, text) }

    /** An OpenAI-shaped answer whose content is exactly [content], escaped as the JSON body needs it. */
    private fun reply(content: String) = """{"choices":[{"message":{"content":"$content"}}]}"""

    private fun bodyOf(request: RecordedRequest): JsonObject =
        Json.parseToJsonElement(request.body.readUtf8()) as JsonObject

    /**
     * The table reads the model's own id: both PLaMo Translate ids take the new shape, the rest of the family stays a
     * chat model, and the pair engines keep theirs.
     */
    @Test
    fun theTableKnowsThePlamoTranslateModels() {
        assertEquals(TranslationContract.PLAMO_TRANSLATE, TranslationContract.known("plamo-3.0-translate"))
        assertEquals(TranslationContract.PLAMO_TRANSLATE, TranslationContract.known("plamo-3.0-translate-trial"))
        assertEquals(
            TranslationContract.PLAMO_TRANSLATE,
            TranslationContract.startingFor("PLaMo-3.0-Translate"),
            "the id is read in any case",
        )
        assertNull(TranslationContract.known("plamo-3.0-chat"), "the rest of the family is a chat model")
        assertNull(TranslationContract.known("gpt-4o"))
        assertEquals(TranslationContract.NMT_PAIR, TranslationContract.known("nllb-200"), "the pair engines keep their shape")
    }

    /**
     * The request: one user turn holding the page's lines separated by newlines, the pair in `chat_template_kwargs` with
     * the plain codes, and no system message and no tools - the two things these models refuse.
     */
    @Test
    fun thePageGoesAsOneUserTurnWithThePairInTheTemplateKwargs() = runBlocking {
        saved()
        server.enqueue(MockResponse().setBody(reply("مرحبا\nكيف حالك")))
        val page = items("안녕", "잘 지내")

        engine().translate(TranslateRequest(page, Lang.KO, Lang.AR))

        assertEquals(1, server.requestCount, "a page is one call: the lines travel together")
        val body = bodyOf(server.takeRequest())
        val messages = body["messages"]!!.jsonArray
        assertEquals(1, messages.size, "one user turn and nothing else")
        assertEquals("user", messages[0].jsonObject["role"]!!.jsonPrimitive.content)
        assertEquals(
            "안녕\n잘 지내",
            messages[0].jsonObject["content"]!!.jsonPrimitive.content,
            "the lines are sent as they were read, separated by the newline the model keeps",
        )
        val kwargs = body["chat_template_kwargs"]!!.jsonObject
        assertEquals("ar", kwargs["target_lang"]!!.jsonPrimitive.content, "the plain code, not ar-EG")
        assertEquals("ko", kwargs["source_lang"]!!.jsonPrimitive.content)
        assertNull(body["tools"], "a translation engine is not offered tools")
        assertNull(body["max_tokens"], "no ceiling of ours: the server's own default is the headroom the page needs")
    }

    /** The reply's lines go back to the bubbles they came from, in order, one for one. */
    @Test
    fun theLinesAreDistributedInOrder() = runBlocking {
        saved()
        server.enqueue(MockResponse().setBody(reply("واحد\nاثنان\nثلاثة")))

        val out = engine().translate(TranslateRequest(items("one", "two", "three"), Lang.EN, Lang.AR))

        assertEquals(listOf(0, 1, 2), out.map { it.i }, "the bubbles keep their order")
        assertEquals(listOf("واحد", "اثنان", "ثلاثة"), out.map { it.text })
    }

    /** A trailing blank line is the model's own formatting and is not counted as a line of the page. */
    @Test
    fun aTrailingBlankLineIsNotAnExtraLine() = runBlocking {
        saved()
        server.enqueue(MockResponse().setBody(reply("واحد\nاثنان\n")))

        val out = engine().translate(TranslateRequest(items("one", "two"), Lang.EN, Lang.AR))

        assertEquals(listOf("واحد", "اثنان"), out.map { it.text })
    }

    /**
     * A count that does not match is the page's failure, as it is in the numbered shape: a line that goes to the wrong
     * bubble would be worse than a page that says it could not be translated.
     */
    @Test
    fun aDifferentLineCountFailsThePage() = runBlocking {
        saved()
        server.enqueue(MockResponse().setBody(reply("واحد\nاثنان")))

        val thrown = runCatching {
            engine().translate(TranslateRequest(items("one", "two", "three"), Lang.EN, Lang.AR))
        }.exceptionOrNull()

        assertTrue(thrown is EngineException, "a page with the wrong number of lines must fail, not be drawn")
        val failure = (thrown as EngineException).failure
        assertEquals(REASON_LINE_COUNT, (failure as EngineFailure.Unavailable).reason)
    }

    /**
     * The server's own reason reaches the screen: `{"detail": "target_lang is required"}` is kept as the failure's
     * reason and as the server's reply, instead of being replaced by a bare status code.
     */
    @Test
    fun aRefusedRequestKeepsTheServersOwnReason() = runBlocking {
        saved()
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"detail":"target_lang is required"}"""))

        val thrown = runCatching {
            engine().translate(TranslateRequest(items("one"), Lang.EN, Lang.AR))
        }.exceptionOrNull()

        assertTrue(thrown is EngineException, "a refused request must fail the page")
        val failure = (thrown as EngineException).failure
        assertTrue(failure is EngineFailure.Unavailable, "a 400 is the provider refusing the request, not the key")
        failure as EngineFailure.Unavailable
        assertTrue(
            failure.reason.contains("target_lang is required"),
            "the reason has to carry the server's own sentence, was: ${failure.reason}",
        )
        assertEquals("target_lang is required", failure.serverReply?.message)
    }

    /**
     * The sheet's test asks a translation engine the way a page asks it: a chat prompt would be refused, and a working
     * key would be reported as refused for answering the wrong question.
     */
    @Test
    fun theTestCallAsksATranslationEngineTheWayAPageDoes() = runBlocking {
        server.enqueue(MockResponse().setBody(reply("مرحبا")))

        engine().testModel(entry(), "sk-1", MODEL)

        val body = bodyOf(server.takeRequest())
        val messages = body["messages"]!!.jsonArray
        assertEquals(1, messages.size, "no system turn: the engine refuses one")
        assertEquals("user", messages[0].jsonObject["role"]!!.jsonPrimitive.content)
        assertEquals(PROBE_TEXT, messages[0].jsonObject["content"]!!.jsonPrimitive.content)
        assertEquals("en", body["chat_template_kwargs"]!!.jsonObject["target_lang"]!!.jsonPrimitive.content)
    }

    /**
     * The page's continuity lines and the terms it uses travel the way this model takes them: `context` as one string
     * and `glossary` as a list of `{source, target}`, and only the terms the page itself says.
     */
    @Test
    fun thePageContextAndTermsGoInTheTemplateKwargs() = runBlocking {
        saved()
        server.enqueue(MockResponse().setBody(reply("مرحبا\nكيف حالك")))
        val page = items("ミナと話した", "元気だよ")
        val request = TranslateRequest(
            page, Lang.JA, Lang.AR,
            glossary = linkedMapOf("ミナ" to "Mina", "先輩" to "senpai"),
            priorContext = listOf(ContextPair("おはよう", "Good morning"), ContextPair("行こう", "Let's go")),
        )

        engine().translate(request)

        val kwargs = bodyOf(server.takeRequest())["chat_template_kwargs"]!!.jsonObject
        assertEquals(
            "- おはよう => Good morning\n- 行こう => Let's go",
            kwargs["context"]!!.jsonPrimitive.content,
            "the lines before the page, as the other prompts show them",
        )
        val glossary = kwargs["glossary"]!!.jsonArray
        assertEquals(1, glossary.size, "only the term this page says: 先輩 is not on it")
        assertEquals(
            setOf("source", "target"),
            glossary[0].jsonObject.keys,
            "an entry carries those two keys and nothing else",
        )
        assertEquals("ミナ", glossary[0].jsonObject["source"]!!.jsonPrimitive.content)
        assertEquals("Mina", glossary[0].jsonObject["target"]!!.jsonPrimitive.content)
    }

    /** The setting decides the context string's length, and zero sends no `context` key at all. */
    @Test
    fun theContextLinesSettingDecidesWhatTheContextFieldHolds() = runBlocking {
        saved()
        val prior = listOf(
            ContextPair("おはよう", "Good morning"), ContextPair("行こう", "Let's go"), ContextPair("またね", "See you"),
        )
        server.enqueue(MockResponse().setBody(reply("مرحبا")))
        engine().translate(TranslateRequest(items("one"), Lang.JA, Lang.AR, priorContext = prior, contextLines = 1))
        val one = bodyOf(server.takeRequest())["chat_template_kwargs"]!!.jsonObject
        assertEquals("- またね => See you", one["context"]!!.jsonPrimitive.content, "one line is the one just before the page")

        server.enqueue(MockResponse().setBody(reply("مرحبا")))
        engine().translate(TranslateRequest(items("one"), Lang.JA, Lang.AR, priorContext = prior, contextLines = 0))
        val none = bodyOf(server.takeRequest())["chat_template_kwargs"]!!.jsonObject
        assertNull(none["context"], "zero lines sent a context the model would read as one")
    }

    /** Nothing to say means no key at all: an empty string or an empty array is a value the model reads as one. */
    @Test
    fun anEmptyContextAndAnEmptyGlossaryAreNotSent() = runBlocking {
        saved()
        server.enqueue(MockResponse().setBody(reply("مرحبا")))

        engine().translate(TranslateRequest(items("one"), Lang.EN, Lang.AR))

        val kwargs = bodyOf(server.takeRequest())["chat_template_kwargs"]!!.jsonObject
        assertNull(kwargs["context"], "an empty context was sent")
        assertNull(kwargs["glossary"], "an empty glossary was sent")
    }

    /**
     * The server answers 400 for a glossary entry with a blank side, which would cost the whole page its translation: a
     * term like that is left out of the list here instead.
     */
    @Test
    fun aTermTheServerWouldRefuseIsLeftOut() = runBlocking {
        saved()
        server.enqueue(MockResponse().setBody(reply("مرحبا")))
        val request = TranslateRequest(
            items("one ミナ"), Lang.JA, Lang.AR,
            glossary = linkedMapOf("ミナ" to "Mina", " " to "blank source", "one" to ""),
        )

        engine().translate(request)

        val glossary = bodyOf(server.takeRequest())["chat_template_kwargs"]!!.jsonObject["glossary"]!!.jsonArray
        assertEquals(1, glossary.size, "the terms with a blank side were sent")
        assertEquals("ミナ", glossary[0].jsonObject["source"]!!.jsonPrimitive.content)
    }

    private companion object {
        const val MODEL = "plamo-3.0-translate"
    }
}
