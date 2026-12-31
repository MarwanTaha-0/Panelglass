package com.smnexstudio.panelglass.core.ocr.seam

import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.RegionKind
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * What a boundary with more than one crossing is worth once the pages' own detections are known.
 *
 * A balloon cut by the join is the case this pass exists for, and a balloon is what the reader detected as one; art that
 * meets the join belongs to its page. A balloon is not one kind: the reader calls a bright flat box ENCLOSED and a flat
 * box that is not bright CAPTION, and both are balloons. The sound effect is never one.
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

    private fun box(left: Int, top: Int, right: Int, bottom: Int, kind: RegionKind = RegionKind.ENCLOSED) =
        SeamAmbiguity.Detected(kind, IntRect(left, top, right, bottom))

    @Test
    fun twoCrossingsInsideABubbleAreACut() {
        val work = work(IntRect(50, 8, 90, 14), IntRect(150, 18, 200, 24))
        val bubbleAbove = box(40, 186, 110, 200)
        assertTrue(SeamAmbiguity.isCut(work, listOf(bubbleAbove), emptyList()), "a crossing inside a balloon is a cut")
    }

    @Test
    fun aDarkBalloonIsABalloon() {
        // The reader gives a flat box that is not bright the kind CAPTION: that is the dark balloon, and its lettering is
        // on the join just the same. Asking only about ENCLOSED would call this boundary art and leave the line behind.
        val work = work(IntRect(50, 8, 90, 14), IntRect(150, 18, 200, 24))
        val darkAbove = box(40, 186, 110, 200, RegionKind.CAPTION)
        assertTrue(SeamAmbiguity.isCut(work, listOf(darkAbove), emptyList()), "a dark balloon is a balloon")
        val darkBelow = box(140, 0, 210, 10, RegionKind.CAPTION)
        assertTrue(SeamAmbiguity.isCut(work, emptyList(), listOf(darkBelow)), "a dark balloon on the page below counts too")
    }

    @Test
    fun letteringOnTheArtIsNotABalloon() {
        val work = work(IntRect(50, 8, 90, 14), IntRect(150, 18, 200, 24))
        val sfxAbove = box(40, 186, 110, 200, RegionKind.SFX)
        val freeAbove = box(150, 186, 210, 200, RegionKind.FREE)
        val sceneBelow = box(140, 0, 210, 10, RegionKind.IN_SCENE)
        assertFalse(
            SeamAmbiguity.isCut(work, listOf(sfxAbove, freeAbove), listOf(sceneBelow)),
            "sound effects, free lettering and lettering in the scene are not balloons",
        )
    }

    @Test
    fun twoCrossingsInArtAreClean() {
        val work = work(IntRect(50, 8, 90, 14), IntRect(150, 18, 200, 24))
        assertFalse(SeamAmbiguity.isCut(work, emptyList(), emptyList()), "art crossing a join belongs to its page")
        assertFalse(
            SeamAmbiguity.isCut(work, listOf(box(0, 0, 30, 30)), listOf(box(250, 0, 300, 40))),
            "boxes elsewhere on the pages are not this crossing's",
        )
    }

    @Test
    fun theBelowPageCountsToo() {
        val work = work(IntRect(150, 18, 200, 24))
        assertTrue(
            SeamAmbiguity.isCut(work, emptyList(), listOf(box(140, 0, 210, 10))),
            "a balloon on the page below is a balloon",
        )
    }

    @Test
    fun theCrossingLandsOnTheRowItCameFrom() {
        // Band row 0 is the upper page's row 200 - 16 = 184, so a crossing at band row 4 is page row 188.
        val work = work(IntRect(50, 4, 90, 6))
        assertTrue(SeamAmbiguity.isCut(work, listOf(box(40, 185, 110, 195)), emptyList()), "band rows above the seam")
        assertFalse(SeamAmbiguity.isCut(work, listOf(box(40, 4, 110, 6)), emptyList()), "the page's own row 4 is not there")
    }
}
