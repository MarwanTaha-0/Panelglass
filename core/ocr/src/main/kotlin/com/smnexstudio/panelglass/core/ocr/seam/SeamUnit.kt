package com.smnexstudio.panelglass.core.ocr.seam

import com.smnexstudio.panelglass.core.model.IntRect

/**
 * The cache key of one seam unit.
 *
 * The two page hashes alone are not enough: the same two pages translated by a different engine, into a different
 * language, with different notes or a different font, are a different result, and reusing the old layer would draw stale
 * Arabic over the seam. Every input that can change the rendered layer is in the key.
 */
data class SeamUnitKey(
    val abovePageHash: String,
    val belowPageHash: String,
    /** The engine and the model that answered, as the server's own answers named them. */
    val engineId: String,
    val sourceLanguage: String,
    val targetLanguage: String,
    /** Whether sound-effect lettering is carried. */
    val sfxMode: String,
    /** Digest of the notes and the glossary that went into the request. */
    val notesDigest: String,
    val fontKey: String,
    val renderKey: String,
    /** Which rows of each page the band covers, and how tight the crop is. */
    val bandGeometry: String,
    val pipelineVersion: Int,
) {
    /** One stable string for a store key: fields in a fixed order, never locale dependent. */
    fun canonical(): String = listOf(
        abovePageHash,
        belowPageHash,
        engineId,
        sourceLanguage,
        targetLanguage,
        sfxMode,
        notesDigest,
        fontKey,
        renderKey,
        bandGeometry,
        pipelineVersion.toString(),
    ).joinToString("|")
}

/**
 * Where one seam's band sits.
 *
 * [seamRowInBand] is the row of the joined band that is the first row of the lower page, so the band is
 * `0 until seamRowInBand` of the page above and `seamRowInBand until rows` of the page below.
 */
data class SeamBandGeometry(
    val width: Int,
    val rows: Int,
    val seamRowInBand: Int,
    /**
     * The upper page's height in rows, which is what turns a band row into a row of that page.
     *
     * The band's rows above the seam are the upper page's *last* rows, not its first: band row 0 is page row
     * `abovePageHeight - seamRowInBand`. Without this the two patches and the upper page's ignore box land on the wrong
     * rows, and a page that is 2000 rows tall would be drawn at its top.
     */
    val abovePageHeight: Int,
) {
    init {
        require(width > 0) { "a band needs a width" }
        require(seamRowInBand in 1 until rows) { "the seam row must leave rows on both sides: $seamRowInBand of $rows" }
        require(abovePageHeight >= seamRowInBand) {
            "the upper page is $abovePageHeight rows tall, the band's upper half is $seamRowInBand"
        }
    }

    /** The row of the upper page that the band's row 0 is. */
    val aboveBandTop: Int get() = abovePageHeight - seamRowInBand

    /** The key's form of the geometry: it must change when the band does. */
    fun key(): String = "w${width}r${rows}s${seamRowInBand}h$abovePageHeight"
}

/**
 * Crops a band tight to the crossing element plus [marginPx], clamped to the band.
 *
 * Tight on purpose: a band that carries its neighbours lets the model read their text into the item, and then the item's
 * translation belongs to a line that is not the one crossing the seam.
 */
fun tightBand(element: IntRect, band: SeamBandGeometry, marginPx: Int): IntRect {
    val left = (element.left - marginPx).coerceAtLeast(0)
    val right = (element.right + marginPx).coerceAtMost(band.width)
    val top = (element.top - marginPx).coerceAtLeast(0)
    val bottom = (element.bottom + marginPx).coerceAtMost(band.rows)
    return IntRect(left, top, right.coerceAtLeast(left + 1), bottom.coerceAtLeast(top + 1))
}

/**
 * Where a band sits on the page it is drawn on: the band is the narrower page's columns, and it is centred in the wider
 * one - which is how [SeamCanvas.join] cut the two pages to their common columns.
 *
 * Zero for a page as wide as the band, which is every pair of pages of equal width, and `(pageWidth - bandWidth)/2` for
 * the wider one. The export, the unit's picture and the review screen all place the band by this, so a page that is a
 * little wider than its neighbour does not put the element in a different place on each of them.
 */
