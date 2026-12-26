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
 * The PNG written a band at a time, decoded back with the platform decoder: a stream whose chunks or deflate stream
 * were wrong would not decode, and one whose rows were packed wrong would decode into the wrong picture.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StreamingPngTest {
    private fun encode(w: Int, h: Int, band: Int, pixel: (Int, Int) -> Int): Bitmap {
        val out = ByteArrayOutputStream()
        val png = StreamingPng(out, w, h)
        val rows = IntArray(w * band)
        var y = 0
        while (y < h) {
            val count = minOf(band, h - y)
            for (r in 0 until count) for (x in 0 until w) rows[r * w + x] = pixel(x, y + r)
            png.writeRows(rows, count)
            y += count
        }
        png.finish()
        val bytes = out.toByteArray()
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error("the stream did not decode")
    }

    @Test fun aPageWrittenInBandsIsTheSamePage() {
        val bmp = encode(40, 30, band = 7) { x, y -> Color.rgb(x * 6, y * 8, 90) }
        assertEquals(40, bmp.width)
        assertEquals(30, bmp.height)
        // Lossless: every pixel is exactly what went in, wherever the band boundary fell.
        for (y in listOf(0, 6, 7, 8, 29)) {
            val p = bmp.getPixel(20, y)
            assertEquals("row $y red", 20 * 6, Color.red(p))
            assertEquals("row $y green", y * 8, Color.green(p))
            assertEquals("row $y blue", 90, Color.blue(p))
        }
    }

    @Test fun aSingleRowPageIsWrittenWhole() {
        val bmp = encode(9, 1, band = 1) { _, _ -> Color.rgb(1, 2, 3) }
        assertEquals(9, bmp.width)
        assertEquals(1, bmp.height)
        assertTrue(abs(Color.red(bmp.getPixel(8, 0)) - 1) <= 1)
    }
}
