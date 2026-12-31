package com.smnexstudio.panelglass.core.ocr.seam

import com.smnexstudio.panelglass.core.model.ContextPair
import com.smnexstudio.panelglass.core.model.IntRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * The seam's line is one line of the chapter: the next page reads it once as continuity, and the glossary files it once,
 * in the place the chapter says it.
 */
class SeamReadingOrderTest {

    private val above = IntRect(40, 100, 200, 160)
    private val below = IntRect(40, 900, 200, 960)
    private val seamAtBottom = 1000

    @Test
    fun aSeamAtThePagesBottomComesAfterEveryRegion() {
        assertEquals(2, seamReadingSlot(listOf(above, below), seamAtBottom))
    }

    @Test
    fun aSeamAtThePagesTopComesBeforeThemAll() {
        assertEquals(0, seamReadingSlot(listOf(above, below), 0))
    }

    @Test
    fun aSeamBetweenTwoRegionsTakesItsOwnPlace() {
        assertEquals(1, seamReadingSlot(listOf(above, below), 500))
    }

    @Test
    fun aRegionThatCrossesTheSeamRowStaysAfterIt() {
        // A region reaching past the row is not above it: the line the unit carries is the one that crosses.
        assertEquals(0, seamReadingSlot(listOf(IntRect(40, 300, 200, 620)), 500))
    }

    @Test
    fun thePairGoesIntoItsSlot() {
        val pairs = listOf(ContextPair("一", "one"), ContextPair("二", "two"))
        val seam = ContextPair("とぎれた", "the cut line")
        val merged = withSeamPair(pairs, seam, 1)
        assertEquals(listOf("one", "the cut line", "two"), merged.map { it.translation })
        assertEquals("the page's own pairs keep their text", listOf("一", "とぎれた", "二"), merged.map { it.source })
    }

    @Test
    fun aSeamWithNoReadingAddsNothing() {
        val pairs = listOf(ContextPair("一", "one"))
        assertSame("an empty answer is not an empty line", pairs, withSeamPair(pairs, null, 0))
    }

    @Test
    fun aSlotPastTheEndStillAddsTheLine() {
        val pairs = listOf(ContextPair("一", "one"))
        assertEquals(listOf("one", "the cut line"), withSeamPair(pairs, ContextPair("とぎれた", "the cut line"), 9).map { it.translation })
    }

    @Test
    fun aPageWithNoPairsGetsTheSeamAlone() {
        val seam = ContextPair("とぎれた", "the cut line")
        assertEquals(listOf(seam), withSeamPair(emptyList(), seam, 0))
    }
}
