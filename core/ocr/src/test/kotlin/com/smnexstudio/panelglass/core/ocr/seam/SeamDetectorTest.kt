package com.smnexstudio.panelglass.core.ocr.seam

import android.graphics.BitmapFactory
import com.smnexstudio.panelglass.core.model.IntRect
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The box that holds every crossing: what a line detector answers for one line of lettering. */
private fun union(crossings: List<SeamCrossing>): IntRect = IntRect(
    crossings.minOf { it.rect.left },
    crossings.minOf { it.rect.top },
    crossings.maxOf { it.rect.right },
    crossings.maxOf { it.rect.bottom },
)

/** One line across all the crossing ink, and nothing when there is none. */
private val oneLine = SeamLineMapper { crossings ->
    if (crossings.isEmpty()) emptyList() else listOf(SeamTextLine(union(crossings)))
}

/** Two lines, split at the middle of the crossing ink: the bail-out case. */
private val twoLines = SeamLineMapper { crossings ->
    if (crossings.isEmpty()) {
        emptyList()
    } else {
        val box = union(crossings)
        val mid = (box.left + box.right) / 2
        listOf(
            SeamTextLine(IntRect(box.left, box.top, mid, box.bottom)),
            SeamTextLine(IntRect(mid, box.top, box.right, box.bottom)),
        )
    }
}

/**
 * The seam detector's three conditions, on strips drawn here so the rules are pinned without any page.
 *
 * Each test is one decision the module has to make: one line cut by the boundary is one seam, two lines are the bail-out,
 * a mark that stops short is nothing, art that belongs to no line is left with the page, widths that cannot be one page
 * are skipped, and an unset config decides nothing at all.
 *
 * The marks are two rows thick on purpose: the mask marks a stroke's edge, so a wide solid block is hollow in the middle
 * and is not what a stroke looks like. A two-row stroke at the boundary is the same shape the detector sees where a seam
 * cuts a letter's horizontal stroke.
 */
class SeamDetectorTest {

    private val config = SeamConfig.PROVISIONAL

    private fun strip(width: Int = 200, height: Int = 64, fill: Int = 250): IntArray = IntArray(width * height) { fill }

    /** A dark stroke on [rows] between [from] and [to], in the strip's own rows. */
    private fun IntArray.stroke(width: Int, rows: IntRange, from: Int, to: Int) {
        for (y in rows) for (x in from until to) this[y * width + x] = 10
    }

    /** A stroke cut by the boundary: two rows above it at [from]..[to], two rows below it in the same columns. */
    private fun crossingPair(w: Int, from: Int, to: Int): Pair<EdgeImage, EdgeImage> {
        val above = strip(w).also { it.stroke(w, 62..63, from, to) }
        val below = strip(w).also { it.stroke(w, 0..1, from, to) }
        return EdgeImage(w, 64, above) to EdgeImage(w, 64, below)
    }

    @Test
    fun oneLineCutByTheBoundaryIsOneCut() {
        val (above, below) = crossingPair(200, 90, 120)
        val line = SeamTextLine(IntRect(85, 60, 125, 70))
        val verdict = SeamDetector.compare(above, below, config) { listOf(line) }
        assertEquals(SeamVerdict.Kind.CUT, verdict.kind, "one line cut by the boundary: ${verdict.reason}")
        assertEquals(listOf(line.rect), verdict.crossings, "the box carried is the line, not the glyph component")
        assertTrue(verdict.crossings.single().top <= 63 && verdict.crossings.single().bottom >= 64)
    }

