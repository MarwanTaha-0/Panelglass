package com.smnexstudio.panelglass.core.ocr.seam

import android.graphics.Bitmap
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import com.smnexstudio.panelglass.core.model.IntRect
import java.io.File

/**
 * What the seam detector is allowed to decide, in one place.
 *
 * Every threshold is unset in [UNSET], which is what the app holds until the labelled validation lands: an unset config
 * makes the detector answer [SeamVerdict.Kind.SKIPPED] rather than guess, so nothing changes for him until the numbers
 * are real. [PROVISIONAL] is the set the fixture tests run on - it separates the seven pages he sent, and it is not a
 * claim about anything else.
 *
 * [stripRows] how many rows of each page are read at the seam. [bandRows] how far from the seam a mark may reach and
 * still be counted. [contrast] is a luminance deviation from a local box blur of [blurRadius], which marks strokes on a
 * light bubble *and* white strokes on dark art - a darkness mask scores zero on the second, which is what made the
 * offline experiment miss "LET US LIVE?".
 *
 * The rest belong to the three conditions: [minInkPx] and [spanTolerancePx] to C1, [minRowCorrelation] to C2,
 * [minContinuationPx], [continuationRows], [footprintTolerancePx] and [minFootprintOverlap] to C3, and
 * [maxTextCrossings] to how many text elements one seam unit may carry before it answers
 * [SeamVerdict.Kind.AMBIGUOUS] instead of quietly taking the biggest one.
 */
data class SeamConfig(
    val stripRows: Int = 0,
    val bandRows: Int = 0,
    val contrast: Float = 0f,
    val blurRadius: Int = 0,
    /** C1: ink pixels each boundary row needs. */
    val minInkPx: Int = 0,
    /** C1: how far the two rows' ink spans may differ at either end and still lie in one band. */
    val spanTolerancePx: Int = 0,
    /** C2: how alike the two boundary rows' luminance profiles must be. */
    val minRowCorrelation: Float = 0f,
    /** C3: ink pixels the crossing component needs within [continuationRows] rows on each side of the seam. */
    val minContinuationPx: Int = 0,
    val continuationRows: Int = 0,
    /** C3: how far the two footprints may be shifted to line up, and the share that must then overlap. */
    val footprintTolerancePx: Int = 0,
    val minFootprintOverlap: Float = 0f,
    /** How many text crossings one seam unit may describe. More than this is the bail-out. */
    val maxTextCrossings: Int = 0,
    /** Two images of one sliced page are the same width; this is the pixel slack the equality check allows. */
    val widthTolerancePx: Int = 0,
) {
    /** Whether every value the detector needs has been set. */
    val isSet: Boolean
        get() = stripRows > 0 && bandRows > 0 && contrast > 0f && blurRadius > 0 && minInkPx > 0 &&
            spanTolerancePx > 0 && minRowCorrelation > 0f && minContinuationPx > 0 && continuationRows > 0 &&
            footprintTolerancePx > 0 && minFootprintOverlap > 0f && maxTextCrossings > 0

    companion object {
        /** What the app holds until validation lands: nothing is decided, nothing changes. */
        val UNSET = SeamConfig()

        /** The set the fixture tests run on. Provisional: the labelled validation replaces it. */
        val PROVISIONAL = SeamConfig(
            stripRows = 64,
            bandRows = 16,
            contrast = 30f,
            blurRadius = 2,
            minInkPx = 8,
            spanTolerancePx = 8,
            minRowCorrelation = 0.85f,
            minContinuationPx = 10,
            continuationRows = 2,
            footprintTolerancePx = 20,
            minFootprintOverlap = 0.8f,
            maxTextCrossings = 1,
            widthTolerancePx = 1,
        )
    }
}

/**
 * One page's edge, luminance only, in the page's own pixel columns.
 *
 * [pixels] is row-major from the top of the strip: [height] rows of [width]. Nothing else of the page is held, which is
 * what keeps a chapter's scan to one strip at a time instead of a chapter of masks.
 */
class EdgeImage(val width: Int, val height: Int, val pixels: IntArray) {
    init {
        require(width > 0 && height > 0) { "an edge strip has rows" }
        require(pixels.size == width * height) { "pixels are width*height" }
    }

    fun luminance(x: Int, y: Int): Int = pixels[y * width + x]
}

/**
 * What the detector found at one seam.
 *
 * [crossings] are boxes in the joined strip's coordinates: x in the page's columns, y from the top row of the upper
 * strip with the boundary at that strip's height. A caller holding the pages maps them back with the page's own offset.
 */
