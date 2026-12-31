package com.smnexstudio.panelglass.core.ocr.seam

import com.smnexstudio.panelglass.core.model.IntRect
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/** The box that holds every crossing: what a line detector answers for one line of lettering. */
internal fun union(crossings: List<SeamCrossing>): IntRect = IntRect(
    crossings.minOf { it.rect.left },
    crossings.minOf { it.rect.top },
    crossings.maxOf { it.rect.right },
    crossings.maxOf { it.rect.bottom },
)

/** One line across all the crossing ink, and nothing when there is none. */
internal val oneLine = SeamLineMapper { crossings ->
    if (crossings.isEmpty()) emptyList() else listOf(SeamTextLine(union(crossings), LONG))
}

/** Two lines, split at the middle of the crossing ink: the bail-out case. */
internal val twoLines = SeamLineMapper { crossings ->
    if (crossings.isEmpty()) {
        emptyList()
    } else {
        val box = union(crossings)
        val mid = (box.left + box.right) / 2
        listOf(
            SeamTextLine(IntRect(box.left, box.top, mid, box.bottom), LONG),
            SeamTextLine(IntRect(mid, box.top, box.right, box.bottom), LONG),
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

/** A line long enough to own a unit: the floor is six characters and this is seven. */
private const val LONG = "こんにちは世界"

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
        val line = SeamTextLine(IntRect(85, 60, 125, 70), LONG)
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
        val line = SeamTextLine(IntRect(35, 60, 95, 70), LONG)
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
        assertEquals(2, inkAbove.first, "the span ignores the two outermost ink columns")
        assertEquals(w - 3, inkAbove.last, "the span ignores the two outermost ink columns")
    }

    /** A box taller than the compute guard leaves the boundary alone, and says so. */
    @Test
    fun aLineTallerThanTheComputeGuardLeavesTheBoundaryAlone() {
        val (above, below) = crossingPair(200, 90, 120)
        val tall = SeamTextLine(IntRect(85, -500, 125, 900), LONG)
        val verdict = SeamDetector.compare(above, below, config, pageHeight = 1600) { listOf(tall) }
        assertEquals(SeamVerdict.Kind.CLEAN, verdict.kind, "a 1400px box over a 1600px page is not an element")
        assertTrue(verdict.reason.orEmpty().contains("compute guard"), verdict.reason)

        val ordinary = SeamTextLine(IntRect(85, 60, 125, 70), LONG)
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

    /**
     * The scan asks the app's own detector about its strips, so two lines over one seam are the bail-out.
     *
     * The lines cannot be a fixed answer handed in from outside: they belong to the strips the scan just read, and only
     * the text source the ownership pass already uses can find them. Built without one, every cut came back "art only"
     * and the two-line case - the one that must not be carried as a single unit - never happened on a device.
     */
    @Test
    fun theScanAsksTheTextSourceAndTwoLinesAreTheBailOut() {
        val pages = listOf(
            SeamPage(File("/tmp/380-bottom.jpg"), 200, 1000, "380-bottom"),
            SeamPage(File("/tmp/381-top.jpg"), 200, 1000, "381-top"),
        )
        var asked = 0
        val source = object : SeamTextSource {
            override fun lines(above: EdgeImage, below: EdgeImage): List<SeamTextLine> {
                asked++
                // Two boxes over the crossing ink, each spanning the seam: two lines, not one.
                return listOf(
                    SeamTextLine(IntRect(80, 50, 110, 78), LONG),
                    SeamTextLine(IntRect(100, 50, 130, 78), LONG),
                )
            }

            override fun missedLettering(above: EdgeImage, below: EdgeImage) = emptyList<SeamTextLine>()
        }
        val scanner = SeamScanner(config) { _, fromBottom, _ ->
            val markRows = if (fromBottom) 60..63 else 0..3
            EdgeImage(200, 64, strip(200).also { it.stroke(200, markRows, 90, 120) })
        }

        val seams = scanner.scan(pages, textSource = source)

        assertEquals(1, asked, "the source was asked about the boundary")
        assertEquals(1, seams.size)
        assertEquals(SeamVerdict.Kind.AMBIGUOUS, seams.single().verdict.kind, seams.single().verdict.reason)
    }

    /**
     * The background is the colour most of the strip is, and only darker pixels count as ink against it.
     *
     * A grey page whose paper sits at 200 with a tenth of the strip brighter keeps 200 as its background; taken as the
     * bright end it was 255, and the paper itself read as ink - the mask inverted on exactly the pages where a join is
     * hardest to see. And a pixel brighter than the background is not ink however far from it.
     */
    @Test
    fun theBackgroundIsThePaperAndInkIsDarkerThanIt() {
        val width = 100
        // Nine rows of grey paper at 200 and one brighter row at 255.
        val above = IntArray(width * 9) { 200 } + IntArray(width) { 255 }
        val below = IntArray(width * 4) { 200 }
        val edge = EdgeImage(width, 10, above)
        val lower = EdgeImage(width, 4, below)
        assertEquals(200, SeamDetector.background(edge, lower), "the paper, not the brightest thing in the strip")

        // More than half of the strip is a dark panel, and the paper is what is left: the panel is still ink.
        val panelled = IntArray(width * 10) { i -> if (i / width < 7) 30 else 240 }
        val panelledBelow = EdgeImage(width, 4, IntArray(width * 4) { 240 })
        assertEquals(
            240, SeamDetector.background(EdgeImage(width, 10, panelled), panelledBelow),
            "the paper, though most of the strip is panel",
        )
        val panelMask = SeamDetector.mask(EdgeImage(width, 10, panelled), panelledBelow, 6, 8, config)
        assertTrue(panelMask.count { it } >= width * 2, "a dark panel crossing the seam is ink")

        // A bright row on grey paper is not ink; a dark stroke on it is.
        val withBrightRow = EdgeImage(width, 10, IntArray(width * 10) { y -> if (y == 4) 255 else 200 })
        val brightMask = SeamDetector.mask(withBrightRow, EdgeImage(width, 4, below), 4, 5, config)
        assertTrue(brightMask.none { it }, "a brighter row is not ink")
        val withStroke = EdgeImage(width, 10, IntArray(width * 10) { i ->
            if (i / width == 4 && i % width in 40..60) 20 else 200
        })
        val strokeMask = SeamDetector.mask(withStroke, EdgeImage(width, 4, below), 4, 5, config)
        assertTrue(strokeMask.count { it } >= 10, "a dark stroke is ink")
    }

    /**
     * A band reaches both edges of the strip; a wide element that stops short of the paper does not.
     *
     * The rect's right edge is exclusive, so reaching the last column is `right == width`. Read as `width - 1 - margin`,
     * a component whose last ink was the margin short of the paper was dropped as the join and its crossing lost.
     */
    @Test
    fun aComponentThatStopsShortOfTheEdgeIsNotABand() {
        assertTrue(SeamDetector.reachesBothEdges(IntRect(0, 0, 200, 10), 200, 3), "ink to the last column is a band")
        assertFalse(
            SeamDetector.reachesBothEdges(IntRect(0, 0, 195, 10), 200, 3),
            "ink five columns short of the paper is not the join",
        )
    }

    /** A footprint as C3 builds it: one weight per column, and only the columns in [cols] carry any ink. */
    private fun footprint(vararg cols: IntRange, width: Int = 260, weight: Int = 2): IntArray =
        IntArray(width) { x -> if (cols.any { x in it }) weight else 0 }

    private fun share(a: IntArray, b: IntArray): Float =
        SeamDetector.footprintShare(a, b, config.footprintTolerancePx)

    /**
     * The footprint share is the real overlap, and the tolerance shifts the footprints rather than adding overlap of its
     * own.
     *
     * Two footprints that continue one another pass; two that sit ten pixels apart with four columns in common - a
     * glyph's tail and the next glyph's shoulder - do not, whatever the tolerance is.
     */
    @Test
    fun theFootprintShareIsTheRealOverlap() {
        val above = footprint(0..29)
        val continuing = footprint(2..31)
        val apart = footprint(26..55)

        assertTrue(share(above, continuing) >= config.minFootprintOverlap, "a continuation is one footprint: ${share(above, continuing)}")
        assertTrue(share(above, apart) < config.minFootprintOverlap, "four columns of thirty is not a footprint: ${share(above, apart)}")
        assertTrue(
            share(footprint(0..0, 29..29), footprint(14..15)) < config.minFootprintOverlap,
            "the same span and nothing in common is not a footprint",
        )
    }

    /**
     * One pair of footprints is one number, whichever way round the caller passes them.
     *
     * The wider side measured against the narrower one and divided by the narrower one's count scored eleven matched
     * columns of two at 5.5 and passed as 1.0, while the same pair the other way round scored 0.5: the share is of the
     * side that was measured, so the measured side cannot be the caller's first argument.
     */
    @Test
    fun theFootprintShareIsOneNumberForOnePair() {
        val wide = footprint(0..99)
        val sparse = footprint(0..0, 200..200)
        // The narrower side is covered halfway, and the wider side owes its ink across a span twice its own: the smaller
        // of the two answers is what the pair is worth, and it is the same number whichever side came first.
        assertEquals(0.055f, share(wide, sparse), 0.001f, "eleven of two hundred columns against a span twice as wide")
        assertEquals(share(wide, sparse), share(sparse, wide), 0.0001f, "the wider side first is the same number")

        val narrow = footprint(0..9)
        val same = footprint(0..9)
        assertEquals(1f, share(narrow, same), 0.0001f, "one footprint over itself is all of it")
        assertEquals(share(narrow, same), share(same, narrow), 0.0001f, "and the same either way round")
    }

    /**
     * A stroke that tapers is one stroke, and the wide half owes only the coverage its shrinkage leaves it.
     *
     * The wide half is a hundred columns and the narrow one eleven: the narrower side lands on the wider one whole, and
     * the wider side's eleven percent of ink on the narrower one is all it owes. Asking the wide half for full coverage
     * failed every tapered stroke, which is what a brush stroke crossing a join looks like.
     */
    @Test
    fun aTaperIsOneFootprint() {
        val wide = footprint(0..99)
        val narrow = footprint(0..10)
        assertEquals(1f, share(wide, narrow), 0.001f, "a taper is one footprint: ${share(wide, narrow)}")
        assertEquals(share(wide, narrow), share(narrow, wide), 0.0001f, "and the same either way round")
    }

    /**
     * A column's weight is the number of rows that carry ink in it, so one pixel does not stand in for two rows.
     *
     * A footprint made of columns that touch one row each and one made of columns filled in both rows cover the same
     * columns: measured by columns they are the same footprint, and by weight the thin one is half of it.
     */
    @Test
    fun aColumnWithOnePixelIsHalfAColumn() {
        val thin = footprint(0..29, weight = 1)
        val full = footprint(0..29, weight = 2)
        val thinAgainst = share(thin, footprint(40..70))
        assertTrue(thinAgainst < config.minFootprintOverlap, "a thin footprint beside another one: $thinAgainst")
        assertEquals(1f, share(thin, full), 0.0001f, "the thin footprint sits inside the full one")
        assertEquals(1f, share(full, thin), 0.0001f, "and the full one covers the thin one")
    }

    /**
     * A hatch is not a solid block: with the spans equal the block is judged in full and its gaps are what answers.
     *
     * A hatch every forty columns leaves gaps wider than the tolerance, so two thirds of the block lands on nothing and
     * the pair fails. A hatch every twenty columns is a different case and passes at 1.0, because half the tolerance on
     * each side of a hatch column reaches the next one: at that spacing the reach is continuous, and a footprint measure
     * has nothing left to separate them by.
     */
    @Test
    fun hatchingIsNotASolidBlock() {
        val block = footprint(0..200)
        val everyTwenty = footprint(0..0, 20..20, 40..40, 60..60, 80..80, 100..100, 120..120, 140..140, 160..160, 180..180, 200..200)
        val everyForty = footprint(0..0, 40..40, 80..80, 120..120, 160..160, 200..200)
        assertTrue(share(everyForty, block) < config.minFootprintOverlap, "a hatch is not a block: ${share(everyForty, block)}")
        assertEquals(share(everyForty, block), share(block, everyForty), 0.0001f, "the same number either way round")
        assertEquals(1f, share(everyTwenty, block), 0.0001f, "at half the tolerance a side the reach is continuous")
    }

    /**
     * A stroke that slides a few columns across the boundary is still one stroke.
     *
     * A letter's stroke drawn at a slant enters the page above at one column and leaves the page below a few columns
     * over: at about three pixels a row that is six columns across the seam, inside the tolerance, and it is one cut.
     */
    @Test
    fun aSlantedStrokeCutByTheBoundaryIsOneCut() {
        val w = 200
        val above = strip(w).also { it.stroke(w, 62..63, 60, 120) }
        val below = strip(w).also { it.stroke(w, 0..1, 66, 126) }
        val verdict = SeamDetector.compare(EdgeImage(w, 64, above), EdgeImage(w, 64, below), config, lines = oneLine)
        assertEquals(SeamVerdict.Kind.CUT, verdict.kind, "a slanted stroke still crosses: ${verdict.reason}")
    }

    /**
     * A hollow shape whose two halves are different walls is still one shape.
     *
     * 018-019 is this: lettering drawn as an outline, and the outline below the join sits a few columns inside the one
     * above it. Read as a span it passed; read as columns it has to pass for the right reason, which is that the two
     * halves are the same drawing a few columns apart.
     */
    @Test
    fun aHollowShapeWithDifferentWallsOnEachSideIsOneShape() {
        val w = 200
        val above = strip(w).also {
            it.stroke(w, 62..63, 40, 70)
            it.stroke(w, 62..63, 130, 160)
        }
        val below = strip(w).also {
            it.stroke(w, 0..1, 43, 73)
            it.stroke(w, 0..1, 127, 157)
        }
        val verdict = SeamDetector.compare(EdgeImage(w, 64, above), EdgeImage(w, 64, below), config, lines = oneLine)
        println("hollow shape: ${SeamDetector.seamCandidates(EdgeImage(w, 64, above), EdgeImage(w, 64, below), config)}")
        assertEquals(SeamVerdict.Kind.CUT, verdict.kind, "the same outline a few columns in: ${verdict.reason}")
    }

    /**
     * Two blocks on different columns joined across the seam are not one element.
     *
     * The bridge is one component and it does cross, so the ink floor alone would carry it. The answer is clean
     * whichever condition gets there first - C1 sees two spans that touch at one column, C3 sees two footprints on
     * different columns - and the candidates printed here are the numbers behind it.
     */
    @Test
    fun aBridgeWhoseHalvesSitOnDifferentColumnsIsNotASeam() {
        val w = 200
        val above = strip(w).also {
            it.stroke(w, 62..63, 20, 60)
            it.stroke(w, 63..63, 60, 101)
        }
        val below = strip(w).also {
            it.stroke(w, 0..1, 140, 180)
            it.stroke(w, 0..0, 100, 140)
        }
        val top = EdgeImage(w, 64, above)
        val bottom = EdgeImage(w, 64, below)
        val verdict = SeamDetector.compare(top, bottom, config, lines = oneLine)
        println("bridge: ${SeamDetector.seamCandidates(top, bottom, config)}")
        assertEquals(SeamVerdict.Kind.CLEAN, verdict.kind, "two blocks on different columns: ${verdict.reason}")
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
        // Four pages, three boundaries: the bottom of p1, p2 and p3 and the top of p2, p3 and p4. No edge is read twice
        // and no page is read for a boundary it is not part of - the first page has nothing above it and the last nothing
        // below, which is what keeps a chapter's strips out of memory.
        assertEquals(3, reads.count { it.contains(":top:") })
        assertEquals(3, reads.count { it.contains(":bottom:${config.stripRows}") })
    }

    /**
     * A run's own boundaries: the ones whose two pages it reads, and no others.
     *
     * The caller answers for one boundary at a time, by the place of the page above it. Asking it a second time about the
     * page below made a boundary need three pages in a row, which left the last boundary of every run unscanned and a
     * run of two pages with no boundary at all.
     */
    @Test
    fun aRunOfTwoPagesScansItsOneBoundary() {
        val w = 200
        val pages = (1..4).map { SeamPage(File("/tmp/page-$it.jpg"), w, 1000, "p$it") }
        val reads = ArrayList<String>()
        val scanner = SeamScanner(config, lines = oneLine) { page, fromBottom, rows ->
            reads += "${page.label}:${if (fromBottom) "bottom" else "top"}"
            val markRows = if (fromBottom) 60..63 else 0..3
            EdgeImage(w, 64, strip(w).also { it.stroke(w, markRows, 90, 120) })
        }
        // The run reads pages 2 and 3: the boundary between them is its only one.
        val seams = scanner.scan(pages, wanted = { i -> i == 1 })

        assertEquals(1, seams.size, "the boundary between the two pages the run reads")
        assertEquals("p2", seams.first().above.label)
        assertEquals("p3", seams.first().below.label)
        assertEquals(listOf("p2:bottom", "p3:top"), reads, "only those two edges were read")
    }

    /** The last boundary of a chapter is a boundary like any other: nothing about it is special. */
    @Test
    fun theLastBoundaryOfARunIsScanned() {
        val w = 200
        val pages = (1..4).map { SeamPage(File("/tmp/page-$it.jpg"), w, 1000, "p$it") }
        val scanner = SeamScanner(config, lines = oneLine) { _, fromBottom, _ ->
            val markRows = if (fromBottom) 60..63 else 0..3
            EdgeImage(w, 64, strip(w).also { it.stroke(w, markRows, 90, 120) })
        }
        // The last two pages of the chapter, and nothing else.
        val seams = scanner.scan(pages, wanted = { i -> i == pages.size - 2 })

        assertEquals(1, seams.size, "the last boundary of the chapter")
        assertEquals("p3", seams.first().above.label)
        assertEquals("p4", seams.first().below.label)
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
