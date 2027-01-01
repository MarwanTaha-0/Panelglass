package com.smnexstudio.panelglass.core.ocr.seam

import com.smnexstudio.panelglass.core.model.IntRect
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/** A line of ordinary dialogue: long enough that the read pass' floor never comes into it. */
private const val LONG = "こんにちは世界"

/**
 * The ownership pass: which detected seams own a unit of their own.
 *
 * The seams here are drawn and the text source is a stub, so each test is one rule and nothing else: a line whose ink
 * crosses the seam owns it, a seam with no line owns nothing, two lines split by the row own it, a tail under a box that
 * stops short owns nothing, and sound effects are carried only when the setting says so and the missed-text pass found
 * them.
 */
class SeamOwnershipTest {

    private val seam = SeamConfig.PROVISIONAL
    private val own = SeamOwnershipConfig.PROVISIONAL

    private fun strip(width: Int = 200, height: Int = 64, fill: Int = 250): IntArray = IntArray(width * height) { fill }

    private fun IntArray.stroke(width: Int, rows: IntRange, from: Int, to: Int, value: Int = 10) {
        for (y in rows) for (x in from until to) this[y * width + x] = value
    }

    /** A pair where a stroke crosses the boundary, and the verdict the detector gives it. */
    private fun crossingSeam(from: Int = 90, to: Int = 120): Triple<EdgeImage, EdgeImage, SeamCandidate> {
        val w = 200
        val above = EdgeImage(w, 64, strip(w).also { it.stroke(w, 62..63, from, to) })
        val below = EdgeImage(w, 64, strip(w).also { it.stroke(w, 0..1, from, to) })
        val verdict = SeamDetector.compare(above, below, seam, lines = SeamLineMapper.NONE)
        val pages = SeamPage(File("/tmp/377-072.png"), w, 1000, "072") to SeamPage(File("/tmp/377-073.png"), w, 1000, "073")
        return Triple(above, below, SeamCandidate(pages.first, pages.second, verdict))
    }

    /** A source that reports [lines] and nothing else. */
    private fun source(
        vararg lines: IntRect, missed: List<IntRect> = emptyList(), text: String = LONG,
    ) = object : SeamTextSource {
        override fun lines(above: EdgeImage, below: EdgeImage): List<SeamTextLine> = lines.map { SeamTextLine(it, text) }
        override fun missedLettering(above: EdgeImage, below: EdgeImage): List<SeamTextLine> =
            missed.map { SeamTextLine(it, text) }
    }

    /**
     * A short line still owns the join here: length is weighed where the balloons are known, not at the join.
     *
     * A balloon carries its lettering at any length, so a line of two characters inside one is a unit. The pass that
     * reads the pages refuses a short line no balloon holds, and it is the pass that has the balloons - this one has a
     * strip and the lines on it.
     */
    @Test
    fun aShortLineStillOwnsTheJoinHere() {
        val (above, below, candidate) = crossingSeam()
        val line = IntRect(85, 60, 125, 70)
        val two = SeamOwnership.decide(candidate, above, below, own, source(line, text = "おい！"))
        assertNotNull(two.unit, "two characters is still a unit here: ${two.reason}")
        assertEquals(line, two.unit!!.line)
        assertEquals(false, two.shortLine, two.reason)
        val marks = SeamOwnership.decide(candidate, above, below, own, source(line, text = "……！！……！！"))
        assertNotNull(marks.unit, "marks alone are the balloon's lettering, and the read pass decides: ${marks.reason}")
    }

    /**
     * Lettering on one side of the join only owns nothing, however many lines it is.
     *
     * The exception for a balloon whose lettering stops short of the row is a question about the join: text on each side
     * of it, in the same columns. Read on one side alone it is a page's own balloon the edge ran into, and carrying it
     * would put a canvas around a line that was never cut.
     */
    @Test
    fun letteringOnOneSideOnlyOwnsNothing() {
        val (above, below, candidate) = crossingSeam()
        val result = SeamOwnership.decide(
            candidate, above, below, own,
            source(IntRect(85, 8, 125, 20), IntRect(85, 28, 125, 40)),
        )
        assertNull(result.unit, "two lines above the join and none below are not a join cut in two: ${result.reason}")
        assertTrue(result.reason.startsWith("art:"), result.reason)
    }

