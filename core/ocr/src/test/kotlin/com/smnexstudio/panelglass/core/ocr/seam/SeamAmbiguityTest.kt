package com.smnexstudio.panelglass.core.ocr.seam

import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.RegionKind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * What a join is worth once both of its pages have been read.
 *
 * The question is what the join separated, not what happens to sit against it. Two shapes own a unit: a line with half
 * of itself on each page, and a balloon the join cut that holds lettering on both sides of it. Everything else owns
 * nothing, and the case the rule was written against is the third test below - a balloon whose box touches the page's
 * edge with its whole line on that one page. It is not a cut, and a canvas around it would be a page-sized unit over a
 * line nobody cut.
 *
 * The count is the larger of the two halves, never their sum: the join cuts one line, and adding the halves would count
 * it twice. A region the reader could not read has no letters, and a failure is not evidence of a line.
 */
class SeamAmbiguityTest {

    /** A band of the two 200-row pages: rows 0..15 are the page above's last rows, 16..31 the page below's first. */
    private val band = SeamBandGeometry(width = 300, rows = 32, seamRowInBand = 16, abovePageHeight = 200)

    /** A region with no balloon around it: lettering on the art. */
    private fun box(left: Int, top: Int, right: Int, bottom: Int, kind: RegionKind = RegionKind.FREE, letters: Int = 0) =
        SeamAmbiguity.Detected(kind, IntRect(left, top, right, bottom), null, letters)

    /** A region inside a balloon: the text box, and the balloon's own box around it. */
    private fun balloon(
        left: Int, top: Int, right: Int, bottom: Int,
        container: IntRect = IntRect(left - 10, top - 10, right + 10, bottom + 10),
        kind: RegionKind = RegionKind.ENCLOSED,
        letters: Int = 1,
    ) = SeamAmbiguity.Detected(kind, IntRect(left, top, right, bottom), container, letters)

    /** The ink of a box, as the scan keeps it: band indices, row-major at the band's width. */
    private fun ink(rect: IntRect): SeamCrossingInk {
        val pixels = ArrayList<Int>()
        for (y in rect.top until rect.bottom) for (x in rect.left until rect.right) pixels += y * band.width + x
        return SeamCrossingInk(rect, pixels.toIntArray())
    }

    private fun work(vararg crossings: SeamCrossingInk) = SeamPageWork(
        band = band,
        tight = IntRect(0, 0, 300, 32),
        unit = SeamUnit(
            SeamPage(java.io.File("above.png"), 300, 200), SeamPage(java.io.File("below.png"), 300, 200),
            IntRect(40, 10, 120, 22), SeamUnitSource.SPLIT_TEXT,
        ),
        crossings = crossings.toList(),
        ambiguous = true,
    )

    @Test
    fun aLineWithHalfOnEachPageIsACut() {
        // Page 29's last line runs to its bottom row; page 30's first line starts at its top row, same columns.
        val above = box(300, 186, 660, 200, letters = 5)
        val below = box(300, 0, 660, 14, letters = 5)
        val decision = SeamAmbiguity.decide(work(), listOf(above), listOf(below), sfxTranslated = false)

        assertTrue(decision.cut, "the join cut one line in two: ${decision.why}")
        assertEquals(SeamAmbiguity.Why.TEXT_ACROSS, decision.why)
        val extent = decision.extent!!
        assertEquals(IntRect(300, 186, 660, 200), extent.above, "the upper half, in the upper page's own rows")
        assertEquals(IntRect(300, 0, 660, 14), extent.below, "the lower half, in the lower page's own rows")
        assertEquals(28, extent.rows)
        assertEquals(5, decision.count, "the larger half's letters, never the two halves added")
    }

    @Test
    fun aBalloonTheJoinCutWithTextOnBothSidesIsACut() {
        val above = balloon(40, 186, 110, 200, container = IntRect(30, 170, 120, 200), letters = 3)
        val below = balloon(40, 0, 110, 30, container = IntRect(30, 0, 120, 30), letters = 3)
        val decision = SeamAmbiguity.decide(work(), listOf(above), listOf(below), sfxTranslated = false)

        assertTrue(decision.cut, "a balloon holding lettering on both sides: ${decision.why}")
        assertEquals(SeamAmbiguity.Why.CONTAINER_BOTH_SIDES, decision.why)
        val extent = decision.extent!!
        assertEquals(IntRect(30, 170, 120, 200), extent.above, "the balloon, not the text box inside it")
        assertEquals(IntRect(30, 0, 120, 30), extent.below)
    }

