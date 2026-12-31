package com.smnexstudio.panelglass.core.ocr.seam

import android.graphics.BitmapFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class SeamFixtureTest {

    private val config = SeamConfig.PROVISIONAL

    private fun strip(name: String): EdgeImage {
        val stream = requireNotNull(javaClass.getResourceAsStream("/seam/$name.jpg")) { "missing fixture /seam/$name.jpg" }
        val bitmap = stream.use { BitmapFactory.decodeStream(it) }
        assertNotNull("the fixture /seam/$name.jpg did not decode", bitmap)
        return toEdge(bitmap!!)
    }

    /** Compares one pair and reports what it measured, with the line stub and with no lines at all. */
    private fun compare(above: String, below: String): SeamVerdict {
        val started = System.currentTimeMillis()
        val verdict = SeamDetector.compare(strip(above), strip(below), config, lines = oneLine)
        val elapsed = System.currentTimeMillis() - started
        val art = SeamDetector.compare(strip(above), strip(below), config, lines = SeamLineMapper.NONE)
        println("seam $above -> $below: ${verdict.kind} ${elapsed}ms lines=${verdict.crossings} no-line=${art.kind}")
        // The band as regions: how many, how big, and which of them the page's background is.
        val bands = SeamDetector.bandsOf(strip(above), strip(below), config)
        val total = bands.width * bands.rows
        val regions = bands.regions.sortedByDescending { it.pixels.size }
        println(
            "  regions $above -> $below: ${regions.size} " +
                regions.take(6).joinToString { r ->
                    val kind = when (r.index) { in bands.background -> "bg"; in bands.foreground -> "fg"; else -> "-" }
                    "${r.pixels.size}px(${100 * r.pixels.size / total}%,tone ${r.median},$kind)"
                },
        )
        // What C3 measured, before either floor: the number a change to the measure moves, not only the verdict it flips.
        val measured = SeamDetector.seamCandidates(strip(above), strip(below), config)
        println("  c3 measured $above -> $below: ${measured.map { "cols=${it.rect} ink=${it.inkAbove}/${it.inkBelow} share=${it.footprintOverlap}" }}")
        // The same pixels, only the lines changed: with no line the crossing ink is art, which is still a seam but
        // carries no text element.
        if (art.kind != SeamVerdict.Kind.CLEAN) {
            assertEquals("art only is still a seam: $above -> $below", SeamVerdict.Kind.CUT, art.kind)
            assertTrue("art carries no line: $above -> $below", art.crossings.isEmpty())
        }
        return verdict
    }

    /** 035 to 036: the bubble's next line is cut across the boundary. */
    @Test
    fun aBubbleCutAcrossTheSeamIsFlagged() {
        val verdict = compare("035-bottom", "036-top")
        assertEquals("035-036 is cut in his pages: $verdict", SeamVerdict.Kind.CUT, verdict.kind)
        assertEquals(1, verdict.crossings.size)
    }

    /** 036 to 037: the same bubble, one line lower. */
    @Test
    fun theNextBubbleLineCutAcrossTheSeamIsFlagged() {
        val verdict = compare("036-bottom", "037-top")
        assertEquals("036-037 is cut in his pages: $verdict", SeamVerdict.Kind.CUT, verdict.kind)
    }

    /** 017 to 018: sound-effect lettering cut across the boundary. */
    @Test
    fun aSoundEffectCutAcrossTheSeamIsFlagged() {
        val verdict = compare("017-bottom", "018-top")
        assertEquals("017-018 is cut in his pages: $verdict", SeamVerdict.Kind.CUT, verdict.kind)
    }

    /** 018 to 019: the same sound effect, one step lower. */
    @Test
    fun theNextSoundEffectCutAcrossTheSeamIsFlagged() {
        val verdict = compare("018-bottom", "019-top")
        assertEquals("018-019 is cut in his pages: $verdict", SeamVerdict.Kind.CUT, verdict.kind)
    }

    /** Two lines over the same seam are the bail-out, not a cut. */
    @Test
    fun twoLinesOverOneSeamBailOut() {
        val verdict = SeamDetector.compare(strip("035-bottom"), strip("036-top"), config, lines = twoLines)
        println("seam 035-bottom -> 036-top with two lines: ${verdict.kind} ${verdict.crossings}")
        assertEquals("two lines over one seam: ${verdict.crossings}", SeamVerdict.Kind.AMBIGUOUS, verdict.kind)
        assertEquals(2, verdict.crossings.size)
    }

    /** 019 to 020: the negative case. Both edges are blank, and it must never be flagged. */
    @Test
    fun theBlankPairIsNeverFlagged() {
        val verdict = compare("019-bottom", "020-top")
        assertEquals("019-020 is not a seam: $verdict", SeamVerdict.Kind.CLEAN, verdict.kind)
        assertTrue(verdict.crossings.isEmpty())
    }

    /** 037's own bottom edge is blank: paired with a page that has ink at its top, it still decides nothing. */
    @Test
    fun theBottomEdgeOfTheLastBubblePageIsNotASeam() {
        val verdict = compare("037-bottom", "035-top")
        assertEquals("037's bottom edge is blank: $verdict", SeamVerdict.Kind.CLEAN, verdict.kind)
    }
}
