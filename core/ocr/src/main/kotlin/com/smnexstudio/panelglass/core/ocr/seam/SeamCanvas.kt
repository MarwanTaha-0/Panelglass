package com.smnexstudio.panelglass.core.ocr.seam

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import java.io.File

/**
 * The two pages' halves of one element, joined at the seam: the pixels a unit is cut, cleaned and read from.
 *
 * The strip band the scan planned is two slices of the two pages' edges, and an element the join cut can be taller than
 * that: a balloon two hundred rows into the page above has its top outside the strip. The canvas is the element's own
 * rows - the upper page's last rows of it, then the lower page's first rows of it - read with a region decoder so a page
 * of forty megapixels costs the element's rows and nothing more.
 *
 * It is the band the rest of the pass already works in: [band] gives the same [SeamBandGeometry] the scan builds, so
 * [splitAtSeam], [bandCrop] and the layer store take a canvas without knowing it is one.
 */
class SeamCanvas(
    val width: Int,
    /** Rows of the joined element: the upper half's rows and the lower half's, end to end. */
    val rows: Int,
    /** The row of the lower page's first row: the join, in the canvas's own rows. */
    val seamRow: Int,
    /** ARGB, row-major at [width]. */
    val pixels: IntArray,
) {
    init {
        require(width > 0) { "a canvas needs a width" }
        require(seamRow in 1 until rows) { "the join must leave rows on both sides: $seamRow of $rows" }
        require(pixels.size == width * rows) { "the canvas is ${width}x$rows, the pixels are ${pixels.size}" }
    }

    /** The same canvas as the geometry the seam helpers take, given the upper page's height. */
    fun band(abovePageHeight: Int): SeamBandGeometry =
        SeamBandGeometry(width = width, rows = rows, seamRowInBand = seamRow, abovePageHeight = abovePageHeight)

    /**
     * The same rows, cut to the columns `left until right`.
     *
     * A canvas read from the pages is as wide as the page; the unit's band is the element's own columns. Everything the
     * seam helpers cut - the crop, the split - is expressed in the band, so the canvas has to be the band before any of
     * them sees it, or each of them is talking about a different rectangle.
     */
    fun cropped(left: Int, right: Int): SeamCanvas {
        val l = left.coerceIn(0, width - 1)
        val r = right.coerceIn(l + 1, width)
        if (l == 0 && r == width) return this
        val w = r - l
        val out = IntArray(w * rows)
        for (y in 0 until rows) System.arraycopy(pixels, y * width + l, out, y * w, w)
        return SeamCanvas(w, rows, seamRow, out)
    }

    /** The canvas as luminance, row-major: what the engine's crop and the seam detector read. */
    fun luminance(): IntArray = IntArray(pixels.size) { i -> lum(pixels[i]) }

    companion object {
        /** The luminance of one ARGB pixel, by the same weights the detector's own edge images use. */
        fun lum(argb: Int): Int {
            val r = (argb shr 16) and 0xFF
            val g = (argb shr 8) and 0xFF
            val b = argb and 0xFF
            return (r * 299 + g * 587 + b * 114) / 1000
        }

        /**
         * The rows `top until bottom` of one page, as ARGB, at the page's own width.
         *
         * Null when the file cannot be decoded or the rows are not inside it: a canvas that cannot be read is a unit the
         * caller does not build, never a crop of the wrong rows. A region decoder is used rather than the whole page -
         * the element is a few hundred rows of a page that can be several thousand.
         */
        fun readRows(file: File, top: Int, bottom: Int): IntArray? {
            if (!file.isFile || bottom <= top || top < 0) return null
            val decoder = try {
                @Suppress("DEPRECATION")
                BitmapRegionDecoder.newInstance(file.absolutePath, false)
            } catch (e: Exception) {
                return null
            } ?: return null
            var bitmap: Bitmap? = null
            try {
                val height = decoder.height
                if (bottom > height) return null
                val width = decoder.width
                if (width <= 0) return null
                bitmap = decoder.decodeRegion(Rect(0, top, width, bottom), BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }) ?: return null
                val out = IntArray(bitmap.width * bitmap.height)
                bitmap.getPixels(out, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                return out
            } catch (e: Exception) {
                return null
            } finally {
                bitmap?.recycle()
                decoder.recycle()
            }
        }

        /**
         * The two halves joined: [above] first, then [below], both already at [width].
         *
         * The width is the narrower of the two, and both are cut to their common columns from the centre - the same rule
         * the strip comparison uses, so a page scanned a little wider than its neighbour does not become a different
         * element.
         */
        fun join(above: IntArray, aboveWidth: Int, aboveRows: Int, below: IntArray, belowWidth: Int, belowRows: Int): SeamCanvas? {
            if (aboveRows <= 0 || belowRows <= 0) return null
            val width = minOf(aboveWidth, belowWidth)
            if (width <= 0) return null
            if (above.size < aboveWidth * aboveRows || below.size < belowWidth * belowRows) return null
            val aboveLeft = (aboveWidth - width) / 2
            val belowLeft = (belowWidth - width) / 2
            val rows = aboveRows + belowRows
            val out = IntArray(width * rows)
            for (y in 0 until aboveRows) {
                System.arraycopy(above, y * aboveWidth + aboveLeft, out, y * width, width)
            }
            for (y in 0 until belowRows) {
                System.arraycopy(below, y * belowWidth + belowLeft, out, (aboveRows + y) * width, width)
            }
            return SeamCanvas(width = width, rows = rows, seamRow = aboveRows, pixels = out)
        }
    }
}