    /**
     * One line made of several glyph components is still one element.
     *
     * The detector answers in lines, so three strokes cut by the same seam are one thing to carry, not three.
     */
    @Test
    fun oneLineOverSeveralGlyphComponentsIsOneElement() {
        val w = 200
        val above = strip(w).also {
            it.stroke(w, 62..63, 40, 50)
            it.stroke(w, 62..63, 60, 70)
            it.stroke(w, 62..63, 80, 90)
        }
        val below = strip(w).also {
            it.stroke(w, 0..1, 40, 50)
            it.stroke(w, 0..1, 60, 70)
            it.stroke(w, 0..1, 80, 90)
        }
        val line = SeamTextLine(IntRect(35, 60, 95, 70))
        val verdict = SeamDetector.compare(EdgeImage(w, 64, above), EdgeImage(w, 64, below), config) { listOf(line) }
        assertEquals(SeamVerdict.Kind.CUT, verdict.kind, "three glyphs under one line: ${verdict.crossings}")
        assertEquals(listOf(line.rect), verdict.crossings)
    }

    /** Two lines cut by the same seam are the bail-out, and both come back. */
    @Test
    fun twoLinesCutByTheBoundaryAreAmbiguousAndBothAreReturned() {
        val w = 200
        val above = strip(w).also {
            it.stroke(w, 62..63, 40, 60)
            it.stroke(w, 62..63, 140, 160)
        }
        val below = strip(w).also {
            it.stroke(w, 0..1, 40, 60)
            it.stroke(w, 0..1, 140, 160)
        }
        val verdict = SeamDetector.compare(EdgeImage(w, 64, above), EdgeImage(w, 64, below), config, lines = twoLines)
        assertEquals(SeamVerdict.Kind.AMBIGUOUS, verdict.kind, "two lines over one seam: ${verdict.crossings}")
        assertEquals(2, verdict.crossings.size, "both lines are reported: ${verdict.crossings}")
        assertTrue(verdict.isCut)
    }

    /**
     * The crossing-line count alone decides the verdict, with the same pixels.
     *
     * Three strokes cross the boundary. One line over all of them is a cut, two lines are the bail-out, and no line at
     * all leaves the seam to the page: art crossing the seam is not a reason to carry anything.
     */
    @Test
    fun theCrossingLineCountDecidesCutOrAmbiguous() {
        val w = 200
        val above = strip(w).also {
            it.stroke(w, 62..63, 40, 60)
            it.stroke(w, 62..63, 90, 110)
            it.stroke(w, 62..63, 140, 160)
        }
        val below = strip(w).also {
            it.stroke(w, 0..1, 40, 60)
            it.stroke(w, 0..1, 90, 110)
            it.stroke(w, 0..1, 140, 160)
        }
        val top = EdgeImage(w, 64, above)
        val bottom = EdgeImage(w, 64, below)

        val one = SeamDetector.compare(top, bottom, config, lines = oneLine)
        assertEquals(SeamVerdict.Kind.CUT, one.kind, "one line over three marks: ${one.crossings}")
        assertEquals(1, one.crossings.size)

        val two = SeamDetector.compare(top, bottom, config, lines = twoLines)
        assertEquals(SeamVerdict.Kind.AMBIGUOUS, two.kind, "two lines: ${two.crossings}")
        assertEquals(2, two.crossings.size)

        val none = SeamDetector.compare(top, bottom, config, lines = SeamLineMapper.NONE)
        assertEquals(SeamVerdict.Kind.CUT, none.kind, "art crossing is still a seam: ${none.reason}")
        assertTrue(none.crossings.isEmpty(), "no line is carried for art")
        assertTrue(none.reason.orEmpty().contains("art only"), none.reason)
    }

    /**
     * A large dark region still counts as content at its edge.
     *
     * The local background alone sees nothing inside a big dark panel - every pixel looks like its neighbourhood - and
     * that is what made five of the six misses in the 140-boundary validation. The page's own background is the second
     * test, so a panel counts at the edge; a blank page still has no ink under either.
     */
    @Test
    fun aLargeDarkRegionStillCarriesInkAtItsEdge() {
        val w = 200
        val above = strip(w).also { for (y in 40..63) for (x in 0 until w) it[y * w + x] = 10 }
        val below = strip(w).also { for (y in 0..9) for (x in 0 until w) it[y * w + x] = 10 }
        val band = SeamDetector.bandOf(EdgeImage(w, 64, above), EdgeImage(w, 64, below), config)
        val inkAbove = band.ink(63)
        val inkBelow = band.ink(64)
        assertNotNull(inkAbove, "the dark panel is ink at the boundary row")
        assertNotNull(inkBelow, "the dark panel is ink at the boundary row below")
        assertTrue(inkAbove!!.count >= config.minInkPx, "ink above: $inkAbove")
        assertTrue(inkBelow!!.count >= config.minInkPx, "ink below: $inkBelow")
        assertEquals(0, inkAbove.first)
        assertEquals(w - 1, inkAbove.last)
    }

