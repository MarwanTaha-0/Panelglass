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
     * Japanese and Korean are written without spaces around a name, and glue their particles onto it: the term is looked
     * for inside the text, which is what those languages need and what the comparison did before this.
     */
    @Test
    fun aNameInAScriptWrittenWithoutSpacesIsFoundInsideTheText() {
        assertTrue(GlossaryMatch.used("ミナ", "ミナと先輩"))
        assertTrue(GlossaryMatch.used("先輩", "ミナと先輩"))
        assertTrue(GlossaryMatch.used("진우", "진우는 말했다"))
        assertTrue(GlossaryMatch.used("진우", "그때 진우가 왔다"))
        assertTrue(GlossaryMatch.used("王都", "the 王都 is far"))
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
