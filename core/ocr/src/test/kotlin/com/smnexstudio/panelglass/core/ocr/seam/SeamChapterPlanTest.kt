package com.smnexstudio.panelglass.core.ocr.seam

import com.smnexstudio.panelglass.core.model.IntRect
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * The scan finds a seam; the plan says which page carries it and which page gives up which rows. This is the join between
 * the two walks - the scan's over the files and the translation's over the chapter - so it is checked on its own.
 */
class SeamChapterPlanTest {

    private val width = 800
    private val height = 1000
    private val strip = 64

    private fun page(n: Int) = SeamPage(File("/tmp/ch/$n.png"), width, height, "%03d".format(n))

    private fun hit(above: SeamPage, below: SeamPage, unit: SeamUnit?): Pair<SeamCandidate, SeamOwnershipResult> {
        val verdict = SeamVerdict(SeamVerdict.Kind.CUT)
        return SeamCandidate(above, below, verdict) to SeamOwnershipResult(unit, if (unit == null) "art" else "line_box")
    }

    private fun unitOn(above: SeamPage, below: SeamPage, box: IntRect) = SeamUnit(above, below, box, SeamUnitSource.LINE_BOX)

    /**
     * The element's extent keeps the band as wide as the page and puts the unit's box on the element's own columns.
     *
     * A band narrower than the canvas is two different rectangles - the crop and the split compare them and throw on a
     * real page - and a box at the band's left edge would letter and clean at the page's left edge instead of where the
     * element is.
     */
    @Test
    fun theExtentKeepsThePagesWidthAndMovesTheBox() {
        val a = SeamPage(java.io.File("/tmp/a.png"), 940, 1733, "a")
        val b = SeamPage(java.io.File("/tmp/b.png"), 940, 1733, "b")
        val plan = planChapterSeams(
            listOf(hit(a, b, unitOn(a, b, IntRect(300, 1, 660, 126)))),
            { 0 },
            stripRows = 64,
            marginPx = 4,
        )
        plan.recordExtent(
            0,
            SeamAmbiguity.Extent(IntRect(300, 1600, 660, 1733), IntRect(300, 0, 660, 120)),
        )
        val work = plan.workFor(0).single()
        assertEquals(940, work.band.width, "the band is the page's width")
        assertEquals(253, work.band.rows, "and the element's rows end to end")
        assertEquals(1733, work.band.abovePageHeight)
        assertEquals(IntRect(300, 0, 660, 253), work.tight, "the box is the element's own columns")
    }

    /**
     * The box the plan gives a unit is the box [unitGeometryOf] gives for the same hit, to the pixel.
     *
     * The plan and the ignore's match both ask this arithmetic: the plan builds the unit's box, and the match builds it
     * again to compare a stored answer against the join a re-read found. Two copies is how an answer stops matching the
     * join it was given on, so the two are one function and this holds them together.
     */
    @Test
    fun theUnitsBoxIsTheOneTheGeometryGives() {
        val a = SeamPage(java.io.File("/tmp/a.png"), 940, 1733, "a")
        val b = SeamPage(java.io.File("/tmp/b.png"), 800, 1700, "b")
        val line = IntRect(300, 60, 660, 70)
        val plan = planChapterSeams(
            listOf(hit(a, b, unitOn(a, b, line))),
            { 0 },
            stripRows = 64,
            marginPx = 4,
        )

        val work = plan.workFor(0).single()
        val geometry = unitGeometryOf(940, 1733, 800, 1700, line, 64, 4)

        assertEquals(geometry!!.band, work.band, "the plan's band is the geometry's")
        assertEquals(geometry.tight, work.tight, "and so is the box the ignore is matched by")
        assertEquals(800, work.band.width, "the narrower page's columns, which is what the join is cut on")
    }

    /**
     * Where the band sits on a page: centred, so a page a little wider than its neighbour does not shift the element.
     *
     * This is the rule the export, the unit's picture and the review screen all place the band by, and it is the one
     * SeamCanvas.join cut the two pages with. A page as wide as the band moves by nothing, which is every pair of equal
     * pages - which is why a shift on the wider one went unnoticed until a chapter of two widths was tried.
     */
    @Test
    fun theBandSitsCentredInTheWiderPage() {
        assertEquals(0, bandLeftOn(800, 800), "a page as wide as the band moves by nothing")
        assertEquals(70, bandLeftOn(940, 800), "a 940 page joined to an 800 band is seventy columns in")
        assertEquals(0, bandLeftOn(800, 940), "a page narrower than the band has nothing to shift: the band is never wider")
    }