    /** A box taller than the compute guard leaves the boundary alone, and says so. */
    @Test
    fun aLineTallerThanTheComputeGuardLeavesTheBoundaryAlone() {
        val (above, below) = crossingPair(200, 90, 120)
        val tall = SeamTextLine(IntRect(85, -500, 125, 900))
        val verdict = SeamDetector.compare(above, below, config, pageHeight = 1600) { listOf(tall) }
        assertEquals(SeamVerdict.Kind.CLEAN, verdict.kind, "a 1400px box over a 1600px page is not an element")
        assertTrue(verdict.reason.orEmpty().contains("compute guard"), verdict.reason)

        val ordinary = SeamTextLine(IntRect(85, 60, 125, 70))
        val cut = SeamDetector.compare(above, below, config, pageHeight = 1600) { listOf(ordinary) }
        assertEquals(SeamVerdict.Kind.CUT, cut.kind, "an ordinary line is not touched by the guard")
    }

    /** The bail-out names the lines it found, so the boundary can be found again. */
    @Test
    fun theBailOutNamesItsLines() {
        val w = 200
        val above = strip(w).also {
            it.stroke(w, 62..63, 40, 60)
            it.stroke(w, 62..63, 140, 160)
        }
        val below = strip(w).also {
            it.stroke(w, 0..1, 40, 60)
            it.stroke(w, 0..1, 140, 160)
        }
        val verdict = SeamDetector.compare(EdgeImage(w, 64, above), EdgeImage(w, 64, below), config, lines = twoLines)
        assertEquals(SeamVerdict.Kind.AMBIGUOUS, verdict.kind)
        assertTrue(verdict.reason.orEmpty().contains("2 lines cross the seam"), verdict.reason)
    }

    /** The scanner names the boundary on the bail-out, so a log line can be traced back to two pages. */
    @Test
    fun theScannerNamesTheBoundaryOnTheBailOut() {
        val pages = listOf(
            SeamPage(File("/tmp/378-bottom.jpg"), 200, 1000, "378-bottom"),
            SeamPage(File("/tmp/379-top.jpg"), 200, 1000, "379-top"),
        )
        val scanner = SeamScanner(config, lines = twoLines) { _, fromBottom, _ ->
            val markRows = if (fromBottom) 60..63 else 0..3
            EdgeImage(200, 64, strip(200).also { it.stroke(200, markRows, 90, 120) })
        }
        val seams = scanner.scan(pages)
        assertEquals(1, seams.size)
        assertEquals(SeamVerdict.Kind.AMBIGUOUS, seams.single().verdict.kind)
        assertTrue(seams.single().verdict.reason.orEmpty().contains("378-bottom -> 379-top"), seams.single().verdict.reason)
    }

    /** A mark that stops above the boundary is that page's own: nothing crosses. */
    @Test
    fun aMarkThatStopsShortOfTheBoundaryIsClean() {
        val w = 200
        val above = strip(w).also { it.stroke(w, 55..56, 90, 120) }
        val below = strip(w)
        val verdict = SeamDetector.compare(EdgeImage(w, 64, above), EdgeImage(w, 64, below), config, lines = oneLine)
        assertEquals(SeamVerdict.Kind.CLEAN, verdict.kind)
        assertTrue(verdict.crossings.isEmpty())
    }