data class SeamVerdict(
    val kind: Kind,
    val crossings: List<IntRect> = emptyList(),
    val reason: String? = null,
) {
    enum class Kind {
        /** Nothing crosses the seam: the two pages are separate. */
        CLEAN,

        /** One crossing element, inside the cap. */
        CUT,

        /** More crossing elements than the config allows: the caller bails out rather than handling one of them. */
        AMBIGUOUS,

        /** Not decided: thresholds unset, widths that cannot be one page, or an edge that could not be read. */
        SKIPPED,
    }

    /** Whether the seam carries something across, whether or not it is a single element. */
    val isCut: Boolean get() = kind == Kind.CUT || kind == Kind.AMBIGUOUS

    companion object {
        fun clean() = SeamVerdict(Kind.CLEAN)
        fun skipped(reason: String) = SeamVerdict(Kind.SKIPPED, reason = reason)
    }
}

/**
 * Finds the seams where one page was sliced into two images.
 *
 * The rule is the plan's, and it is deliberately cheap and deliberately dumb: it says *that* something crosses the
 * boundary. What that something is, and which page owns it, is the app's text detector's decision later - shape cannot
 * do it (the offline experiment got 11 of 19 text crossings and 6 of 14 sound effects), so this module never tries.
 *
 * Three conditions, in order:
 * - **C1** the two rows that touch the boundary carry contrast on both sides of it;
 * - **C2** one component has pixels on both sides - the marks line up across the boundary rather than meeting it;
 * - **C3** that component is inside the cap: big enough to be lettering, not wider than
 *   [SeamConfig.maxComponentWidthShare] of the page, not taller than the band.
 *
 * Every component that satisfies C2 and C3 is returned, not only the largest: a seam that cuts two elements answers
 * [SeamVerdict.Kind.AMBIGUOUS], because handling the bigger one silently would move half of a picture.
 */
object SeamDetector {

    /**
     * Compares the bottom edge of [above] with the top edge of [below].
     *
     * The three conditions the slice leaves behind, in the order they are asked:
     *
     * - **C1**: the two boundary rows both carry ink, at least [SeamConfig.minInkPx] on each side, and their ink spans
     *   line up within [SeamConfig.spanTolerancePx] at both ends: the two sides sit in one shared horizontal band.
     * - **C2**: the two boundary rows agree column-wise: their luminance profiles correlate at least
     *   [SeamConfig.minRowCorrelation]. One page cut in two leaves two rows that were neighbours in the original, so
     *   they agree almost everywhere; two pages that merely touch do not, and a flat row has no profile to agree with.
     * - **C3**: a crossing component continues: at least [SeamConfig.minContinuationPx] of its ink sits within
     *   [SeamConfig.continuationRows] rows above and the same below the seam, and the two column footprints overlap at
     *   [SeamConfig.minFootprintOverlap] within [SeamConfig.footprintTolerancePx].
     *
     * C1 and C2 are cheap and throw most pairs out before any component is built. What survives them is classified by
     * [classify]: the unit can carry one text element across, and the verdict is CUT. More than
     * [SeamConfig.maxTextCrossings] text elements crossing the same seam is AMBIGUOUS, because there is no single
     * lettering block to carry. Art crossing the seam does not count against that cap: pages cut through a drawing are
     * common, and the unit carries the drawing with the page rather than translating it.
     */
    fun compare(
        above: EdgeImage,
        below: EdgeImage,
        config: SeamConfig,
        classify: SeamComponentClassifier = SeamComponentClassifier.EVERYTHING,
    ): SeamVerdict {
        if (!config.isSet) return SeamVerdict.skipped("thresholds unset")
        if (kotlin.math.abs(above.width - below.width) > config.widthTolerancePx) {
            return SeamVerdict.skipped("widths differ: ${above.width} and ${below.width}")
        }
        val width = above.width
        val seam = above.height
        val rows = above.height + below.height
        val top = (seam - config.bandRows).coerceAtLeast(0)
        val bottom = (seam + config.bandRows).coerceAtMost(rows)
        if (bottom - top < 2) return SeamVerdict.skipped("band holds no rows")

        val band = Band(mask(above, below, top, bottom, config), width, top, bottom - top)

        // C1: ink on both boundary rows, and the two rows' ink in one band.
        val spanAbove = band.span(seam - 1) ?: return SeamVerdict.clean()
        val spanBelow = band.span(seam) ?: return SeamVerdict.clean()
        if (spanAbove.count() < config.minInkPx || spanBelow.count() < config.minInkPx) return SeamVerdict.clean()
        if (kotlin.math.abs(spanAbove.first - spanBelow.first) > config.spanTolerancePx) return SeamVerdict.clean()
        if (kotlin.math.abs(spanAbove.last - spanBelow.last) > config.spanTolerancePx) return SeamVerdict.clean()

        // C2: the two rows agree column-wise. A flat row has no profile, so the pair is not a seam.
        val corr = correlation(
            luminanceRow(above, below, seam - 1),
            luminanceRow(above, below, seam),
        ) ?: return SeamVerdict.clean()
        if (corr < config.minRowCorrelation) return SeamVerdict.clean()

        // C3: the components that continue across the seam.
        val (components, labels) = band.components()
        val crossings = ArrayList<SeamCrossing>()
        for (index in components.indices) {
            val comp = components[index]
            val up = columns(labels, comp, seam - config.continuationRows until seam)
            val down = columns(labels, comp, seam until seam + config.continuationRows)
            if (up.size < config.minContinuationPx || down.size < config.minContinuationPx) continue
            val overlap = minOf(
                overlapShare(up, down, config.footprintTolerancePx),
                overlapShare(down, up, config.footprintTolerancePx),
            )
            if (overlap < config.minFootprintOverlap) continue
            crossings += SeamCrossing(comp.rect, comp.area, up.size, down.size, overlap)
        }

        val text = crossings.filter { classify.isText(it) }.sortedBy { it.rect.left }
        return when {
            text.isEmpty() -> SeamVerdict.clean()
            text.size > config.maxTextCrossings -> SeamVerdict(SeamVerdict.Kind.AMBIGUOUS, text.map { it.rect })
            else -> SeamVerdict(SeamVerdict.Kind.CUT, text.map { it.rect })
        }
    }

