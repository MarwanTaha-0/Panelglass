package com.smnexstudio.panelglass.feature.studio.cover

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The crop that goes into the save folder.
 *
 * A cover the batch writes is the picture he framed on the cover screen, not the same picture with a default window taken
 * out of it. These tests hold the two ends of that: the window the preview draws is the window that gets encoded, and a
 * picture framed at the top does not come out as the picture framed at the bottom.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CoverCropTest {

    /**
     * A picture tall enough to have room above and below the 2 : 3 window, in three bands of different colour, so a
     * window taken from the top and one taken from the bottom cannot encode to the same bytes.
     */
    private fun picture(w: Int = 300, h: Int = 900): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint()
        paint.color = Color.RED
        canvas.drawRect(0f, 0f, w.toFloat(), h / 3f, paint)
        paint.color = Color.GREEN
        canvas.drawRect(0f, h / 3f, w.toFloat(), 2 * h / 3f, paint)
        paint.color = Color.BLUE
        canvas.drawRect(0f, 2 * h / 3f, w.toFloat(), h.toFloat(), paint)
        return bmp
    }

    @Test
    fun `a picture framed at the top does not come out as the picture framed at the bottom`() {
        val bmp = picture()
        val top = CoverCrop.encode(bmp, 0f, -1f, CoverCrop.W, CoverCrop.H)
        val middle = CoverCrop.encode(bmp, 0f, 0f, CoverCrop.W, CoverCrop.H)
        val bottom = CoverCrop.encode(bmp, 0f, 1f, CoverCrop.W, CoverCrop.H)

        assertFalse("the top window must not write the default one", top.contentEquals(middle))
        assertFalse("the bottom window must not write the default one", bottom.contentEquals(middle))
        assertFalse("the two ends must not write each other", top.contentEquals(bottom))
        bmp.recycle()
    }

    @Test
    fun `the written cover is the window the preview draws`() {
        val bmp = picture()
        val window = CoverCrop.window(bmp.width, bmp.height, 0f, 1f)
        // What the preview shows at the bottom: the colour of the window's own centre, taken from the picture itself.
        val shown = bmp.getPixel((window[0] + window[2]) / 2, (window[1] + window[3]) / 2)

        val written = CoverCrop.encode(bmp, 0f, 1f, CoverCrop.W, CoverCrop.H)
        val decoded = android.graphics.BitmapFactory.decodeByteArray(written, 0, written.size)
        val writtenColour = decoded.getPixel(decoded.width / 2, decoded.height / 2)

        assertEquals(Color.BLUE, shown)
        // JPEG is lossy, so the bands are compared by which one they are, not by an exact number.
        assertEquals(Color.BLUE, dominantBand(writtenColour))
        assertTrue(written.size > 0)
        decoded.recycle()
        bmp.recycle()
    }

    /** Which of the three bands a colour belongs to: the red, green or blue of the test picture. */
    private fun dominantBand(colour: Int): Int = when {
        Color.red(colour) >= Color.green(colour) && Color.red(colour) >= Color.blue(colour) -> Color.RED
        Color.green(colour) >= Color.blue(colour) -> Color.GREEN
        else -> Color.BLUE
    }
}
