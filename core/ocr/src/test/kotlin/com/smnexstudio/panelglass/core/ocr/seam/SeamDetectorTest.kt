package com.smnexstudio.panelglass.core.ocr.seam

import android.graphics.BitmapFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The seam detector's three conditions, on strips drawn here so the rules are pinned without any page.
 *
 * Each test is one decision the module has to make: a mark that crosses the boundary is one cut, two marks are the
 * bail-out, a mark that stops short is nothing, widths that cannot be one page are skipped, and an unset config decides
 * nothing at all.
 */
class SeamDetectorTest {

    private val config = SeamConfig.PROVISIONAL

    /** A strip of [width] x [height], light unless [dark] says otherwise. */
    private fun strip(width: Int = 200, height: Int = 64, fill: Int = 250): IntArray = IntArray(width * height) { fill }

    /** A dark vertical bar on [rows] between [from] and [to], in the strip's own rows. */
    private fun IntArray.bar(width: Int, rows: IntRange, from: Int, to: Int) {
        for (y in rows) for (x in from until to) this[y * width + x] = 10
    }

    @Test
    fun aMarkAcrossTheBoundaryIsOneCut() {
        val w = 200
        val above = strip(w).also { it.bar(w, 40..63, 90, 120) }
        val below = strip(w).also { it.bar(w, 0..20, 90, 120) }
        val verdict = SeamDetector.compare(EdgeImage(w, 64, above), EdgeImage(w, 64, below), config)
        assertEquals(SeamVerdict.Kind.CUT, verdict.kind, "one mark crossing the boundary: ${verdict.reason}")
        assertEquals(1, verdict.crossings.size)
        val box = verdict.crossings.single()
        assertEquals(90, box.left)
        assertEquals(120, box.right)
        assertTrue(box.top <= 63 && box.bottom >= 64, "the box does not span the boundary: $box")
    }

    /**
     * Two separate elements are the bail-out, and both boxes come back.
     *
     * A seam can cut two things at once; handling the bigger one silently would move half of a picture, so the caller is
     * told there are two rather than given one.
     */
    @Test
    fun twoMarksAcrossTheBoundaryAreAmbiguousAndBothAreReturned() {
        val w = 200
        val above = strip(w).also {
            it.bar(w, 40..63, 40, 60)
            it.bar(w, 40..63, 140, 160)
        }
        val below = strip(w).also {
            it.bar(w, 0..20, 40, 60)
            it.bar(w, 0..20, 140, 160)
        }
        val verdict = SeamDetector.compare(EdgeImage(w, 64, above), EdgeImage(w, 64, below), config)
        assertEquals(SeamVerdict.Kind.AMBIGUOUS, verdict.kind)
        assertEquals(2, verdict.crossings.size, "both elements are reported: ${verdict.crossings}")
        assertEquals(listOf(40, 140), verdict.crossings.map { it.left }.sorted())
        assertTrue(verdict.isCut)
    }

    /** A mark that stops above the boundary is that page's own: nothing crosses. */
    @Test
    fun aMarkThatStopsShortOfTheBoundaryIsClean() {
        val w = 200
        val above = strip(w).also { it.bar(w, 30..55, 90, 120) }
        val below = strip(w)
        val verdict = SeamDetector.compare(EdgeImage(w, 64, above), EdgeImage(w, 64, below), config)
        assertEquals(SeamVerdict.Kind.CLEAN, verdict.kind)
        assertTrue(verdict.crossings.isEmpty())
    }

    /**
     * The text-crossing count alone decides the verdict, with the same pixels.
     *
     * Three marks cross the boundary. What the classifier calls text is what the unit would carry, so one text element
     * is a cut, two are the bail-out, and none leaves the seam to the page. Art crossing the seam is not the bail-out.
     */
    @Test
    fun theTextCrossingCountDecidesCutOrAmbiguous() {
        val w = 200
        val above = strip(w).also {
            it.bar(w, 40..63, 40, 60)
            it.bar(w, 40..63, 90, 110)
            it.bar(w, 40..63, 140, 160)
        }
        val below = strip(w).also {
            it.bar(w, 0..20, 40, 60)
            it.bar(w, 0..20, 90, 110)
            it.bar(w, 0..20, 140, 160)
        }
        val top = EdgeImage(w, 64, above)
        val bottom = EdgeImage(w, 64, below)

        val all = SeamDetector.compare(top, bottom, config)
        assertEquals(3, all.crossings.size, "three marks cross: ${all.crossings}")
        assertEquals(SeamVerdict.Kind.AMBIGUOUS, all.kind, "three text elements is the bail-out")

        val oneText = SeamDetector.compare(top, bottom, config) { it.rect.left < 100 }
        assertEquals(2, oneText.crossings.size, "only the text element comes back: ${oneText.crossings}")
        assertEquals(SeamVerdict.Kind.CUT, oneText.kind, "one text element is a cut, the art beside it does not bail out")
        assertEquals(40, oneText.crossings.single().left)

        val twoText = SeamDetector.compare(top, bottom, config) { it.rect.left != 90 }
        assertEquals(SeamVerdict.Kind.AMBIGUOUS, twoText.kind, "two text elements bail out")

        val noText = SeamDetector.compare(top, bottom, config) { false }
        assertEquals(SeamVerdict.Kind.CLEAN, noText.kind, "nothing to carry leaves the seam alone")
        assertTrue(noText.crossings.isEmpty())
    }

