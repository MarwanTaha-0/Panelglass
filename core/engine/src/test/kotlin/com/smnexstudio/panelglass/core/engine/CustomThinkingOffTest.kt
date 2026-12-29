package com.smnexstudio.panelglass.core.engine

import com.smnexstudio.panelglass.core.engine.llm.CustomOpenAiEngine
import com.smnexstudio.panelglass.core.engine.llm.ThinkingPolicy
import com.smnexstudio.panelglass.core.engine.llm.ThinkingProbeResult
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.CustomProvider
import com.smnexstudio.panelglass.core.model.EngineException
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.RegionItem
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TranslateRequest
import com.smnexstudio.panelglass.core.model.maySwitchKey
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * A translation asks the provider to skip the model's own thinking, and the entry's own switch decides whether it does.
 *
 * On a model that thinks first, the reasoning is billed against the same `max_tokens` ceiling as the answer: his
 * five-line page was cut at 420 tokens the model spent thinking. So a translation sends the provider's own thinking-off
 * field, off by default, and "allow the model to think" means sending nothing at all and letting the provider do what it
 * does. A server that does not know the field answers 400, and the field is dropped and the call tried again.
 */
class CustomThinkingOffTest {
    private lateinit var server: MockWebServer
    private val ds = MemoryDataStore()
    private val keys = testKeyStore(ds)
    private val settings = testSettings(ds)
    private val items = listOf(RegionItem(0, "img", RegionKind.ENCLOSED, "こんにちは"))
    private val req = TranslateRequest(items, Lang.JA, Lang.EN)
    private val ok = """{"choices":[{"message":{"content":"[{\"i\":0,\"text\":\"Hello\"}]"},"finish_reason":"stop"}]}"""

    /** The same page, from a reply that says the model thought before it wrote it. */
    private val thoughtOk =
        """{"choices":[{"message":{"content":"[{\"i\":0,\"text\":\"Hello\"}]"},"finish_reason":"stop"}],""" +
            """"usage":{"completion_tokens_details":{"reasoning_tokens":40}}}"""

    /** The same page, from a reply whose own usage says no reasoning at all: the degree worked. */
    private val zeroThoughtOk =
        """{"choices":[{"message":{"content":"[{\"i\":0,\"text\":\"Hello\"}]"},"finish_reason":"stop"}],""" +
            """"usage":{"completion_tokens_details":{"reasoning_tokens":0}}}"""

    @BeforeEach fun start() { server = MockWebServer(); server.start() }
    @AfterEach fun stop() { server.shutdown() }

    private suspend fun engine(allowThinking: Boolean = false, model: String = "my-model"): CustomOpenAiEngine {
        val base = server.url("/v1").toString()
        settings.setCustomBaseUrl(base)
        settings.setModel(EngineId.CUSTOM, model)
        settings.setCustomKeys(listOf(CustomAiEntry("c1", base, model, 1, allowThinking = allowThinking)))
        keys.setCustom("c1", "sk-custom")
        return CustomOpenAiEngine(testSupport(), keys, settings).apply { allowHttpForTests = true }
    }

    private fun bodyOf(request: okhttp3.mockwebserver.RecordedRequest): JsonObject =
        Json.parseToJsonElement(request.body.readUtf8()).jsonObject

    /** The probe a save runs: the entry it just wrote, its key, and its model. */
    private suspend fun probed(): ThinkingProbeResult {
        val e = engine()
        val entry = settings.current().customKeys.first()
        return e.probeThinking(entry, "sk-custom", entry.model)
    }