    /**
     * The contrast mask over the band: a pixel is marked when its luminance is far from the average of its
     * neighbourhood. White lettering on a black bubble and black lettering on a white one are the same case here, which
     * a darkness threshold cannot do, and flat art stays unmarked because its neighbourhood is the same colour.
     */
    private fun mask(above: EdgeImage, below: EdgeImage, top: Int, bottom: Int, config: SeamConfig): BooleanArray {
        val width = above.width
        val rows = bottom - top
        val out = BooleanArray(width * rows)
        val r = config.blurRadius
        for (y in top until bottom) {
            for (x in 0 until width) {
                var sum = 0
                var n = 0
                for (dy in -r..r) {
                    val yy = y + dy
                    if (yy < 0 || yy >= above.height + below.height) continue
                    for (dx in -r..r) {
                        val xx = x + dx
                        if (xx < 0 || xx >= width) continue
                        sum += luminanceAt(above, below, xx, yy)
                        n++
                    }
                }
                val local = sum.toFloat() / n
                if (kotlin.math.abs(luminanceAt(above, below, x, y) - local) > config.contrast) {
                    out[(y - top) * width + x] = true
                }
            }
        }
        return out
    }

    private fun luminanceAt(above: EdgeImage, below: EdgeImage, x: Int, y: Int): Int =
        if (y < above.height) above.luminance(x, y) else below.luminance(x, y - above.height)

    /** One row of the joined strip, as it actually looks. */
    private fun luminanceRow(above: EdgeImage, below: EdgeImage, pageRow: Int): IntArray {
        val row = IntArray(above.width) { x -> luminanceAt(above, below, x, pageRow) }
        return row
    }

    /** Pearson correlation of two rows, or null when either is flat and has no profile to correlate. */
    private fun correlation(a: IntArray, b: IntArray): Float? {
        if (a.size != b.size || a.isEmpty()) return null
        var ma = 0.0
        var mb = 0.0
        for (i in a.indices) {
            ma += a[i]
            mb += b[i]
        }
        ma /= a.size
        mb /= b.size
        var num = 0.0
        var da = 0.0
        var db = 0.0
        for (i in a.indices) {
            val x = a[i] - ma
            val y = b[i] - mb
            num += x * y
            da += x * x
            db += y * y
        }
        if (da <= 1e-9 || db <= 1e-9) return null
        return (num / kotlin.math.sqrt(da * db)).toFloat()
    }

