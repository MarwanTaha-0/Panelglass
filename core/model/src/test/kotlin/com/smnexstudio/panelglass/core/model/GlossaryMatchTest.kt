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

    /** A name is a word: the same letters inside a longer one are another name, or another word. */
    @Test
    fun aNameInsideALongerWordIsNotThatName() {
        assertFalse(GlossaryMatch.used("Mina", "Minato is here"), "a longer name matched a shorter one")
        assertFalse(GlossaryMatch.used("진우", "김진우가 왔다"), "a name inside a longer Korean name matched")
    }

    /** Korean writes a particle onto the name with no space, and the page still says the name. */
    @Test
    fun aKoreanParticleAfterANameDoesNotHideIt() {
        assertTrue(GlossaryMatch.used("진우", "진우는 말했다"))
        assertTrue(GlossaryMatch.used("진우", "그때 진우가 왔다"))
        assertFalse(GlossaryMatch.used("진우", "진우리"))
    }

    /** A page with nothing on it carries no term, and neither does a term that is only punctuation. */
    @Test
    fun anEmptyPageOrAnEmptyTermMatchesNothing() {
        assertFalse(GlossaryMatch.used("Mina", ""))
        assertFalse(GlossaryMatch.used("", "Mina was here"))
        assertFalse(GlossaryMatch.used("!!!", "Mina was here"))
    }
}