    /** The walk stops at the first degree that stops the thinking, and the sample is what it asks with. */
    @Test
    fun theProbeWalksTheLadderAndStopsAtTheFirstDegreeThatStopsThinking() = runBlocking {
        server.enqueue(MockResponse().setBody(thoughtOk))
        server.enqueue(MockResponse().setBody(zeroThoughtOk))

        val out = probed()

        assertEquals(CustomAiEntry.THINKING_CONFIRMED, out.evidence)
        assertFalse(out.deferred, "a walk that decided was reported as deferred")
        assertNotNull(out.degree, "the degree that stopped the thinking was not written down")
        assertEquals(2, server.requestCount, "the walk did not stop at the degree that worked")
        repeat(2) {
            val body = bodyOf(server.takeRequest()).toString()
            assertTrue(body.contains("14:47"), "the probe did not ask its own sample: $body")
        }
    }

    /** A provider that says nothing about reasoning leaves the question open, and the field is taken as it comes. */
    @Test
    fun theProbeRecordsUnverifiedWhenTheProviderReportsNoReasoning() = runBlocking {
        server.enqueue(MockResponse().setBody(ok))

        val out = probed()

        assertEquals(CustomAiEntry.THINKING_UNVERIFIED, out.evidence)
        assertNotNull(out.degree)
        assertEquals(1, server.requestCount, "a reply that said nothing about reasoning was judged twice")
    }

