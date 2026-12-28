package com.smnexstudio.panelglass.core.engine

import com.smnexstudio.panelglass.core.engine.http.HttpEngineSupport
import com.smnexstudio.panelglass.core.engine.llm.LlmContract
import com.smnexstudio.panelglass.core.engine.local.LocalPrompt
import com.smnexstudio.panelglass.core.model.ContextPair
import com.smnexstudio.panelglass.core.model.EngineException
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.RegionItem
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TranslateRequest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LlmContractTest {
    private val items = listOf(
        RegionItem(0, "img1", RegionKind.ENCLOSED, "こんにちは"),
        RegionItem(1, "img1", RegionKind.SFX, "ドン"),
        RegionItem(2, "img2", RegionKind.FREE, "ありがとう"),
    )

    @Test
    fun strictParseAcceptsExactContract() {
        val out = LlmContract.parse(EngineId.GEMINI, """[{"i":0,"text":"Hello"},{"i":2,"text":"Thanks"},{"i":1,"text":"BOOM"}]""", items)
        assertEquals(listOf("Hello", "BOOM", "Thanks"), out.map { it.text })
    }

    @Test
    fun parseToleratesProseAndFences() {
        val raw = "Sure! ```json\n[{\"i\":0,\"text\":\"Hi\"},{\"i\":1,\"text\":\"BAM\"},{\"i\":2,\"text\":\"Ty\"}]\n```"
        assertEquals(3, LlmContract.parse(EngineId.CUSTOM, raw, items).size)
    }

    @Test
    fun lengthMismatchIsMalformed() {
        val e = assertThrows(EngineException::class.java) { LlmContract.parse(EngineId.CUSTOM, """[{"i":0,"text":"Hi"}]""", items) }
        assertTrue(e.failure is EngineFailure.Malformed)
    }

    @Test
    fun garbageIsMalformed() {
        val e = assertThrows(EngineException::class.java) { LlmContract.parse(EngineId.CUSTOM, "not json at all", items) }
        assertTrue(e.failure is EngineFailure.Malformed)
    }

    /**
     * A series description is often written in English beside Korean pages. A request that says so must not tell the
     * model what language it is reading: it asks for the target and names no source.
     */
    @Test
    fun aSourceAgnosticRequestNamesNoSourceLanguage() {
        val items = listOf(RegionItem(0, "img1", RegionKind.ENCLOSED, "A blurb about the series."))
        val agnostic = LlmContract.systemPrompt(TranslateRequest(items, Lang.KO, Lang.AR, sourceAgnostic = true))
        assertTrue(agnostic.contains(Lang.AR.displayName), "it asks for the target")
        assertFalse(agnostic.contains(Lang.KO.displayName), "it names no source")
        assertFalse(agnostic.contains("text from "), agnostic)
        // The ordinary request is unchanged: a page really is in the source language.
        val plain = LlmContract.systemPrompt(TranslateRequest(items, Lang.KO, Lang.AR))
        assertTrue(plain.contains(" from "))
        assertTrue(plain.contains(Lang.KO.displayName))
    }

    @Test
    fun promptCarriesTheMontageExplanationAndThePageCarriesItsTerms() {
        val items = listOf(RegionItem(0, "img1", RegionKind.ENCLOSED, "ルフィはどこ"))
        val req = TranslateRequest(items, Lang.JA, Lang.EN, glossary = mapOf("ルフィ" to "Luffy"), sfxMontage = ByteArray(1), sfxMontageIndices = listOf(1))
        val system = LlmContract.systemPrompt(req)
        // The montage is explained once, in the prompt, without naming this page's items: the prompt must not change
        // from page to page, or no provider can cache it.
        assertTrue(system.contains("SLAM"), system)
        assertTrue(!system.contains("ルフィ"), system)
        // The page's own material - its terms, which items the montage covers - rides in the user turn.
        val payload = LlmContract.userPayload(req.items, req.readImages.keys, req.priorContext, req.glossary, req.sfxMontageIndices)
        assertTrue(payload.contains("ルフィ => Luffy"), payload)
        assertTrue(payload.contains("i=1"), payload)
    }

    /**
     * The system prompt is the part a provider can cache, and it can only be cached if it does not change per page.
     *
     * The continuity lines used to be appended to it, so every page of a chapter had a different prefix and no cache
     * could hit. They ride in the user turn now, which changes per page anyway.
     */
    @Test
    fun theSystemPromptDoesNotChangeWithThePagesContinuityLines() {
        val one = TranslateRequest(items, Lang.JA, Lang.EN, priorContext = listOf(ContextPair("一", "One."), ContextPair("二", "Two.")))
        val two = TranslateRequest(items, Lang.JA, Lang.EN, priorContext = listOf(ContextPair("三", "Three.")))
        assertEquals(LlmContract.systemPrompt(one), LlmContract.systemPrompt(two))
        assertFalse(LlmContract.systemPrompt(one).contains("One."))
        val payload = LlmContract.userPayload(one.items, emptySet(), one.priorContext)
        assertTrue(payload.startsWith("Context:\n- 一 => One.\n- 二 => Two.\n\n["), payload)
        assertTrue(payload.endsWith("]"), payload)
        // A page with nothing before it sends the array alone.
        assertTrue(LlmContract.userPayload(items).startsWith("["))
    }

    @Test
    fun theCloudPromptAsksForTheCompactReplyAndCarriesNoExample() {
        // The reply is a map from id to answer: the id is the key, so nothing is spent repeating a key name per bubble.
        val plain = LlmContract.systemPrompt(TranslateRequest(items, Lang.JA, Lang.EN))
        assertTrue(plain.contains("mapping each input item's i to its translation"), plain)
        assertTrue(!plain.contains("Example with one item"), plain)
        // The worked example cost about 59 tokens on every call and existed for the small on-device models. It belongs
        // to the local prompt now.
        assertTrue(LocalPrompt.system(TranslateRequest(items, Lang.JA, Lang.EN)).contains("Example input"), "local keeps its example")
    }

    /** A model that writes the old array, or wraps the map in a named object, is still read. */
    @Test
    fun theCompactReplyAndTheArrayItReplacedAreBothRead() {
        val compact = LlmContract.parse(EngineId.GEMINI, """{"0":"Hello","1":"BOOM","2":"Thanks"}""", items)
        assertEquals(listOf("Hello", "BOOM", "Thanks"), compact.map { it.text })
        // With a source, the value is the pair [source, translation].
        val withSource = LlmContract.parse(EngineId.GEMINI, """{"0":["こんにちは","Hello"]}""", items.take(1))
        assertEquals("Hello", withSource.single().text)
        assertEquals("こんにちは", withSource.single().source)
        // Named wrapper, and the array form a model may still write.
        assertEquals(3, LlmContract.parse(EngineId.GEMINI, """{"translations":{"0":"a","1":"b","2":"c"}}""", items).size)
        assertEquals(3, LlmContract.parse(EngineId.GEMINI, """[{"i":0,"text":"a"},{"i":1,"text":"b"},{"i":2,"text":"c"}]""", items).size)
        // Still strict: a missing id is malformed.
        val e = assertThrows(EngineException::class.java) { LlmContract.parse(EngineId.GEMINI, """{"0":"a","1":"b"}""", items) }
        assertTrue(e.failure is EngineFailure.Malformed)
        // And a partial map still salvages what it answered, so the retry asks only for the rest.
        assertEquals(setOf(0), LlmContract.salvage("""{"0":"a"}""", items).keys)
    }

    @Test
    fun theRetryMessageCarriesTheInputWithIt() {
        val payload = LlmContract.userPayload(items, emptySet())
        val msg = LlmContract.retryUserMessage(payload)
        assertTrue(msg.startsWith(payload), msg)
        assertTrue(msg.contains("Your previous reply could not be used"), msg)
        assertTrue(msg.contains("The first character of your reply must be {"), msg)
        // The variant that reads the crops asks for the source as well, in the compact shape the reply now has: the id
        // is the key, and an item that had to be read answers with a pair.
        val withSource = LlmContract.retryUserMessage(payload, withSource = true)
        assertTrue(withSource.contains("[\"source\",\"translation\"] for items with \"read\": true"), withSource)
        assertTrue(
            !LlmContract.retryUserMessage(payload).contains("[\"source\",\"translation\"]"),
            "and the plain variant asks for the translation alone",
        )
    }

    @Test
    fun promptsCarryTheReadersNotes() {
        val notes = "Characters:\n- Yuki (ユキ): female, she/her"
        val req = TranslateRequest(items, Lang.JA, Lang.EN, notes = notes)
        assertTrue(LlmContract.systemPrompt(req).contains(notes))
        assertTrue(LocalPrompt.system(req).contains(notes))
        assertTrue(LocalPrompt.plain(items[0], req).system.contains("Yuki (ユキ): female"))
        // A subset request (a retry) keeps them.
        assertTrue(LlmContract.systemPrompt(req.withItems(items.take(1))).contains(notes))
    }

    /** Seen on a phone (Gemma 4, Korean webtoon): the source came back in front of the translation and was lettered. */
    @Test
    fun aRepeatedSourceIsCutFromTheReply() {
        val item = RegionItem(0, "img", RegionKind.CAPTION, "예를 들자면")
        val parsed = LocalPrompt.parse("0: 예를 들자면: For example.", listOf(item), Lang.EN)
        assertEquals("For example.", parsed[0])
        assertEquals("BOOM", TextCheck.withoutSource("ドン => BOOM", "ドーン", Lang.EN))
        assertEquals("Fine.", TextCheck.withoutSource("元気 → Fine.", "元気だ", Lang.EN))
    }

    /** Seen on a phone (Gemma 4, Korean → English): 물론 came back as もちろん at the end of an English line. */
    @Test
    fun aLineThatSwitchesScriptIsRetriedThenCleaned() {
        val item = RegionItem(0, "img", RegionKind.CAPTION, "그 가게는 물론 컸다")
        assertTrue(LocalPrompt.parse("0: The shop was big, ofもちろん", listOf(item), Lang.EN).isEmpty())
        assertEquals("It grew, of course.", TextCheck.withoutStrayScript("It grew, of course もちろん.", Lang.EN))
        // Nothing but CJK is not "cleaned" into nothing; a CJK target is never touched.
        assertEquals("もちろん", TextCheck.withoutStrayScript("もちろん", Lang.EN))
        assertEquals("물론이지", TextCheck.withoutStrayScript("물론이지", Lang.KO))
    }

    /** Seen on a phone (Gemma 4, Korean → English): "I was गहराईly impressed by it". Any foreign script counts. */
    @Test
    fun anyWritingSystemOtherThanTheTargetsIsALeak() {
        assertTrue(TextCheck.hasStrayScript("I was गहराईly impressed", Lang.EN))
        // The Latin glued onto the foreign word goes with it.
        assertEquals("I was impressed by it", TextCheck.withoutStrayScript("I was गहराईly impressed by it", Lang.EN))
        // The target's own script, Latin names and punctuation are never stray.
        assertFalse(TextCheck.hasStrayScript("मैं बहुत प्रभावित हुआ, Ren!", Lang.HI))
        assertFalse(TextCheck.hasStrayScript("Привет, Ren — 3:00", Lang.RU))
        assertFalse(TextCheck.hasStrayScript("お兄ちゃん、来て", Lang.JA))
        // Into Japanese, Hangul is a leak; into Korean, Hanja is allowed.
        assertTrue(TextCheck.hasStrayScript("お兄ちゃん、와", Lang.JA))
        assertFalse(TextCheck.hasStrayScript("학교 學校", Lang.KO))
    }

    @Test
    fun anOrdinaryTranslationWithAColonIsKept() {
        assertEquals("Wait: what?", TextCheck.withoutSource("Wait: what?", "待って、何？", Lang.EN))
        assertEquals("Note: it's 3:00.", TextCheck.withoutSource("Note: it's 3:00.", "メモ", Lang.EN))
        // A CJK target is never cut: the source script is the right one there.
        assertEquals("예: 예시", TextCheck.withoutSource("예: 예시", "例", Lang.KO))
    }

    /**
     * The bubble the batch reply skipped is asked again with the same continuity the batch prompt carried, so the
     * per-line retry does not lose the lines that came before it.
     */
    @Test
    fun thePerLineRetryKeepsTheLinesBeforeIt() {
        val prior = listOf(ContextPair("一", "One."), ContextPair("二", "Two."))
        val with = LocalPrompt.plain(items[0], TranslateRequest(items, Lang.JA, Lang.EN, priorContext = prior)).system
        assertTrue(with.contains("Lines just before this one"), with)
        assertTrue(with.contains("一 => One.") && with.contains("二 => Two."), with)
        val without = LocalPrompt.plain(items[0], TranslateRequest(items, Lang.JA, Lang.EN)).system
        assertFalse(without.contains("Lines just before this one"), without)
    }

    @Test
    fun noNotesNoNotesSection() {
        val req = TranslateRequest(items, Lang.JA, Lang.EN)
        assertTrue("Notes from the reader" !in LlmContract.systemPrompt(req))
        assertTrue("Reader's notes" !in LocalPrompt.system(req))
    }

    @Test
    fun statusMapping() {
        assertTrue(HttpEngineSupport.mapStatus(EngineId.GEMINI, 401, "", null) is EngineFailure.MissingKey)
        assertTrue(HttpEngineSupport.mapStatus(EngineId.GEMINI, 429, "quota exceeded", null) is EngineFailure.QuotaExceeded)
        val rl = HttpEngineSupport.mapStatus(EngineId.GEMINI, 429, "slow down", "5")
        assertTrue(rl is EngineFailure.RateLimited && rl.retryAfterMs == 5_000L)
        assertTrue(HttpEngineSupport.mapStatus(EngineId.DEEPL, 456, "", null) is EngineFailure.QuotaExceeded)
        assertTrue(HttpEngineSupport.mapStatus(EngineId.CUSTOM, 529, "", null) is EngineFailure.Overloaded)
        assertTrue(HttpEngineSupport.mapStatus(EngineId.CUSTOM, 501, "", null) is EngineFailure.Unavailable)
    }

    @Test
    fun geminiHighDemandIsOverloadedWithTheProvidersMessage() {
        val body = """{"error":{"code":503,"message":"This model is currently experiencing high demand. Please try again later.","status":"UNAVAILABLE"}}"""
        val f = HttpEngineSupport.mapStatus(EngineId.GEMINI, 503, body, null)
        assertTrue(f is EngineFailure.Overloaded)
        assertTrue((f as EngineFailure.Overloaded).reason.startsWith("HTTP 503: This model is currently experiencing high demand"))
    }

    @Test
    fun retryPolicyIsBoundedAndCapped() {
        val over = EngineFailure.Overloaded(EngineId.GEMINI)
        assertEquals(1_000L, EngineRetry.delayFor(over, 1))
        assertEquals(2_000L, EngineRetry.delayFor(over, 2))
        assertEquals(null, EngineRetry.delayFor(over, 3))
        // A rate limit's wait is the provider's own number, honoured up to a minute: a server that says 60 s is not
        // asked again after four seconds, which is what the old cap did.
        assertEquals(30_000L, EngineRetry.delayFor(EngineFailure.RateLimited(EngineId.GEMINI, 30_000), 1))
        assertEquals(EngineRetry.MAX_RATE_LIMIT_DELAY_MS, EngineRetry.delayFor(EngineFailure.RateLimited(EngineId.GEMINI, 60_000), 1))
        // Asked for a long wait, it is waited once and tried once more; a second refusal is the provider's answer, so a
        // run can never sit on one call for minutes.
        assertEquals(null, EngineRetry.delayFor(EngineFailure.RateLimited(EngineId.GEMINI, 60_000), 2))
        assertEquals(null, EngineRetry.delayFor(EngineFailure.RateLimited(EngineId.GEMINI, 30_000), 2))
        // A short number still backs off a few times, and the last one is bounded too.
        assertEquals(2_000L, EngineRetry.delayFor(EngineFailure.RateLimited(EngineId.GEMINI), 1))
        assertEquals(6_000L, EngineRetry.delayFor(EngineFailure.RateLimited(EngineId.GEMINI), 3))
        assertEquals(null, EngineRetry.delayFor(EngineFailure.RateLimited(EngineId.GEMINI), 4))
        assertEquals(null, EngineRetry.delayFor(EngineFailure.Unavailable(EngineId.GEMINI), 1))
        assertEquals(null, EngineRetry.delayFor(EngineFailure.MissingKey(EngineId.GEMINI), 1))
    }

    @Test
    fun theReplyBudgetFollowsTheTextAndStaysUnderACap() {
        // A short line gets the floor plus the thinking headroom, not the 420 that was too little for a thinking model.
        assertTrue(LlmContract.outputBudget(listOf("こんにちは")) >= LlmContract.MIN_OUTPUT_TOKENS)
        // Five short lines are more than one, and far more than the 420 a single left-over item used to get.
        assertTrue(LlmContract.outputBudget(List(5) { "ありがとう" }) >= 512)
        // The budget follows the text: ten times the source is ten times the estimate, up to the ceiling.
        val short = LlmContract.outputBudget(listOf("short"))
        val long = LlmContract.outputBudget(listOf("x".repeat(400)))
        assertTrue(long > short + 100, "a long line did not raise the budget: $short then $long")
        assertEquals(LlmContract.MAX_OUTPUT_TOKENS, LlmContract.outputBudget(listOf("x".repeat(40_000))))
        assertEquals(LlmContract.MIN_OUTPUT_TOKENS, LlmContract.outputBudget(emptyList()))
        // The thinking headroom is part of every estimate, so a model that thinks has room to answer afterwards.
        assertTrue(LlmContract.outputBudget(listOf("abc")) >= LlmContract.THINKING_HEADROOM_TOKENS)
    }
}