    @Test
    fun theBalloonIsTheExtentEvenWhenTheBareTextWouldAlsoAnswer() {
        // The same columns, a line that ends on the join and a line that starts on it, both inside their balloons.
        val above = balloon(40, 186, 110, 200, container = IntRect(30, 170, 120, 200), letters = 2)
        val below = balloon(40, 0, 110, 14, container = IntRect(30, 0, 120, 14), letters = 2)
        val decision = SeamAmbiguity.decide(work(), listOf(above), listOf(below), sfxTranslated = false)

        assertEquals(SeamAmbiguity.Why.CONTAINER_BOTH_SIDES, decision.why, "the balloon answers, and it is the bigger box")
        assertEquals(IntRect(30, 170, 120, 200), decision.extent!!.above)
    }

    /**
     * The case the rule was written against: a balloon touching the page's edge, its whole line on that one page.
     *
     * His words (1 January, 6:56): a bubble whose box touches the edge but whose whole text sits on one page must not
     * gather a canvas. It is a balloon the page's edge ran into, not one the join cut.
     */
    @Test
    fun aBalloonTouchingTheEdgeWithItsWholeLineOnOnePageOwnsNothing() {
        val above = balloon(40, 186, 110, 200, container = IntRect(30, 170, 120, 200), letters = 6)
        val decision = SeamAmbiguity.decide(work(ink(IntRect(40, 8, 120, 16))), listOf(above), emptyList(), false)

        assertFalse(decision.cut, "nothing of this balloon is on the page below")
        assertEquals(SeamAmbiguity.Why.INK_ONLY, decision.why)
        assertNull(decision.extent, "and no canvas is gathered for it")
    }

    @Test
    fun inkWithNoTextOnEitherPageIsNotACut() {
        val decision = SeamAmbiguity.decide(work(ink(IntRect(40, 8, 120, 16))), emptyList(), emptyList(), false)
        assertFalse(decision.cut, "art belongs to its page")
        assertEquals(SeamAmbiguity.Why.INK_ONLY, decision.why)
    }

    @Test
    fun nothingAcrossTheJoinIsNoCrossing() {
        val decision = SeamAmbiguity.decide(work(), listOf(box(40, 186, 110, 200, letters = 5)), emptyList(), false)
        assertFalse(decision.cut)
        assertEquals(SeamAmbiguity.Why.NO_CROSSING, decision.why, "the word says which way it came to nothing")
    }

    /**
     * An element most of the page is carried on its strip, not on a canvas of its own.
     *
     * Above six tenths the canvas is the page: the crop is most of a page of pixels and the join is a line somewhere
     * inside it. The unit is still a unit - the line is still cut - and the run says so in its log.
     */
    @Test
    fun anElementMostOfThePageFallsBackToTheStrip() {
        val above = box(40, 60, 110, 200, letters = 5)
        val below = box(40, 0, 110, 60, letters = 5)
        val decision = SeamAmbiguity.decide(work(), listOf(above), listOf(below), sfxTranslated = false)

        assertTrue(decision.cut, "the line is still cut")
        assertEquals(SeamAmbiguity.Why.TOO_TALL, decision.why)
        assertTrue(decision.fallbackToStrip)
        assertNull(decision.extent, "no canvas: the unit keeps the strip band it was planned with")
        assertEquals(200, decision.extentRows, "and the run's line still says how tall the element was")
    }

    @Test
    fun twoLinesAtTheTwoEdgesThatDoNotShareColumnsAreNotOneLine() {
        val above = box(10, 186, 60, 200, letters = 5)
        val below = box(150, 0, 200, 14, letters = 5)
        val decision = SeamAmbiguity.decide(work(), listOf(above), listOf(below), sfxTranslated = false)
        assertFalse(decision.cut, "two bubbles at the two edges are not one line")
    }

    @Test
    fun aLineThatStopsShortOfTheJoinIsNotCut() {
        // The box ends twenty rows above the join: this line is whole on its own page.
        val above = box(300, 160, 660, 180, letters = 5)
        val below = box(300, 0, 660, 14, letters = 5)
        val decision = SeamAmbiguity.decide(work(), listOf(above), listOf(below), sfxTranslated = false)
        assertFalse(decision.cut, "nothing of the upper line reaches the join")
    }

    @Test
    fun aSoundEffectCountsOnlyWhenTheRunReplacesIt() {
        val above = balloon(40, 186, 110, 200, kind = RegionKind.SFX, letters = 2)
        val below = balloon(40, 0, 110, 30, kind = RegionKind.SFX, letters = 2)
        assertFalse(
            SeamAmbiguity.isCut(work(), listOf(above), listOf(below), sfxTranslated = false),
            "left alone, an effect is not carried",
        )
        assertTrue(
            SeamAmbiguity.isCut(work(), listOf(above), listOf(below), sfxTranslated = true),
            "replaced, it is content like the rest",
        )
    }