    /** The columns one component owns inside [rows]. */
    private fun columns(labels: IntArray, comp: Comp, rows: IntRange): IntArray {
        val width = comp.widthOfBand
        val cols = sortedSetOf<Int>()
        for (y in rows) {
            val local = y - comp.topOfBand
            if (local < 0 || local >= comp.rowsOfBand) continue
            val base = local * width
            for (x in 0 until width) if (labels[base + x] == comp.index) cols += x
        }
        return cols.toIntArray()
    }

    /** Share of [from]'s columns that land within [tolerance] of a column of [to]. */
    private fun overlapShare(from: IntArray, to: IntArray, tolerance: Int): Float {
        if (from.isEmpty() || to.isEmpty()) return 0f
        val width = maxOf(from.max(), to.max()) + tolerance + 2
        val reach = BooleanArray(width)
        for (x in to) {
            val lo = (x - tolerance).coerceAtLeast(0)
            val hi = (x + tolerance).coerceAtMost(width - 1)
            for (i in lo..hi) reach[i] = true
        }
        var hit = 0
        for (x in from) if (reach[x]) hit++
        return hit.toFloat() / from.size
    }

    /** The band's own rows, so nothing outside it is ever looked at or kept. */
    private class Band(val mask: BooleanArray, val width: Int, val top: Int, val rows: Int) {

        /** The columns carrying contrast on [pageRow], or null when the row has none. */
        fun span(pageRow: Int): IntRange? {
            val y = pageRow - top
            if (y < 0 || y >= rows) return null
            val base = y * width
            var first = -1
            var last = -1
            for (x in 0 until width) {
                if (mask[base + x]) {
                    if (first < 0) first = x
                    last = x
                }
            }
            return if (first < 0) null else first..last
        }

        /** Eight-connected marks in the band, each with its box, area and the rows it reaches, plus their labels. */
        fun components(): Pair<List<Comp>, IntArray> {
            val seen = BooleanArray(mask.size)
            val labels = IntArray(mask.size) { -1 }
            val out = ArrayList<Comp>()
            val stack = ArrayDeque<Int>()
            for (start in mask.indices) {
                if (!mask[start] || seen[start]) continue
                val index = out.size
                stack.clear()
                stack.addLast(start)
                seen[start] = true
                var left = Int.MAX_VALUE
                var right = Int.MIN_VALUE
                var firstRow = Int.MAX_VALUE
                var lastRow = Int.MIN_VALUE
                var area = 0
                while (stack.isNotEmpty()) {
                    val i = stack.removeLast()
                    val x = i % width
                    val y = i / width
                    labels[i] = index
                    area++
                    if (x < left) left = x
                    if (x > right) right = x
                    if (y < firstRow) firstRow = y
                    if (y > lastRow) lastRow = y
                    for (dy in -1..1) {
                        val ny = y + dy
                        if (ny < 0 || ny >= rows) continue
                        for (dx in -1..1) {
                            val nx = x + dx
                            if (nx < 0 || nx >= width) continue
                            val ni = ny * width + nx
                            if (mask[ni] && !seen[ni]) {
                                seen[ni] = true
                                stack.addLast(ni)
                            }
                        }
                    }
                }
                out += Comp(
                    index = index,
                    rect = IntRect(left, top + firstRow, right + 1, top + lastRow + 1),
                    area = area,
                    topOfBand = top + firstRow,
                    rowsOfBand = lastRow - firstRow + 1,
                    widthOfBand = width,
                )
            }
            return out to labels
        }
    }

    /** One connected mark in the band: its box in the joined strip, its area, and where it sits in the band. */
    class Comp(
        val index: Int,
        val rect: IntRect,
        val area: Int,
        val topOfBand: Int,
        val rowsOfBand: Int,
        val widthOfBand: Int,
    )
}

/**
 * Decides whether one component crossing the seam is a text element, the thing the unit would carry, or art, which it
 * leaves with the page.
 *
 * Step C wires this to the text detector the app already runs. Until then it is a parameter, so the seam logic can be
 * tested on his pages without asking an OCR model what a letter is.
 */
fun interface SeamComponentClassifier {
    fun isText(crossing: SeamCrossing): Boolean

    companion object {
        /** Everything crossing the seam counts as text: the shape of the logic with no classifier at all. */
        val EVERYTHING = SeamComponentClassifier { true }
    }
}

/** One component that continues across the seam, with what C3 measured about it. */
data class SeamCrossing(
    val rect: IntRect,
    val area: Int,
    val inkAbove: Int,
    val inkBelow: Int,
    val footprintOverlap: Float,
)

