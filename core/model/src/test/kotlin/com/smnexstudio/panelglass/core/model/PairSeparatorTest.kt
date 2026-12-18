package com.smnexstudio.panelglass.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * The marker between a page's lines: what a line may not forge, and the numbering a model adds of its own accord.
 */
class PairSeparatorTest {
    @Test
    fun aLineCannotForgeAnyCandidate() {
        val line = "Hello | there \u241F \u27E6 \u27E7 (##) [==] (?/?) (#_?)"
        val cleaned = PairSeparator.clean(line)
        for (candidate in PairSeparator.CANDIDATES) {
            assertEquals(false, cleaned.contains(candidate), "the line still carries $candidate")
        }
    }

    @Test
    fun theNumberingAModelAddsComesOffWhenTheWholeReplyIsNumbered() {
        assertEquals(listOf("أهلاً", "أراك"), PairSeparator.unnumber(listOf("1. أهلاً", "2. أراك")))
        assertEquals(listOf("أهلاً", "أراك"), PairSeparator.unnumber(listOf("1) أهلاً", "2) أراك")))
    }

    @Test
    fun aLineThatStartsWithANumberOfItsOwnKeepsIt() {
        // Only the first line is numbered: that is the text's own number, not a list the model made.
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
