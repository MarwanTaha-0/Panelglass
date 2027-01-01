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

/** A line long enough to own a unit: the floor is three characters and this is seven. */
private const val LONG = "こんにちは世界"

class SeamDetectorTest {

    private val config = SeamConfig.PROVISIONAL

    private fun strip(width: Int = 200, height: Int = 64, fill: Int = 250): IntArray = IntArray(width * height) { fill }

    /** A stroke on [rows] between [from] and [to], in the strip's own rows. */
    private fun IntArray.stroke(width: Int, rows: IntRange, from: Int, to: Int, ink: Int = 10) {
        for (y in rows) for (x in from until to) this[y * width + x] = ink
    }

    /** A stroke cut by the boundary: two rows above it at [from]..[to], two rows below it in the same columns. */
    private fun crossingPair(w: Int, from: Int, to: Int): Pair<EdgeImage, EdgeImage> {
        val above = strip(w).also { it.stroke(w, 62..63, from, to) }
        val below = strip(w).also { it.stroke(w, 0..1, from, to) }
        return EdgeImage(w, 64, above) to EdgeImage(w, 64, below)
    }

    /**
     * Two strips of different widths are the same boundary, not a boundary nothing is decided about.
     *
     * Scans of the same spread are rarely the same width - a trim of two pixels on one side - and a boundary skipped for
     * that difference is a boundary the seam pass never looks at again. The strips are cut to their common width,
     * centred, and the answer says it aligned them so the log can show it.
     */
    @Test
    fun stripsOfDifferentWidthsAreAlignedNotSkipped() {
        val (above, below) = crossingPair(200, 90, 120)
        val narrower = above.cropped(0, 198)
        val verdict = SeamDetector.compare(narrower, below, config, lines = oneLine)
        assertEquals(SeamVerdict.Kind.CUT, verdict.kind, "the crossing is still a cut: $verdict")
        assertTrue(verdict.reason.orEmpty().contains("aligned 198x200->198"), "and the answer says it aligned them: $verdict")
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
     * A panel that crosses the seam is the page's background, not an element: the boundary is left as it is.
     *
     * This is the case a single background value could not answer: read as the paper, the panel is one mark across the
     * whole page and every element drawn on it is lost. Read as a region it is background, and nothing crosses.
     */
    @Test
    fun aPanelCrossingTheSeamIsNotAnElement() {
        val w = 200
        val above = strip(w).also { for (y in 40..63) for (x in 0 until w) it[y * w + x] = 10 }
        val below = strip(w).also { for (y in 0..9) for (x in 0 until w) it[y * w + x] = 10 }
        val top = EdgeImage(w, 64, above)
        val bottom = EdgeImage(w, 64, below)
        val bands = SeamDetector.bandsOf(top, bottom, config)
        assertTrue(bands.foreground.isEmpty(), "a panel is not an element: ${bands.foreground}")
        val verdict = SeamDetector.compare(top, bottom, config, lines = oneLine)
        assertTrue(verdict.kind != SeamVerdict.Kind.CUT, "a panel across the seam is not a cut: $verdict")
    }

    /** A band with a dark panel on one side and paper on the other has two backgrounds, and says so. */
    @Test
    fun aBandCanHaveTwoBackgrounds() {
        val w = 200
        val above = strip(w).also { for (y in 48..63) for (x in 0 until 100) it[y * w + x] = 30 }
        val below = strip(w).also { for (y in 0..15) for (x in 0 until 100) it[y * w + x] = 30 }
        val bands = SeamDetector.bandsOf(EdgeImage(w, 64, above), EdgeImage(w, 64, below), config)
        val tones = bands.background.map { bands.regions.first { r -> r.index == it }.median }.sorted()
        assertEquals(2, tones.size, "the panel and the paper are both background: $tones")
        assertTrue(tones.first() < 60, "the panel is one of them: $tones")
        assertTrue(tones.last() > 200, "and the paper is the other: $tones")
    }

    /**
     * The gate's own arithmetic, on the two sides it separates.
     *
     * A region that is mostly its own hole is an outline around that hole rather than something anything can sit on, and
     * it is not a surface however much of a neighbour's boundary leans on it. This is the gate's only test and it is a
     * test of the arithmetic: the gate is inert over the 451 boundaries of the corpus, so no band can separate on it, and
     * a band fixture written to try would be reading the band's other rules, not this one.
     */
    @Test
    fun aHolderMostlyMadeOfItsHoleIsNotSolid() {
        val tenth = SeamDetector.solidityOf(area = 900, holes = 100)
        val nineTenths = SeamDetector.solidityOf(area = 100, holes = 900)
        assertTrue(tenth >= SeamDetector.SOLID_MIN, "a tenth of it in holes is solid: $tenth")
        assertFalse(nineTenths >= SeamDetector.SOLID_MIN, "nine tenths of it in holes is not: $nineTenths")
        assertFalse(SeamDetector.solidityOf(area = 0, holes = 0) >= SeamDetector.SOLID_MIN, "nothing at all is not solid")
    }

    /** Lettering drawn on the panel is the element, whichever polarity it is. */
    @Test
    fun letteringOnAPanelCrossesTheSeam() {
        val w = 200
        val above = strip(w, fill = 25).also { it.stroke(w, 62..63, 60, 120, ink = 230) }
        val below = strip(w, fill = 25).also { it.stroke(w, 0..1, 60, 120, ink = 230) }
        val top = EdgeImage(w, 64, above)
        val bottom = EdgeImage(w, 64, below)
        val bands = SeamDetector.bandsOf(top, bottom, config)
        assertTrue(bands.foreground.isNotEmpty(), "light lettering on a dark panel is foreground")
        val verdict = SeamDetector.compare(top, bottom, config, lines = oneLine)
        assertEquals(SeamVerdict.Kind.CUT, verdict.kind, "a light stroke on a panel still crosses: ${verdict.reason}")
    }

    /**
     * A gradient is several regions, not one.
     *
     * Growth against the neighbouring pixel walks a gradient from dark to light a small step at a time and answers one
     * region for the whole band; growth against the region's own seed stops at the contrast step.
     */
    @Test
    fun aGradientIsNotOneRegion() {
        val w = 200
        val above = IntArray(w * 64) { i -> 20 + (i / w) * 3 }
        val below = IntArray(w * 64) { i -> 20 + (64 + i / w) * 3 }
        val bands = SeamDetector.bandsOf(EdgeImage(w, 64, above), EdgeImage(w, 64, below), config)
        assertTrue(bands.regions.size > 1, "a gradient is more than one region: ${bands.regions.size}")
    }

    /**
     * A bubble cut through its blank middle carries nothing: the band is one tone inside it, and that tone is paper.
     *
     * Nothing crosses the join, so the boundary is not a unit: each page is read on its own and the bubble's own lines
     * stay with the page they were drawn on.
     */
    @Test
    fun aBubbleCutThroughItsBlankMiddleIsClean() {
        val w = 200
        val above = strip(w).also { it.stroke(w, 30..31, 10, 190) }
        val below = strip(w).also { it.stroke(w, 40..41, 10, 190) }
        val verdict = SeamDetector.compare(EdgeImage(w, 64, above), EdgeImage(w, 64, below), config, lines = oneLine)
        assertEquals(SeamVerdict.Kind.CLEAN, verdict.kind, "a blank band inside a bubble: ${verdict.reason}")
        assertTrue(verdict.reason.orEmpty().contains("one tone"), verdict.reason)
    }

    /**
     * A bubble cut between two of its lines carries nothing either: the ink is in the band, but not on the boundary.
     *
     * This is the case the ink test exists for - a line a row or two away from the join is that page's own, and the
     * other page's line is the other page's.
     */
    @Test
    fun aBubbleCutBetweenTwoLinesIsClean() {
        val w = 200
        val above = strip(w).also { it.stroke(w, 54..55, 40, 160) }
        val below = strip(w).also { it.stroke(w, 8..9, 40, 160) }
        val verdict = SeamDetector.compare(EdgeImage(w, 64, above), EdgeImage(w, 64, below), config, lines = oneLine)
        assertEquals(SeamVerdict.Kind.CLEAN, verdict.kind, "text in the band but not on the boundary: ${verdict.reason}")
        assertTrue(verdict.reason.orEmpty().contains("c1"), verdict.reason)
    }

    /** One tone across the whole band is paper, or it is a panel: the first carries nothing and the second says so. */
    @Test
    fun oneToneAcrossTheBandIsPaperOrSaysSo() {
        val w = 200
        val paper = SeamDetector.compare(EdgeImage(w, 64, strip(w)), EdgeImage(w, 64, strip(w)), config)
        assertEquals(SeamVerdict.Kind.CLEAN, paper.kind, "a blank pair carries nothing: ${paper.reason}")
        val dark = strip(w, fill = 20)
        val panel = SeamDetector.compare(EdgeImage(w, 64, dark), EdgeImage(w, 64, dark), config)
        assertEquals(
            SeamVerdict.Kind.AMBIGUOUS, panel.kind,
            "one dark tone could be a panel or one element: ${panel.reason}",
        )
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

    /**
     * Two strips of very different widths are still one boundary: cut to their common width, centred, compared.
     *
     * This replaces the skip this test was written for. Skipped on a width difference, the boundary was one nothing was
     * ever decided about, and the log could not tell that from a page with no seam in it at all.
     */
    @Test
    fun stripsOfVeryDifferentWidthsAreAlignedNotSkipped() {
        val above = EdgeImage(200, 64, strip(200))
        val below = EdgeImage(120, 64, strip(120))
        val verdict = SeamDetector.compare(above, below, config, lines = oneLine)
        // JUnit 5: the message comes last.
        assertTrue(verdict.kind != SeamVerdict.Kind.SKIPPED, "the two are compared, not skipped: ${verdict.kind} ${verdict.reason}")
        assertTrue(verdict.reason.orEmpty().contains("aligned 200x120->120"), "and the line says what was cut: ${verdict.reason}")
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