fun bandLeftOn(pageWidth: Int, bandWidth: Int): Int = ((pageWidth - bandWidth) / 2).coerceAtLeast(0)

/**
 * One unit's band and the box it is cropped to inside it.
 *
 * Both together, because they are one piece of arithmetic: the box is the element's line grown by the crop margin and
 * clipped to the band, and a band built from other rows would put the same box somewhere else.
 */
data class SeamUnitGeometry(val band: SeamBandGeometry, val tight: IntRect)

/**
 * The band one unit is cut in and the box it is cropped to: the single source of both.
 *
 * [planChapterSeams] builds it for every unit it plans, and the ignore's match builds it for a hit whose stored answer it
 * has to compare against - so a change to the arithmetic moves both, and a stored answer cannot start matching a
 * different join because one of the two copies moved.
 *
 * Null when there is no band to cut: no strip rows, a page with no rows to give, or a page with no columns.
 */
fun unitGeometryOf(
    aboveWidth: Int, aboveHeight: Int, belowWidth: Int, belowHeight: Int,
    line: IntRect, stripRows: Int, marginPx: Int,
): SeamUnitGeometry? {
    if (stripRows <= 0) return null
    val width = minOf(aboveWidth, belowWidth)
    if (width <= 0) return null
    val aboveRows = stripRows.coerceAtMost(aboveHeight)
    val belowRows = stripRows.coerceAtMost(belowHeight)
    if (aboveRows <= 0 || belowRows <= 0) return null
    val band = SeamBandGeometry(
        width = width,
        rows = aboveRows + belowRows,
        seamRowInBand = aboveRows,
        abovePageHeight = aboveHeight,
    )
    return SeamUnitGeometry(band, tightBand(line, band, marginPx))
}

/** What a detected region is, relative to the box the seam unit owns. */
enum class SeamRegionRole {
    /** Nothing to do with the seam: the page keeps it. */
    KEPT,

    /** The seam unit's own text: the page excludes it, by box, at every region source. */
    OWNED,

    /** The detector merged the seam text with a neighbouring line: a bail-out, never a silent loss. */
    MERGED_BAIL_OUT,
}

/**
 * Decides what one detected region is against the box the seam unit owns.
 *
 * A region is [SeamRegionRole.OWNED] when it overlaps the owned box and does not reach more than [mergeSlackPx] beyond
 * it; a region that does reach further is [SeamRegionRole.MERGED_BAIL_OUT], because the detector's single box is the
 * seam's text and somebody else's, and excluding it would lose that other line from the page.
 *
 * The exclusion is a box the detector is told to ignore, never blanked pixels: blanking would erase ink the page still
 * owns and would show as a hole if the seam unit failed.
 */
fun classifyRegion(region: IntRect, owned: IntRect, mergeSlackPx: Int): SeamRegionRole {
    val overlapLeft = maxOf(region.left, owned.left)
    val overlapRight = minOf(region.right, owned.right)
    val overlapTop = maxOf(region.top, owned.top)
    val overlapBottom = minOf(region.bottom, owned.bottom)
    val overlaps = overlapLeft < overlapRight && overlapTop < overlapBottom
    if (!overlaps) return SeamRegionRole.KEPT
    val reachesBeyond =
        region.left < owned.left - mergeSlackPx ||
            region.right > owned.right + mergeSlackPx ||
            region.top < owned.top - mergeSlackPx ||
            region.bottom > owned.bottom + mergeSlackPx
    return if (reachesBeyond) SeamRegionRole.MERGED_BAIL_OUT else SeamRegionRole.OWNED
}

/** One half of a seam's layer: the rows it covers on its own page, and its pixels. */
data class SeamPatch(
    /** First row of the patch in its own page's coordinates. */
    val pageRowTop: Int,
    val width: Int,
    val height: Int,
    val pixels: IntArray,
) {
    val pageRowBottom: Int get() = pageRowTop + height
}

