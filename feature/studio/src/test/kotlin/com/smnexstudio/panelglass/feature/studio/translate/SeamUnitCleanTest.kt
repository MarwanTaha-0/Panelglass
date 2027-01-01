package com.smnexstudio.panelglass.feature.studio.translate

import android.graphics.Bitmap
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TextLine
import com.smnexstudio.panelglass.core.ocr.seam.SeamAmbiguity
import com.smnexstudio.panelglass.core.ocr.seam.SeamCanvas
import com.smnexstudio.panelglass.core.ocr.Inpainter
import com.smnexstudio.panelglass.core.render.PageCleaner
import com.smnexstudio.panelglass.core.render.TextEraser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The unit's canvas, cleaned as one balloon: the lettering it was cut through has to be gone from the pixels.
 *
 * This is the one path in the seam work with no counters of its own in the run's log - the page's clean writes the erase
 * method and the glyph counts, the unit's clean writes only the shape it traced - so three reports of "the source text
 * is still under the Arabic" could not be tied to anything. Driven here on a canvas built by the test, with the region
 * [unitCanvasBubble] builds from the two halves the pass keeps: a dark balloon whose lettering is white, which is the
 * case chapter 377 showed on pages 28 and 29 and the case a luma-keyed eraser loses.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class SeamUnitCleanTest {
    private val cleaner = PageCleaner(TextEraser(), Inpainter.NONE)

    private val width = 120
    private val aboveRows = 40
    private val belowRows = 30
    private val rows = aboveRows + belowRows

    /** The balloon's own paper: dark, and its lettering white - the pair a luma measurement cannot tell from art. */
    private val paper = 0xFF383C6B.toInt()
    private val ink = 0xFFFFFFFF.toInt()

    /** Two lines on the page above and one on the page below, in the rows the reader's boxes name. */
    private fun canvasPixels(): IntArray {
        val pixels = IntArray(width * rows) { paper }
        fun bar(x0: Int, x1: Int, y0: Int, y1: Int) {
            for (y in y0 until y1) for (x in x0 until x1) pixels[y * width + x] = ink
        }
        bar(30, 90, 10, 20)
        bar(30, 90, 24, 34)
        bar(40, 80, aboveRows + 8, aboveRows + 18)
        return pixels
    }

    private fun inkCount(): Int = canvasPixels().count { it == ink }

    private fun aboveRegion() = SeamAmbiguity.Detected(
        kind = RegionKind.ENCLOSED,
        box = IntRect(20, 10, 100, aboveRows),
        container = IntRect(10, 0, 110, aboveRows),
        lines = listOf(TextLine(IntRect(30, 10, 90, 20), "a"), TextLine(IntRect(30, 24, 90, 34), "b")),
        bgColor = paper,
        text = "a b",
    )

    private fun belowRegion() = SeamAmbiguity.Detected(
        kind = RegionKind.ENCLOSED,
        box = IntRect(20, 0, 100, belowRows),
        container = IntRect(10, 0, 110, belowRows),
        lines = listOf(TextLine(IntRect(40, 8, 80, 18), "c")),
        bgColor = paper,
        text = "c",
    )

    private fun cleaned(target: String = "نصٌّ مترجم"): IntArray {
        val pixels = canvasPixels()
        val canvas = SeamCanvas(width, rows, aboveRows, pixels)
        val bubble = unitCanvasBubble(
            canvas, aboveTop = 0, cropLeft = 0,
            above = aboveRegion(), below = belowRegion(), outline = null, target = target,
        )
        val bitmap = Bitmap.createBitmap(width, rows, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, width, 0, 0, width, rows)
        val out = cleaner.clean(bitmap, listOf(bubble), emptyList())
        val result = IntArray(out.width * out.height)
        out.getPixels(result, 0, out.width, 0, 0, out.width, out.height)
        return result
    }

    /**
     * Not one of the line's pixels is left: the line the join was cut through is gone from the canvas the export draws.
     *
     * The lettering is white on a dark balloon, so a pixel that is still the ink is the source text the reader would see
     * under the Arabic. Counted rather than sampled: a handful of surviving pixels at the edge of a glyph is the same
     * defect as the whole line.
     */
    @Test
    fun theLetteringTheJoinCutThroughIsGoneFromTheCleanedCanvas() {
        val result = cleaned()
        val left = (0 until result.size).count { result[it] == ink }
        assertEquals("no glyph pixel of the unit's own lettering survives the clean", 0, left)
    }

    /**
     * And this is the whole defect, pinned: a bubble with no line is a bubble the cleaner does not touch.
     *
     * `PageCleaner.cleansable` refuses a bubble whose translated text is blank, so a unit built without its line came
     * back as the page's own pixels - every one of the lettering's pixels still there - and the two halves written from
     * it were the source, drawn under the Arabic. That is why all five units of chapter 377 showed their source text
     * and why the unit's clean had no counters: `cleanBubble` never ran.
     */
    @Test
    fun aUnitWithNoLineIsACanvasTheCleanerNeverTouches() {
        val result = cleaned(target = "")
        val left = (0 until result.size).count { result[it] == ink }
        assertEquals("the line handed over is what makes the clean happen at all", inkCount(), left)
    }

    /** And the balloon is still there: a clean that erased the whole canvas would pass the count above and lose the art. */
    @Test
    fun theBalloonsOwnPaperSurvivesTheClean() {
        val result = cleaned()
        val paperLeft = (0 until result.size).count { result[it] == paper }
        assertTrue(
            "the balloon's paper is what the clean fills with, not something it removes: $paperLeft of ${result.size}",
            paperLeft > result.size / 2,
        )
    }
}