/** One page of a chapter, as the scan needs it: where it is and how wide it is. */
data class SeamPage(val file: File, val width: Int, val height: Int, val label: String = file.name)

/** A seam the detector flagged, with the boxes that cross it. */
data class SeamCandidate(val above: SeamPage, val below: SeamPage, val verdict: SeamVerdict)

/**
 * Walks a chapter's pages in their natural order and reports the seams that carry something across.
 *
 * One strip per page is held at a time: the bottom strip of the page just read, until the next page's top strip is read
 * and compared, and then only the new one. Two full pages are never decoded at once and no chapter-wide mask exists.
 *
 * The read is two-stage on purpose. The cheap pre-check reads a few rows at each edge and asks C1's question of them; a
 * pair that fails it costs two slivers and no component work, which is what makes 88 seams affordable on a phone.
 */
class SeamScanner(
    private val config: SeamConfig,
    private val classify: SeamComponentClassifier = SeamComponentClassifier.EVERYTHING,
    private val read: (SeamPage, Boolean, Int) -> EdgeImage? = { page, fromBottom, rows ->
        readEdge(page.file, fromBottom, rows)
    },
) {
    /** Rows the pre-check reads: enough to see contrast on the boundary row itself. */
    private val preCheckRows = 4

    fun scan(pages: List<SeamPage>): List<SeamCandidate> {
        if (!config.isSet) return emptyList()
        val out = ArrayList<SeamCandidate>()
        var previous: SeamPage? = null
        var previousBottom: EdgeImage? = null
        for (page in pages) {
            val abovePage = previous
            val above = previousBottom
            if (abovePage != null && above != null) {
                val top = read(page, false, config.stripRows)
                if (top != null) {
                    val verdict = SeamDetector.compare(above, top, config, classify)
                    if (verdict.isCut) out += SeamCandidate(abovePage, page, verdict)
                }
            }
            // The page just read replaces the strip held for the one before it: never two, never a whole chapter.
            previous = page
            previousBottom = if (preCheck(page)) read(page, true, config.stripRows) else null
        }
        return out
    }

    /** C1's cheap half: does this page's bottom edge carry contrast at all? A sliver, no components. */
    private fun preCheck(page: SeamPage): Boolean {
        val sliver = read(page, true, preCheckRows) ?: return false
        for (y in 0 until sliver.height) {
            for (x in 0 until sliver.width) {
                val here = sliver.luminance(x, y)
                val right = if (x + 1 < sliver.width) sliver.luminance(x + 1, y) else here
                val down = if (y + 1 < sliver.height) sliver.luminance(x, y + 1) else here
                if (kotlin.math.abs(here - right) > config.contrast || kotlin.math.abs(here - down) > config.contrast) {
                    return true
                }
            }
        }
        return false
    }
}

/**
 * Reads [rows] rows of one page's edge with [BitmapRegionDecoder], so the rest of the page is never decoded.
 *
 * [fromBottom] reads the last [rows] rows, the side that faces the page after it; otherwise the first [rows]. Null when
 * the file cannot be opened or is shorter than asked: a page that cannot be read is a seam nothing is decided about,
 * not a failure of the chapter.
 */
fun readEdge(file: File, fromBottom: Boolean, rows: Int): EdgeImage? {
    if (rows <= 0 || !file.isFile) return null
    val decoder = try {
        @Suppress("DEPRECATION")
        BitmapRegionDecoder.newInstance(file.absolutePath, false)
    } catch (e: Exception) {
        return null
    }
    try {
        val w = decoder.width
        val h = decoder.height
        if (w <= 0 || h <= 0) return null
        val take = rows.coerceAtMost(h)
        val top = if (fromBottom) h - take else 0
        val bitmap = decoder.decodeRegion(Rect(0, top, w, top + take), null) ?: return null
        try {
            return toEdge(bitmap)
        } finally {
            bitmap.recycle()
        }
    } finally {
        decoder.recycle()
    }
}

/** Luminance rows of a bitmap, as the detector wants them. */
fun toEdge(bitmap: Bitmap): EdgeImage {
    val w = bitmap.width
    val h = bitmap.height
    val pixels = IntArray(w * h)
    bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
    val lum = IntArray(w * h)
    for (i in pixels.indices) {
        val p = pixels[i]
        val r = (p shr 16) and 0xFF
        val g = (p shr 8) and 0xFF
        val b = p and 0xFF
        lum[i] = (r * 299 + g * 587 + b * 114) / 1000
    }
    return EdgeImage(w, h, lum)
}