/**
 * Splits the joined band into the two page patches at the seam row, after dilating on the joined band.
 *
 * The order matters. Dilation runs on the joined band so that a stroke which crosses the seam grows across the seam as
 * one shape; splitting first and dilating each half would grow the two halves away from each other and leave a hairline
 * at the seam. The split then clips each half to its own page, for drawing only.
 */
fun splitAtSeam(joined: IntArray, band: SeamBandGeometry, dilateRadiusPx: Int): Pair<SeamPatch, SeamPatch> {
    require(joined.size == band.width * band.rows) { "the band is ${band.width}x${band.rows}, the pixels are ${joined.size}" }
    val dilated = if (dilateRadiusPx <= 0) joined else dilate(joined, band.width, band.rows, dilateRadiusPx)
    val topRows = band.seamRowInBand
    val bottomRows = band.rows - band.seamRowInBand
    val top = IntArray(band.width * topRows) { i -> dilated[i] }
    val bottom = IntArray(band.width * bottomRows) { i -> dilated[topRows * band.width + i] }
    // Each half is placed in its own page: the upper page's half is the rows just above its bottom edge, and the lower
    // page's half starts at its row 0. Placing them at the band's own rows drew the upper patch at the top of the page.
    return SeamPatch(band.aboveBandTop, band.width, topRows, top) to SeamPatch(0, band.width, bottomRows, bottom)
}

/**
 * Grows every non-transparent pixel of a band by [radius] in both directions.
 *
 * A square window rather than a round one: the layer is a text mask, and a square window keeps thin strokes connected
 * after the split without a per-pixel distance.
 */
internal fun dilate(pixels: IntArray, width: Int, height: Int, radius: Int): IntArray {
    val out = pixels.copyOf()
    for (y in 0 until height) {
        for (x in 0 until width) {
            val pixel = pixels[y * width + x]
            if ((pixel ushr 24) == 0) continue
            for (dy in -radius..radius) {
                val ny = y + dy
                if (ny < 0 || ny >= height) continue
                for (dx in -radius..radius) {
                    val nx = x + dx
                    if (nx < 0 || nx >= width) continue
                    val target = ny * width + nx
                    // The grown pixels take the stroke's own colour: a mask that grew as transparency would not draw.
                    if ((out[target] ushr 24) == 0) out[target] = pixel
                }
            }
        }
    }
    return out
}

/**
 * The crop the engine reads: the band cut to [tight], as pixels, row by row.
 *
 * [joined] is the whole band in the same order [splitAtSeam] takes it, so the crop is cut from exactly the pixels the
 * unit was decided on and never from a re-read of the two pages. The box is refused rather than clamped: a box outside
 * its band is a caller that measured against a different band, and a silently clipped crop is a line with its end gone.
 */
fun bandCrop(joined: IntArray, band: SeamBandGeometry, tight: IntRect): IntArray {
    require(joined.size == band.width * band.rows) { "the band is ${band.width}x${band.rows}, the pixels are ${joined.size}" }
    require(tight.left >= 0 && tight.right <= band.width && tight.top >= 0 && tight.bottom <= band.rows) {
        "the crop $tight is not inside a ${band.width}x${band.rows} band"
    }
    val w = tight.right - tight.left
    val h = tight.bottom - tight.top
    return IntArray(w * h) { i ->
        val y = tight.top + i / w
        val x = tight.left + i % w
        joined[y * band.width + x]
    }
}

/**
 * The box one page's detector must ignore, given the region the seam unit owns in the joined band.
 *
 * The owned box is in band coordinates, so its rows above the seam row belong to the page above and the rest to the page
 * below, shifted into that page's own rows. A page with no owned rows in the box ignores nothing, which is the common
 * case: a seam's text usually sits on one side of the join.
 */