    /** A page with no rows or no columns gives no band, so no unit: the match and the plan agree on that too. */
    @Test
    fun aPageWithNothingToGiveHasNoGeometry() {
        assertNull(unitGeometryOf(940, 0, 800, 1700, IntRect(0, 0, 10, 10), 64, 4), "no rows above")
        assertNull(unitGeometryOf(0, 1733, 800, 1700, IntRect(0, 0, 10, 10), 64, 4), "no columns")
        assertNull(unitGeometryOf(940, 1733, 800, 1700, IntRect(0, 0, 10, 10), 0, 4), "no strip")
    }

    @Test
    fun thePageAboveCarriesTheUnitAndBothPagesGiveUpTheirHalf() {
        val a = page(1)
        val b = page(2)
        // The element crosses the seam: band rows 60..70 of a 128 row band whose seam row is 64.
        val unit = unitOn(a, b, IntRect(100, 60, 300, 70))
        val plan = planChapterSeams(
            listOf(hit(a, b, unit)),
            pageIndex = { p -> when (p) { a -> 0; b -> 1; else -> null } },
            stripRows = strip,
            marginPx = 4,
        )

        val work = plan.workFor(0).single()
        assertEquals(unit, work.unit, "the host page is the one above the join")
        assertEquals(128, work.band.rows)
        assertEquals(64, work.band.seamRowInBand)
        assertEquals(1000, work.band.abovePageHeight)
        assertEquals(IntRect(96, 56, 304, 74), work.tight, "the crop is the element plus its margin")
        assertTrue(plan.workFor(1).isEmpty(), "the page below carries nothing")

        // The upper page ignores its own last rows; the lower page ignores the rows at its top.
        assertEquals(listOf(IntRect(100, 996, 300, 1000)), plan.ignoreFor(0))
        assertEquals(listOf(IntRect(100, 0, 300, 6)), plan.ignoreFor(1))
    }

    @Test
    fun aBoundaryWithNoUnitIsNotInThePlan() {
        val a = page(1)
        val b = page(2)
        val plan = planChapterSeams(
            listOf(hit(a, b, null)),
            pageIndex = { p -> when (p) { a -> 0; b -> 1; else -> null } },
            stripRows = strip,
            marginPx = 4,
        )
        assertTrue(plan.isEmpty, "art owns nothing, so nothing rides and no page changes")
        assertEquals(emptyList<IntRect>(), plan.ignoreFor(0))
        assertTrue(plan.workFor(0).isEmpty())
    }

    @Test
    fun aPageTheChapterNoLongerHoldsIsSkipped() {
        val a = page(1)
        val gone = page(2)
        val plan = planChapterSeams(
            listOf(hit(a, gone, unitOn(a, gone, IntRect(100, 60, 300, 70)))),
            pageIndex = { p -> if (p === a) 0 else null },
            stripRows = strip,
            marginPx = 4,
        )
        assertTrue(plan.isEmpty)
    }

    @Test
    fun onePageCanGiveUpTwoHalvesAndCarryOneUnit() {
        val a = page(1)
        val b = page(2)
        val c = page(3)
        val plan = planChapterSeams(
            listOf(
                hit(a, b, unitOn(a, b, IntRect(100, 60, 300, 70))),
                hit(b, c, unitOn(b, c, IntRect(400, 40, 600, 66))),
            ),
            pageIndex = { p -> when (p) { a -> 0; b -> 1; c -> 2; else -> null } },
            stripRows = strip,
            marginPx = 4,
        )
        // Page 1 carries the second unit and gives up the bottom half of the first one as well.
        assertEquals(2, plan.ignoreFor(1).size)
        assertEquals(listOf(IntRect(100, 0, 300, 6), IntRect(400, 976, 600, 1000)), plan.ignoreFor(1))
        assertEquals(400, plan.workFor(1).single().unit.line.left)
        assertEquals(listOf(IntRect(400, 0, 600, 2)), plan.ignoreFor(2))
    }

