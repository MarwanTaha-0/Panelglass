package com.smnexstudio.panelglass.core.ocr.seam

import com.smnexstudio.panelglass.core.model.IntRect
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * What a boundary with more than one crossing is worth once the pages' own detections are known.
 *
 * A balloon cut by the join is the case this pass exists for, and a balloon is what the reader detected as one; art that
 * meets the join belongs to its page. The rule asks about the bubble and never about the sound effect, because a sound
 * effect is a kind the reader assigns from text it could read, and English lettering never becomes one.
 */
class SeamAmbiguityTest {

    /** A band of the two 200-row pages: rows 0..15 are the page above's last rows, 16..31 the page below's first. */
    private val band = SeamBandGeometry(width = 300, rows = 32, seamRowInBand = 16, abovePageHeight = 200)

    private val abovePage = SeamPage(java.io.File("above.png"), 300, 200)
    private val belowPage = SeamPage(java.io.File("below.png"), 300, 200)

    private fun work(vararg crossings: IntRect) = SeamPageWork(
        band = band,
        tight = IntRect(0, 0, 300, 32),
        unit = SeamUnit(abovePage, belowPage, IntRect(40, 10, 120, 22), SeamUnitSource.SPLIT_TEXT),
        crossings = crossings.toList(),
        ambiguous = true,
    )

    /** Rows 190..199 of the page above are band rows 6..15; rows 0..15 of the page below are band rows 16..31. */
    private fun aboveBox(left: Int, top: Int, right: Int, bottom: Int) = IntRect(left, top, right, bottom)

    @Test
    fun twoCrossingsInsideABubbleAreACut() {
        val work = work(IntRect(50, 8, 90, 14), IntRect(150, 18, 200, 24))
        val bubbleAbove = aboveBox(40, 186, 110, 200)
        assertTrue(SeamAmbiguity.isCut(work, listOf(bubbleAbove), emptyList()), "a crossing inside a balloon is a cut")
    }

    @Test
    fun twoCrossingsInArtAreClean() {
        val work = work(IntRect(50, 8, 90, 14), IntRect(150, 18, 200, 24))
        assertFalse(SeamAmbiguity.isCut(work, emptyList(), emptyList()), "art crossing a join belongs to its page")
        assertFalse(
            SeamAmbiguity.isCut(work, listOf(aboveBox(0, 0, 30, 30)), listOf(aboveBox(250, 0, 300, 40))),
            "boxes elsewhere on the pages are not this crossing's",
        )
    }

    @Test
    fun theBelowPageCountsToo() {
        val work = work(IntRect(150, 18, 200, 24))
        assertTrue(
            SeamAmbiguity.isCut(work, emptyList(), listOf(aboveBox(140, 0, 210, 10))),
            "a balloon on the page below is a balloon",
        )
    }

    @Test
    fun theCrossingLandsOnTheRowItCameFrom() {
        // Band row 0 is the upper page's row 200 - 16 = 184, so a crossing at band row 4 is page row 188.
        val work = work(IntRect(50, 4, 90, 6))
        assertTrue(SeamAmbiguity.isCut(work, listOf(aboveBox(40, 185, 110, 195)), emptyList()), "band rows above the seam")
        assertFalse(SeamAmbiguity.isCut(work, listOf(aboveBox(40, 4, 110, 6)), emptyList()), "the page's own row 4 is not there")
    }
}
