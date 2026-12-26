package com.smnexstudio.panelglass.core.render

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import kotlin.math.abs

/**
 * The JPEG written a band at a time, which is how a page larger than the phone can hold is still written whole.
 *
 * Checked by decoding it back with the platform decoder: a stream whose tables or bit packing were wrong would not
 * decode at all, and one whose DCT or quantisation were wrong would decode into the wrong picture.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StreamingJpegTest {
    private fun encode(w: Int, h: Int, band: Int, pixel: (Int, Int) -> Int): Bitmap {
        val out = ByteArrayOutputStream()
        val jpeg = StreamingJpeg(out, w, h, quality = 90)
        val rows = IntArray(w * band)
        var y = 0
        while (y < h) {
            val count = minOf(band, h - y)
            for (r in 0 until count) for (x in 0 until w) rows[r * w + x] = pixel(x, y + r)
            jpeg.writeRows(rows, count)
            y += count
        }
        jpeg.finish()
        val bytes = out.toByteArray()
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        return decoded ?: error("the stream did not decode (${bytes.size} bytes)")
    }

    @Test fun aFlatColourSurvivesTheRoundTrip() {
        val bmp = encode(32, 32, band = 8) { _, _ -> Color.rgb(120, 60, 200) }
        assertEquals(32, bmp.width)
        assertEquals(32, bmp.height)
        val p = bmp.getPixel(16, 16)
        assertTrue("red is kept: ${Color.red(p)}", abs(Color.red(p) - 120) <= 6)
        assertTrue("green is kept: ${Color.green(p)}", abs(Color.green(p) - 60) <= 6)
        assertTrue("blue is kept: ${Color.blue(p)}", abs(Color.blue(p) - 200) <= 6)
    }

    @Test fun anEdgeBetweenBlackAndWhiteStaysWhereItWas() {
        val bmp = encode(32, 32, band = 8) { x, _ -> if (x < 16) Color.BLACK else Color.WHITE }
        assertTrue("the left half is black", Color.red(bmp.getPixel(4, 16)) < 40)
        assertTrue("the right half is white", Color.red(bmp.getPixel(28, 16)) > 215)
    }

    @Test fun aHeightThatIsNotAWholeNumberOfMcuRowsIsWrittenWhole() {
        // Three rows: the encoder pads the last MCU row and the decoder is told the real height.
        val bmp = encode(16, 3, band = 3) { _, _ -> Color.rgb(10, 200, 10) }
        assertEquals(16, bmp.width)
        assertEquals(3, bmp.height)
        assertTrue(abs(Color.green(bmp.getPixel(8, 1)) - 200) <= 8)
    }

    @Test fun bandsOfDifferentSizesJoinWithoutASeam() {
        val whole = encode(24, 24, band = 8) { x, y -> Color.rgb(x * 8, y * 8, 128) }
        val banded = encode(24, 24, band = 5) { x, y -> Color.rgb(x * 8, y * 8, 128) }
        // The same picture written in bands of five rows: a seam would show as a row that differs from its neighbours.
        for (y in 0 until 24) {
            val a = whole.getPixel(12, y)
            val b = banded.getPixel(12, y)
            assertTrue("row $y matches: ${Color.red(a)} vs ${Color.red(b)}", abs(Color.red(a) - Color.red(b)) <= 10)
        }
    }
}