    /**
     * A rate limit is no verdict at all: nothing is written, and the page's own ladder stays the fallback.
     *
     * The same branch answers a socket failure - the support layer types an IOException as a failure of the call, and
     * anything that is not a 400 or a 422 defers - but a dropped socket cannot be exercised here: the plain JVM unit
     * test has no Robolectric, and the support layer logs the failure through android.util.Log before it throws.
     */
    @Test
    fun theProbeDefersOnARateLimitInsteadOfRefusing() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(429).setBody("""{"error":{"message":"rate limited"}}"""))

        val out = probed()

        assertTrue(out.deferred, "a network failure was written down as a verdict")
        assertNull(out.degree)
    }

    /** Only a server that refuses every degree is a model that takes no control, and that is what is written. */
    @Test
    fun theProbeReportsRefusedOnlyWhenEveryDegreeIsRefused() = runBlocking {
        repeat(12) {
            server.enqueue(
                MockResponse().setResponseCode(400).setBody("""{"error":{"message":"Invalid request"}}"""),
            )
        }

        val out = probed()

        assertEquals(CustomAiEntry.THINKING_REFUSED, out.degree)
        assertFalse(out.deferred, "a refusal was reported as deferred")
    }

    /**
     * The probe asks an Anthropic route in its own shape.
     *
     * The page path builds a Messages body for that route and a Chat Completions body for every other. A probe that sent
     * the wrong one is answered 400 by the server and would write the model down as one that refuses every control,
     * without ever having asked it a question it understood.
     */
    @Test
    fun theProbeAsksAnthropicInItsOwnShape() = runBlocking {
        val e = engine()
        val base = server.url("/v1").toString()
        e.anthropicBaseForTests = base
        server.enqueue(
            MockResponse().setBody(
                """{"content":[{"type":"text","text":"12:23"}],"stop_reason":"end_turn",""" +
                    """"usage":{"output_tokens_details":{"thinking_tokens":0}}}""",
            ),
        )

        val entry = settings.current().customKeys.first()
        val out = e.probeThinking(entry, "sk-custom", entry.model)

        val request = server.takeRequest()
        assertTrue(
            request.path?.endsWith("/messages") == true,
            "the probe posted to ${request.path}, which is not the route's own endpoint",
        )
        val body = bodyOf(request)
        assertNotNull(body["system"], "the probe sent a Chat Completions body to an Anthropic route")
        assertFalse(out.deferred, "the probe of an Anthropic route decided nothing")
    }

    /** A route that documents no control for the model has nothing to ask, so it gets no verdict either. */
    @Test
    fun aRouteWithNothingToSendGetsNoVerdict() = runBlocking {
        val e = engine(model = "claude-opus-5-5")
        e.anthropicBaseForTests = server.url("/v1").toString()

        val entry = settings.current().customKeys.first()
        val out = e.probeThinking(entry, "sk-custom", entry.model)

        assertTrue(out.deferred, "a model with no control to send was given a verdict")
        assertEquals(0, server.requestCount, "a question was asked that the route documents no control for")
    }

    /** A 400 about the model is the call failing, not the field being refused: it walks nothing and writes nothing. */
    @Test
    fun aBadRequestAboutTheModelIsNoVerdict() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(400).setBody("""{"error":{"message":"model not found"}}"""),
        )

        val out = probed()

        assertTrue(out.deferred, "a 400 about the model was written down as a refusal")
        assertNull(out.degree)
        assertEquals(1, server.requestCount, "the ladder was walked on a call that was wrong for another reason")
    }

    /** With a result saved for the model, a page is one request carrying that degree and nothing else. */
    @Test
    fun aPageWithASavedResultSendsOneRequest() = runBlocking {
        val e = engine()
        settings.setCustomThinkingProfile("c1", "my-model", "DISABLE|reasoning_effort=\"none\"")
        server.enqueue(MockResponse().setBody(zeroThoughtOk))

        e.translate(req)

        assertEquals(1, server.requestCount, "a saved result was not used: the ladder was walked again")
        val body = bodyOf(server.takeRequest())
        assertEquals("none", body["reasoning_effort"]?.jsonPrimitive?.content)
    }

    /** With no result saved, the page walks the ladder once and what it finds is written for the next one. */
    @Test
    fun aPageWithNoSavedResultStillFallsBackToTheLadderOnce() = runBlocking {
        val e = engine()
        server.enqueue(MockResponse().setBody(zeroThoughtOk))

        e.translate(req)

        assertEquals(1, server.requestCount)
        assertEquals(
            "DISABLE|reasoning_effort=\"none\"",
            settings.customThinkingProfile("c1", "my-model"),
            "the fallback walk did not write what it found",
        )
    }

    @Test
    fun eachProviderGetsItsOwnWayOfSayingDoNotThink() {
        val engine = CustomOpenAiEngine(testSupport(), keys, settings)
        // OpenAI's own route with no model to read: nothing is sent, because no effort value is documented as valid for
        // every model. The verified ids are asked in ThinkingPolicyTest.
        assertEquals(null, engine.thinkingOff(CustomProvider.GPT, anthropic = false))
        // OpenRouter's own switch.
        assertEquals("reasoning", engine.thinkingOff(CustomProvider.OPENROUTER, anthropic = false)?.first)
        assertEquals("false", engine.thinkingOff(CustomProvider.OPENROUTER, anthropic = false)?.second?.jsonObject?.get("enabled")?.jsonPrimitive?.content)
        // DeepSeek's own endpoint documents a toggle, not an effort level.
        assertEquals("thinking", engine.thinkingOff(CustomProvider.DEEPSEEK, anthropic = false)?.first)
        assertEquals("disabled", engine.thinkingOff(CustomProvider.DEEPSEEK, anthropic = false)?.second?.jsonObject?.get("type")?.jsonPrimitive?.content)
        // Gemini's compatible endpoint takes the OpenAI effort field, and only its 2.5 models can be turned off - so the
        // answer is by model, and a call with no model to read is sent no thinking field at all rather than a guess.
        assertEquals(null, engine.thinkingOff(CustomProvider.GEMINI, anthropic = false), "an unknown Gemini id gets no field")
        assertEquals("reasoning_effort", engine.thinkingOff(CustomProvider.GEMINI, anthropic = false, model = "gemini-2.5-flash-lite")?.first)
        assertEquals("none", engine.thinkingOff(CustomProvider.GEMINI, anthropic = false, model = "gemini-2.5-flash-lite")?.second?.jsonPrimitive?.content)
        // The deprecated 2.5 Flash routes elsewhere, so it is asked for the one value valid on both sides.
        assertEquals("low", engine.thinkingOff(CustomProvider.GEMINI, anthropic = false, model = "gemini-2.5-flash")?.second?.jsonPrimitive?.content)
        assertEquals("low", engine.thinkingOff(CustomProvider.GEMINI, anthropic = false, model = "gemini-3.8-flash")?.second?.jsonPrimitive?.content)
        // A server he typed: the measured field, which is the one that gave a clean answer on both models that think.
        assertEquals("reasoning_effort", engine.thinkingOff(CustomProvider.CUSTOM, anthropic = false)?.first)
        assertEquals("none", engine.thinkingOff(CustomProvider.CUSTOM, anthropic = false)?.second?.jsonPrimitive?.content)
        // Anthropic's Messages shape says it in its own field.
        assertEquals("thinking", engine.thinkingOff(CustomProvider.CUSTOM, anthropic = true)?.first)
        assertEquals("disabled", engine.thinkingOff(CustomProvider.CUSTOM, anthropic = true)?.second?.jsonObject?.get("type")?.jsonPrimitive?.content)
    }

    /**
     * His correction, as a test: DeepSeek's toggle belongs to DeepSeek's own endpoint. A server he typed - which is
     * what the NVIDIA address is - is never sent that field, whatever the model's name says.
     */
    @Test
    fun deepSeekSToggleIsNotSentToAServerHeTyped() {
        val engine = CustomOpenAiEngine(testSupport(), keys, settings)
        assertTrue(engine.thinkingCandidates(CustomProvider.DEEPSEEK, anthropic = false).any { it.first == "thinking" })
        assertTrue(
            engine.thinkingCandidates(CustomProvider.CUSTOM, anthropic = false).none { it.first == "thinking" },
            "a server he typed was sent DeepSeek's own field",
        )
    }

    /** Hiding reasoning from the reply is not turning it off: nothing in any ladder excludes it. */
    @Test
    fun hidingReasoningIsNotOfferedAsTurningItOff() {
        val engine = CustomOpenAiEngine(testSupport(), keys, settings)
        val all = CustomProvider.entries.flatMap { p ->
            engine.thinkingCandidates(p, anthropic = false) + listOfNotNull(engine.thinkingOff(p, anthropic = false))
        }
        assertTrue(all.none { (_, v) -> v.toString().contains("exclude") }, "a ladder hides the reasoning instead of turning it off: $all")
    }

    @Test
    fun aTranslationAsksTheServerToSkipItsThinking() = runBlocking {
        // The first thing a server he typed is asked for is no reasoning effort: measured on the live endpoint as the
        // field that gave a clean short answer on both models that think.
        server.enqueue(MockResponse().setBody(ok))
        engine().translate(req)
        val sent = bodyOf(server.takeRequest())
        assertEquals("none", sent["reasoning_effort"]?.jsonPrimitive?.content)
    }

    @Test
    fun theEntrysOwnSwitchSendsNothingAboutThinking() = runBlocking {
        server.enqueue(MockResponse().setBody(ok))
        engine(allowThinking = true).translate(req)
        val sent = bodyOf(server.takeRequest())
        assertNull(sent["chat_template_kwargs"], "a thinking field went out with thinking allowed")
        assertNull(sent["reasoning_effort"])
        assertNull(sent["reasoning"])
        assertNull(sent["thinking"])
    }

    @Test
    fun aServerThatRefusesTheFieldIsAskedAgainWithoutIt() = runBlocking {
        // The first mechanism is refused by name: the next one is tried, and the rest of the request goes with it.
        server.enqueue(
            MockResponse().setResponseCode(400)
                .setBody("""{"error":{"message":"Unknown field: reasoning_effort"}}"""),
        )
        server.enqueue(MockResponse().setBody(ok))
        val out = engine().translate(req)
        assertEquals(listOf("Hello"), out.map { it.text })
        val first = bodyOf(server.takeRequest())
        val second = bodyOf(server.takeRequest())
        assertEquals("none", first["reasoning_effort"]?.jsonPrimitive?.content)
        assertNull(second["reasoning_effort"], "the refused field was sent again")
        // Temperature is kept on that attempt: only the field the server refused is dropped.
        assertTrue(second.containsKey("temperature"))
    }

    /**
     * A server that refuses the field is remembered on the entry, once: the sheet then says this model does not accept
     * turning thinking off, instead of the app learning it again on every call.
     */
    @Test
    fun aRefusedThinkingFieldIsRememberedOnTheEntry() = runBlocking {
        // Every mechanism this server is offered is refused, so the entry records that the model keeps thinking rather
        // than a field it refused: the sheet shows the switch dead, which is what that record is for.
        repeat(12) {
            server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"Unknown field"}}"""))
        }
        runCatching { engine().translate(req) }

        val entry = settings.current().customKeys.first { it.id == "c1" }
        assertTrue(
            entry.thinkingMode == CustomAiEntry.THINKING_REFUSED,
            "the outcome was not remembered on the entry: ${entry.thinkingMode}",
        )
    }

    /** A call that goes through first time writes nothing: the entry is only marked when the server actually refused. */
    @Test
    fun aCallThatNeverNeededTheDropLeavesTheEntryAlone() = runBlocking {
        server.enqueue(MockResponse().setBody(ok))
        engine().translate(req)
        val entry = settings.current().customKeys.first { it.id == "c1" }
        assertFalse(entry.thinkingRefused, "an entry was marked refused without a refusal")
    }

    @Test
    fun aReplyCutAfterThinkingSaysTheModelThoughtNotThatThePageIsLong() {
        // Every mechanism is offered the same cut reply: the probe keeps looking for one that does not think, and the
        // message is judged on the reply the call finally gets, which is this one.
        val cut = MockResponse().setBody(
            """{"choices":[{"message":{"content":"[{\"i\":0,\"te"},"finish_reason":"length"}],""" +
                """"usage":{"completion_tokens_details":{"reasoning_tokens":380}}}""",
        )
        repeat(6) { server.enqueue(cut) }
        val e = assertThrows(EngineException::class.java) { runBlocking { engine().translate(req) } }
        val failure = e.failure
        assertTrue(failure is EngineFailure.Unavailable, "not a cut: $failure")
        val reason = (failure as EngineFailure.Unavailable).reason
        assertTrue("after using 380 of them to think" in reason, "the cut does not say the model thought: $reason")
        assertFalse("page holds more text" in reason, "the page is blamed for the model's thinking")
        // A cut is never the key and never the quota, so it can never switch keys.
        assertFalse(failure.maySwitchKey)
    }

    @Test
    fun aReplyCutWithNoThinkingStillBlamesThePage() {
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"[{\"i\":0,\"te"},"finish_reason":"length"}]}"""))
        val e = assertThrows(EngineException::class.java) { runBlocking { engine().translate(req) } }
        val reason = (e.failure as EngineFailure.Unavailable).reason
        assertTrue("the page holds more text than one call may write" in reason, "the page's own cut lost its sentence: $reason")
    }

    /**
     * An empty reply cut at the cap is a failure with a reason, never a blank page.
     *
     * Measured on Nemotron with no stop-thinking field: completion_tokens 1024, reasoning_tokens 1024, finish_reason
     * "length", content empty. No degree may accept that as an answer - the cut is read before the content, so the walk
     * goes on - and the last attempt ends in the sentence that says the model spent the ceiling thinking.
     */
    @Test
    fun anEmptyReplyCutAfterThinkingFailsThePageAndIsNeverSaved() {
        val empty = MockResponse().setBody(
            """{"choices":[{"message":{"content":""},"finish_reason":"length"}],""" +
                """"usage":{"completion_tokens":1024,"completion_tokens_details":{"reasoning_tokens":1024}}}""",
        )
        repeat(6) { server.enqueue(empty) }

        val e = assertThrows(EngineException::class.java) {
            runBlocking { engine(model = "nvidia/nemotron-3.5-lightning-30b-a3b").translate(req) }
        }

        val failure = e.failure
        assertTrue(failure is EngineFailure.Unavailable, "an empty cut reply was not a failure: $failure")
        val reason = (failure as EngineFailure.Unavailable).reason
        assertTrue("after using 1024 of them to think" in reason, "the empty cut does not name the thinking: $reason")
        // The cut was read before the content, so no degree took the empty answer as its own.
        assertTrue(server.requestCount >= 3, "a degree accepted an empty cut reply: ${server.requestCount} requests")
    }

    /**
     * A reply that thought is still a reply: the page is answered from it, not thrown away for the model's reasoning.
     *
     * Every degree this server takes comes back with reasoning tokens, so none of them stopped the thinking. The walk
     * still costs its degrees, but the translation the model already produced is the page's answer, and what the entry
     * learns for this model is that the field is accepted and the model thinks anyway - not that the server refused it.
     */
    @Test
    fun aValidReplyThatThoughtIsKeptAsThePagesAnswer() = runBlocking {
        repeat(4) { server.enqueue(MockResponse().setBody(thoughtOk)) }
        val engine = engine(model = "vendor/mystery-7b")

        val out = engine.translate(req)

        assertEquals(listOf("Hello"), out.map { it.text }, "a translation was thrown away because the model thought")
        assertEquals(4, server.requestCount, "the walk asked more than its degrees")
        val learned = settings.customThinkingProfile("c1", "vendor/mystery-7b")
        assertTrue(
            learned != null && learned.startsWith(CustomAiEntry.THINKING_STILL + "|"),
            "what was learned is not an accepted-but-still-thinking field: $learned",
        )
        assertTrue(learned!!.contains("reasoning_effort"), "the field that was accepted was not written down: $learned")
    }

    /**
     * The walk goes on past a degree that thought, and a later degree that stops it is the one remembered.
     *
     * The first degree is accepted and the reply says the model thought; the second comes back with no reasoning at all,
     * which is that degree working. The page is answered by the second, and the entry learns the field that worked.
     */
    @Test
    fun theWalkStillReachesADegreeThatStopsThinking() = runBlocking {
        server.enqueue(MockResponse().setBody(thoughtOk))
        server.enqueue(MockResponse().setBody(zeroThoughtOk))
        val engine = engine(model = "vendor/mystery-7b")

        val out = engine.translate(req)

        assertEquals(listOf("Hello"), out.map { it.text })
        assertEquals(2, server.requestCount, "the walk stopped before the degree that worked")
        assertTrue(bodyOf(server.takeRequest()).containsKey("reasoning_effort"))
        assertTrue(bodyOf(server.takeRequest()).containsKey("chat_template_kwargs"), "the next degree was not tried")
        val learned = settings.customThinkingProfile("c1", "vendor/mystery-7b")
        assertTrue(
            learned != null && learned.contains("chat_template_kwargs") && !learned.startsWith(CustomAiEntry.THINKING_STILL),
            "the degree that worked was not the one remembered: $learned",
        )
    }

    /**
     * A model that never stops thinking costs one request on the pages after the first, and still answers.
     *
     * The first page paid the walk and kept its answer; every page after it sends the one field that was accepted and
     * takes what comes back, because a walk it has already lost is not worth paying for again.
     */
    @Test
    fun aModelThatNeverStopsThinkingCostsOneRequestOnLaterPages() = runBlocking {
        repeat(4) { server.enqueue(MockResponse().setBody(thoughtOk)) }
        val engine = engine(model = "vendor/mystery-7b")
        engine.translate(req)
        assertEquals(4, server.requestCount)
        repeat(4) { server.takeRequest() }
        val before = server.requestCount

        server.enqueue(MockResponse().setBody(thoughtOk))
        val second = engine.translate(req)

        assertEquals(listOf("Hello"), second.map { it.text })
        assertEquals(before + 1, server.requestCount, "a settled model was walked again")
        assertEquals("none", bodyOf(server.takeRequest())["reasoning_effort"]?.jsonPrimitive?.content)
    }

    /**
     * The same degrees are tried whatever the model is called: the ladder is the protocol's, not a model's.
     *
     * Measured on NVIDIA's qwen4 through Custom AI: `reasoning_effort: "none"` stopped the thinking in 3.9 s with zero
     * thinking tokens, `minimal` came back HTTP 400, and the same request with neither thought for 14-38 s. So the effort
     * field is the first degree for every id, the lowest effort value is the last one (Marwan's call: it stays in the
     * app), and what a server takes is decided by its own answer.
     */
    @Test
    fun theFirstDegreeIsTheEffortFieldAndMinimalIsTheLastDegree() = runBlocking {
        server.enqueue(MockResponse().setBody(ok))
        val engine = engine(model = "qwen/qwen4-35b-a3b")

        engine.translate(req)

        val body = bodyOf(server.takeRequest())
        assertEquals("none", body["reasoning_effort"]?.jsonPrimitive?.content)
        assertFalse(body.toString().contains("minimal"), "a later degree was sent before the first was judged: $body")
        assertEquals(1, server.requestCount, "the field is documented, so it is sent once and not probed")
    }

    /**
     * Every id takes the same path, including the ids NVIDIA's own catalogue serves, because nothing reads the name.
     *
     * The ids below are the ones the catalogue answered with when this was written, and the same assertions hold for an
     * id nobody has ever seen: the walk is the protocol's order of fields, and the server's answer decides which of them
     * works.
     */
    @Test
    fun everyIdTakesTheSamePathWhateverItIsCalled() {
        val ids = listOf(
            "qwen/qwen4-35b-a3b",
            "nvidia/nemotron-3-ultra-550b-a55b",
            "z-ai/glm-5.3-flash",
            "vendor/mystery-7b",
            "Qwen/Qwen3-235B-A22B",
        )
        for (id in ids) {
            val ladder = ThinkingPolicy.ladder(CustomProvider.CUSTOM, anthropic = false, model = id)
            assertEquals("reasoning_effort", ladder.first().fields.first().first, id)
            assertEquals("none", ladder.first().fields.first().second.jsonPrimitive.content, id)
            // Marwan's call: the lowest effort value stays in the app, as the last degree, so a server that refuses it
            // pays one dropped field and nothing else.
            assertTrue(
                ladder.last().fields.any { (_, v) -> v.toString().contains("minimal") },
                "$id did not end on the effort value the ladder carries last",
            )
        }
        // OpenRouter keeps its own switch: its reasoning object is what it documents, not the effort field.
        val openRouter = ThinkingPolicy.ask(CustomProvider.OPENROUTER, anthropic = false, model = "qwen/qwen-2.5-72b-instruct")
        assertEquals("reasoning", openRouter.fields.first().first)
    }

    /** A 400 that names nothing is still the field's refusal on these routes: the page is asked again without it. */
    @Test
    fun aRefusedThinkingFieldIsDroppedAndThePageGoesOn() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"Invalid request"}}"""))
        server.enqueue(MockResponse().setBody(ok))
        val engine = engine(model = "qwen/qwen4-35b-a3b")

        val out = engine.translate(req)

        assertEquals(listOf("Hello"), out.map { it.text })
        assertEquals(2, server.requestCount)
        assertTrue(bodyOf(server.takeRequest()).containsKey("reasoning_effort"), "the first request carried the field")
        assertFalse(bodyOf(server.takeRequest()).containsKey("reasoning_effort"), "the second request carried it again")
    }

    /**
     * A 422 on a field the app added is that field being refused, not the page failing.
     *
     * NVIDIA answers a top-level `enable_thinking` with 422 and an effort value it does not take with 400: the same
     * refusal in two statuses. Dropping the field and going on is what the walk is for; failing the page would make a
     * server's spelling of "unknown parameter" look like a broken page.
     */
    @Test
    fun aFieldRefusedWith422IsDroppedLikeA400() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(422)
                .setBody("""{"error":{"message":"Unsupported parameter: enable_thinking"}}"""),
        )
        server.enqueue(MockResponse().setBody(ok))
        val engine = engine(model = "vendor/mystery-7b")

        val out = engine.translate(req)

        assertEquals(listOf("Hello"), out.map { it.text }, "a refused field failed the page")
        assertEquals(2, server.requestCount, "the walk did not go on after a 422")
        assertTrue(bodyOf(server.takeRequest()).containsKey("reasoning_effort"))
        assertFalse(bodyOf(server.takeRequest()).containsKey("reasoning_effort"), "the refused field was sent again")
    }

    /** What one model refused is remembered for that model, and is not held against the next one on the entry. */
    @Test
    fun theRefusalIsRememberedForThatModelOnly() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"Invalid request"}}"""))
        server.enqueue(MockResponse().setBody(ok))
        val engine = engine(model = "qwen/qwen4-35b-a3b")
        engine.translate(req)
        server.takeRequest(); server.takeRequest()

        // The same model again: no field, so no refusal to pay twice.
        server.enqueue(MockResponse().setBody(ok))
        engine.translate(req)
        assertFalse(bodyOf(server.takeRequest()).containsKey("reasoning_effort"), "a refusal was not remembered")

        // Another model on the same entry: the field is sent again, because one model's refusal says nothing about it.
        val base = server.url("/v1").toString()
        settings.setCustomKeys(listOf(CustomAiEntry("c1", base, "nvidia/nemotron-4-340b-instruct", 1)))
        server.enqueue(MockResponse().setBody(ok))
        engine.translate(req)
        assertEquals("none", bodyOf(server.takeRequest())["reasoning_effort"]?.jsonPrimitive?.content)
    }

    /**
     * A refusal recorded on the entry before models were remembered says nothing about a model the table documents.
     *
     * The entry-level flag was written when one mechanism per entry was all the app knew, and a phone that ran 0.9.3
     * carries one for every model on that entry. A documented field is sent regardless: the flag is read only where the
     * table has no row, which is the only case it was ever evidence about.
     */
    @Test
    fun aStaleEntryRefusalDoesNotSilenceAModel() = runBlocking {
        server.enqueue(MockResponse().setBody(ok))
        val base = server.url("/v1").toString()
        settings.setCustomBaseUrl(base)
        settings.setModel(EngineId.CUSTOM, "qwen/qwen4-35b-a3b")
        settings.setCustomKeys(
            listOf(CustomAiEntry("c1", base, "qwen/qwen4-35b-a3b", 1, thinkingMode = CustomAiEntry.THINKING_REFUSED)),
        )
        keys.setCustom("c1", "sk-custom")
        val engine = CustomOpenAiEngine(testSupport(), keys, settings).apply { allowHttpForTests = true }

        engine.translate(req)

        assertEquals("none", bodyOf(server.takeRequest())["reasoning_effort"]?.jsonPrimitive?.content, "a stale entry flag silenced a documented field")
    }

    /**
     * An id no row claims is still asked something, and what answers is remembered for it.
     *
     * The default row is the fields a compatible server may take, in the order that costs least when refused: the effort
     * field first, then the chat template's own switch. Nothing in the walk knows the name, so a model this app has never
     * heard of is asked sensibly on its first page and starts at its own answer on the next one.
     */
    @Test
    fun anUnknownModelIsAskedSomethingAndLearns() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"Invalid request"}}"""))
        server.enqueue(MockResponse().setBody(ok))
        val engine = engine(model = "vendor/mystery-7b")

        engine.translate(req)

        assertTrue(bodyOf(server.takeRequest()).containsKey("reasoning_effort"), "the default row's first degree was not sent")
        assertTrue(bodyOf(server.takeRequest()).containsKey("chat_template_kwargs"), "the next degree was not tried")

        // The next page starts at the field that answered: one request, no refusal paid twice.
        server.enqueue(MockResponse().setBody(ok))
        engine.translate(req)
        assertEquals(3, server.requestCount, "the second page paid for a degree the entry had already settled")
        assertTrue(bodyOf(server.takeRequest()).containsKey("chat_template_kwargs"))
    }
}
