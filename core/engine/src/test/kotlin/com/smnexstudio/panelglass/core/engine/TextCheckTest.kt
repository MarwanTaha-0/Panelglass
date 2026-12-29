package com.smnexstudio.panelglass.core.engine

import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.RegionItem
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TranslateRequest
import com.smnexstudio.panelglass.core.model.TranslatedItem
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** What a hosted model's reply may be lettered as: the checks the on-device prompt already made. */
class TextCheckTest {
    /** [pairs] are source to reply; the reply is tidied as an English target unless [tgt] says otherwise. */
    private fun tidy(
        vararg pairs: Pair<String, String>,
        tgt: Lang = Lang.EN,
        glossary: Map<String, String> = emptyMap(),
    ): List<String> {
        val items = pairs.mapIndexed { i, p -> RegionItem(i, "img", RegionKind.ENCLOSED, p.first) }
        val reply = pairs.mapIndexed { i, p -> TranslatedItem(i, p.second) }
        return TextCheck.tidy(reply, TranslateRequest(items, Lang.KO, tgt, glossary = glossary)).map { it.text }
    }

    /** Seen on a phone (Gemma 4, Korean webtoon): the source came back in front of the translation. */
    @Test
    fun aRepeatedSourceIsCutToTheTranslation() {
        assertEquals(listOf("For example."), tidy("예를 들자면" to "예를 들자면: For example."))
    }

    /** The same reply with nothing but the source is no translation at all. */
    @Test
    fun aLineThatIsOnlyTheSourceIsDropped() {
        assertEquals(listOf(""), tidy("예를 들자면" to "예를 들자면"))
    }

    /** Seen on a phone (Gemma 4, Korean -> English): 물론 came back as もちろん inside an English line. */
    @Test
    fun aStrayWritingSystemIsCleanedOut() {
        assertEquals(listOf("I was impressed by it"), tidy("그 가게는 물론 컸다" to "I was गहराईly impressed by it"))
    }

    /** Seen on a phone: a Korean name left in Hangul inside an Arabic line. The series' glossary says how it is written. */
    @Test
    fun aNameTheGlossaryHoldsIsWrittenAsTheSeriesWritesIt() {
        assertEquals(
            listOf("جينو قال إنه قادم"),
            tidy("진우가 말했다" to "진우가 قال إنه قادم", tgt = Lang.AR, glossary = mapOf("진우" to "جينو")),
        )
    }

    /**
     * A name the glossary does not hold is transliterated rather than lettered in Hangul, and the line around it
     * survives: a stray name used to cost the whole sentence, which was left as it was drawn.
     */
    @Test
    fun aHangulNameTheGlossaryDoesNotHoldIsWrittenInTheTargetsOwnLetters() {
        // An Arabic bubble with a Latin romanisation in it is not a name the reader can read as a name: 진우 is جينو.
        assertEquals(listOf("جينو قال إنه قادم"), tidy("진우 말했다" to "진우 قال إنه قادم", tgt = Lang.AR))
        // An English target has no script of its own to fall back on, so the name is romanised.
        assertEquals(listOf("I saw jinu there"), tidy("진우" to "I saw 진우 there", tgt = Lang.EN))
    }

    /** The particle Korean glues onto a name is grammar, not part of the name: 진우가 is 진우. */
    @Test
    fun theParticleIsNotTransliteratedAsPartOfTheName() {
        assertEquals(listOf("جينو قال إنه قادم"), tidy("진우가 말했다" to "진우가 قال إنه قادم", tgt = Lang.AR))
        assertEquals(listOf("جينو قال إنه قادم"), tidy("진우는 말했다" to "진우는 قال إنه قادم", tgt = Lang.AR))
        // And the initial ㄱ is the letter Arabic writes it with, not غ: 김 is كيم.
        assertEquals(listOf("كيم قال إنه قادم"), tidy("김 말했다" to "김 قال إنه قادم", tgt = Lang.AR))
    }

    /**
     * An unknown name that ends in a particle's syllable is still a name: 미나 is مينا, not مي.
     *
     * This is the one path with no glossary to put a name back, so a cut here is a name cut in half in the bubble.
     */
    @Test
    fun anUnknownNameThatEndsInAParticleSyllableIsNotCutInHalf() {
        assertEquals(listOf("مينا قال إنه قادم"), tidy("미나가 말했다" to "미나가 قال إنه قادم", tgt = Lang.AR))
    }

    /** A bubble that is only a name the series knows is lettered from the glossary, not dropped for having no Arabic. */
    @Test
    fun aBubbleThatIsOnlyAGlossaryNameIsLettered() {
        assertEquals(
            listOf("جينو"),
            tidy("진우" to "진우", tgt = Lang.AR, glossary = mapOf("진우" to "جينو")),
        )
    }

    /** A word that only begins with a name is not that name: the glossary answers for whole terms, not for prefixes. */
    @Test
    fun aLongerKoreanWordIsNotAnsweredByTheNameItStartsWith() {
        // The glossary holds 진우, and 진우리 is not it: the name it begins with does not answer for the longer word.
        assertEquals(
            listOf("جينوري قال إنه قادم"),
            tidy("진우리 말했다" to "진우리 قال إنه قادم", tgt = Lang.AR, glossary = mapOf("진우" to "جينو")),
        )
    }

    @Test
    fun anOrdinaryTranslationIsKept() {
        assertEquals(listOf("Wait: what?"), tidy("待って、何？" to "Wait: what?", tgt = Lang.EN))
        assertEquals(listOf("예: 예시"), tidy("例" to "예: 예시", tgt = Lang.KO))
        assertEquals(listOf("मैं बहुत प्रभावित हुआ, Ren!"), tidy("とても感動した" to "मैं बहुत प्रभावित हुआ, Ren!", tgt = Lang.HI))
    }

    /** A reply wrapped in markup is lettering too, if it is drawn as it came. */
    @Test
    fun markupIsNotLettering() {
        assertEquals(listOf("Hello there"), tidy("こんにちは" to "<b>Hello</b> there"))
        assertEquals(listOf("Boom!"), tidy("ドン" to "**Boom!**"))
        assertEquals(listOf("5 & 6"), tidy("五と六" to "5 &amp; 6"))
        // A lone < or * is a character, not markup.
        assertEquals(listOf("a < b"), tidy("x" to "a < b"))
        assertEquals(listOf("2 * 3"), tidy("x" to "2 * 3"))
    }

    /** An engine that read the crop itself answers with what it read: an echo of that is cut the same way. */
    @Test
    fun whatTheEngineReadIsTheSourceToo() {
        val items = listOf(RegionItem(0, "img", RegionKind.ENCLOSED, ""))
        val reply = listOf(TranslatedItem(0, "ドン => BOOM", source = "ドーン"))
        assertEquals(listOf("BOOM"), TextCheck.tidy(reply, TranslateRequest(items, Lang.JA, Lang.EN)).map { it.text })
    }
}