fun ignoreRegion(owned: IntRect, band: SeamBandGeometry, above: Boolean): IntRect? {
    val top = if (above) owned.top.coerceAtLeast(0) else owned.top.coerceAtLeast(band.seamRowInBand)
    val bottom = if (above) owned.bottom.coerceAtMost(band.seamRowInBand) else owned.bottom.coerceAtMost(band.rows)
    if (top >= bottom) return null
    // Above, band row 0 is the upper page's row `aboveBandTop`, so a band row is that far down that page; below, band
    // row `seamRowInBand` is the lower page's row 0, so its rows are counted back to its top. Either way the box the
    // page is told to ignore is in that page's own rows.
    val shift = if (above) band.aboveBandTop else -band.seamRowInBand
    return IntRect(owned.left, top + shift, owned.right, bottom + shift)
}

/**
 * Draws one patch into its page and returns the page, which keeps its own width and height.
 *
 * The patch is a layer over the page, never a replacement for it: a page that lost a row here would not open in the
 * reader, so the size is checked rather than assumed.
 */
fun composePage(page: IntArray, pageWidth: Int, pageHeight: Int, patch: SeamPatch): IntArray {
    require(page.size == pageWidth * pageHeight) { "the page is ${pageWidth}x${pageHeight}, the pixels are ${page.size}" }
    require(patch.width == pageWidth) { "the patch is ${patch.width} wide, the page is $pageWidth" }
    require(patch.pageRowTop >= 0 && patch.pageRowTop + patch.height <= pageHeight) {
        "the patch covers rows ${patch.pageRowTop}..${patch.pageRowTop + patch.height} of a $pageHeight row page"
    }
    val out = page.copyOf()
    for (y in 0 until patch.height) {
        val base = (patch.pageRowTop + y) * pageWidth
        for (x in 0 until pageWidth) {
            val pixel = patch.pixels[y * patch.width + x]
            if ((pixel ushr 24) != 0) out[base + x] = pixel
        }
    }
    return out
}

/**
 * One stored seam unit: its key, the element it carries, the two patches split at the seam row, and the box each page's
 * detector must ignore.
 */
data class SeamUnitRecord(
    val key: String,
    val unit: SeamUnit,
    val band: SeamBandGeometry,
    /** The band cropped tight to the element plus its margin: what the model reads. */
    val tight: IntRect,
    val abovePatch: SeamPatch,
    val belowPatch: SeamPatch,
    /** What the upper page ignores, in that page's own rows; null when the element sits entirely below the seam. */
    val aboveIgnore: IntRect?,
    /** What the lower page ignores, in that page's own rows. */
    val belowIgnore: IntRect?,
)

/**
 * Builds the record for one seam unit from the joined band.
 *
 * The band is dilated before it is split, the crop is tight to the element so a neighbouring line cannot be read into
 * it, and the ignore boxes are the element's own box split at the seam row: the pages give up exactly what the unit
 * carries and nothing else.
 */
fun buildSeamRecord(
    key: SeamUnitKey,
    unit: SeamUnit,
    band: SeamBandGeometry,
    joined: IntArray,
    marginPx: Int,
    dilateRadiusPx: Int,
): SeamUnitRecord {
    val (abovePatch, belowPatch) = splitAtSeam(joined, band, dilateRadiusPx)
    return SeamUnitRecord(
        key = key.canonical(),
        unit = unit,
        band = band,
        tight = tightBand(unit.line, band, marginPx),
        abovePatch = abovePatch,
        belowPatch = belowPatch,
        aboveIgnore = ignoreRegion(unit.line, band, above = true),
        belowIgnore = ignoreRegion(unit.line, band, above = false),
    )
}

/** What an export must still be after a seam layer is composed into it. */
data class SeamExportShape(val width: Int, val height: Int, val comicInfoPageCount: Int)

/**
 * Checks that composing a seam layer left the export exactly the shape it was.
 *
 * A seam unit is a layer over two existing pages: it may change pixels, never the page's size or the number of pages.
 * A mismatch here is a bug in composition, and it is cheaper to say so than to ship a chapter that no reader will open.
 */
