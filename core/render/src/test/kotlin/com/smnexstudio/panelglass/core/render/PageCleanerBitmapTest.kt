package com.smnexstudio.panelglass.core.render

import android.graphics.Bitmap
import com.smnexstudio.panelglass.core.model.Bubble
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Pt
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TextLine
import com.smnexstudio.panelglass.core.model.TextRegion
import com.smnexstudio.panelglass.core.ocr.Inpainter
import com.smnexstudio.panelglass.core.ocr.raster.Raster
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.random.Random

/**
 * The bitmap overload cleans the page's own pixels instead of a copy of them, and gives the same page as before.
 *
 * What this proves: the result is identical to the two-step path it replaces, and the caller's own pixels are not
 * changed. What it does not prove: that less memory is used. The saving is one full-page buffer and a unit test cannot
 * see memory; that claim rests on the code dropping the copy, not on this test.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PageCleanerBitmapTest {

    private val cleaner = PageCleaner(TextEraser(), Inpainter.NONE)
    private val white = Raster.rgb(255, 255, 255)
    private val black = Raster.rgb(0, 0, 0)

    /** A 300 × 300 page of hatched art with a white balloon (60..240) holding black "glyph" bars. */
    private fun page(): Raster {
        val rnd = Random(3)
        val r = Raster(300, 300, IntArray(300 * 300) { val v = 90 + rnd.nextInt(60); Raster.rgb(v, v, v) })
        for (y in 60 until 240) for (x in 60 until 240) r.set(x, y, white)
        for (i in 60 until 240) { r.set(i, 60, black); r.set(i, 239, black); r.set(60, i, black); r.set(239, i, black) }
        var x = 104
        while (x < 196) { for (y in 110 until 190) for (k in 0 until 4) r.set(x + k, y, black); x += 12 }
        return r
    }

    private val textBox = IntRect(100, 105, 200, 195)
    private val region = TextRegion(
        bbox = textBox, kind = RegionKind.ENCLOSED, text = "テスト", container = IntRect(60, 60, 240, 240),
        bgColor = white, fgColor = black, lines = listOf(TextLine(textBox, "テスト", fontSizePx = 30f)),
    )
    private fun rect(l: Float, t: Float, r: Float, b: Float) = listOf(Pt(l, t), Pt(r, t), Pt(r, b), Pt(l, b))
    private val bubble = Bubble(
        id = 1, pageId = 1, order = 0, kind = RegionKind.ENCLOSED, polygon = rect(70f, 70f, 230f, 230f),
        sourceText = "テスト", translatedText = "Test", region = region,
    )

    /**
     * A page the caller owns is cleaned where it lies: the same bitmap comes back, holding the cleaned pixels.
     *
     * This is the saving: a clean used to hold the page, the pixels read out of it and a second full-page bitmap at
     * once. A unit test cannot see memory; what it can see is that no second bitmap is made and the result is the page
     * the cleaner was given.
     */
    @Test fun aMutablePageIsCleanedInPlace() {
        val original = page()
        val bitmap = Bitmap.createBitmap(original.argb, 300, 300, Bitmap.Config.ARGB_8888)
        val mutable = bitmap.copy(Bitmap.Config.ARGB_8888, true)!!

        val cleaned = cleaner.clean(mutable, listOf(bubble), emptyList())

        assertTrue("the page it was given comes back, not a copy", cleaned === mutable)
        val out = IntArray(300 * 300)
        cleaned.getPixels(out, 0, 300, 0, 0, 300, 300)
        assertArrayEquals(
            "and holds the same page the other two ways give",
            cleaner.clean(original, listOf(bubble), emptyList()).argb,
            out,
        )
    }

    @Test fun theBitmapOverloadGivesTheSamePageAsCleaningThePixels() {
        val original = page()
        val bitmap = Bitmap.createBitmap(original.argb, 300, 300, Bitmap.Config.ARGB_8888)

        val fromBitmap = cleaner.clean(bitmap, listOf(bubble), emptyList())
        val out = IntArray(300 * 300)
        fromBitmap.getPixels(out, 0, 300, 0, 0, 300, 300)

        assertArrayEquals("the same page either way", cleaner.clean(original, listOf(bubble), emptyList()).argb, out)
        // The page handed in is still the page: the cleaner works on its own pixels, not the caller's.
        assertArrayEquals("the original raster is not changed", page().argb, original.argb)
    }
}
