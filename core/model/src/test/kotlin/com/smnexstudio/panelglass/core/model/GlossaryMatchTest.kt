package com.smnexstudio.panelglass.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * How a glossary term meets a page, and how two terms meet each other.
 *
 * Every case here is one the app met: a page that writes a name in capitals, a page that puts a comma after it, a series
 * that holds the same character under two spellings, and a Korean name that arrives with its particle glued on.
 */
class GlossaryMatchTest {
    @Test
    fun caseAndSpacingAreNotAnotherName() {
        assertEquals("jin woo", GlossaryMatch.key("  Jin-Woo "))
        assertEquals(GlossaryMatch.key("Jin Woo"), GlossaryMatch.key("jin-woo"))
        assertEquals(GlossaryMatch.key("ドン"), GlossaryMatch.key("ドン"))
    }

    @Test
    fun punctuationBetweenTheWordsOfANameDoesNotChangeIt() {
        assertTrue(GlossaryMatch.used("Jin-Woo", "then Jin Woo said it"))
        assertTrue(GlossaryMatch.used("Jin Woo", "JIN-WOO, the shadow"))
        assertTrue(GlossaryMatch.used("O'Brien", "said O'Brien."))
    }

    /** A name written in the Latin alphabet is a word: the same letters inside a longer one are another name. */
    @Test
    fun aLatinNameInsideALongerWordIsNotThatName() {
        assertFalse(GlossaryMatch.used("Mina", "Minato is here"), "a longer name matched a shorter one")
        assertTrue(GlossaryMatch.used("Mina", "Minato and Mina"), "the name itself did not match")
    }

    /**
     * Japanese is written without spaces and glues its particles onto a name, so a term of Chinese characters or kana is
     * looked for inside the text. Korean is a token, plus the particle it glues onto the name.
     */
    @Test
    fun aJapaneseNameIsFoundInsideTheTextAndAHangulOneIsATokenWithItsParticle() {
        assertTrue(GlossaryMatch.used("ミナ", "ミナと先輩"))
        assertTrue(GlossaryMatch.used("先輩", "ミナと先輩"))
        assertTrue(GlossaryMatch.used("王都", "the 王都 is far"))
        assertTrue(GlossaryMatch.used("진우", "그때 진우 가 왔다"))
        assertTrue(GlossaryMatch.used("진우", "진우는 말했다"), "a Korean name with its particle was not matched")
        assertTrue(GlossaryMatch.used("진우", "진우가 왔다"))
        assertFalse(GlossaryMatch.used("진우", "진우리"), "a longer Korean word was read as the name")
        assertFalse(GlossaryMatch.used("진우", "김진우가 왔다"), "a name inside a longer Korean name matched")
    }

    /** Korean glues the particle on whole: 진우님 and 진우랑 are the name, 진우리 is another word. */
    @Test
    fun aKoreanNameIsMatchedWithAWholeParticleAfterIt() {
        assertTrue(GlossaryMatch.used("진우", "진우님"))
        assertTrue(GlossaryMatch.used("진우", "진우랑 왔다"))
        assertTrue(GlossaryMatch.used("진우", "진우에서는"))
        assertFalse(GlossaryMatch.used("진우", "진우가방"), "a word that only begins with the particle was read as it")
        assertEquals("진우", GlossaryMatch.withoutParticle("진우가"))
        assertEquals("진우", GlossaryMatch.withoutParticle("진우님"))
        assertEquals("진우리", GlossaryMatch.withoutParticle("진우리"))
    }

    /** Arabic writes its prepositions and its possessives onto the word: وجينو, الجينو and جينوه are all the name. */
    @Test
    /**
     * A name that ends in a particle's syllable is a name: 미나 is مينا, not 미 with 나 taken off.
     *
     * The cut used to take the first particle that matched, which was the shortest one, and the one place it runs is the
     * path with no glossary to put the name back.
     */
    @Test
    fun aNameThatEndsInAParticleIsNotCutInHalf() {
        assertEquals("미나", GlossaryMatch.withoutParticle("미나"))
        assertEquals("진우", GlossaryMatch.withoutParticle("진우가"))
        assertEquals("진우", GlossaryMatch.withoutParticle("진우는"))
    }

    /** Korean stacks its particles, and two on one name come off together: 진우에서는 is 진우. */
    @Test
    fun theStackedParticlesComeOffAName() {
        assertEquals("진우", GlossaryMatch.withoutParticle("진우에서는"))
        assertEquals("진우", GlossaryMatch.withoutParticle("진우에게서는"))
    }

    /** A name the reader is addressed by, or that is possessed, keeps its match: جينوك and جينوني are جينو. */
    @Test
    fun anArabicNameTakesTheSuffixItIsAddressedWith() {
        assertTrue(GlossaryMatch.used("جينو", "جينوك"))
        assertTrue(GlossaryMatch.used("جينو", "جينوني"))
    }

    fun anArabicNameIsMatchedWithWhatArabicGluesOntoIt() {
        assertTrue(GlossaryMatch.used("جينو", "وجينو"))
        assertTrue(GlossaryMatch.used("جينو", "الجينو"))
        assertTrue(GlossaryMatch.used("جينو", "جينوه"))
        assertTrue(GlossaryMatch.used("جينو", "قال جينو إنه قادم"))
        assertFalse(GlossaryMatch.used("جينو", "جينونو"), "a word that is not the name was read as it")
    }

    /** The count a build ranks by is the same rule, counted. */
    @Test
    fun aTermIsCountedOverTheText() {
        assertEquals(2, GlossaryMatch.count("ミナ", "ミナと先輩、ミナは笑った"))
        assertEquals(3, GlossaryMatch.count("Mina", "Mina came. Mina left. then Mina"))
        assertEquals(0, GlossaryMatch.count("Mina", "Minato came"))
    }

    /**
     * Where a match is written into a line the rule is stricter: the term itself, or the term with one of the particles
     * it is written with glued on - not a longer word that only begins with it.
     */
    @Test
    fun aTermWithAParticleIsThatTermAndALongerWordIsNot() {
        assertTrue(GlossaryMatch.startsWithTerm("진우", "진우는"))
        assertTrue(GlossaryMatch.startsWithTerm("진우", "진우가"))
        assertTrue(GlossaryMatch.startsWithTerm("ミナ", "ミナと"))
        assertTrue(GlossaryMatch.startsWithTerm("Jin-Woo", "jin woo"))
        assertFalse(GlossaryMatch.startsWithTerm("진우", "진우리"))
        assertFalse(GlossaryMatch.startsWithTerm("ミナ", "ミナト"))
        assertFalse(GlossaryMatch.startsWithTerm("Mina", "Minato"))
    }

    /** A page with nothing on it carries no term, and neither does a term that is only punctuation. */
    @Test
    fun anEmptyPageOrAnEmptyTermMatchesNothing() {
        assertFalse(GlossaryMatch.used("Mina", ""))
        assertFalse(GlossaryMatch.used("", "Mina was here"))
        assertFalse(GlossaryMatch.used("!!!", "Mina was here"))
    }
}