    /** Two pages of different widths cannot be two slices of one page. */
    @Test
    fun widthsThatCannotBeOnePageAreSkipped() {
        val above = EdgeImage(200, 64, strip(200))
        val below = EdgeImage(198, 64, strip(198))
        val verdict = SeamDetector.compare(above, below, config, lines = oneLine)
        assertEquals(SeamVerdict.Kind.SKIPPED, verdict.kind)
        assertTrue(verdict.reason.orEmpty().contains("widths differ"), verdict.reason)
    }

    /** Until the thresholds are real, nothing is decided: the app's behaviour does not change. */
    @Test
    fun unsetThresholdsDecideNothing() {
        val (above, below) = crossingPair(200, 90, 120)
        val verdict = SeamDetector.compare(above, below, SeamConfig.UNSET, lines = oneLine)
        assertEquals(SeamVerdict.Kind.SKIPPED, verdict.kind)
        assertTrue(verdict.reason.orEmpty().contains("thresholds unset"), verdict.reason)
    }

    /**
     * The scan holds one strip per page and pairs the pages in their own order.
     *
     * The reader handed to the scanner is counted: every page is read once at its bottom edge and once at its top edge,
     * and no page is read twice - which is what keeps a chapter's masks out of memory.
     */
    @Test
    fun theScanPairsPagesInOrderAndReadsEachEdgeOnce() {
        val w = 200
        val pages = (1..4).map { SeamPage(File("/tmp/page-$it.jpg"), w, 1000, "p$it") }
        val reads = ArrayList<String>()
        val scanner = SeamScanner(config, lines = oneLine) { page, fromBottom, rows ->
            reads += "${page.label}:${if (fromBottom) "bottom" else "top"}:$rows"
            // A stroke crosses every boundary: each bottom strip carries it at its last rows, each top at its first.
            val markRows = if (fromBottom) 60..63 else 0..3
            EdgeImage(w, 64, strip(w).also { it.stroke(w, markRows, 90, 120) })
        }
        val seams = scanner.scan(pages)
        assertEquals(3, seams.size, "one seam between each pair of four pages")
        assertEquals(listOf("p1", "p2", "p3"), seams.map { it.above.label })
        assertEquals(listOf("p2", "p3", "p4"), seams.map { it.below.label })
        // Four pages: three top reads (the first page has nothing above it) and four bottom reads, plus the pre-checks.
        assertEquals(3, reads.count { it.contains(":top:") })
        assertEquals(4, reads.count { it.contains(":bottom:${config.stripRows}") })
    }

    /** An unset config scans nothing at all, so the app pays nothing while the thresholds are pending. */
    @Test
    fun anUnsetConfigScansNothing() {
        var read = 0
        val scanner = SeamScanner(SeamConfig.UNSET) { _, _, _ ->
            read++
            null
        }
        val seams = scanner.scan(listOf(SeamPage(File("/tmp/a.jpg"), 200, 1000), SeamPage(File("/tmp/b.jpg"), 200, 1000)))
        assertTrue(seams.isEmpty())
        assertEquals(0, read, "nothing was read")
    }
}