fun checkExportShape(source: SeamExportShape, exported: SeamExportShape): List<String> {
    val problems = ArrayList<String>()
    if (source.width != exported.width) problems += "width ${source.width} -> ${exported.width}"
    if (source.height != exported.height) problems += "height ${source.height} -> ${exported.height}"
    if (source.comicInfoPageCount != exported.comicInfoPageCount) {
        problems += "ComicInfo pages ${source.comicInfoPageCount} -> ${exported.comicInfoPageCount}"
    }
    return problems
}

/** What to do about one seam when a run is retried. */
enum class SeamRetry {
    /** The seam already has its layer: leave it alone. */
    SKIP_DONE,

    /** The seam never ran: run it. */
    RUN,

    /** The page is a cache hit but the seam layer is missing: call the seam only. */
    RUN_SEAM_ONLY,

    /** The seam failed and is not to be retried again: both pages stay incomplete and export their own work. */
    LEAVE_INCOMPLETE,
}

/**
 * Plans the retry of one seam.
 *
 * A page retry excludes a seam that already finished, a page cache hit with a missing seam layer triggers a seam-only
 * call, and a seam that failed is retried once, guarded by its own key so a second failure is not retried forever.
 */
fun planSeamRetry(seamDone: Boolean, seamFailedOnce: Boolean, pageCacheHit: Boolean): SeamRetry = when {
    seamDone -> SeamRetry.SKIP_DONE
    seamFailedOnce -> SeamRetry.LEAVE_INCOMPLETE
    pageCacheHit -> SeamRetry.RUN_SEAM_ONLY
    else -> SeamRetry.RUN
}

/**
 * The colour the unit's own lettering sits on, sampled from the crop's border.
 *
 * The page's own text is not a region any more - the detector is told to ignore the unit's box - so the original
 * lettering is still in the art under the line the export draws. The line is drawn on a strip, and the strip is filled
 * with this colour first: the same trick the cleaner uses on a balloon, and the reason a seam's line does not sit on top
 * of the source text it replaced.
 *
 * The border is what is sampled because the middle is the lettering: the most common border colour is the paper. A crop
 * too small to have a border is filled with the one pixel it has.
 */
/**
 * The colour the unit's lettering sat on, ARGB, taken from the border of [box] inside a page's own pixels.
 *
 * The other way round from [fillColour]: these are colours already - a decoded page, not a strip - so nothing is packed
 * and only the box's own rows and columns are read. Sampling the band's first `box.width` columns with `box.height` rows
 * read a different part of the page, and packing what came back took the blue channel of a colour as if it were a
 * luminance.
 */
fun fillColourInArgb(pixels: IntArray, width: Int, box: IntRect): Int {
    if (width <= 0 || box.width <= 0 || box.height <= 0) return 0
    val counts = HashMap<Int, Int>()
    fun note(x: Int, y: Int) {
        val index = y * width + x
        if (index in pixels.indices) counts[pixels[index]] = (counts[pixels[index]] ?: 0) + 1
    }
    for (x in box.left until box.right) {
        note(x, box.top)
        if (box.height > 1) note(x, box.bottom - 1)
    }
    for (y in box.top + 1 until box.bottom - 1) {
        note(box.left, y)
        if (box.width > 1) note(box.right - 1, y)
    }
    return counts.maxByOrNull { it.value }?.key ?: 0
}

fun fillColour(pixels: IntArray, width: Int, height: Int): Int {
    if (width <= 0 || height <= 0 || pixels.isEmpty()) return 0
    val counts = HashMap<Int, Int>()
    fun note(x: Int, y: Int) {
        val p = pixels[y * width + x]
        counts[p] = (counts[p] ?: 0) + 1
    }
    for (x in 0 until width) {
        note(x, 0)
        if (height > 1) note(x, height - 1)
    }
    for (y in 1 until height - 1) {
        note(0, y)
        if (width > 1) note(width - 1, y)
    }
    // The fill is drawn as a colour, and what was counted here is a luminance: packed as it is, a bright strip came out
    // fully transparent and the source lettering stayed visible under the line.
    return luminanceToArgb(intArrayOf(counts.maxByOrNull { it.value }?.key ?: pixels[0]))[0]
}