    @Test
    fun aStripTallerThanThePageIsClampedToIt() {
        val shortPage = SeamPage(File("/tmp/ch/short.png"), width, 40, "short")
        val next = page(2)
        val plan = planChapterSeams(
            listOf(hit(shortPage, next, unitOn(shortPage, next, IntRect(100, 30, 300, 36)))),
            pageIndex = { p -> when (p) { shortPage -> 0; next -> 1; else -> null } },
            stripRows = strip,
            marginPx = 2,
        )
        val band = plan.workFor(0).single().band
        assertEquals(40, band.seamRowInBand, "the upper half cannot be taller than its page")
        assertEquals(104, band.rows)
        assertEquals(0, band.aboveBandTop, "a page no taller than the strip starts its band at its own row 0")
    }

    @Test
    fun noStripMeansNoPlan() {
        val a = page(1)
        val b = page(2)
        assertTrue(
            planChapterSeams(listOf(hit(a, b, unitOn(a, b, IntRect(100, 60, 300, 70)))), { 0 }, stripRows = 0, marginPx = 4).isEmpty,
        )
    }

    /**
     * The verdict on an ambiguous boundary is recorded once, and only for a boundary that has one to record.
     *
     * It is asked after the read pass, when both pages' balloons are known, so the plan is the place the answer waits
     * between the pass that knows it and the page request that uses it.
     */
    @Test
    fun theVerdictIsKeptForEveryBoundary() {
        val a = page(1)
        val b = page(2)
        val plan = planChapterSeams(
            listOf(hit(a, b, unitOn(a, b, IntRect(100, 60, 300, 70)))),
            pageIndex = { p -> when (p) { a -> 0; b -> 1; else -> null } },
            stripRows = strip,
            marginPx = 4,
        )
        assertNull(plan.judgedCut(0), "nothing has answered this boundary yet")
        assertTrue(plan.unjudged().isEmpty(), "a boundary with one crossing is not ambiguous: nothing is left to answer")
        plan.judge(0, cut = true)
        assertEquals(true, plan.judgedCut(0), "a boundary with one crossing is answered too: the answer says what holds its ink")
        assertTrue(plan.unjudged().isEmpty(), "and answering it leaves nothing unanswered")
    }

    /**
     * The verdict keeps the numbers it was made on, so the row that reports it can say why.
     *
     * A row that carried only "CLEAN" would let a later change to the rule pass unnoticed: the record is what a person
     * reads to see whether the boundary was skipped for its length, its kind, or because the run does not process it.
     */
    @Test
    fun theVerdictKeepsTheNumbersItWasMadeOn() {
        val a = page(1)
        val b = page(2)
        val ambiguous = SeamCandidate(a, b, SeamVerdict(SeamVerdict.Kind.AMBIGUOUS)) to SeamOwnershipResult(
            unitOn(a, b, IntRect(100, 60, 300, 70)), "line_box",
        )
        val plan = planChapterSeams(
            listOf(ambiguous),
            pageIndex = { p -> when (p) { a -> 0; b -> 1; else -> null } },
            stripRows = strip,
            marginPx = 4,
        )
        assertTrue(plan.judgedRecord(0).isEmpty(), "nothing recorded before the verdict")
        plan.judge(0, cut = false, record = "policy=LENGTH_SKIP count=2 regions=1 crossings=3 height=0.42")
        assertEquals(
            "policy=LENGTH_SKIP count=2 regions=1 crossings=3 height=0.42",
            plan.judgedRecord(0),
            "the record travels with the verdict",
        )
        assertEquals(false, plan.judgedCut(0), "and so does the verdict")
    }

    @Test
    fun anAmbiguousBoundaryIsAnsweredOnceAndListedUntilThen() {
        val a = page(1)
        val b = page(2)
        val ambiguous = SeamCandidate(a, b, SeamVerdict(SeamVerdict.Kind.AMBIGUOUS)) to SeamOwnershipResult(
            unitOn(a, b, IntRect(100, 60, 300, 70)), "line_box",
        )
        val plan = planChapterSeams(
            listOf(ambiguous),
            pageIndex = { p -> when (p) { a -> 0; b -> 1; else -> null } },
            stripRows = strip,
            marginPx = 4,
        )
        assertTrue(plan.workFor(0).single().ambiguous, "the boundary carries more than one crossing")
        assertEquals(listOf(0), plan.unjudged(), "and it is unanswered until the page below has been read")
        plan.judge(0, cut = false)
        assertEquals(false, plan.judgedCut(0))
        assertFalse(0 in plan.unjudged(), "an answered boundary is not listed again")
    }
}