/**
 * The detector against the pages he sent: three pairs cut through bubble lettering, two through sound-effect art, the
 * blank pair that must never be flagged, and a page whose bottom edge is blank.
 *
 * The strips committed beside this test are the rows the detector reads - 64 at each edge of each page - so the fixture
 * is what the module actually looks at and not the whole page. The line mapper here is a stub: it answers with one line
 * over the crossing ink, which is what a line detector says about one line of lettering, and with two lines when the
 * test splits it. Step C replaces it with the app's text detector. The numbers printed here are the measurement Step B
 * replaces the provisional thresholds with.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class SeamFixtureTest {

    private val config = SeamConfig.PROVISIONAL

    private fun strip(name: String): EdgeImage {
        val stream = requireNotNull(javaClass.getResourceAsStream("/seam/$name.jpg")) { "missing fixture /seam/$name.jpg" }
        val bitmap = stream.use { BitmapFactory.decodeStream(it) }
        assertNotNull(bitmap, "the fixture /seam/$name.jpg did not decode")
        return toEdge(bitmap!!)
    }

    /** Compares one pair and reports what it measured, with the line stub and with no lines at all. */
    private fun compare(above: String, below: String): SeamVerdict {
        val started = System.currentTimeMillis()
        val verdict = SeamDetector.compare(strip(above), strip(below), config, lines = oneLine)
        val elapsed = System.currentTimeMillis() - started
        val art = SeamDetector.compare(strip(above), strip(below), config, lines = SeamLineMapper.NONE)
        println("seam $above -> $below: ${verdict.kind} ${elapsed}ms lines=${verdict.crossings} no-line=${art.kind}")
        // The same pixels, only the lines changed: with no line the crossing ink is art, which is still a seam but
        // carries no text element.
        if (art.kind != SeamVerdict.Kind.CLEAN) {
            assertEquals(SeamVerdict.Kind.CUT, art.kind, "art only is still a seam: $above -> $below")
            assertTrue(art.crossings.isEmpty(), "art carries no line: $above -> $below")
        }
        return verdict
    }

    /** 035 to 036: the bubble's next line is cut across the boundary. */
    @Test
    fun aBubbleCutAcrossTheSeamIsFlagged() {
        val verdict = compare("035-bottom", "036-top")
        assertEquals(SeamVerdict.Kind.CUT, verdict.kind, "035-036 is cut in his pages: $verdict")
        assertEquals(1, verdict.crossings.size)
    }

    /** 036 to 037: the same bubble, one line lower. */
    @Test
    fun theNextBubbleLineCutAcrossTheSeamIsFlagged() {
        val verdict = compare("036-bottom", "037-top")
        assertEquals(SeamVerdict.Kind.CUT, verdict.kind, "036-037 is cut in his pages: $verdict")
    }

    /** 017 to 018: sound-effect lettering cut across the boundary. */
    @Test
    fun aSoundEffectCutAcrossTheSeamIsFlagged() {
        val verdict = compare("017-bottom", "018-top")
        assertEquals(SeamVerdict.Kind.CUT, verdict.kind, "017-018 is cut in his pages: $verdict")
    }

    /** 018 to 019: the same sound effect, one step lower. */
    @Test
    fun theNextSoundEffectCutAcrossTheSeamIsFlagged() {
        val verdict = compare("018-bottom", "019-top")
        assertEquals(SeamVerdict.Kind.CUT, verdict.kind, "018-019 is cut in his pages: $verdict")
    }

    /** Two lines over the same seam are the bail-out, not a cut. */
    @Test
    fun twoLinesOverOneSeamBailOut() {
        val verdict = SeamDetector.compare(strip("035-bottom"), strip("036-top"), config, lines = twoLines)
        println("seam 035-bottom -> 036-top with two lines: ${verdict.kind} ${verdict.crossings}")
        assertEquals(SeamVerdict.Kind.AMBIGUOUS, verdict.kind, "two lines over one seam: ${verdict.crossings}")
        assertEquals(2, verdict.crossings.size)
    }

    /** 019 to 020: the negative case. Both edges are blank, and it must never be flagged. */
    @Test
    fun theBlankPairIsNeverFlagged() {
        val verdict = compare("019-bottom", "020-top")
        assertEquals(SeamVerdict.Kind.CLEAN, verdict.kind, "019-020 is not a seam: $verdict")
        assertTrue(verdict.crossings.isEmpty())
    }

    /** 037's own bottom edge is blank: paired with a page that has ink at its top, it still decides nothing. */
    @Test
    fun theBottomEdgeOfTheLastBubblePageIsNotASeam() {
        val verdict = compare("037-bottom", "035-top")
        assertEquals(SeamVerdict.Kind.CLEAN, verdict.kind, "037's bottom edge is blank: $verdict")
    }
}
