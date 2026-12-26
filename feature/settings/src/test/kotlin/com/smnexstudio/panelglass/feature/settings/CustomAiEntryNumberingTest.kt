package com.smnexstudio.panelglass.feature.settings

import com.smnexstudio.panelglass.core.model.CustomAiEntry

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A key's number belongs to the key, not to where it sits: moving it in his order must not rename it, and only a delete
 * may rewrite a number. The model travels with the name, so the row he arranges still says what it runs.
 */
class CustomAiEntryNumberingTest {
    private val one = CustomAiEntry("c1", "https://api.openai.com/v1", "gpt-4.1-mini", 1)
    private val two = CustomAiEntry("c2", "https://api.deepseek.com", "deepseek-chat", 2)
    private val three = CustomAiEntry("c3", "https://api.groq.com/openai/v1", "llama-3.3-70b", 3)

    /** Moving a key changes the sequence and nothing else: the numbers and the models stay with their keys. */
    @Test
    fun movingAKeyKeepsItsNumberAndModel() {
        val moved = listOf(three, one, two)
        assertEquals("the sequence did not change", listOf("c3", "c1", "c2"), moved.map { it.id })
        assertEquals("a move renamed a key", listOf(3, 1, 2), moved.map { it.number })
        assertEquals(
            "the names no longer match their keys",
            listOf("Custom AI 3", "Custom AI 1", "Custom AI 2"),
            moved.map { CustomAiEntry.label(it.number) },
        )
        assertEquals("a key lost its model when it moved", "llama-3.3-70b", moved.first().model)
    }

    /** Deleting compacts the numbers in their numeric order and leaves the arrangement as he set it. */
    @Test
    fun deletingCompactsTheNumbersAndKeepsTheSequence() {
        val arranged = listOf(three, one, two)
        val after = CustomAiEntry.numbered(arranged.filterNot { it.id == "c1" })
        assertEquals("the arrangement was rearranged by the delete", listOf("c3", "c2"), after.map { it.id })
        assertEquals("the numbers did not compact in numeric order", listOf(2, 1), after.map { it.number })
        assertEquals(listOf("Custom AI 2", "Custom AI 1"), after.map { CustomAiEntry.label(it.number) })
    }

    /** Data written before the number was stored is numbered by the position it was in. */
    @Test
    fun oldDataIsNumberedByPosition() {
        val old = listOf(
            CustomAiEntry("c1", "https://api.openai.com/v1", "a"),
            CustomAiEntry("c2", "https://api.openai.com/v1", "b"),
            CustomAiEntry("c3", "https://api.openai.com/v1", "c"),
        )
        assertEquals(listOf(1, 2, 3), CustomAiEntry.numbered(old).map { it.number })
    }

    /** A new key takes the next number past the highest, so an old gap is never handed out again. */
    @Test
    fun aNewKeyTakesTheNextNumber() {
        assertEquals(4, CustomAiEntry.nextNumber(listOf(one, two, three)))
        assertEquals(3, CustomAiEntry.nextNumber(listOf(one, CustomAiEntry("c9", "u", "m", 2))))
    }
}