    /** Two pages of different widths cannot be two slices of one page. */
    @Test
    fun widthsThatCannotBeOnePageAreSkipped() {
        val above = EdgeImage(200, 64, strip(200))
        val below = EdgeImage(198, 64, strip(198))
        val verdict = SeamDetector.compare(above, below, config)
        assertEquals(SeamVerdict.Kind.SKIPPED, verdict.kind)
        assertTrue(verdict.reason.orEmpty().contains("widths differ"), verdict.reason)
    }

    /** Until the thresholds are real, nothing is decided: the app's behaviour does not change. */
    @Test
    fun unsetThresholdsDecideNothing() {
        val w = 200
        val above = strip(w).also { it.bar(w, 40..63, 90, 120) }
        val below = strip(w).also { it.bar(w, 0..20, 90, 120) }
        val verdict = SeamDetector.compare(EdgeImage(w, 64, above), EdgeImage(w, 64, below), SeamConfig.UNSET)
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
        val scanner = SeamScanner(config) { page, fromBottom, rows ->
            reads += "${page.label}:${if (fromBottom) "bottom" else "top"}:$rows"
            // A mark crosses every boundary: each bottom strip carries it at its last rows, each top at its first.
            val rows = if (fromBottom) 60..63 else 0..3
            EdgeImage(w, 64, strip(w).also { it.bar(w, rows, 90, 120) })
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
 * is what the module actually looks at and not the whole page. The numbers printed here are the measurement Step B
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

    /**
     * Compares one pair and reports what it measured.
     *
     * The classifier is a stub, as it is in the synthetic tests: every continuing component counts as text, which is the
     * most crossings the seam can have. Step C wires the app's text detector in its place, and that is what turns the
     * letter-level components below into the one text element the unit carries.
     */
    private fun compare(above: String, below: String): SeamVerdict {
        val started = System.currentTimeMillis()
        val verdict = SeamDetector.compare(strip(above), strip(below), config)
        val elapsed = System.currentTimeMillis() - started
        val art = SeamDetector.compare(strip(above), strip(below), config) { false }
        println(
            "seam $above -> $below: ${verdict.kind} ${elapsed}ms text-crossings=${verdict.crossings.size} " +
                "boxes=${verdict.crossings} no-text=${art.kind}",
        )
        // The same pixels, only the classifier changed: the text-crossing count is what decides CUT or AMBIGUOUS.
        assertEquals(
            verdict.crossings.size == 1,
            verdict.kind == SeamVerdict.Kind.CUT,
            "the text-crossing count decides the kind: $above -> $below",
        )
        assertEquals(SeamVerdict.Kind.CLEAN, art.kind, "with no text element the seam is not carried: $above -> $below")
        return verdict
    }

    /** 035 to 036: the bubble's next line is cut across the boundary. */
    @Test
    fun aBubbleCutAcrossTheSeamIsFlagged() {
        val verdict = compare("035-bottom", "036-top")
        assertTrue(verdict.isCut, "035-036 is cut in his pages: $verdict")
        assertTrue(verdict.crossings.isNotEmpty())
    }

    /** 036 to 037: the same bubble, one line lower. */
    @Test
    fun theNextBubbleLineCutAcrossTheSeamIsFlagged() {
        val verdict = compare("036-bottom", "037-top")
        assertTrue(verdict.isCut, "036-037 is cut in his pages: $verdict")
    }

    /** 017 to 018: sound-effect lettering cut across the boundary. */
    @Test
    fun aSoundEffectCutAcrossTheSeamIsFlagged() {
        val verdict = compare("017-bottom", "018-top")
        assertTrue(verdict.isCut, "017-018 is cut in his pages: $verdict")
    }

    /** 018 to 019: the same sound effect, one step lower. */
    @Test
    fun theNextSoundEffectCutAcrossTheSeamIsFlagged() {
        val verdict = compare("018-bottom", "019-top")
        assertTrue(verdict.isCut, "018-019 is cut in his pages: $verdict")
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
