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
 * The rest belong to the three conditions: [minInkPx] and [minSpanOverlap] to C1, [minRowCorrelation] to C2,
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
    /**
     * C1: the share of the shorter row's ink span that the two rows must have in common.
     *
     * This replaced a +/-8 px tolerance on each end of the span. Measured over the 140 labelled boundaries, that
     * tolerance rejected nine real cuts (377 10-11, 27-28, 28-29, 30-31, 51-52, 53-54, 378 25-26, 38-39, 66-67, with
     * end-to-end differences of 14 to 175 px) and bought no precision at all, because the same boundaries are rejected
     * by nothing else. A shared band is what C1 is for, and overlap says that without demanding the two rows have the
     * same extent.
     */
    val minSpanOverlap: Float = 0f,
    /**
     * C1: how many of the outermost ink columns a row's span ignores.
     *
     * A span taken from the outermost ink pixel moves on two stray pixels of JPEG noise, and on his own pages that
     * moved 018-019's span by thirteen pixels against lettering that spans 21..312. Ignoring the two outermost columns
     * on each side leaves the four real cuts at 2, 0, 1 and 3 pixels of difference.
     */
    val spanEdgeTrim: Int = 0,
    /** C2: how alike the two boundary rows' luminance profiles must be. */
    val minRowCorrelation: Float = 0f,
    /**
     * The compute guard on a crossing line's box, as a share of the page's height.
     *
     * Not a semantic cap: his measured elements reach 0.434 of page height at the median and 1.000 at the maximum, so a
     * cap on what an element may be would clip real ones. This only stops the work when a box is implausibly tall.
     */
    val maxLineHeightShare: Float = 0f,
    /** C3: ink pixels the crossing component needs within [continuationRows] rows on each side of the seam. */
    val minContinuationPx: Int = 0,
    val continuationRows: Int = 0,
    /** C3: how far the two footprints may be shifted to line up, and the share that must then overlap. */
    val footprintTolerancePx: Int = 0,
    val minFootprintOverlap: Float = 0f,
    /** How many text crossings one seam unit may describe. More than this is the bail-out. */
    /**
     * C3: a component that reaches both page edges is a band, not an element, and is not a crossing.
     *
     * Measured: exactly one boundary in 140 turns on such a component (377 66-67, one component spanning x0..939) and
     * it is not cut, while none of the 84 cut boundaries needs one. A page-wide band at the seam is a panel edge or the
     * join itself, never a letter or a figure.
     */
    val pageEdgeMarginPx: Int = 0,
    val maxTextCrossings: Int = 0,
    /** Two images of one sliced page are the same width; this is the pixel slack the equality check allows. */
    val widthTolerancePx: Int = 0,
) {
    /** Whether every value the detector needs has been set. */
    val isSet: Boolean
        get() = stripRows > 0 && bandRows > 0 && contrast > 0f && blurRadius > 0 && minInkPx > 0 &&
            minSpanOverlap > 0f && spanEdgeTrim > 0 && minRowCorrelation > 0f && minContinuationPx > 0 &&
            continuationRows > 0 && footprintTolerancePx > 0 && minFootprintOverlap > 0f && maxTextCrossings > 0 &&
            pageEdgeMarginPx > 0 && maxLineHeightShare > 0f




    companion object {
        /**
         * How much of a scan's own strips may be held for the boundaries it found: eight megabytes, about thirteen of
         * them. Past it a boundary is read again rather than kept.
         */
        const val KEEP_STRIP_BYTES = 8L * 1024 * 1024

        /** What the app holds until validation lands: nothing is decided, nothing changes. */
        val UNSET = SeamConfig()

        /** The set the fixture tests run on. Provisional: the labelled validation replaces it. */
        val PROVISIONAL = SeamConfig(
            stripRows = 64,
            bandRows = 16,
            contrast = 30f,
            blurRadius = 2,
            minInkPx = 8,
            minSpanOverlap = 0.5f,
            spanEdgeTrim = 2,
            minRowCorrelation = 0.80f,
            minContinuationPx = 10,
            continuationRows = 2,
            footprintTolerancePx = 20,
            minFootprintOverlap = 0.8f,
            pageEdgeMarginPx = 3,
            maxTextCrossings = 1,
            maxLineHeightShare = 0.82f,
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

    /** These rows as a bitmap's pixels: the page's ink, opaque, ready for anything that wants a picture. */
    fun argb(): IntArray = luminanceToArgb(pixels)
}

/**
 * Luminance as a bitmap's pixels.
 *
 * The seam module reads a page as one number per pixel ([toEdge]), and everything it hands those rows to - the app's
 * text detector, an engine that reads crops, the app's own OCR - wants a picture. A luminance is not a colour: an int of
 * 0..255 written into an ARGB_8888 bitmap is a pixel with no alpha at all, so the band those three were shown was blank
 * and the lettering the module had just measured was invisible to them. Every path that turns luminance into a picture
 * comes through here, so there is one place for it to be right.
 */
fun luminanceToArgb(pixels: IntArray): IntArray {
    val out = IntArray(pixels.size)
    for (i in pixels.indices) {
        val v = pixels[i] and 0xFF
        out[i] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
    }
    return out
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
    /** Every component that continued across the seam, whether or not a line was mapped to it. */
    val components: List<SeamCrossing> = emptyList(),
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
        fun clean(reason: String? = null) = SeamVerdict(Kind.CLEAN, reason = reason)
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
     *   share at least [SeamConfig.minSpanOverlap] of the shorter one: the two sides sit in one horizontal band. A span
     *   ignores its [SeamConfig.spanEdgeTrim] outermost ink columns, because two stray pixels otherwise move it: on his
     *   own pages that is what turned 018-019's span into a thirteen-pixel difference over lettering at 21..312.
     * - **C2**: the two boundary rows agree column-wise: their luminance profiles correlate at least
     *   [SeamConfig.minRowCorrelation]. One page cut in two leaves two rows that were neighbours in the original, so
     *   they agree almost everywhere; two pages that merely touch do not, and a flat row has no profile to agree with.
     *
     *   **C2 must run on the luminance rows, never on the contrast mask.** Measured on his pages: the mask scores the
     *   four real cuts 0.739 / 0.435 / 0.618 / 0.512, all below the threshold, while a pair that is not a seam at all
     *   (a blank bottom edge against a page with ink at its top) scores 0.942 - the mask marks the step between the two
     *   pages and the step correlates with itself. On the luminance rows the same four pairs score 0.911 / 0.977 /
     *   0.957 / 0.964, and the pair that is not a seam has a flat row with no profile, so it cannot pass. Do not
     *   "simplify" this onto the mask.
     * - **C3**: a crossing component continues: at least [SeamConfig.minContinuationPx] of its own ink pixels sit within
     *   [SeamConfig.continuationRows] rows above and the same below the seam, and the two column footprints share at
     *   least [SeamConfig.minFootprintOverlap] of the shorter of them, with [SeamConfig.footprintTolerancePx] of slack
     *   on the shared part.
     *
     * What survives those three is ink, not text. **The element the unit carries is a text line, not a component**: the
     * detector the app already runs returns lines with boxes, and a line cut by the seam is one element however many
     * glyph components it is made of. [lines] maps the crossings to the lines found around the seam; a crossing that
     * maps to no line is art: it is not carried as text, but the boundary is still a seam and answers CUT, because a
     * page cut through a drawing is still one page. One crossing line is CUT with that line. More than
     * [SeamConfig.maxTextCrossings] crossing lines is AMBIGUOUS, because there is no single line to carry and quietly
     * taking the biggest one would move half a panel.
     */
    fun compare(
        above: EdgeImage,
        below: EdgeImage,
        config: SeamConfig,
        pageHeight: Int = 0,
        lines: SeamLineMapper = SeamLineMapper.NONE,
    ): SeamVerdict {
        if (!config.isSet) return SeamVerdict.skipped("thresholds unset")
        if (kotlin.math.abs(above.width - below.width) > config.widthTolerancePx) {
            return SeamVerdict.skipped("widths differ: ${above.width} and ${below.width}")
        }
        val seam = above.height
        val band = bandOf(above, below, config)
        if (band.rows < 2) return SeamVerdict.skipped("band holds no rows")

        // C1: ink on both boundary rows, and the two rows' ink in one band.
        val inkAbove = band.ink(seam - 1) ?: return SeamVerdict.clean("c1: no ink on row ${seam - 1}")
        val inkBelow = band.ink(seam) ?: return SeamVerdict.clean("c1: no ink on row $seam")
        if (inkAbove.count < config.minInkPx || inkBelow.count < config.minInkPx) {
            return SeamVerdict.clean("c1: ink ${inkAbove.count}/${inkBelow.count} under ${config.minInkPx}")
        }
        val shared = spanOverlap(inkAbove, inkBelow)
        if (shared < config.minSpanOverlap) return SeamVerdict.clean("c1: spans share ${"%.2f".format(shared)}")

        // C2: the two rows agree column-wise. A flat row has no profile, so the pair is not a seam.
        val corr = correlation(
            luminanceRow(above, below, seam - 1),
            luminanceRow(above, below, seam),
        ) ?: return SeamVerdict.clean("c2: a boundary row is flat, no profile to compare")
        if (corr < config.minRowCorrelation) return SeamVerdict.clean("c2: correlation ${"%.3f".format(corr)}")

        // C3: the components that continue across the seam.
        val (components, labels) = band.components()
        val crossings = candidates(band, components, labels, seam, config)
            .filter { it.inkAbove >= config.minContinuationPx && it.inkBelow >= config.minContinuationPx }
            .filter { it.footprintOverlap >= config.minFootprintOverlap }

        if (crossings.isEmpty()) return SeamVerdict.clean("c3: ${components.size} components in the band, none continues")

        // The element is a line: map the crossing components onto the lines found here, then count lines.
        val crossingLines = lines.lines(crossings)
            .filter { it.rect.top <= seam - 1 && it.rect.bottom >= seam }
            .filter { line -> crossings.any { overlaps(line.rect, it.rect) } }
            .map { it.rect }
            .distinct()
            .sortedBy { it.left }
        // Ink crosses but no line does: the boundary is still a seam, and the unit carries the drawing with the page.
        // Reporting it as clean would drop every art cut, and art cuts are 58 of the 84 cut boundaries in the
        // 140-boundary validation.
        if (crossingLines.isEmpty()) {
            return SeamVerdict(
                SeamVerdict.Kind.CUT,
                reason = "art only: ${crossings.size} components cross the seam, no text line does",
                components = crossings,
            )
        }

        // The compute guard, not a semantic cap: a box this tall is not an element the unit can carry.
        if (pageHeight > 0) {
            val guard = (pageHeight * config.maxLineHeightShare).toInt()
            val tall = crossingLines.firstOrNull { it.bottom - it.top > guard }
            if (tall != null) {
                return SeamVerdict(
                    SeamVerdict.Kind.CLEAN,
                    reason = "line taller than the compute guard: ${tall.bottom - tall.top} > $guard, boundary left as it is",
                    components = crossings,
                )
            }
        }
        return when {
            crossingLines.size > config.maxTextCrossings -> SeamVerdict(
                SeamVerdict.Kind.AMBIGUOUS,
                crossingLines,
                reason = "${crossingLines.size} lines cross the seam: ${crossingLines.joinToString { "x${it.left}..${it.right}" }}",
                components = crossings,
            )
            else -> SeamVerdict(SeamVerdict.Kind.CUT, crossingLines, components = crossings)
        }
    }

    /**
     * The contrast mask over the band: a pixel is marked when its luminance is far from the average of its
     * neighbourhood **or** far from the page's own background.
     *
     * The local form is what makes white lettering on a black bubble and black lettering on a white one the same case,
     * which a darkness threshold cannot do, and it is the form the lettering case depends on. But on its own it loses a
     * large dark region: a big panel produces no local deviation at its facing edge, so C1 saw an empty edge and five of
     * the six misses in the 140-boundary validation were that. The global form is the second test: a pixel far from the
     * page's background estimate is content whatever its neighbourhood says, so a large dark panel counts at the edge.
     * A blank page still has no ink under either form, which is what keeps 019-020 clean.
     */
    internal fun mask(above: EdgeImage, below: EdgeImage, top: Int, bottom: Int, config: SeamConfig): BooleanArray {
        val width = above.width
        val rows = bottom - top
        val out = BooleanArray(width * rows)
        val r = config.blurRadius
        val background = background(above, below)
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
                val here = luminanceAt(above, below, x, y)
                // Ink is darker than the paper. A pixel brighter than the background is not ink however far from it:
                // read both ways, a grey page whose paper sat below a brighter panel had its paper marked as ink.
                if (kotlin.math.abs(here - local) > config.contrast || here < background - config.contrast) {
                    out[(y - top) * width + x] = true
                }
            }
        }
        return out
    }

    /**
     * The page's own paper: the colour most of the strip's *bright* pixels are, sampled so it costs nothing.
     *
     * Two estimators were tried here and each broke one of the two cases the clause in [mask] exists for. The median
     * answers with whatever most of the strip is, so a strip that is more than half dark panel answers with the panel:
     * nothing inside it is darker than itself, and a panel crossing the seam stopped counting as ink at its facing edge.
     * The 90th percentile answers with the brightest thing there, so grey paper at 200 with a tenth of the strip at 255
     * answered 255 and the paper itself became ink.
     *
     * The paper is a light thing - that is the module's whole model of dark ink on it - so the estimator only looks at
     * the bright half of the samples and answers with the value most of them are. A dark panel, however much of the
     * strip it covers, is not in that half; a brighter patch has to be most of the bright half to be mistaken for the
     * paper. A strip with nothing bright in it falls back to the median, and nothing inverts: the clause that uses this
     * only ever marks a pixel *darker* than it.
     */
    internal fun background(above: EdgeImage, below: EdgeImage): Int {
        val step = 4
        val samples = ArrayList<Int>((above.width / step + 1) * ((above.height + below.height) / step + 1))
        var y = 0
        while (y < above.height + below.height) {
            var x = 0
            while (x < above.width) {
                samples += luminanceAt(above, below, x, y)
                x += step
            }
            y += step
        }
        if (samples.isEmpty()) return 0
        samples.sort()
        val median = samples[samples.size / 2]
        val bright = samples.subList(samples.size / 2, samples.size)
        val paper = bright.filter { it >= BRIGHT_MIN }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
        // The brighter of the two answers. On a page that is mostly paper they are the same value, so nothing moves; on a
        // page that is mostly dark the median is the panel and the bright half is the paper, and the paper is what a
        // pixel is measured against. Taking the bright half alone moved the background on ordinary pages too, which is a
        // change no one asked for.
        return maxOf(median, paper ?: median)
    }

    /**
     * Where the bright half starts: a pixel at or above this is a candidate for the paper, below it never is.
     *
     * Half the range, and it is a statement about the model rather than a tuned number: the module reads a page as dark
     * ink on light paper, so paper is on the bright side of the middle by definition.
     */
    private const val BRIGHT_MIN = 128

    /** The band for one pair, for the tests that measure C1 on its own. */
    internal fun bandOf(above: EdgeImage, below: EdgeImage, config: SeamConfig): Band {
        val seam = above.height
        val rows = above.height + below.height
        val top = (seam - config.bandRows).coerceAtLeast(0)
        val bottom = (seam + config.bandRows).coerceAtMost(rows)
        return Band(mask(above, below, top, bottom, config), above.width, top, bottom - top, config.spanEdgeTrim)
    }

    /**
     * What C3 measures on one pair, before either floor: every component that reaches the seam.
     *
     * The verdict answers cut or clean; this answers how far from the line each component was. The fixture test prints it,
     * so a change to the measure is read as the number it moved.
     */
    internal fun seamCandidates(above: EdgeImage, below: EdgeImage, config: SeamConfig): List<SeamCrossing> {
        if (!config.isSet || kotlin.math.abs(above.width - below.width) > config.widthTolerancePx) return emptyList()
        val band = bandOf(above, below, config)
        val (components, labels) = band.components()
        return candidates(band, components, labels, above.height, config)
    }

    /**
     * One column of the joined strip, in the page that owns that row.
     *
     * The column is clamped to the image it reads: two pages may differ in width by the tolerance, and an unclamped
     * column read past the narrower one runs into the next row - a column that is really the row's first pixel, which
     * made a pair of rows correlate on the wrong pixels.
     */
    private fun luminanceAt(above: EdgeImage, below: EdgeImage, x: Int, y: Int): Int =
        if (y < above.height) above.luminance(x.coerceAtMost(above.width - 1), y)
        else below.luminance(x.coerceAtMost(below.width - 1), y - above.height)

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

    /**
     * One component's footprint inside [rows]: a weight per column, the number of those rows that carry its ink in it.
     *
     * The weight is what keeps a column with a single pixel from standing in for a column filled in both rows, and it is
     * counted per row rather than over their union: a stroke that stops at the last row above the seam has a footprint
     * in that row alone and must not look like one that reaches the seam.
     */
    private fun weights(labels: IntArray, comp: Comp, rows: IntRange, width: Int): IntArray {
        val out = IntArray(width)
        for (y in rows) {
            // The labels are band-local, so the row is shifted by the band's own top, not by the component's.
            val local = y - comp.bandTop
            if (local < comp.firstBandRow || local > comp.lastBandRow) continue
            val base = local * width
            for (x in 0 until width) if (labels[base + x] == comp.index) out[x]++
        }
        return out
    }

    /**
     * Every component that reaches the seam, with what C3 measures about it, before either floor is applied.
     *
     * `compare` keeps the ones that pass both floors. The fixture test reads this list, so a change to the measure can be
     * reported as the number it moved rather than only as a verdict that flipped.
     */
    private fun candidates(
        band: Band,
        components: List<Comp>,
        labels: IntArray,
        seam: Int,
        config: SeamConfig,
    ): List<SeamCrossing> {
        val width = band.width
        val rows = config.continuationRows
        val out = ArrayList<SeamCrossing>(components.size)
        for (comp in components) {
            // A component that reaches both page edges is a band, not an element: the join itself or a panel edge.
            if (reachesBothEdges(comp.rect, width, config.pageEdgeMarginPx)) continue
            val up = weights(labels, comp, seam - rows until seam, width)
            val down = weights(labels, comp, seam until seam + rows, width)
            // Ink, counted as ink: the floor is a number of pixels, and the columns were what was counted here. A stroke
            // nine columns wide with eighteen pixels in it failed a floor of ten, while ten columns in a single row
            // passed - the one case the floor exists for and the one it was letting through, the wrong way round.
            val upInk = up.sum()
            val downInk = down.sum()
            // No ink on one side is no crossing, whatever the floors say: nothing of this component is on that page.
            if (upInk == 0 || downInk == 0) continue
            out += SeamCrossing(comp.rect, comp.area, upInk, downInk, footprintShare(up, down, config.footprintTolerancePx))
        }
        return out
    }

    /**
     * Whether a component reaches both edges of the strip: the join itself, or a panel edge, and not an element.
     *
     * [IntRect.right] is exclusive, so a component whose last ink is in the last column has `right == width`, and one
     * whose last ink stops five columns short of the paper has `right == width - 5`. The margin is the tolerance for ink
     * that stops a pixel or two short of the edge and nothing else: compared against `width - 1 - margin` a component
     * that stops the margin short of the paper was dropped as a band, which is a wide element thrown away as the join.
     */
    internal fun reachesBothEdges(rect: IntRect, width: Int, margin: Int): Boolean =
        rect.left <= margin && rect.right >= width - margin

    /** The share of the shorter ink span that the two rows have in common: whether they sit in one band. */
    private fun spanOverlap(a: InkRow, b: InkRow): Float {
        val lo = maxOf(a.first, b.first)
        val hi = minOf(a.last, b.last)
        val shared = (hi - lo + 1).coerceAtLeast(0)
        val shorter = minOf(a.last - a.first + 1, b.last - b.first + 1)
        return if (shorter <= 0) 0f else shared.toFloat() / shorter
    }

    /** Whether two boxes share at least one pixel: a component belongs to a line when it sits inside its box. */
    private fun overlaps(a: IntRect, b: IntRect): Boolean =
        a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    /**
     * How much of the two column footprints is one footprint: the real overlap, with the tolerance as a shift allowance.
     *
     * Both footprints are per-column weights, the number of the two rows that carry ink in each column, so a column with
     * a single pixel is not a column filled in both rows. A column of the measured side counts when the other side has
     * ink within half the tolerance of it.
     *
     * Two shares are taken and the smaller answers: how much of the narrower side lands on the wider one, and how much
     * of the wider side's ink lands on the narrower one in proportion to how much it narrowed. A span cannot answer this:
     * columns {0, 29} and {14, 15} have the same span and nothing in common. Nor is the tolerance overlap of its own:
     * added to the intersection it was, and footprints of 0..29 and 26..55 - four columns of thirty, thirteen percent -
     * read 0.8 and passed.
     */
    internal fun footprintShare(a: IntArray, b: IntArray, tolerance: Int): Float {
        val pad = (tolerance / 2).coerceAtLeast(0)
        val totalA = a.sum()
        val totalB = b.sum()
        if (totalA <= 0 || totalB <= 0) return 0f
        // The side with less ink is measured first, and never the caller's first argument: measuring the wider side and
        // dividing by the narrower one's count scored eleven matched columns of two at 5.5, passed as 1.0, and scored 0.5
        // the same pair the other way round. Equal ink on both sides can still disagree, so there the smaller of the two
        // orders is the answer and the result cannot depend on which argument came first.
        return when {
            totalA < totalB -> minOf(containment(a, b, pad), tapered(b, a, pad))
            totalB < totalA -> minOf(containment(b, a, pad), tapered(a, b, pad))
            else -> minOf(
                minOf(containment(a, b, pad), tapered(b, a, pad)),
                minOf(containment(b, a, pad), tapered(a, b, pad)),
            )
        }
    }

    /**
     * How much of the larger side's ink lands on the smaller one, asked only for the coverage the shrinkage leaves it.
     *
     * The two failures this replaces came from asking the large side for full coverage: a hatch beside a solid block of
     * the same span read 0.26 and failed, while a stroke that legitimately tapered read 0.11 and passed as full. The
     * denominator is the large side's own weight times the ratio of the two spans, so a shape that narrowed owes
     * coverage in proportion to how much it narrowed, and a shape of the same span owes all of it.
     */
    private fun tapered(large: IntArray, small: IntArray, pad: Int): Float {
        val largeTotal = large.sum()
        val spanLarge = span(large)
        val spanSmall = span(small)
        if (largeTotal <= 0 || spanLarge <= 0 || spanSmall <= 0) return 0f
        val matched = matchedWeight(large, small, pad)
        val owed = largeTotal.toFloat() * (spanSmall.toFloat() / spanLarge.toFloat())
        if (owed <= 0f) return 0f
        return (matched / owed).coerceAtMost(1f)
    }

    /** The columns a footprint covers, first to last: the span its shrinkage is measured against. */
    private fun span(footprint: IntArray): Int {
        var first = -1
        var last = -1
        for (x in footprint.indices) {
            if (footprint[x] <= 0) continue
            if (first < 0) first = x
            last = x
        }
        return if (first < 0) 0 else last - first + 1
    }

    /**
     * The share of [small]'s weight whose columns have ink in [large] within [pad] columns.
     *
     * Each of the small side's columns counts when the other side has ink within the tolerance of it: the two halves of
     * one glyph sit on the same columns, a pixel or two apart across the cut. A span cannot answer this - columns {0, 29}
     * and {14, 15} fill the same span and share nothing - and neither can one shift for the whole footprint, because the
     * halves of a big glyph are the same drawing with small differences from column to column.
     */
    private fun containment(small: IntArray, large: IntArray, pad: Int): Float {
        var total = 0
        for (w in small) total += w
        if (total <= 0) return 0f
        val hit = matchedWeight(small, large, pad)
        return (hit.toFloat() / total.toFloat()).coerceAtMost(1f)
    }

    /** How much of [from]'s weight sits on a column [onto] has ink in, within [pad] columns. */
    private fun matchedWeight(from: IntArray, onto: IntArray, pad: Int): Int {
        val reach = BooleanArray((maxOf(from.size, onto.size) + pad + 2).coerceAtLeast(1))
        for (x in onto.indices) {
            if (onto[x] <= 0) continue
            for (i in (x - pad).coerceAtLeast(0)..(x + pad).coerceAtMost(reach.size - 1)) reach[i] = true
        }
        var hit = 0
        for (x in from.indices) if (from[x] > 0 && reach[x]) hit += from[x]
        return hit
    }

    /** The band's own rows, so nothing outside it is ever looked at or kept. */
    internal class Band(
        val mask: BooleanArray,
        val width: Int,
        val top: Int,
        val rows: Int,
        val edgeTrim: Int,
    ) {

        /** What [pageRow] carries: its ink columns counted, and the first and last of them. Null when it has none. */
        fun ink(pageRow: Int): InkRow? {
            val y = pageRow - top
            if (y < 0 || y >= rows) return null
            val base = y * width
            var first = -1
            var last = -1
            var count = 0
            for (x in 0 until width) {
                if (mask[base + x]) {
                    if (first < 0) first = x
                    last = x
                    count++
                }
            }
            if (count == 0) return null
            // The span ignores the outermost columns on each side: two noise pixels must not move it.
            val trim = edgeTrim
            if (count > 2 * trim + 2) {
                var seen = 0
                var trimmedFirst = first
                var trimmedLast = last
                for (x in 0 until width) {
                    if (!mask[base + x]) continue
                    seen++
                    if (seen == trim + 1) trimmedFirst = x
                    if (seen == count - trim) trimmedLast = x
                }
                first = trimmedFirst
                last = trimmedLast
            }
            return InkRow(first, last, count)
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
                    bandTop = top,
                    firstBandRow = firstRow,
                    lastBandRow = lastRow,
                )
            }
            return out to labels
        }
    }

    /** One row's ink: how much of it there is, and where it starts and ends. */
    internal class InkRow(val first: Int, val last: Int, val count: Int)

    /** One connected mark in the band: its box in the joined strip, its area, and where it sits in the band. */
    class Comp(
        val index: Int,
        val rect: IntRect,
        val area: Int,
        /** The page row of the band's own row 0: the label array is indexed from here. */
        val bandTop: Int,
        val firstBandRow: Int,
        val lastBandRow: Int,
    )
}