    @Test
    fun aLineAcrossTheSeamOwnsIt() {
        val (above, below, candidate) = crossingSeam()
        assertEquals(SeamVerdict.Kind.CUT, candidate.verdict.kind, "the stroke crosses")
        val line = IntRect(85, 60, 125, 70)
        val result = SeamOwnership.decide(candidate, above, below, own, source(line))
        assertNotNull(result.unit, result.reason)
        assertEquals(line, result.unit!!.line)
        assertEquals(SeamUnitSource.LINE_BOX, result.unit!!.source)
        assertEquals("072", result.unit!!.above.label)
        assertEquals("073", result.unit!!.below.label)
    }

    /**
     * The 377 72-73 shape: pale speed lines that cross the join, and no lettering anywhere.
     *
     * The boundary owns nothing. A drawing cut by the join is art, and art belongs to its page: a unit built from ink
     * alone is a canvas around something nobody is going to letter, and on a page of speed lines it is the whole page.
     */
    @Test
    fun aSeamWithNoTextLineOwnsNothing() {
        val w = 200
        val above = EdgeImage(w, 64, strip(w).also { it.stroke(w, 40..63, 60, 80, value = 200) })
        val below = EdgeImage(w, 64, strip(w).also { it.stroke(w, 0..20, 60, 80, value = 200) })
        val verdict = SeamDetector.compare(above, below, seam, lines = SeamLineMapper.NONE)
        assertEquals(SeamVerdict.Kind.CUT, verdict.kind, "the pale streaks do cross: ${verdict.reason}")
        assertTrue(verdict.crossings.isEmpty(), "and they carry no line")
        val pages = SeamPage(File("/tmp/377-072.png"), w, 1000, "072") to SeamPage(File("/tmp/377-073.png"), w, 1000, "073")
        val result = SeamOwnership.decide(SeamCandidate(pages.first, pages.second, verdict), above, below, own, source())
        assertNull(result.unit, "ink alone is art, and art belongs to its page: ${result.reason}")
        assertTrue(result.reason.startsWith("art:"), "and the answer says so: ${result.reason}")
    }

    /**
     * A boundary the ink called clean, but whose text is cut across the join, owns the pair once it is handed over.
     *
     * This is the second witness the scanner asks for: the detector answers on shape alone, and a bubble with a thin
     * outline and a light fill can read clean while its line is cut in two. The verdict that reaches this answer carries
     * no crossing components - there was no ink to carry - so the unit is the two halves' own box, which is the whole
     * bubble across the join.
     */
    @Test
    fun aCleanBoundaryWithSplitTextOwnsThePair() {
        val (above, below, candidate) = crossingSeam()
        val byText = SeamCandidate(
            candidate.above, candidate.below,
            SeamVerdict(SeamVerdict.Kind.CUT, reason = "text line across the join"),
        )
        val justAbove = IntRect(80, 50, 130, 62)
        val justBelow = IntRect(80, 66, 130, 78)
        val lines = source(justAbove, justBelow)
        assertTrue(
            SeamOwnership.linesCrossTheJoin(lines.lines(above, below), above.height),
            "the reader's lines are the second witness",
        )
        val result = SeamOwnership.decide(byText, above, below, own, lines)
        assertNotNull(result.unit, result.reason)
        assertEquals(SeamUnitSource.SPLIT_TEXT, result.unit!!.source)
        assertEquals(IntRect(80, 50, 130, 78), result.unit!!.line, "the unit is the whole bubble, not the strip")
    }

    /** And a boundary whose lines are not one line cut in two is left as the ink found it. */
    @Test
    fun aCleanBoundaryWithNoSplitTextOwnsNothing() {
        val (above, below, candidate) = crossingSeam()
        val byText = SeamCandidate(
            candidate.above, candidate.below,
            SeamVerdict(SeamVerdict.Kind.CUT, reason = "text line across the join"),
        )
        val whole = IntRect(80, 30, 130, 40)
        val lines = source(whole)
        assertFalse(
            SeamOwnership.linesCrossTheJoin(lines.lines(above, below), above.height),
            "one line well above the join is not a split",
        )
        val result = SeamOwnership.decide(byText, above, below, own, lines)
        assertNull(result.unit, "nothing to carry: ${result.reason}")
    }

