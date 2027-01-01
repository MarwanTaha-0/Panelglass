package com.smnexstudio.panelglass.core.ocr.seam

import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
 * The rest belong to the three conditions: [minInkPx] and [minSpanOverlap] to C1, [minRowCorrelation] to C2, and
 * [minContinuationPx] - a count of the component's own ink pixels, not a distance it extends - with [continuationRows],
 * [footprintTolerancePx] and [minFootprintOverlap] to C3.
 *
 * [maxTextCrossings] does more than choose which lines are reported: a boundary over it answers
 * [SeamVerdict.Kind.AMBIGUOUS] instead of quietly taking the biggest crossing, and the ambiguity is what later lets the
 * art guard drop a boundary whose crossings no balloon holds. A boundary under it never reaches that guard at all.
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

    /**
     * These columns [left] until `left + width`, for comparing two strips that are not the same width.
     *
     * Two scans of the same spread are rarely the same width, and a boundary skipped over two pixels is a boundary
     * nothing is ever decided about: the strips are cut to their common width and compared instead.
     */
    fun cropped(left: Int, width: Int): EdgeImage {
        if (left == 0 && width == this.width) return this
        val out = IntArray(width * height)
        for (y in 0 until height) System.arraycopy(pixels, y * this.width + left, out, y * width, width)
        return EdgeImage(width, height, out)
    }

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
        // Two strips of different widths are the same boundary, cut from two scans that were trimmed differently. They
        // are cut to their common width, centred, and compared: skipped on a two-pixel difference, the boundary was one
        // nothing was ever decided about, and the log could not tell that from a page with no seam in it at all.
        val width = minOf(above.width, below.width)
        if (width <= 0) return SeamVerdict.skipped("no columns: ${above.width} and ${below.width}")
        val a = above.cropped((above.width - width) / 2, width)
        val b = below.cropped((below.width - width) / 2, width)
        val verdict = compareStrips(a, b, config, pageHeight, lines)
        if (a === above && b === below) return verdict
        val aligned = "aligned ${above.width}x${below.width}->$width"
        return verdict.copy(reason = listOfNotNull(verdict.reason, aligned).joinToString("; "))
    }

    /** [compare] on two strips already cut to the same width. */
    private fun compareStrips(
        above: EdgeImage,
        below: EdgeImage,
        config: SeamConfig,
        pageHeight: Int = 0,
        lines: SeamLineMapper = SeamLineMapper.NONE,
    ): SeamVerdict {
        val seam = above.height
        val bands = bandsOf(above, below, config)
        if (bands.rows < 2) return SeamVerdict.skipped("band holds no rows")
        // One tone across the whole band is the page's paper, which carries nothing - or it is a panel, or one element
        // filling the band, and the band cannot tell those apart. A cut called clean is the failure this whole pass
        // exists to stop, so that case answers ambiguous instead.
        if (bands.regions.size == 1) {
            val only = bands.regions.single()
            return if (only.median >= BRIGHT_MIN) {
                SeamVerdict.clean("one tone across the band: the page's paper, nothing crosses")
            } else {
                SeamVerdict(
                    SeamVerdict.Kind.AMBIGUOUS,
                    reason = "one tone across the band, darker than paper: a panel or one element, the band cannot say",
                )
            }
        }
        if (bands.background.isEmpty()) {
            return SeamVerdict(
                SeamVerdict.Kind.AMBIGUOUS,
                reason = "no background region in the band: nothing to read the band against",
            )
        }
        val band = Band(bands.mask(), bands.width, bands.top, bands.rows, config.spanEdgeTrim)

        // C1: ink on both boundary rows, and the two rows' ink in one band.
        val inkAbove = band.ink(seam - 1) ?: return SeamVerdict.clean("c1: nothing crosses row ${seam - 1}")
        val inkBelow = band.ink(seam) ?: return SeamVerdict.clean("c1: nothing crosses row $seam")
        if (inkAbove.count < config.minInkPx || inkBelow.count < config.minInkPx) {
            return SeamVerdict.clean("c1: foreground ${inkAbove.count}/${inkBelow.count} under ${config.minInkPx}")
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
     * The band's luminance regions, and which of them are the page's background and which are what crosses it.
     *
     * One background value cannot answer for a band that holds a dark panel and paper at once. On the 018-019 pair the
     * panel covers 81% of the columns and the paper 1.3%: taken as the median the panel is the paper and nothing inside
     * it is ink, taken as the paper the panel is one mark across the whole page and every element drawn on it is lost.
     * Background is a property of a region, and a band can have two of them at once - the panel and the paper - each
     * supplying its own reference.
     *
     * Growth is constrained to the contrast step of the region's own seed and not to the neighbouring pixel: single
     * linkage walks a gradient from dark to light a small step at a time and answers one region for a page that has a
     * gradient in it.
     */
    internal fun bandsOf(above: EdgeImage, below: EdgeImage, config: SeamConfig): Bands {
        val width = above.width
        val seam = above.height
        val top = (seam - config.bandRows).coerceAtLeast(0)
        val bottom = (seam + config.bandRows).coerceAtMost(seam + below.height)
        val rows = (bottom - top).coerceAtLeast(0)
        val smooth = IntArray(width * rows) { i ->
            meanAt(above, below, i % width, top + i / width, config.blurRadius, top, bottom)
        }
        val step = config.contrast.toInt()
        val (regions, labels) = segments(smooth, width, rows, step)
        mergeThin(smooth, regions, labels, width, rows)
        return classify(regions, labels, width, top, rows, step, config.blurRadius, seam - top)
    }

    /** One luminance region of the band: its pixels as band indices, and the tone the band reads it as. */
    internal class Region(val index: Int, var pixels: IntArray, var median: Int)

    /**
     * The band as regions, with the classification the verdict is read from.
     *
     * [background] is every region the page's paper or its panel is, and there can be more than one. [foreground] is
     * every region measured against the background it sits on - reached through whatever lies between, so the rings a
     * blurred stroke leaves are all that stroke and not just the one that touches the panel.
     */
    internal class Bands(
        val width: Int,
        val top: Int,
        val rows: Int,
        val regions: List<Region>,
        val background: Set<Int>,
        val foreground: Set<Int>,
        private val labels: IntArray,
    ) {
        /** What crosses the seam, as the mask the components are grown from. */
        fun mask(): BooleanArray = BooleanArray(labels.size) { labels[it] in foreground }

        fun regionAt(x: Int, bandRow: Int): Region = regions.first { it.index == labels[bandRow * width + x] }
    }

    /** The mean luminance around one pixel, clipped at the band's own edges: nothing outside it is read. */
    private fun meanAt(above: EdgeImage, below: EdgeImage, x: Int, y: Int, radius: Int, top: Int, bottom: Int): Int {
        var sum = 0
        var n = 0
        for (dy in -radius..radius) {
            val yy = y + dy
            if (yy < top || yy >= bottom) continue
            for (dx in -radius..radius) {
                val xx = x + dx
                if (xx < 0 || xx >= above.width) continue
                sum += luminanceAt(above, below, xx, yy)
                n++
            }
        }
        return if (n == 0) 0 else sum / n
    }

    /** The band's regions, each grown from its first unclaimed pixel within the contrast step of that pixel. */
    private fun segments(smooth: IntArray, width: Int, rows: Int, contrast: Int): Pair<MutableList<Region>, IntArray> {
        val labels = IntArray(smooth.size) { -1 }
        val regions = ArrayList<Region>()
        val stack = ArrayDeque<Int>()
        for (start in smooth.indices) {
            if (labels[start] >= 0) continue
            val seed = smooth[start]
            val index = regions.size
            val pixels = ArrayList<Int>()
            stack.clear()
            stack.addLast(start)
            labels[start] = index
            while (stack.isNotEmpty()) {
                val i = stack.removeLast()
                pixels += i
                val x = i % width
                val y = i / width
                for (dy in -1..1) {
                    val ny = y + dy
                    if (ny < 0 || ny >= rows) continue
                    for (dx in -1..1) {
                        val nx = x + dx
                        if (nx < 0 || nx >= width) continue
                        val ni = ny * width + nx
                        if (labels[ni] >= 0) continue
                        if (kotlin.math.abs(smooth[ni] - seed) > contrast) continue
                        labels[ni] = index
                        stack.addLast(ni)
                    }
                }
            }
            regions += Region(index, pixels.toIntArray(), medianOf(smooth, pixels.toIntArray()))
        }
        return regions to labels
    }

    private fun medianOf(smooth: IntArray, pixels: IntArray): Int {
        if (pixels.isEmpty()) return 0
        val values = IntArray(pixels.size) { smooth[pixels[it]] }
        values.sort()
        return values[values.size / 2]
    }

    /** Which regions touch which, over the four-connected edges of the band. */
    private fun adjacency(labels: IntArray, width: Int, rows: Int, count: Int): Array<MutableSet<Int>> {
        val out = Array<MutableSet<Int>>(count) { HashSet() }
        for (y in 0 until rows) {
            for (x in 0 until width) {
                val a = labels[y * width + x]
                if (x + 1 < width) {
                    val b = labels[y * width + x + 1]
                    if (a != b) {
                        out[a].add(b)
                        out[b].add(a)
                    }
                }
                if (y + 1 < rows) {
                    val b = labels[(y + 1) * width + x]
                    if (a != b) {
                        out[a].add(b)
                        out[b].add(a)
                    }
                }
            }
        }
        return out
    }

    /**
     * Folds a thin intermediate region into the neighbour its tone sits next to.
     *
     * Where two tones meet, the blur leaves a third tone of its own, and left alone every element carries a halo of its
     * own components. Only a region whose tone lies *between* its neighbours' is folded: a small element that contrasts
     * with the one region around it is not a halo, and folding every thin region away swallowed the lettering drawn on a
     * dark panel.
     */
    private fun mergeThin(smooth: IntArray, regions: MutableList<Region>, labels: IntArray, width: Int, rows: Int) {
        val thin = maxOf(4, (width * rows * THIN_SHARE).toInt())
        var changed = true
        while (changed) {
            changed = false
            val adj = adjacency(labels, width, rows, regions.size)
            for (region in regions) {
                if (region.pixels.isEmpty() || region.pixels.size >= thin) continue
                val neighbours = adj[region.index].filter { it != region.index && regions[it].pixels.isNotEmpty() }
                if (neighbours.isEmpty()) continue
                val lo = neighbours.minOf { regions[it].median }
                val hi = neighbours.maxOf { regions[it].median }
                if (region.median <= lo || region.median >= hi) continue
                val target = neighbours.minByOrNull { kotlin.math.abs(regions[it].median - region.median) } ?: continue
                for (i in region.pixels) labels[i] = target
                val grown = regions[target].pixels + region.pixels
                regions[target] = Region(target, grown, medianOf(smooth, grown))
                regions[region.index] = Region(region.index, IntArray(0), region.median)
                changed = true
            }
        }
    }

    /**
     * Which regions are ink, as a relation between them rather than a size test.
     *
     * The band holds two grounds at once - paper and a dark panel - so size cannot say which of them is background: a
     * panel that fills a third of the band is bigger than every element on it. What separates a figure from a ground is
     * how the two meet: a region that most of a smaller neighbour's boundary leans on is a surface for it (a balloon's
     * interior is the surface its lettering sits on), a strip flanked on both sides by the same tone is drawn on the
     * page, a tonal step between two differently toned grounds is the interface where they meet, and a panel that runs
     * across the band and meets its neighbour on one side only is the page's own ground.
     *
     * The surface rule is a veto, not a step: a region that supports something leaves the mask, and no later rule can
     * bring it back. Size no longer decides anything; the noise floor at the end only drops specks.
     */
    private fun classify(
        regions: MutableList<Region>,
        labels: IntArray,
        width: Int,
        top: Int,
        rows: Int,
        contrast: Int,
        blurRadius: Int,
        seam: Int,
    ): Bands {
        val live = regions.filter { it.pixels.isNotEmpty() }
        val count = regions.size
        // The component graph: what each region meets, how much of its own boundary, and from which side. Contact with
        // the band's edge counts in the perimeter, so a region that runs off the band is not "mostly touching" its
        // neighbour.
        val perimeter = IntArray(count)
        val sideBorder = Array(count) { IntArray(4) }
        val edgeSide = Array(count) { BooleanArray(4) }
        val border = HashMap<Long, Int>()
        val dirBorder = HashMap<Long, IntArray>()
        fun key(i: Int, j: Int): Long = (i.toLong() shl 32) or (j.toLong() and 0xffffffffL)
        for (region in live) {
            val i = region.index
            for (pixel in region.pixels) {
                val x = pixel % width
                val y = pixel / width
                for (d in 0 until 4) {
                    val nx = if (d == 0) x - 1 else if (d == 1) x + 1 else x
                    val ny = if (d == 2) y - 1 else if (d == 3) y + 1 else y
                    // The perimeter is the region's boundary, not four sides per pixel: a side shared with the region
                    // itself is not boundary at all.
                    if (nx < 0 || nx >= width || ny < 0 || ny >= rows) {
                        perimeter[i]++
                        sideBorder[i][d]++
                        edgeSide[i][d] = true
                        continue
                    }
                    val j = labels[ny * width + nx]
                    if (j == i) continue
                    perimeter[i]++
                    sideBorder[i][d]++
                    if (j < 0) continue
                    val k = key(i, j)
                    border[k] = (border[k] ?: 0) + 1
                    dirBorder.getOrPut(k) { IntArray(4) }[d]++
                }
            }
        }
        val neighbours = Array(count) { HashSet<Int>() }
        for (k in border.keys) {
            val i = (k ushr 32).toInt()
            val j = (k and 0xffffffffL).toInt()
            neighbours[i] += j
        }
        fun share(i: Int, j: Int): Float {
            val b = border[key(i, j)] ?: return 0f
            return if (perimeter[i] == 0) 0f else b.toFloat() / perimeter[i]
        }
        // Solidity: the shape a region fills once the holes it fully encloses are counted with it. A ring glyph is a
        // thin stroke around a counter and falls well below 1; a panel with lettering on it stays near 1. It is the
        // gate on the surface rule, and it is not a bounding-box fill: only a region whose whole boundary is against
        // this one is a hole of it.
        val holeArea = IntArray(count)
        for ((k, v) in border) {
            val i = (k ushr 32).toInt()
            val j = (k and 0xffffffffL).toInt()
            if (perimeter[j] > 0 && v.toFloat() / perimeter[j] >= ENCLOSED_SHARE &&
                regions[j].pixels.size < regions[i].pixels.size
            ) holeArea[i] += regions[j].pixels.size
        }
        fun solidity(i: Int): Float = solidityOf(regions[i].pixels.size, holeArea[i])
        // Rule 1, the veto: a surface for a smaller neighbour whose boundary mostly leans on it - and solid enough to
        // be one, so an outlined letter cannot claim surface status for its own counter.
        val surface = HashSet<Int>()
        for ((k, _) in border) {
            val i = (k ushr 32).toInt()
            val j = (k and 0xffffffffL).toInt()
            if (share(j, i) >= MAJORITY && regions[j].pixels.size < regions[i].pixels.size && solidity(i) >= SOLID_MIN) {
                surface += i
            }
        }
        // The dominant neighbour per side: the one covering most of that side's border, and only if it covers more
        // than half of it. A side where no neighbour does is not a side the region is flanked on.
        val dominant = HashMap<Long, Int>()
        fun domKey(i: Int, d: Int): Long = (i.toLong() shl 4) or d.toLong()
        for (region in live) {
            val i = region.index
            for (d in 0 until 4) {
                if (sideBorder[i][d] == 0) continue
                var best = -1
                var bestBorder = 0
                for (j in neighbours[i]) {
                    val v = dirBorder[key(i, j)]?.get(d) ?: 0
                    if (v > bestBorder) { bestBorder = v; best = j }
                }
                if (best >= 0 && bestBorder >= MAJORITY * sideBorder[i][d]) dominant[domKey(i, d)] = best
            }
        }
        fun contacts(i: Int): Set<Int> = (0 until 4).filter { dominant.containsKey(domKey(i, it)) }.toSet()
        fun spans(i: Int): Set<Int> {
            val out = HashSet<Int>()
            if (edgeSide[i][0] && edgeSide[i][1]) out += 0
            if (edgeSide[i][2] && edgeSide[i][3]) out += 1
            return out
        }
        val figure = HashSet<Int>()
        val background = HashSet<Int>()
        for (region in live) {
            val i = region.index
            if (i in surface) { background += i; continue }
            val sides = contacts(i)
            val sp = spans(i)
            // A flank is an axis whose two sides both have a dominant neighbour; the axis is "same tone" when those two
            // neighbours are within the segmentation's own contrast step of each other.
            val flanks = ArrayList<Pair<Int, Boolean>>()
            for (axis in 0 until 2) {
                val a = dominant[domKey(i, axis * 2)] ?: continue
                val b = dominant[domKey(i, axis * 2 + 1)] ?: continue
                flanks += axis to (kotlin.math.abs(regions[a].median - regions[b].median) < contrast)
            }
            // The same tone on both sides of an axis: drawn on the page, whatever it is. This is what makes a pale
            // streak between two patches of paper a mark rather than the boundary between them.
            if (flanks.any { it.second }) { figure += i; continue }
            val different = flanks.filter { !it.second }.map { it.first }
            // Different tones and met on three sides or more: an element, not a boundary.
            if (different.isNotEmpty() && sides.size >= 3) { figure += i; continue }
            // Different tones on the opposing pair only, running across the band the other way: the interface where
            // two grounds meet. A tonal step between a panel and the paper is this, not a mark.
            if (different.any { axis -> sides == setOf(axis * 2, axis * 2 + 1) && (1 - axis) in sp }) continue
            // Runs off the band and meets a neighbour on one side only: the page's own ground.
            if (edgeSide[i].any { it } && sp.isNotEmpty() && sides.size == 1) { background += i; continue }
            // Anything else that does not run across the band and is met on two sides or mostly by one neighbour is
            // drawn on the page.
            val mostlyOne = neighbours[i].any { share(i, it) >= MAJORITY }
            if (sp.isEmpty() && (sides.size >= 2 || mostlyOne)) figure += i
            // Anything else is left undecided, and the band says so rather than guessing.
        }
        val ink = HashSet(figure)
        ink.removeAll(surface)
        // A counter is not ink: a region enclosed by a figure is the hole in it. A region enclosed by a surface is
        // lettering on it, and stays a figure.
        fun crosses(i: Int): Boolean {
            var above = false
            var below = false
            for (p in regions[i].pixels) {
                val r = p / width
                if (r == seam - 1) above = true else if (r == seam) below = true
                if (above && below) return true
            }
            return false
        }
        for (h in ink.toList()) {
            val holder = neighbours[h].firstOrNull {
                share(h, it) >= ENCLOSED_SHARE && it in figure && it !in surface && crosses(it)
            } ?: continue
            // A counter is the ground seen through the mark, so it carries the tone of what lies outside its holder. A
            // region whose tone differs from that ground is the middle of the same mark: the blur leaves a stroke as a
            // flat core inside a halo, and reading that core as a hole leaves the boundary with the stroke's two ends
            // and nothing else - 6 px against a floor of 8, and a real cut answers clean.
            val ground = neighbours[holder].filter { it != h }.maxByOrNull { border[key(holder, it)] ?: 0 }
            if (ground == null || kotlin.math.abs(regions[h].median - regions[ground].median) < contrast) ink -= h
        }
        // The band's field: a region that wraps the band on three sides and holds another region inside it is the
        // page's own ground even when no neighbour leans on it - a mark that spans the band's height leaves the paper
        // no such neighbour, and without this the band would read as having no ground at all.
        for (region in live) {
            val i = region.index
            if (i in figure || i in background) continue
            if (edgeSide[i].count { it } >= 3 && holeArea[i] > 0) background += i
        }
        // Noise rejection, after the shape is settled: the smallest share that drops specks without moving a verdict.
        val noise = (width * rows * NOISE_SHARE).toInt()
        if (noise > 0) ink.removeAll { regions[it].pixels.size < noise }
        return Bands(width, top, rows, live, background, ink, labels)
    }

    /**
     * Where the paper starts: a region at or above this tone is a page's paper rather than its panel.
     *
     * Half the range, and it is a statement about the model rather than a tuned number: the module reads a page as dark
     * ink on light paper, so paper is on the bright side of the middle by definition. It is used for the one case the
     * band cannot decide - one tone across the whole band, which is paper and nothing to carry, or a panel or an element
     * that the band cannot tell apart.
     */
    private const val BRIGHT_MIN = 128

    /** The share of the band below which a region is a boundary halo, and folded into its neighbour if it sits between. */
    private const val THIN_SHARE = 0.005f

    /** The share of a region's boundary one neighbour needs before the region is a surface for it. */
    private const val MAJORITY = 0.5f

    /** A region's boundary with one neighbour at or above this is that neighbour enclosing it. */
    private const val ENCLOSED_SHARE = 0.99f

    /**
     * The share of its own shape a region fills once the holes it encloses are counted with it.
     *
     * A ring glyph is a thin stroke around a counter and falls well below one; a panel with lettering on it stays near
     * one. It is the arithmetic the surface rule is gated on, kept out of the classification so the gate can be tested
     * on both sides of its threshold: no band separates on it, because the gate is inert over the corpus.
     */
    internal fun solidityOf(area: Int, holes: Int): Float =
        if (area + holes == 0) 0f else area.toFloat() / (area + holes)

    /**
     * How much of its own shape a region must fill before it can be a surface rather than an outline.
     *
     * A defensive guard, and inert on the corpus: at 0.75 nothing moves against 0.60 over the 451 boundaries, and it has
     * not been validated against a labelled set. It is kept because it costs nothing and stops an outlined letter from
     * claiming the surface status its own counter would otherwise give it. Do not present it as a measured threshold.
     */
    internal const val SOLID_MIN = 0.75f

    /** The share of the band below which a region is a speck, not a mark. */
    private const val NOISE_SHARE = 0.001f

    /** The band for one pair, for the tests that measure C1 on its own. */
    internal fun bandOf(above: EdgeImage, below: EdgeImage, config: SeamConfig): Band {
        val bands = bandsOf(above, below, config)
        return Band(bands.mask(), bands.width, bands.top, bands.rows, config.spanEdgeTrim)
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
        // Each component's own ink, collected once: the verdict asks about the ink and the band is not kept.
        val ink = Array(components.size) { ArrayList<Int>() }
        for (i in labels.indices) {
            val index = labels[i]
            if (index >= 0) ink[index] += i
        }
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
            out += SeamCrossing(
                comp.rect, comp.area, upInk, downInk, footprintShare(up, down, config.footprintTolerancePx),
                ink[comp.index].toIntArray(),
            )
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
    /**
     * The component's own ink, as band indices, row-major at the band's width.
     *
     * Kept with the crossing because the question asked of it later - is this ink inside something the run will letter -
     * is a question about the ink, not about its box: a balloon near the join that does not hold the ink is not this
     * crossing's balloon, and the band is long gone by the time the two pages' boxes are known.
     */
    val pixels: IntArray = IntArray(0),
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
    /**
     * One line per boundary this scan decided, filled as it goes.
     *
     * A boundary that carried nothing and a boundary that was never decided used to read the same from outside - both
     * were simply absent - and that is what made a switch that went nowhere look like a chapter with no seam in it. The
     * run writes these beside its own numbers, with the verdict and the reason the detector gave.
     *
     * Before [read], so the reader a caller hands in as a trailing lambda is still the last parameter it binds to.
     */
    private val boundaryLog: MutableList<String>? = null,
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
            var verdict = SeamDetector.compare(above, top, config, belowPage.height, mapper)
            onScanned?.invoke(abovePage, belowPage, verdict)
            // The ink is not the only witness. A bubble's outline is thin and its fill is light, so the detector can call
            // a boundary clean while a line of text is cut across it - which is how three fragments of one bubble ended
            // up on pages 29 and 30. When the ink says nothing, the reader is asked: a line against the join on each side
            // is a boundary to decide, and the ownership answer (which weighs the two halves) says whether it carries a
            // unit. Nothing is guessed here: a boundary with no such pair stays what the ink said it was.
            if (!verdict.isCut && textSource != null) {
                val asked = found.ifEmpty { textSource.lines(above, top) }
                if (SeamOwnership.linesCrossTheJoin(asked, above.height)) {
                    verdict = SeamVerdict(SeamVerdict.Kind.CUT, reason = "text line across the join")
                    found.clear()
                    found += asked
                }
            }
            boundaryLog?.add(
                "seam: boundary ${abovePage.label}/${belowPage.label} verdict=${verdict.kind.name.lowercase()}" +
                    (verdict.reason?.let { " reason=\"$it\"" } ?: "") +
                    " widths=${abovePage.width}/${belowPage.width}",
            )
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
        // Options of its own rather than null: the region decoder's null path is a null dereference under a shadow, and
        // every other decode in the app passes options - the region is asked for at its own size either way.
        val bitmap = decoder.decodeRegion(Rect(0, top, w, top + take), BitmapFactory.Options()) ?: return null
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