/**
 * Maps the components crossing the seam onto the text lines found around it.
 *
 * This is the step that turns ink into elements: the app's text detector answers in lines, a line cut by the seam is one
 * element however many glyph components it is made of, and a crossing that belongs to no line is art. Step C wires this
 * to that detector; until then it is a parameter, so the seam logic is tested without asking an OCR model what a letter
 * is.
 */
fun interface SeamLineMapper {
    /** The text lines around the seam, in the joined strip's coordinates. */
    fun lines(crossings: List<SeamCrossing>): List<SeamTextLine>

    companion object {
        /** No lines found: every crossing is art, so nothing is carried. */
        val NONE = SeamLineMapper { emptyList() }
    }
}

/** One text line, as a box in the joined strip. */
data class SeamTextLine(val rect: IntRect, val text: String = "")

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
 * One strip per page is read, always. A cheap pre-check on the edge's own pixels used to skip a page whose bottom edge
 * showed no local contrast, and it skipped exactly the boundaries this work exists for: a page ending in a solid dark
 * panel is flat there, while C1 counts its ink by deviation from the pair's background and would have called it a cut.
 * The cost of reading the strip is a strip decode per page, and it is the only way a dark edge is seen at all.
 */
class SeamScanner(
    private val config: SeamConfig,
    private val lines: SeamLineMapper = SeamLineMapper.NONE,
    private val read: (SeamPage, Boolean, Int) -> EdgeImage? = { page, fromBottom, rows ->
        readEdge(page.file, fromBottom, rows)
    },
) {
    /**
     * Scans the boundaries of [pages] that [wanted] includes, by the place of the page above each one.
     *
     * [wanted] is asked once per boundary, by the place of the page above it, and answers whether this boundary is the
     * caller's to scan - the caller is the one that knows both of its pages, so it is the caller that decides whether
     * both are in. A caller that wants a few boundaries of a chapter must not hand a shorter list, because two pages that
     * are not neighbours would then be compared as one boundary and the scan would decide a cut that does not exist.
     *
     * Each pair reads its own two strips and lets them go, so a subset of a chapter costs the strips of that subset and
     * nothing more, and a whole chapter costs the same two reads per boundary it always did.
     */
    fun scan(
        pages: List<SeamPage>,
        wanted: (Int) -> Boolean = { true },
        /**
         * Where the two strips of each boundary that carried something are left for the caller, when it has room.
         *
         * Ownership and the crop both need the same two edges the scan just read, and reading them again is the cost this
         * exists to remove. [keepBytes] is the ceiling: past it a boundary is simply not kept and the caller reads its
         * edges again - a slow boundary, never a wrong one.
         */
        kept: MutableMap<SeamCandidate, Pair<EdgeImage, EdgeImage>>? = null,
        keepBytes: Long = SeamConfig.KEEP_STRIP_BYTES,
        /** A boundary this caller has already decided: its verdict is used and neither strip is read. */
        known: ((SeamPage, SeamPage) -> SeamVerdict?)? = null,
        /** Every verdict this scan reached itself, so the caller can decide the same boundary without reading it again. */
        onScanned: ((SeamPage, SeamPage, SeamVerdict) -> Unit)? = null,
        /** Counted as it goes, for the run's own line. */
        stats: Stats? = null,
        /**
         * The app's own text detection, asked about each boundary's strips.
         *
         * The lines belong to the strips this scan just read, so the mapper is built per boundary from this source rather
         * than handed in whole: without it every crossing came back "art only", and the two-line bail-out - two lines
         * over one seam, which no single unit can carry - never happened on a device.
         */
        textSource: SeamTextSource? = null,
        /**
         * The lines this scan found for a boundary, handed to the caller for the same boundary's ownership answer.
         *
         * The scan has to ask for them to decide the boundary, and ownership needs the same lines a moment later on the
         * same two strips. Handing them over is what keeps the detector to one pass per boundary without keeping every
         * strip of the chapter in memory to do it.
         */
        onLines: ((SeamCandidate, List<SeamTextLine>) -> Unit)? = null,
    ): List<SeamCandidate> {
        if (!config.isSet || pages.size < 2) return emptyList()
        val out = ArrayList<SeamCandidate>()
        var held = 0L
        for (i in 0 until pages.size - 1) {
            // One question per boundary. Asking a second one about i + 1 asked the caller about the NEXT boundary and made
            // a boundary need three pages in a row: the last boundary of a run was never scanned, and a run of two pages
            // scanned nothing at all.
            if (!wanted(i)) continue
            stats?.boundaries = (stats?.boundaries ?: 0) + 1
            val abovePage = pages[i]
            val belowPage = pages[i + 1]
            val remembered = known?.invoke(abovePage, belowPage)
            if (remembered != null) {
                stats?.fromMemory = (stats?.fromMemory ?: 0) + 1
                // Decided before: the verdict stands and neither page is read. A chapter run again over the same files
                // costs no strips for the boundaries nothing changed on.
                if (remembered.isCut) out += SeamCandidate(abovePage, belowPage, named(abovePage, belowPage, remembered))
                continue
            }
            val above = read(abovePage, true, config.stripRows) ?: continue
            val top = read(belowPage, false, config.stripRows) ?: continue
            stats?.strips = (stats?.strips ?: 0) + 2
            // The lines this boundary's own strips gave, kept for the ownership answer about the same boundary.
            val found = ArrayList<SeamTextLine>()
            val mapper = if (textSource == null) {
                lines
            } else {
                SeamLineMapper { _ ->
                    textSource.lines(above, top).also {
                        found.clear()
                        found += it
                    }
                }
            }
            val verdict = SeamDetector.compare(above, top, config, belowPage.height, mapper)
            onScanned?.invoke(abovePage, belowPage, verdict)
            if (verdict.isCut) {
                val candidate = SeamCandidate(abovePage, belowPage, named(abovePage, belowPage, verdict))
                out += candidate
                if (textSource != null) onLines?.invoke(candidate, found)
                if (kept != null) {
                    val bytes = 4L * (above.pixels.size + top.pixels.size)
                    if (held + bytes <= keepBytes) {
                        kept[candidate] = above to top
                        held += bytes
                    }
                }
            }
        }
        return out
    }

    /**
     * What a scan cost, for the run's own line: the boundaries it looked at, how many it did not have to read, and how
     * many strips it decoded. Counts, not milliseconds - the time is the caller's to measure around the call.
     */
    class Stats {
        var boundaries = 0
        var fromMemory = 0
        var strips = 0
    }

    /** An ambiguous verdict names the two pages it was reached on, so a line about it can be read. */
    private fun named(above: SeamPage, below: SeamPage, verdict: SeamVerdict): SeamVerdict =
        if (verdict.kind == SeamVerdict.Kind.AMBIGUOUS) {
            verdict.copy(reason = "${above.label} -> ${below.label}: ${verdict.reason}")
        } else {
            verdict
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
