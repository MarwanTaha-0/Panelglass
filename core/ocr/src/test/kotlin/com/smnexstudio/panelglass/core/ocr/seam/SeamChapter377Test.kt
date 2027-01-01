package com.smnexstudio.panelglass.core.ocr.seam

import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.RegionKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The boundary that was judged clean and was not: pages 29 and 30 of chapter 377, as they came out of his CBZ.
 *
 * The bubble's line is cut across the join - "…ERASE THE ENTIRE GREAT" ends page 29 and "ENTIRE GREAT PRISON?" starts
 * page 30 - and the ink detector called the boundary clean, which is how three fragments of one bubble ended up on the
 * two pages. These two pages are the fixture for that: the numbers below are measured from them, not drawn, and the
 * test pins what the pass now does with them.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class SeamChapter377Test {

    private val config = SeamConfig.PROVISIONAL

    /** One page of the pair, on disk, at the size the chapter's row gives it. */
    private fun page(name: String): SeamPage {
        val stream = requireNotNull(javaClass.getResourceAsStream("/seam/ch377-$name.png")) { "missing /seam/ch377-$name.png" }
        val file = File.createTempFile("ch377-$name", ".png").apply { deleteOnExit() }
        stream.use { input -> file.outputStream().use { input.copyTo(it) } }
        return SeamPage(file, 940, 1733, name)
    }

    /**
     * The reader's two halves of the one line, as it reports them on these two pages.
     *
     * The boxes are the letters' own: on page 29 the last line of lettering runs to the bottom edge, and on page 30 the
     * same line continues from the top edge in the same columns. Measured from the pages themselves - the bright pixels
     * of each strip - and written here so the test is about the pass and not about a detector this module does not have.
     */
    private fun textSource() = object : SeamTextSource {
        override fun lines(above: EdgeImage, below: EdgeImage): List<SeamTextLine> = listOf(
            SeamTextLine(IntRect(300, above.height - 63, 660, above.height), "…ERASE THE ENTIRE GREAT"),
            SeamTextLine(IntRect(300, above.height, 660, above.height + 62), "ENTIRE GREAT PRISON?"),
        )

        override fun missedLettering(above: EdgeImage, below: EdgeImage): List<SeamTextLine> = emptyList()
    }

    /**
     * The ink said clean, and the text decides it: the boundary is a cut, and its unit is the two halves together.
     */
    @Test
    fun theBoundaryTheInkCalledCleanIsDecidedByItsText() {
        val above = page("029")
        val below = page("030")
        val source = textSource()
        val edges = requireNotNull(readEdge(above.file, fromBottom = true, rows = config.stripRows))
        val under = requireNotNull(readEdge(below.file, fromBottom = false, rows = config.stripRows))

        // What the ink alone says about this pair. This is the number that cost a morning, and it is printed so a change
        // to the detector moves it visibly.
        val ink = SeamDetector.compare(edges, under, config, below.height)
        println("ch377 29/30 ink verdict: ${ink.kind} reason=${ink.reason} crossings=${ink.crossings.size} components=${ink.components.size}")

        val log = ArrayList<String>()
        val scanner = SeamScanner(config, boundaryLog = log)
        val hits = scanner.scan(listOf(above, below), textSource = source)
        println("ch377 29/30 boundary log: $log")

        assertEquals("the boundary is decided, not skipped: $log", 1, hits.size)
        val candidate = hits.single()
        println("ch377 29/30 verdict: ${candidate.verdict.kind} reason=${candidate.verdict.reason}")
        assertTrue(
            "the boundary is decided as a cut rather than skipped: ${candidate.verdict.kind} ${candidate.verdict.reason}",
            candidate.verdict.isCut,
        )

        val unit = SeamOwnership.decide(candidate, edges, under, SeamOwnershipConfig.PROVISIONAL, source).unit
        assertNotNull("the boundary owns a unit", unit)
        println("ch377 29/30 unit: source=${unit!!.source} box=${unit.line} seamRow=${edges.height}")
        assertEquals(SeamUnitSource.SPLIT_TEXT, unit.source)
        assertTrue(
            "the unit's box starts above the join: ${unit.line}",
            unit.line.top < edges.height,
        )
        assertTrue(
            "and ends below it: ${unit.line}",
            unit.line.bottom > edges.height,
        )
        assertTrue(
            "so it is both halves and not one strip: ${unit.line}",
            unit.line.height > config.stripRows,
        )
    }

    /**
     * The element's own rows are read with a region decoder: sixty-four rows of a 1733-row page, never the page.
     *
     * The canvas is the two halves joined at the join, and it is the same geometry the scan's band describes, so the
     * crop, the split and the layer store take it unchanged.
     */
    @Test
    fun theCanvasReadsOnlyTheElementsRows() {
        val above = page("029")
        val below = page("030")
        val aboveRows = requireNotNull(SeamCanvas.readRows(above.file, 0, above.height - 64, -1, above.height)) { "page 29's last rows" }
        val belowRows = requireNotNull(SeamCanvas.readRows(below.file, 0, 0, -1, 64)) { "page 30's first rows" }
        assertEquals("one row of pixels per row read", 940 * 64, aboveRows.size)
        val canvas = requireNotNull(SeamCanvas.join(aboveRows, 940, 64, belowRows, 940, 64)) { "the two halves join" }
        assertEquals("the pages are the same width", 940, canvas.width)
        assertEquals("and the canvas is the two halves end to end", 128, canvas.rows)
        assertEquals("the join is where page 30 starts", 64, canvas.seamRow)
        println("ch377 29/30 canvas: ${canvas.width}x${canvas.rows} seam=${canvas.seamRow}")
    }

    /**
     * The same pair through the pass that decides whether a join carries anything: the answer, and the extent it gives.
     *
     * What is real here and what stands in: the boxes are the letters' own spans, measured from the two pages' pixels -
     * page 29's last line ends on its bottom row, page 30's first line starts on row 0 in the same columns - and the
     * pages, the widths, the seam row and the detector's verdict are the pair's own. The letter counts (6) stand in for
     * the OCR, which this module does not run: the decision's arithmetic on them is real, the count itself is the one a
     * reader would give. It is not a substitute for the whole pass on his chapter, and it is not reported as one.
     */
    @Test
    fun theJoinCarriesTheWholeBubbleOnBothPages() {
        val above = page("029")
        val below = page("030")
        val source = textSource()
        val edges = requireNotNull(readEdge(above.file, fromBottom = true, rows = config.stripRows))
        val under = requireNotNull(readEdge(below.file, fromBottom = false, rows = config.stripRows))
        val hits = SeamScanner(config, boundaryLog = ArrayList()).scan(listOf(above, below), textSource = source)
        val owned = hits.map { hit -> hit to SeamOwnership.decide(hit, edges, under, SeamOwnershipConfig.PROVISIONAL, source) }
        val plan = planChapterSeams(owned, { 0 }, stripRows = config.stripRows, marginPx = 4)
        val work = plan.workFor(0).single()

        // What the reader found on each page, in that page's own rows: page 29's last line ends on its bottom row, and
        // page 30's first line starts on its top row, in the same columns - one line, cut.
        val lineAbove = IntRect(300, above.height - 63, 660, above.height)
        val lineBelow = IntRect(300, 0, 660, 62)
        val foundAbove = listOf(SeamAmbiguity.Detected(RegionKind.ENCLOSED, lineAbove, IntRect(300, above.height - 140, 660, above.height), letters = 6))
        val foundBelow = listOf(SeamAmbiguity.Detected(RegionKind.ENCLOSED, lineBelow, IntRect(300, 0, 660, 120), letters = 6))

        val decision = SeamAmbiguity.decide(work, foundAbove, foundBelow, sfxTranslated = false)
        // The format has to wrap the whole sentence: on the last piece alone it formatted that piece and left
        // "height=%.2f" standing in the printed evidence the runs are read from.
        println(
            (
                "ch377 29/30 decision: cut=${decision.cut} why=${decision.why} count=${decision.count} " +
                    "height=%.2f extent=${decision.extent?.width}x${decision.extent?.rows} " +
                    "fallback=${decision.fallbackToStrip} extentRows=${decision.extentRows}"
                ).format(decision.height),
        )
        assertTrue("the join cut one line: ${decision.why}", decision.cut)
        assertEquals("and the balloon it sits in is what is carried", SeamAmbiguity.Why.CONTAINER_BOTH_SIDES, decision.why)
        val extent = decision.extent!!
        assertTrue(
            "the canvas starts inside page 29: ${extent.above}",
            extent.above.top >= 0 && extent.above.bottom == above.height,
        )
        assertTrue("and ends inside page 30: ${extent.below}", extent.below.top == 0 && extent.below.bottom <= below.height)
        assertTrue(
            "the two halves are the same columns: ${extent.above} ${extent.below}",
            extent.above.left == extent.below.left,
        )
    }
}
