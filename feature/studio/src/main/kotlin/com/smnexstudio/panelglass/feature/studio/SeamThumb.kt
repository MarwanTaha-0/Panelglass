package com.smnexstudio.panelglass.feature.studio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.util.LruCache
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.data.studio.SeamLayer
import com.smnexstudio.panelglass.core.model.SeamRow
import com.smnexstudio.panelglass.core.ocr.seam.bandLeftOn
import java.io.File
import kotlin.math.max

/**
 * The picture a seam unit's cell draws: the element the join cut, cut out of the two pages it was cut from.
 *
 * The unit's line is one element spread across two files, so the crop is two regions - the bottom of the page above and
 * the top of the page below - joined at the seam row and then narrowed to the unit's own box with a small margin around
 * it. That is what makes a cell readable at a tile's size: the band's two full strips say nothing about the bubble, and
 * the box says everything.
 *
 * Decoded with [BitmapRegionDecoder] so the rest of each page is never decoded, at a sample size chosen for the tile and
 * never finer than it. Both decoders are closed before returning, and a format that refuses region decoding falls back
 * to an ordinary downscaled decode of the page rather than drawing nothing.
 *
 * Cached in memory by [keyOf]: the unit's own id and box, and both files as the disk reports them, so a page replaced in
 * place is a new picture and a cell scrolled away and back costs nothing.
 */
internal object SeamThumbs {
    /** The margin around the unit's box, in band pixels: enough for the bubble's own edge, not enough to bring a neighbour. */
    private const val MARGIN_PX = 10

    /** What a whole page may cost when a format will not give a region: one bitmap, and the crop taken out of it. */
    private const val WHOLE_PAGE_BYTES = 16L * 1024 * 1024

    /**
     * Which path a crop came by: the region decoder, or the whole page downscaled.
     *
     * Counted because the two look the same in a picture and only one of them is the decode this was built for - a
     * runtime that cannot decode a region silently falls back, and that is worth knowing rather than guessing.
     */
    var regionDecodes = 0
        private set
    var wholePageDecodes = 0
        private set

    /**
     * How a region decoder is opened, behind a field so a test can hand over one that works.
     *
     * A runtime that answers a region with a blank bitmap is not a runtime this code can tell apart from one that cut the
     * region properly - the picture is the same shape either way - so the test that checks the crop's pixels opens the
     * decoder itself. On a device this is the path overload, which streams the file instead of holding it.
     */
    internal var openRegion: (File) -> BitmapRegionDecoder? = { file ->
        @Suppress("DEPRECATION")
        BitmapRegionDecoder.newInstance(file.absolutePath, false)
    }

    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    /** The cached picture for this unit, if it is still the picture of these files. */
    fun cached(unit: SeamRow, above: File?, below: File?, layer: SeamLayer? = null): Bitmap? =
        if (above == null || below == null) null else cache.get(keyOf(unit, above, below, layer))

    /**
     * The unit's crop, decoded now. [targetPx] is the cell's width in pixels: the sample size is chosen for it, so a
     * 4000-pixel-wide page costs what the cell shows and not what the file holds.
     */
    fun load(unit: SeamRow, above: File, below: File, targetPx: Int, layer: SeamLayer? = null): Bitmap? {
        val key = keyOf(unit, above, below, layer)
        cache.get(key)?.let { return it }
        val bitmap = runCatching { decode(unit, above, below, targetPx, layer) }.getOrNull() ?: return null
        cache.put(key, bitmap)
        return bitmap
    }

    /** What makes this picture this picture: the unit, its box, and both files as they are now. */
    fun keyOf(unit: SeamRow, above: File, below: File, layer: SeamLayer? = null): String =
        // Size and time both: a file replaced in place within the same second keeps its timestamp and is a different
        // picture, and a page written again at the same moment is exactly what a re-run does. The balloon and the outline
        // are part of the crop now, so they are part of the key: a unit cleaned again crops differently.
        "${unit.id}:${unit.unitId}:${unit.boxLeft},${unit.boxTop},${unit.boxRight},${unit.boxBottom}:" +
            "${layer?.balloon}:${layer?.polygon?.joinToString(",")}:" +
            "${above.path}@${above.length()}@${above.lastModified()}:${below.path}@${below.length()}@${below.lastModified()}"

