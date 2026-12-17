package com.smnexstudio.panelglass.core.data.studio

import android.graphics.BitmapFactory
import kotlin.math.abs
import kotlin.math.max

/**
 * Whether two cover pictures are the same picture, for the cover grid.
 *
 * The user's rule is that the same series twice is fine and the same picture twice is not, and the catalogues serve the
 * same artwork from three different hosts, so an address comparison cannot see it: AniList, MangaDex and Kitsu give one
 * picture three URLs. What they do not change is the picture itself, so this compares the picture.
 *
 * The print is a **dHash**: the picture reduced to a 9x8 grid of mean brightness, each sample compared with the one to its
 * right, one bit per comparison. Measured against the real covers of one series, and against re-encodes of them:
 *
 * | change to the same artwork | bits of 64 that move |
 * | --- | --- |
 * | re-encoded, resized to 100/200/300/512 px | 0-1 |
 * | brightness or contrast +15% | 0-1 |
 * | 3% cropped off | 2-5 |
 * | 8% cropped off | 6-17 |
 * | a 6%-tall watermark band added | 2 |
 *
 * and two genuinely different covers of the same series sat 22-32 bits apart. So [SAME_PICTURE_BITS] of 10 sits in the
 * gap: it catches a re-encode, a resize and a light crop, and does not merge two different covers.
 *
 * Two things it will not catch, both deliberate: art framed very differently (an 8% crop on both axes already reads as 17
 * bits), and a redrawn or "remastered" version. And because a flat picture - a plain white cover with a small logo - hashes
 * to all zeros or all ones, a degenerate print is never treated as a repeat: a hash that carries no information must not
 * decide that two covers are one.
 */
object CoverHash {

    /** How many of the 64 bits may differ and still be the same picture. */
    const val SAME_PICTURE_BITS = 10

    /**
     * The smallest side a picture is decoded to before hashing. Two covers reduced to an 8x8 grid collide when they are
     * nearly flat; at 128 px the shapes are still distinct.
     */
    const val DECODE_MIN_PX = 128

    /** How far two aspect ratios may differ, as a share of the larger, and still be one picture. */
    const val SAME_ASPECT_SHARE = 0.12f

    /**
     * A cover's picture, in the form two of them can be compared by. [aspect] is width over height, [mean] the average
     * brightness 0..255, [hash] the 64-bit dHash, and [width]/[height] the picture's own pixel size - the size it was
     * served at, not the size it was decoded to - which is what tells a sharp copy of a cover from a small one.
     */
    data class Print(val hash: Long, val aspect: Float, val mean: Int, val width: Int = 0, val height: Int = 0) {
        /** True when this print carries no shape at all, so it can never be used to call two pictures the same. */
        val degenerate: Boolean get() = hash == 0L || hash == -1L

        /** The picture's pixel area, 0 when its size was never recorded. */
        val area: Long get() = width.toLong() * height
    }

    /** Whether [a] and [b] are the same picture. */
    fun same(a: Print, b: Print): Boolean {
        if (a.degenerate || b.degenerate) return false
        val larger = max(a.aspect, b.aspect)
        if (larger > 0f && abs(a.aspect - b.aspect) / larger > SAME_ASPECT_SHARE) return false
        return java.lang.Long.bitCount(a.hash xor b.hash) <= SAME_PICTURE_BITS
    }

    /**
     * The print of an ARGB image. [sourceWidth] and [sourceHeight] are the size the picture was served at, which may be
     * larger than the [width] and [height] it was decoded to; they are what the print remembers as its own size.
     */
    fun print(pixels: IntArray, width: Int, height: Int, sourceWidth: Int = width, sourceHeight: Int = height): Print {
        var sum = 0L
        for (px in pixels) sum += luminance(px)
        val mean = if (pixels.isEmpty()) 0 else (sum / pixels.size).toInt()
        val aspect = if (height == 0) 0f else width.toFloat() / height
        return Print(dhash(pixels, width, height), aspect, mean, sourceWidth, sourceHeight)
    }

    /**
     * The dHash of an ARGB image: nine columns by eight rows of mean brightness, each row's neighbouring samples compared.
     *
     * Each cell is the average over its share of the picture, so the print does not depend on the size the catalogue
     * happened to serve: 230x326 from one and 390x554 from another give the same bits.
     */
    fun dhash(pixels: IntArray, width: Int, height: Int): Long {
        if (width <= 0 || height <= 0 || pixels.isEmpty()) return 0L
        val cells = Array(8) { LongArray(9) }
        for (row in 0 until 8) {
            val y0 = row * height / 8
            val y1 = max(y0 + 1, (row + 1) * height / 8).coerceAtMost(height)
            for (col in 0 until 9) {
                val x0 = col * width / 9
                val x1 = max(x0 + 1, (col + 1) * width / 9).coerceAtMost(width)
                var sum = 0L
                var n = 0
                for (y in y0 until y1) for (x in x0 until x1) {
                    sum += luminance(pixels[y * width + x])
                    n++
                }
                cells[row][col] = if (n == 0) 0L else sum / n
            }
        }
        var bits = 0L
        var index = 0
        for (row in 0 until 8) for (col in 0 until 8) {
            if (cells[row][col] > cells[row][col + 1]) bits = bits or (1L shl index)
            index++
        }
        return bits
    }

    /** The print of an encoded picture, or null when it cannot be decoded. */
    fun print(bytes: ByteArray): Print? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= DECODE_MIN_PX && bounds.outHeight / (sample * 2) >= DECODE_MIN_PX) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) }.getOrNull() ?: return null
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        // The shape comes from the pixels that were decoded; the size it reports is the size it was served at.
        val print = print(pixels, bitmap.width, bitmap.height, bounds.outWidth, bounds.outHeight)
        bitmap.recycle()
        return print
    }

    private fun luminance(argb: Int): Long {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        return (r * 299L + g * 587L + b * 114L) / 1000L
    }
}