    @Test
    fun twoLinesSplitByTheSeamOwnIt() {
        val (above, below, candidate) = crossingSeam()
        val justAbove = IntRect(80, 50, 130, 62)
        val justBelow = IntRect(80, 66, 130, 78)
        val result = SeamOwnership.decide(candidate, above, below, own, source(justAbove, justBelow))
        assertNotNull(result.unit, result.reason)
        assertEquals(SeamUnitSource.SPLIT_TEXT, result.unit!!.source)
        assertEquals(IntRect(80, 50, 130, 78), result.unit!!.line)
    }

    /**
     * Two complete lines sitting at the two page edges are two lines, not one cut in two.
     *
     * The pair rule asks each box to end or start **on** the seam row and to share most of the narrower line's columns.
     * Asked as "each box is within its margin and they overlap at all", two separate bubbles at the two edges were
     * merged into one unit carrying both texts run together.
     */
    @Test
    fun twoLinesAtTheEdgesAreNotOneLine() {
        val (above, below, candidate) = crossingSeam()
        // Each line stops three rows short of the seam: neither half touches the row the text would have been cut on.
        val upper = IntRect(80, 30, 130, 61)
        val lower = IntRect(80, 67, 130, 98)
        val texts = mapOf(upper to LONG, lower to LONG)
        val source = object : SeamTextSource {
            override fun lines(above: EdgeImage, below: EdgeImage) = texts.map { (rect, text) -> SeamTextLine(rect, text) }

            override fun missedLettering(above: EdgeImage, below: EdgeImage) = emptyList<SeamTextLine>()
        }

        val result = SeamOwnership.decide(candidate, above, below, own, source)

        assertNotEquals(SeamUnitSource.SPLIT_TEXT, result.unit?.source, "two lines were merged: ${result.unit?.line}")
    }

    /**
     * A line whose box spans the join beats a pair whose halves only touch it.
     *
     * A half ending exactly on the seam row used to count as containing it, so the pair sat at distance zero, tied with
     * the line that really does span the join, and won the tie. One box measured across the join is the stronger
     * evidence, and the distance says so now.
     */
    @Test
    fun aLineThatSpansTheJoinBeatsAPairThatOnlyTouchesIt() {
        val (above, below, candidate) = crossingSeam()
        val spanning = IntRect(80, 50, 130, 78)
        val upperHalf = IntRect(140, 50, 190, 64)
        val lowerHalf = IntRect(140, 64, 190, 78)
        val texts = mapOf(spanning to LONG, upperHalf to LONG, lowerHalf to LONG)
        val source = object : SeamTextSource {
            override fun lines(above: EdgeImage, below: EdgeImage) = texts.map { (rect, text) -> SeamTextLine(rect, text) }

            override fun missedLettering(above: EdgeImage, below: EdgeImage) = emptyList<SeamTextLine>()
        }

        val result = SeamOwnership.decide(candidate, above, below, own, source)

        assertEquals(SeamUnitSource.LINE_BOX, result.unit?.source, "the pair won the tie again: ${result.reason}")
        assertEquals(spanning, result.unit!!.line)
    }

    /** Two lines that merely graze each other's columns are two lines, whatever rows they sit on. */
    @Test
    fun twoLinesThatBarelyOverlapAreNotOneLine() {
        val (above, below, candidate) = crossingSeam()
        val upper = IntRect(0, 50, 100, 64)
        val lower = IntRect(90, 64, 190, 78)
        val texts = mapOf(upper to LONG, lower to LONG)
        val source = object : SeamTextSource {
            override fun lines(above: EdgeImage, below: EdgeImage) = texts.map { (rect, text) -> SeamTextLine(rect, text) }

            override fun missedLettering(above: EdgeImage, below: EdgeImage) = emptyList<SeamTextLine>()
        }

        val result = SeamOwnership.decide(candidate, above, below, own, source)

        assertNotEquals(SeamUnitSource.SPLIT_TEXT, result.unit?.source, "a tenth of the narrower line was enough")
    }

