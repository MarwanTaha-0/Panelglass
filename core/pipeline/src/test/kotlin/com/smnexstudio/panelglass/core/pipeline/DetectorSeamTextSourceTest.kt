package com.smnexstudio.panelglass.core.pipeline

import android.graphics.Bitmap
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.TextLine
import com.smnexstudio.panelglass.core.ocr.TextDetector
import com.smnexstudio.panelglass.core.ocr.seam.EdgeImage
import com.smnexstudio.panelglass.core.ocr.seam.toEdge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * The seam asks the app's own detector about one picture: the two strips joined, so a line cut by the join is one line in
 * one band rather than half a line in each of two.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DetectorSeamTextSourceTest {

    private fun strip(width: Int, height: Int) = EdgeImage(width, height, IntArray(width * height) { 0xFFFFFFFF.toInt() })

    /** Answers one line over the whole band, and remembers what it was shown. */
    private class Recorder(private val line: IntRect) : TextDetector {
        var width = -1
        var height = -1
        override suspend fun detect(bitmap: Bitmap, lang: Lang): List<TextLine> {
            width = bitmap.width
            height = bitmap.height
            return listOf(TextLine(line, "とぎれた"))
        }

        override suspend fun warmUp(lang: Lang) = Unit
        override fun close() = Unit
    }

    @Test
    fun theTwoStripsAreOnePictureAndTheLinesComeBackInItsCoordinates() {
        val line = IntRect(10, 20, 200, 30)
        val detector = Recorder(line)
        val source = DetectorSeamTextSource(detector, Lang.JA)

        val lines = source.lines(strip(width = 400, height = 64), strip(width = 400, height = 64))

        assertTrue("the band is the two strips stacked: ${detector.width}", detector.width == 400)
        assertEquals(128, detector.height)
        assertEquals(1, lines.size)
        assertEquals(line, lines[0].rect)
    }

    @Test
    fun aNarrowerLowerPageJoinsOnTheCommonColumns() {
        val detector = Recorder(IntRect(0, 0, 10, 10))
        val source = DetectorSeamTextSource(detector, Lang.JA)
        source.lines(strip(width = 400, height = 64), strip(width = 399, height = 64))
        assertTrue("the band cannot be wider than the narrower page: ${detector.width}", detector.width == 399)
        assertEquals(128, detector.height)
    }

    /** Keeps the band it was shown, as pixels, before the source recycles it. */
    private class Pixels : TextDetector {
        var pixels = IntArray(0)
        var back: EdgeImage? = null
        override suspend fun detect(bitmap: Bitmap, lang: Lang): List<TextLine> {
            pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            // The same picture read the way the seam module reads a page: the luminance the band came in with.
            back = toEdge(bitmap)
            return emptyList()
        }

        override suspend fun warmUp(lang: Lang) = Unit
        override fun close() = Unit
    }

    /**
     * The band the detector is shown is the page's ink, not a blank picture.
     *
     * A strip is one luminance per pixel, and a luminance written straight into an ARGB_8888 bitmap is a pixel with no
     * alpha: the detector was handed a blank band, so the lettering the scan had just measured was invisible to it and
     * every crossing read as art. White and black have to come back as opaque white and black, and as the same luminance
     * the scan read.
     */
    @Test
    fun theBandTheDetectorIsShownIsThePagesInk() {
        val seen = Pixels()
        val strip = EdgeImage(2, 1, intArrayOf(255, 0))

        DetectorSeamTextSource(seen, Lang.JA).lines(strip, strip)

        assertEquals("the band is the two strips", 4, seen.pixels.size)
        assertEquals("white is opaque white", 0xFFFFFFFF.toInt(), seen.pixels[0])
        assertEquals("black is opaque black", 0xFF000000.toInt(), seen.pixels[1])
        assertEquals("and the round trip keeps the luminance", listOf(255, 0, 255, 0), seen.back?.pixels?.toList())
    }

    @Test
    fun theMissedTextPassAnswersNothingUntilItIsWired() {
        val source = DetectorSeamTextSource(Recorder(IntRect(0, 0, 1, 1)), Lang.JA)
        assertTrue(source.missedLettering(strip(10, 10), strip(10, 10)).isEmpty())
    }
}
