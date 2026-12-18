package com.smnexstudio.panelglass.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The marker between a page's lines: which ladder a model gets, what a line may not forge, and the numbering a model
 * adds of its own accord.
 */
class PairSeparatorTest {
    @Test
    fun theLadderIsTheDefaultAndOnlyWhatWasMeasuredOnThatModel() {
        // Every model gets the one measured on both, and a model measured on neither gets nothing else.
        assertEquals(listOf(PairSeparator.HASH), PairSeparator.candidatesFor("some/other-model", thinkingOffConfirmed = false))
        // Riva's own route: the two that were measured there, in his order.
        assertEquals(
            listOf(PairSeparator.HASH, PairSeparator.BRACKET_EQ, PairSeparator.HASH_Q),
            PairSeparator.candidatesFor("nvidia/riva-translate-4b-instruct-v2", thinkingOffConfirmed = false),
        )
        // Nano Omni only in the mode it was measured in: with thinking off confirmed.
        assertEquals(
            listOf(PairSeparator.HASH, PairSeparator.QUESTION),
            PairSeparator.candidatesFor("nvidia/nemotron-3-nano-omni-30b-a3b-reasoning", thinkingOffConfirmed = true),
        )
        assertEquals(
            listOf(PairSeparator.HASH),
            PairSeparator.candidatesFor("nvidia/nemotron-3-nano-omni-30b-a3b-reasoning", thinkingOffConfirmed = false),
        )
    }

    @Test
    fun aLineThatCarriesTheMarkerIsACollisionAndTheTextIsNeverChanged() {
        val lines = listOf("He said (##) twice", "See you")
        assertTrue(PairSeparator.collides(lines, PairSeparator.HASH))
        assertFalse(PairSeparator.collides(lines, PairSeparator.BRACKET_EQ))
        // The marker is looked for as it is: a near-miss is not a collision, and nothing is taken out of the line.
        assertFalse(PairSeparator.collides(listOf("He said ## twice"), PairSeparator.HASH))
    }

    @Test
    fun aMarkerFromAnOlderLadderIsNotUsed() {
        assertNull(PairSeparator.decode(null))
        assertNull(PairSeparator.decode("\u27E6"), "a marker stored before the ladder changed was used")
        assertNull(PairSeparator.decode("2|(##)"), "a marker from the previous ladder was used")
        assertEquals(PairSeparator.HASH, PairSeparator.decode(PairSeparator.encode(PairSeparator.HASH)))
    }

    @Test
    fun theNumberingAModelAddsComesOffWhenTheWholeReplyIsNumbered() {
        assertEquals(listOf("أهلاً", "أراك"), PairSeparator.unnumber(listOf("1. أهلاً", "2. أراك")))
        assertEquals(listOf("أهلاً", "أراك"), PairSeparator.unnumber(listOf("1) أهلاً", "2) أراك")))
    }

    @Test
    fun aLineThatStartsWithANumberOfItsOwnKeepsIt() {
        assertEquals(
            listOf("1999. كان عاماً جيداً", "أراك"),
            PairSeparator.unnumber(listOf("1999. كان عاماً جيداً", "أراك")),
        )
    }

    @Test
    fun numberingOutOfOrderIsNotAModelNumbering() {
        assertEquals(listOf("1. أهلاً", "3. أراك"), PairSeparator.unnumber(listOf("1. أهلاً", "3. أراك")))
    }
}