    internal fun decode(unit: SeamRow, above: File, below: File, targetPx: Int, layer: SeamLayer? = null): Bitmap? {
        if (!above.isFile || !below.isFile) return null
        val box = cropBox(unit, widthOf(above), widthOf(below), layer) ?: return null
        val out = Bitmap.createBitmap(box.width, box.aboveRows + box.belowRows, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        var drew = false
        if (box.aboveRows > 0) {
            val part = region(
                above, Rect(box.above.left, box.above.top, box.above.right, box.above.bottom),
                box.width, box.aboveRows, targetPx,
            )
            if (part != null) {
                canvas.drawBitmap(part, Rect(0, 0, part.width, part.height), Rect(0, 0, box.width, box.aboveRows), Paint(Paint.FILTER_BITMAP_FLAG))
                part.recycle()
                drew = true
            }
        }
        if (box.belowRows > 0) {
            val part = region(
                below, Rect(box.below.left, box.below.top, box.below.right, box.below.bottom),
                box.width, box.belowRows, targetPx,
            )
            if (part != null) {
                canvas.drawBitmap(
                    part, Rect(0, 0, part.width, part.height),
                    Rect(0, box.aboveRows, box.width, box.aboveRows + box.belowRows), Paint(Paint.FILTER_BITMAP_FLAG),
                )
                part.recycle()
                drew = true
            }
        }
        if (!drew) {
            out.recycle()
            return null
        }
        return out
    }

    /** The box a unit's picture is cut to: the two pages' own regions, and the size the halves are drawn at. */
    internal class CropBox(
        val above: IntRect,
        val below: IntRect,
        val width: Int,
        val aboveRows: Int,
        val belowRows: Int,
    )

    /**
     * The box a unit's picture is cut to: the two regions in each page's own columns and rows, and the halves' sizes.
     *
     * The unit's box is in band columns, and the band is the narrower page's columns centred in each page -
     * SeamCanvas.join cut both pages to their common columns from the centre - so band column 0 is page column
     * `(pageW - bandWidth)/2`. Read at the band's own zero on a page wider than it, the crop came from columns to the
     * left of the element: on a 940 page joined to an 800 one, seventy of them. Null when the box is not a box.
     */
    internal fun cropBox(unit: SeamRow, aboveWidth: Int, belowWidth: Int, layer: SeamLayer? = null): CropBox? {
        // The element, not its box: the box is the lettering the reader found, and the balloon it sits in is wider - the
        // outline can reach past it on every side. A crop cut to the box plus a share of its own width is the middle of
        // the balloon, and the lettering drawn in the balloon's own columns was cut by it. The layer keeps both, in the
        // same band columns and rows as the box, so the crop is their union with [MARGIN_PX] around it.
        var left = unit.boxLeft
        var top = unit.boxTop
        var right = unit.boxRight
        var bottom = unit.boxBottom
        layer?.balloon?.let { balloon ->
            balloon.getOrNull(0)?.let { left = minOf(left, it) }
            balloon.getOrNull(1)?.let { right = maxOf(right, it) }
        }
        layer?.polygon?.takeIf { it.size >= 3 }?.let { outline ->
            left = minOf(left, outline.minOf { it.x }.toInt())
            right = maxOf(right, outline.maxOf { it.x }.toInt())
            top = minOf(top, outline.minOf { it.y }.toInt())
            bottom = maxOf(bottom, outline.maxOf { it.y }.toInt())
        }
        left = (left - MARGIN_PX).coerceAtLeast(0)
        top = (top - MARGIN_PX).coerceAtLeast(0)
        right = (right + MARGIN_PX).coerceAtMost(unit.bandWidth)
        bottom = (bottom + MARGIN_PX).coerceAtMost(unit.bandRows)
        if (right <= left || bottom <= top) return null
        val seam = unit.seamRow.coerceIn(0, unit.bandRows)
        val aboveRows = (minOf(bottom, seam) - top).coerceAtLeast(0)
        val belowRows = (bottom - maxOf(top, seam)).coerceAtLeast(0)
        val width = right - left
        val aboveLeft = left + bandLeftOn(aboveWidth, unit.bandWidth)
        val belowLeft = left + bandLeftOn(belowWidth, unit.bandWidth)
        val aboveTop = unit.abovePageHeight - seam + top
        val belowTop = maxOf(top, seam) - seam
        return CropBox(
            IntRect(aboveLeft, aboveTop, aboveLeft + width, aboveTop + aboveRows),
            IntRect(belowLeft, belowTop, belowLeft + width, belowTop + belowRows),
            width, aboveRows, belowRows,
        )
    }

    /**
     * One region of one page at a sample size chosen for [targetPx], or the whole page downscaled when this format will
     * not give a region: a wrong-looking thumbnail is worse than none, and a missing one is worse than a coarse one.
     */
    private fun region(file: File, rect: Rect, width: Int, height: Int, targetPx: Int): Bitmap? {
        val sample = sampleFor(width, targetPx)
        val decoder = try {
            openRegion(file)
        } catch (e: Exception) {
            null
        }
        if (decoder != null) {
            try {
                val bounds = Rect(rect.left, rect.top, rect.right, rect.bottom)
                if (bounds.right > decoder.width) bounds.right = decoder.width
                if (bounds.bottom > decoder.height) bounds.bottom = decoder.height
                if (bounds.left >= bounds.right || bounds.top >= bounds.bottom) return null
                val options = BitmapFactory.Options().apply { inSampleSize = sample }
                // A decoder that opens and then answers nothing is the same dead end as one that will not open: the
                // page is decoded whole and the rect cut out of it, rather than the cell losing its picture.
                decoder.decodeRegion(bounds, options)?.let { regionDecodes++; return it }
            } catch (e: Exception) {
                // A format that will not give a region: the whole page, downscaled, and the same rect cut out of it.
            } finally {
                decoder.recycle()
            }
        }
        // The whole page is a different size of thing from the crop: sampled for the tile alone, a page the review screen
        // asks about at 1080 would decode at half its width - tens of megabytes for one picture. The sample is the larger
        // of the two, so the page that comes back fits the budget and the crop is still as sharp as the tile needs.
        val wholeSample = maxOf(sample, sampleForBudget(file))
        val whole = runCatching {
            BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = wholeSample })
        }.getOrNull() ?: return null
        wholePageDecodes++
        val scaled = Rect(
            rect.left / wholeSample, rect.top / wholeSample, rect.right / wholeSample, rect.bottom / wholeSample,
        )
        if (scaled.left >= scaled.right || scaled.top >= scaled.bottom) {
            whole.recycle()
            return null
        }
        scaled.left = scaled.left.coerceIn(0, whole.width - 1)
        scaled.top = scaled.top.coerceIn(0, whole.height - 1)
        scaled.right = scaled.right.coerceIn(scaled.left + 1, whole.width)
        scaled.bottom = scaled.bottom.coerceIn(scaled.top + 1, whole.height)
        // Copied, not cut: Bitmap.createBitmap returns a bitmap that can share its pixels with the page it came from, and
        // recycling the page then leaves the crop transparent - a blank thumbnail for every format that will not give a
        // region. Drawing it into a bitmap of its own is the copy that makes the recycle safe.
        val cut = Bitmap.createBitmap(scaled.width(), scaled.height(), Bitmap.Config.ARGB_8888)
        return runCatching {
            Canvas(cut).drawBitmap(
                whole, Rect(scaled), Rect(0, 0, cut.width, cut.height), Paint(Paint.FILTER_BITMAP_FLAG),
            )
            cut
        }.also { whole.recycle() }.getOrNull()
    }

    /**
     * The smallest power of two that brings a whole page under [WHOLE_PAGE_BYTES], from its size alone.
     *
     * The size is read from the file's header, so nothing is decoded to answer it. A page already small enough comes back
     * at the crop's own sample.
     */
    /** A page's width from its header, or 0 when the file will not say: nothing is decoded to answer it. */
    private fun widthOf(file: File): Int {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        return bounds.outWidth
    }

    private fun sampleForBudget(file: File): Int {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return 1
        var sample = 1
        while (bounds.outWidth.toLong() / sample * (bounds.outHeight.toLong() / sample) * 4 > WHOLE_PAGE_BYTES &&
            sample < 64
        ) {
            sample *= 2
        }
        return sample
    }

    /**
     * Where the join sits inside the crop, as a fraction of its height: the line the cell draws across the element.
     *
     * The crop is the box with its margin, not the band, so the fraction is measured inside the rows the picture covers -
     * the band's own row of the join, less the rows the crop starts above it. Drawn from the band's fraction, the line
     * sat wherever the box happened to be in the band, which is not where the join is.
     */
    fun cutFraction(unit: SeamRow): Float {
        val top = (unit.boxTop - MARGIN_PX).coerceAtLeast(0)
        val bottom = (unit.boxBottom + MARGIN_PX).coerceAtMost(unit.bandRows)
        val rows = bottom - top
        if (rows <= 0) return 0.5f
        return ((unit.seamRow - top).toFloat() / rows).coerceIn(0f, 1f)
    }

    /**
     * Where the join sits in the cell, in the cell's own pixels: the crop's fraction mapped through the scale-and-centre
     * the cell applies to the picture.
     *
     * A cell of one shape showing a crop of another is scaled to cover the cell and centred ([ContentScale.Crop] in the
     * tile), so the join's place in the picture is not its place in the cell: a 2:1 spread in a 0.7 cell is drawn at the
     * cell's width and its own rows are shorter than the cell's height. Drawn from the fraction alone, the line sat
     * wherever the cell's height happened to be, which is the join's place only when the two shapes agree.
     *
     * Null when the cut is not inside what the cell shows: the line is then not in the picture at all, and drawing it at
     * the cell's edge would put it where the join is not.
     */
    fun cutInCell(unit: SeamRow, imageWidth: Int, imageHeight: Int, cellWidth: Float, cellHeight: Float): Float? {
        if (imageWidth <= 0 || imageHeight <= 0 || cellWidth <= 0f || cellHeight <= 0f) return null
        // The same cover scale ContentScale.Crop applies: the larger of the two ratios, then centred.
        val scale = max(cellWidth / imageWidth, cellHeight / imageHeight)
        val drawnHeight = imageHeight * scale
        val offsetY = (drawnHeight - cellHeight) / 2f
        val y = cutFraction(unit) * drawnHeight - offsetY
        return if (y < 0f || y > cellHeight) null else y
    }

    /** The largest power of two that still leaves the crop at least [targetPx] wide. */
    private fun sampleFor(width: Int, targetPx: Int): Int {
        if (targetPx <= 0) return 1
        var sample = 1
        while (width / (sample * 2) >= targetPx) sample *= 2
        return sample
    }
}