    /**
     * A balloon cut by the join gathers its canvas even when one half could not be read.
     *
     * This is the failure the pass exists to stop, and it is why the letters are not asked here: a line the reader could
     * not read on the page below is a line whose other half it could not see either, and a trigger that wanted letters on
     * both sides dropped exactly those joins - the boxes went back to the two pages and the fragments were translated
     * apart. What the line is worth is asked afterwards, of the canvas the two halves are joined on: zero letters builds
     * nothing, one to three inside a balloon, four anywhere.
     */
    @Test
    fun anUnreadHalfStillGathersTheCanvas() {
        val above = balloon(40, 186, 110, 200, letters = 6)
        val below = balloon(40, 0, 110, 30, letters = 0)
        val decision = SeamAmbiguity.decide(work(), listOf(above), listOf(below), sfxTranslated = false)
        assertTrue(decision.cut, "the balloon was cut in two: ${decision.why}")
        assertEquals(SeamAmbiguity.Why.CONTAINER_BOTH_SIDES, decision.why)
        assertEquals(6, decision.count, "the count is the half that could be read")
        assertNotNull(decision.extent, "and the canvas covers both halves")
    }

    @Test
    fun aContainerStoppingAFewRowsShortOfTheJoinIsStillCut() {
        // The trace follows the ink and stops three rows inside the page's edge: an ordinary trace, not a whole balloon.
        val above = balloon(40, 186, 110, 197, container = IntRect(30, 170, 120, 197), letters = 5)
        val below = balloon(40, 0, 110, 30, container = IntRect(30, 0, 120, 30), letters = 5)
        val decision = SeamAmbiguity.decide(work(), listOf(above), listOf(below), sfxTranslated = false)
        assertTrue(decision.cut, "three rows short is still a balloon the join cut: ${decision.why}")
    }

    /**
     * The extent reaches the join itself, even when the trace stopped a few rows short of the page's edge.
     *
     * The canvas is joined on the extent, so an extent that stops short loses the rows between the two halves: the cut
     * would fall a few rows away from the join on both pages, which is a hairline of source lettering at the bottom of one
     * and the top of the other.
     */
    @Test
    fun theExtentReachesTheJoinEvenWhenTheTraceStopsShort() {
        val above = balloon(40, 186, 110, 197, container = IntRect(30, 170, 120, 197), letters = 5)
        val below = balloon(40, 5, 110, 30, container = IntRect(30, 5, 120, 30), letters = 5)
        val decision = SeamAmbiguity.decide(work(), listOf(above), listOf(below), sfxTranslated = false)
        assertTrue(decision.cut, "a trace four rows short is still a balloon the join cut: ${decision.why}")
        val extent = decision.extent!!
        assertEquals(200, extent.above.bottom, "the upper half reaches the join")
        assertEquals(0, extent.below.top, "and the lower half starts on it")
        assertEquals(60, extent.rows, "so no row falls between them")
    }

    /**
     * The art's step is the general short-text rule: three letters are a line, two are a mark.
     *
     * Marwan's call on 1 January: a line the page's own bubbles would be asked about is a line the join may be a cut of,
     * so the number here is the general rule's three and not a floor of its own.
     */
    @Test
    fun letteringOnTheArtIsHeldToThreeLetters() {
        val two = SeamAmbiguity.decide(
            work(),
            listOf(box(300, 186, 660, 200, letters = 2)),
            listOf(box(300, 0, 660, 14, letters = 2)),
            sfxTranslated = false,
        )
        assertFalse(two.cut, "two letters on the art is not a word")
        val three = SeamAmbiguity.decide(
            work(),
            listOf(box(300, 186, 660, 200, letters = 3)),
            listOf(box(300, 0, 660, 14, letters = 1)),
            sfxTranslated = false,
        )
        assertTrue(three.cut, "three letters is")
        assertEquals(3, three.count, "and the count is the larger half's")
    }

    @Test
    fun lettersAreLettersAndDigitsOnly() {
        assertEquals(7, SeamAmbiguity.lettersIn("CAPTAIN..."))
        assertEquals(1, SeamAmbiguity.lettersIn("P!"))
        assertEquals(0, SeamAmbiguity.lettersIn("?! …"))
        assertEquals(3, SeamAmbiguity.lettersIn("はいか"))
    }
}