    /**
     * A short line does not refuse the boundary while a longer one is beside it.
     *
     * The floor is about the line the unit carries, not about whichever line the source reported first: a marks-only box
     * sitting on the seam refused the whole unit with a full line of text right next to it. The marks' box crosses the
     * row here and still carries nothing, because no ink of it does - a box is not a line.
     */
    @Test
    fun aShortLineDoesNotRefuseALongerOneBesideIt() {
        val (above, below, candidate) = crossingSeam()
        val marks = IntRect(10, 60, 30, 70)
        val line = IntRect(80, 50, 130, 70)
        val texts = mapOf(marks to "!!", line to LONG)
        val source = object : SeamTextSource {
            override fun lines(above: EdgeImage, below: EdgeImage) =
                texts.map { (rect, text) -> SeamTextLine(rect, text) }

            override fun missedLettering(above: EdgeImage, below: EdgeImage) = emptyList<SeamTextLine>()
        }

        val result = SeamOwnership.decide(candidate, above, below, own, source)

        assertEquals(false, result.shortLine, "the short box did not refuse the unit: ${result.reason}")
        assertNotNull(result.unit, "the line beside it carries the join")
        assertEquals(line, result.unit!!.line)
    }

    /**
     * A descender: the box stops well above the seam and the line's ink hangs below it.
     *
     * The line owns the boundary, and the unit's box covers the line and the ink under it - a crop of the text alone
     * would leave the tail outside the picture the unit is cropped from.
     */
    @Test
    fun aTailUnderItsBoxIsCarriedWithTheBox() {
        val (above, below, candidate) = crossingSeam()
        val wellAbove = IntRect(85, 30, 125, 58)
        val result = SeamOwnership.decide(candidate, above, below, own, source(wellAbove))
        val unit = result.unit
        assertNotNull(unit, "the line on the ink owns the boundary: ${result.reason}")
        assertEquals(SeamUnitSource.LINE_BOX, unit!!.source)
        assertEquals(85, unit.line.left)
        assertEquals(125, unit.line.right)
        assertEquals(30, unit.line.top, "the box keeps the line's own top")
        assertTrue(unit.line.bottom >= 64, "and reaches past the seam to the ink: ${unit.line}")
    }

    /**
     * Sound effects are artwork unless they are carried, whatever the missed-text pass found.
     *
     * The join still owns a unit when the setting is off - the crossing itself, with no line - so what the setting
     * decides is the unit's line, not whether there is a unit: with it off nothing the missed-text pass found is
     * carried, and with it on that lettering is.
     */
    @Test
    fun soundEffectsAreArtworkWhenTheyAreNotCarried() {
        val (above, below, candidate) = crossingSeam()
        val missed = listOf(IntRect(85, 60, 125, 70))
        val off = SeamOwnership.decide(candidate, above, below, own, source(missed = missed))
        assertNotEquals(
            SeamUnitSource.MISSED_LETTERING, off.unit?.source,
            "sfx off carries no sound-effect lettering: ${off.reason}",
        )

        val on = SeamOwnership.decide(candidate, above, below, own.copy(sfxUnits = true), source(missed = missed))
        assertNotNull(on.unit, on.reason)
        assertEquals(SeamUnitSource.MISSED_LETTERING, on.unit!!.source)

        val onButNothingFound = SeamOwnership.decide(candidate, above, below, own.copy(sfxUnits = true), source())
        assertNotEquals(
            SeamUnitSource.MISSED_LETTERING, onButNothingFound.unit?.source,
            "never guessed: ${onButNothingFound.reason}",
        )
    }

    /** An unset ownership config owns nothing, the same way an unset detector config decides nothing. */
    @Test
    fun anUnsetConfigOwnsNothing() {
        val (above, below, candidate) = crossingSeam()
        val result = SeamOwnership.decide(candidate, above, below, SeamOwnershipConfig.UNSET, source(IntRect(85, 60, 125, 70)))
        assertNull(result.unit)
        assertTrue(result.reason.contains("unset"), result.reason)
    }
}
