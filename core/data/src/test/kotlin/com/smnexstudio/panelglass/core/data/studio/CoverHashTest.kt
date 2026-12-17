package com.smnexstudio.panelglass.core.data.studio

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The cover print, on pictures built here rather than downloaded: what has to hold is that one artwork at two sizes is
 * one print, two artworks are not, and a flat picture never decides anything.
 */
class CoverHashTest {

    /** A picture of [w] x [h] whose colour is decided by the pixel's own place in it, so it can be drawn at any size. */
    private fun picture(w: Int, h: Int, shade: (Double, Double) -> Int): IntArray =
        IntArray(w * h) { i ->
            val x = (i % w + 0.5) / w
            val y = (i / w + 0.5) / h
            val v = shade(x, y)
            (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }

    /** Left half dark, right half bright, with a diagonal band across it: enough shape to be a cover. */
    private val stripes: (Double, Double) -> Int = { x, y ->
        when {
            x + y < 0.7 -> 30
            (x * 4).toInt() % 2 == 0 -> 210
            else -> 120
        }
    }

    /** A different picture: a bright disc on a dark field with a bright foot. */
    private val disc: (Double, Double) -> Int = { x, y ->
        val dx = x - 0.45
        val dy = y - 0.4
        when {
            dx * dx + dy * dy < 0.09 -> 235
            y > 0.8 -> 200
            else -> 40
        }
    }

    @Test fun oneArtworkAtTwoSizesIsOnePrint() {
        val big = CoverHash.print(picture(230, 326, stripes), 230, 326)
        val small = CoverHash.print(picture(100, 142, stripes), 100, 142)
        val wide = CoverHash.print(picture(390, 554, stripes), 390, 554)
        assertTrue(CoverHash.same(big, small), "the same artwork at 100 px compared different: $big against $small")
        assertTrue(CoverHash.same(big, wide), "the same artwork at 390 px compared different: $big against $wide")
        assertEquals(0, java.lang.Long.bitCount(big.hash xor wide.hash), "the same artwork at another size moved bits")
    }

    @Test fun aReEncodeOfTheSameArtworkIsTheSamePrint() {
        val clean = CoverHash.print(picture(200, 280, stripes), 200, 280)
        // The same picture with a little noise in every channel, which is what a re-encode looks like.
        val pixels = picture(200, 280, stripes)
        for (i in pixels.indices) {
            val v = pixels[i] and 0xFF
            val n = (v + (if (i % 3 == 0) 4 else -4)).coerceIn(0, 255)
            pixels[i] = (0xFF shl 24) or (n shl 16) or (n shl 8) or n
        }
        assertTrue(CoverHash.same(clean, CoverHash.print(pixels, 200, 280)), "a re-encode compared as a different picture")
    }

    @Test fun twoArtworksAreTwoPrints() {
        val a = CoverHash.print(picture(230, 326, stripes), 230, 326)
        val b = CoverHash.print(picture(230, 326, disc), 230, 326)
        assertFalse(CoverHash.same(a, b), "two different pictures compared the same: $a against $b")
        assertTrue(
            java.lang.Long.bitCount(a.hash xor b.hash) > CoverHash.SAME_PICTURE_BITS,
            "the two pictures are only ${java.lang.Long.bitCount(a.hash xor b.hash)} bits apart, too close for the rule",
        )
    }

    @Test fun aFlatPictureNeverDecidesThatTwoCoversAreOne() {
        val white = CoverHash.print(picture(200, 280) { _, _ -> 255 }, 200, 280)
        val black = CoverHash.print(picture(200, 280) { _, _ -> 0 }, 200, 280)
        assertTrue(white.degenerate, "a plain white cover did not read as a print with no shape in it")
        assertTrue(black.degenerate, "a plain black cover did not read as a print with no shape in it")
        assertFalse(CoverHash.same(white, black), "two flat covers were called the same picture")
        assertFalse(CoverHash.same(white, white), "a flat cover was called a repeat of itself, which would hide a real tile")
    }

    @Test fun aDifferentShapeOfCoverIsNotTheSamePicture() {
        val tall = CoverHash.print(picture(230, 326, stripes), 230, 326)
        val wide = CoverHash.print(picture(326, 230, stripes), 326, 230)
        assertFalse(CoverHash.same(tall, wide), "a cover and its sideways crop were called one picture")
    }

    @Test fun aPictureWithNoPixelsIsHandledRatherThanGuessedAt() {
        val empty = CoverHash.print(IntArray(0), 0, 0)
        assertEquals(0L, empty.hash)
        assertTrue(empty.degenerate)
    }
}
