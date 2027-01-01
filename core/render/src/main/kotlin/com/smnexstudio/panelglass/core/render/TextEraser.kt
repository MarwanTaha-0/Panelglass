package com.smnexstudio.panelglass.core.render

import com.smnexstudio.panelglass.core.model.GlyphMask
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TextRegion
import com.smnexstudio.panelglass.core.ocr.raster.FloodFill
import com.smnexstudio.panelglass.core.ocr.raster.Gray
import com.smnexstudio.panelglass.core.ocr.raster.Morphology
import com.smnexstudio.panelglass.core.ocr.raster.Raster
import com.smnexstudio.panelglass.core.ocr.raster.Stats
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.max
import kotlin.math.min

/**
 * Result of an erase attempt on a crop. [raster] is the crop after erasure (untouched when
 * [erased] is false), [glyphMask] is in crop-local coordinates.
 */
class EraseResult(
    val raster: Raster,
    val erased: Boolean,
    val glyphMask: GlyphMask?,
    val method: Method,
) {
    enum class Method { NONE, CONTAINER_FILL, HALO_FILL, INPAINT, REJECTED_SMEAR }
}

/**
 * Removes source glyphs from a crop so translated text can be drawn on clean pixels.
 *
 * ENCLOSED / CAPTION: flood-fill from the container ring to find the background, fill the holes
 * (glyphs) with the sampled colour. FREE / IN_SCENE: Otsu glyph mask, halo test first, then ray
 * inpainting gated by gradient variance so smeared results are discarded rather than shown.
 */
class TextEraser(
    private val floodTolerance: Int = 28,
    private val glyphDilate: Int = 3,
    private val haloDilate: Int = 5,
    private val haloStdDevMax: Float = 18f,
    private val haloMinLum: Int = 150,
    /** Variance of the paper's grey under which it counts as one colour: a standard deviation of about 8 levels. */
    private val smoothPaperVariance: Double = 64.0,
) {
    /**
     * @param crop pixels covering [cropRect]; [region] bbox is in image space and lies inside [cropRect].
     */
    /**
     * @param crop pixels covering [cropRect]; [region] bbox is in image space and lies inside [cropRect].
     * @param inPlace lets the container fill write into [crop] itself instead of a copy of it, for a caller that will not
     * read the crop's original pixels again. The caller has to know that: [PageCleaner] passes it only where the cleanup
     * model will not run, because the model's mask is built from what the eraser changed against what it was. Every path
     * that does not fill - a refusal, or the free-text path the container hands over to - leaves [crop] as it was, so a
     * refused result still has its original beside it.
     */
    fun erase(
        crop: Raster, cropRect: IntRect, region: TextRegion, inPlace: Boolean = false,
        /**
         * The page the crop was taken from, when the caller knows it: 0 for a caller that does not.
         *
         * A crop whose border is the page's own edge is not a crop with padding around it, and the difference decides
         * whether a mark touching that border is outside the balloon or is the balloon's own lettering at the edge of the
         * page. Without it a glyph touching the bottom row of an edge-touching bubble was read as outline and left on the
         * page: the sliver of English text at the very bottom he saw under his translation.
         */
        pageWidth: Int = 0,
        pageHeight: Int = 0,
    ): EraseResult = when (region.kind) {
        RegionKind.ENCLOSED, RegionKind.CAPTION -> eraseContainer(crop, cropRect, region, inPlace, pageWidth, pageHeight)
        RegionKind.FREE, RegionKind.IN_SCENE, RegionKind.SFX -> eraseFree(crop, cropRect, region)
    }

    // ---- enclosed / caption -------------------------------------------------------------------

    /**
     * The colour of the paper inside [region], measured on the pixels the flood accepts as background.
     *
     * A mask drawn where the eraser refused used to take the classifier's own `bgColor`, which on a bubble over dark art
     * comes out grey: the same measurement that failed to find the paper was then asked what colour the paper is. This
     * measures it where the fill would have, and answers null when it cannot, so the caller keeps what it had.
     */
    fun paperColor(crop: Raster, cropRect: IntRect, region: TextRegion): Int? {
        val gray = crop.toGray()
        val local = region.bbox.offset(-cropRect.left, -cropRect.top).clamp(crop.width, crop.height)
        if (local.isEmpty) return null
        val reached = GlyphMask.empty(0, 0, crop.width, crop.height)
        val candidates = ringSeeds(local, crop.width, crop.height) + gridSeeds(local)
        val fgLum = Raster.lum(region.fgColor)
        val split = (fgLum + Raster.lum(region.bgColor)) / 2
        val bright = candidates.map { (x, y) -> gray[x, y] }.filter { if (fgLum < split) it > split else it < split }.sorted()
        val bgLum = if (bright.isEmpty()) Raster.lum(region.bgColor) else bright[bright.size / 2]
        for ((sx, sy) in candidates) {
            if (reached[sx, sy]) continue
            if (abs(gray[sx, sy] - bgLum) > floodTolerance) continue
            or(reached, FloodFill.fromPoint(gray, sx, sy, floodTolerance))
        }
        if (reached.count() < 16) return null
        val nearBox = local.inflate(max(4, region.fontSizePx.roundToInt()))
        return meanColor(crop, reached, nearBox)
    }

    private fun eraseContainer(
        crop: Raster, cropRect: IntRect, region: TextRegion, inPlace: Boolean, pageWidth: Int, pageHeight: Int,
    ): EraseResult {
        val gray = crop.toGray()
        val local = region.bbox.offset(-cropRect.left, -cropRect.top).clamp(crop.width, crop.height)
        val reached = GlyphMask.empty(0, 0, crop.width, crop.height)

        // Seeds come from a ring just outside the text box and from a grid inside it (the gaps between glyphs are
        // background too). The ring alone fails when the box is as large as the balloon: it lands on the outline
        // or beyond it, the flood fills the wrong side, and the glyphs are never holes. The background level is
        // the median of the bright seed candidates, not the classifier's ring average, which the outline tints.
        val candidates = ringSeeds(local, crop.width, crop.height) + gridSeeds(local)
        val fgLum = Raster.lum(region.fgColor)
        val split = (fgLum + Raster.lum(region.bgColor)) / 2
        val bright = candidates.map { (x, y) -> gray[x, y] }.filter { if (fgLum < split) it > split else it < split }.sorted()
        val bgLum = if (bright.isEmpty()) Raster.lum(region.bgColor) else bright[bright.size / 2]
        for ((sx, sy) in candidates) {
            if (reached[sx, sy]) continue
            if (abs(gray[sx, sy] - bgLum) > floodTolerance) continue
            or(reached, FloodFill.fromPoint(gray, sx, sy, floodTolerance))
        }
        if (reached.count() == 0) return eraseFree(crop, cropRect, region)

        // Complement components that touch the crop border are outside the container; the rest are glyph holes.
        //
        // A border that is the page's own edge is not a border: the balloon's inside runs to the edge of the page there,
        // and a letter touching it is the balloon's lettering, not the art outside it. Seeded from that edge, the letter
        // was classified as outline, kept out of the holes, and left on the page - the sliver of English at the bottom of
        // an edge-touching bubble. So only the borders this crop was padded to are read as "outside".
        val notReached = invert(reached)
        val borderTouching = GlyphMask.empty(0, 0, crop.width, crop.height)
        val notReachedGray = maskToGray(notReached)
        val atTop = cropRect.top <= 0
        val atBottom = pageHeight > 0 && cropRect.bottom >= pageHeight
        val atLeft = cropRect.left <= 0
        val atRight = pageWidth > 0 && cropRect.right >= pageWidth
        for (x in 0 until crop.width) {
            if (!atTop && notReached[x, 0] && !borderTouching[x, 0]) {
                or(borderTouching, FloodFill.fromPoint(notReachedGray, x, 0, 0))
            }
            val last = crop.height - 1
            if (!atBottom && notReached[x, last] && !borderTouching[x, last]) {
                or(borderTouching, FloodFill.fromPoint(notReachedGray, x, last, 0))
            }
        }
        for (y in 0 until crop.height) {
            if (!atLeft && notReached[0, y] && !borderTouching[0, y]) {
                or(borderTouching, FloodFill.fromPoint(notReachedGray, 0, y, 0))
            }
            val last = crop.width - 1
            if (!atRight && notReached[last, y] && !borderTouching[last, y]) {
                or(borderTouching, FloodFill.fromPoint(notReachedGray, last, y, 0))
            }
        }
        val holes = Morphology.ring(notReached, borderTouching)
        // Anti-aliased glyph edges sit inside tolerance; a dilation proportional to the glyph size catches them
        // (1 px at ~12 px screen text, 3 px on a page scan) without eating the border, which stays protected below.
        val fillMask = Morphology.dilate(holes, (region.fontSizePx / 12f).roundToInt().coerceIn(1, 3))

        // The fill must actually take the lettering out. Ink inside the text box that is neither a hole nor
        // border-touching means the flood found the wrong side of the outline; drawing a translation over intact
        // glyphs is the worst outcome, so hand over to the free-text path (and ultimately the mask).
        var ink = 0; var inkCovered = 0
        for (y in local.top until local.bottom) for (x in local.left until local.right) {
            if (abs(gray[x, y] - bgLum) <= 2 * floodTolerance) continue
            // Ink that runs into the outline is the balloon's own border, not lettering the fill is meant to take out:
            // counted here it could never be covered, and a box that reaches the edge of a balloon refused the fill for
            // a line of outline. That refusal is what sent his page down the free-text path, where the line the detector
            // missed stayed on the page in English.
            if (borderTouching[x, y]) continue
            ink++
            if (fillMask[x, y]) inkCovered++
        }
        if (ink > 0 && inkCovered < ink * MIN_INK_COVERED) return eraseFree(crop, cropRect, region)

        // The fill writes a copy unless the caller said it will not read the original again: the balloon's own fill is the
        // one path where nothing downstream needs the pixels as they were, and a copy per bubble is a whole crop of work.
        val out = if (inPlace) crop else crop.copy()
        // Paint with the flooded interior's own colour near the text: the ring average behind bgColor picks up
        // outline and hatching and would leave a visibly tinted rectangle once the whole text box is filled.
        val nearBox = local.inflate(max(4, region.fontSizePx.roundToInt()))
        val bg = meanColor(crop, reached, nearBox).takeIf { reached.count() >= 16 } ?: region.bgColor
        var filled = 0
        // The text bbox lies inside the balloon, so its near-background pixels (thin anti-aliased strokes the flood
        // swallowed) are lettering too and go to background; anything dark that is not a hole is treated as a
        // balloon outline crossing the box and kept.
        // The fill covers the balloon, not the box the OCR's lines gave: a line the detector missed - a shout in caps, a
        // stylised last line - lies outside that box and stayed on the page beside the translation. Inside the balloon
        // there is nothing but paper once the lettering is gone, which is what makes filling it whole safe.
        // The whole balloon, not the balloon less two pixels: the inset left a ring of the original lettering at the
        // balloon's lower edge showing under the translation, which is the patch he saw sitting slightly high. The
        // outline itself needs no inset - it is not reached by the flood and touches the crop border, and border-touching
        // pixels are skipped below.
        val interior = region.container
            ?.offset(-cropRect.left, -cropRect.top)
            ?.clamp(crop.width, crop.height)
            ?: local.inflate(-1)
        val fillLum = Raster.lum(bg)
        // On smooth paper the whole interior is paper once the lettering is gone, so ink the mask could not reach - a
        // letter touching the outline, a stroke the dilation missed - is filled too: there is nothing else in there to
        // keep. Textured paper keeps the mask exactly as it was, because a flat fill over screentone or hatching is a
        // visible rectangle where there was art.
        val smooth = reached.count() >= 64 && paperIsSmooth(gray, reached, nearBox)
        for (y in 0 until crop.height) for (x in 0 until crop.width) {
            if (borderTouching[x, y]) continue
            val inside = interior.contains(x, y)
            val edge = inside && abs(gray[x, y] - fillLum) <= 2 * floodTolerance
            if (fillMask[x, y] || edge || (smooth && inside)) { out.set(x, y, bg); filled++ }
        }
        if (filled == 0) return eraseFree(crop, cropRect, region)
        return EraseResult(out, true, holes, EraseResult.Method.CONTAINER_FILL)
    }

    /** Background samples between the glyphs: a coarse grid over the text box. */
    private fun gridSeeds(local: IntRect): List<Pair<Int, Int>> {
        if (local.width < 4 || local.height < 4) return emptyList()
        val step = max(4, min(local.width, local.height) / 8)
        val out = ArrayList<Pair<Int, Int>>()
        var y = local.top + step / 2
        while (y < local.bottom) {
            var x = local.left + step / 2
            while (x < local.right) { out += x to y; x += step }
            y += step
        }
        return out
    }

    private fun ringSeeds(local: IntRect, w: Int, h: Int): List<Pair<Int, Int>> {
        val out = ArrayList<Pair<Int, Int>>()
        val step = max(4, min(local.width, local.height) / 6)
        for (d in intArrayOf(3, 6)) {
            val r = local.inflate(d)
            var x = r.left
            while (x <= r.right) { out += x to r.top; out += x to r.bottom; x += step }
            var y = r.top
            while (y <= r.bottom) { out += r.left to y; out += r.right to y; y += step }
        }
        return out.filter { (x, y) -> x in 0 until w && y in 0 until h }
    }

    /**
     * Whether the paper inside [box] is one colour, near enough that filling it whole leaves no visible change.
     *
     * Measured on the pixels the flood already accepted as paper, so glyphs and outline cannot raise it: a screentone
     * balloon scores high and keeps the mask, a flat white one scores near zero and can be filled whole.
     */
    private fun paperIsSmooth(gray: Gray, reached: GlyphMask, box: IntRect): Boolean {
        var n = 0
        var sum = 0.0
        var sumSq = 0.0
        for (y in box.top until box.bottom) for (x in box.left until box.right) {
            if (!reached[x, y]) continue
            val v = gray[x, y].toDouble()
            n++; sum += v; sumSq += v * v
        }
        if (n < 64) return false
        val mean = sum / n
        val variance = (sumSq / n) - mean * mean
        return variance <= smoothPaperVariance
    }

    // ---- free text --------------------------------------------------------------------------

    private fun eraseFree(crop: Raster, cropRect: IntRect, region: TextRegion): EraseResult {
        val gray = crop.toGray()
        val local = region.bbox.offset(-cropRect.left, -cropRect.top).clamp(crop.width, crop.height)
        val glyph = glyphMask(gray, local, region) ?: return EraseResult(crop, false, null, EraseResult.Method.NONE)
        // Webtoon narration is light lettering in a dark outline (or the reverse): the mask holds the fill only, and a
        // fixed few pixels left the outline behind as black smudges under the translation. The outline grows with
        // the glyph, so the mask does too.
        val glyphDil = Morphology.dilate(glyph, outlineReach(region.fontSizePx))

        // Halo test: the artist often gives free text a flat bright surround. Fill it and we're done.
        val halo = Morphology.dilate(glyphDil, haloDilate)
        val ring = Morphology.ring(halo, glyphDil)
        val ringStats = maskStats(gray, ring)
        if (ringStats.count > 12 && ringStats.stdDev <= haloStdDevMax && ringStats.mean >= haloMinLum) {
            val color = meanColor(crop, ring)
            val out = crop.copy()
            for (y in 0 until crop.height) for (x in 0 until crop.width) if (glyphDil[x, y]) out.set(x, y, color)
            return EraseResult(out, true, glyph, EraseResult.Method.HALO_FILL)
        }

        // Inpaint only the glyph pixels: 8 rays, nearest unmasked value each, weighted median.
        val out = crop.copy()
        RayInpainter.inpaint(out, glyphDil)

        // Gate: compare gradient-magnitude statistics inside the patch against the surrounding ring.
        // Ray inpainting fails two ways: it introduces streak edges (variance jumps) or it flattens
        // texture the surround still has (mean drops). Either means the page would look worse.
        val inside = gradientStats(out, glyphDil)
        val around = gradientStats(crop, ring)
        val varRatio = inside.variance / maxOf(1f, around.variance)
        val meanRatio = inside.mean / maxOf(1f, around.mean)
        val smeared = varRatio > SMEAR_RATIO_MAX || (around.mean > TEXTURED_MEAN && (meanRatio < SMEAR_RATIO_MIN || varRatio < SMEAR_VAR_LOSS))
        return if (smeared) EraseResult(crop, false, glyph, EraseResult.Method.REJECTED_SMEAR)
        else EraseResult(out, true, glyph, EraseResult.Method.INPAINT)
    }

    /** Otsu on the bbox crop; the "dark" (or light, on dark art) class is the ink. */
    private fun glyphMask(gray: Gray, local: IntRect, region: TextRegion): GlyphMask? {
        if (local.isEmpty) return null
        val sub = ByteArray(local.width * local.height)
        for (y in 0 until local.height) System.arraycopy(gray.px, (local.top + y) * gray.width + local.left, sub, y * local.width, local.width)
        val g = Gray(local.width, local.height, sub)
        val thr = g.otsuThreshold()
        val darkText = Raster.lum(region.fgColor) < Raster.lum(region.bgColor)
        val inner = g.threshold(thr, darkText)
        val full = GlyphMask.empty(0, 0, gray.width, gray.height)
        var n = 0
        for (y in 0 until local.height) for (x in 0 until local.width) if (inner[x, y]) { full.set(local.left + x, local.top + y, true); n++ }
        val frac = n.toFloat() / (local.width * local.height)
        // Nearly empty or nearly solid masks mean thresholding found no lettering.
        return if (n < 4 || frac > 0.85f) null else full
    }

    // ---- helpers ----------------------------------------------------------------------------

    private fun or(dst: GlyphMask, src: GlyphMask) {
        for (i in dst.bits.indices) dst.bits[i] = (dst.bits[i].toInt() or src.bits[i].toInt()).toByte()
    }

    private fun invert(m: GlyphMask): GlyphMask {
        val out = GlyphMask.empty(m.left, m.top, m.width, m.height)
        for (y in 0 until m.height) for (x in 0 until m.width) if (!m[x, y]) out.set(x, y, true)
        return out
    }

    private fun maskToGray(m: GlyphMask): Gray {
        val g = Gray(m.width, m.height, ByteArray(m.width * m.height))
        for (y in 0 until m.height) for (x in 0 until m.width) if (m[x, y]) g.set(x, y, 255)
        return g
    }

    private fun maskStats(gray: Gray, mask: GlyphMask): Stats {
        var n = 0; var s = 0.0; var s2 = 0.0
        for (y in 0 until mask.height) for (x in 0 until mask.width) if (mask[x, y]) {
            val v = gray[x, y].toDouble(); n++; s += v; s2 += v * v
        }
        if (n == 0) return Stats(0f, 0f, 0)
        val mean = s / n
        return Stats(mean.toFloat(), max(0.0, s2 / n - mean * mean).toFloat(), n)
    }

    private fun meanColor(crop: Raster, mask: GlyphMask, within: IntRect? = null): Int {
        var n = 0; var r = 0L; var g = 0L; var b = 0L
        val ys = if (within == null) 0 until mask.height else max(0, within.top) until min(mask.height, within.bottom)
        val xs = if (within == null) 0 until mask.width else max(0, within.left) until min(mask.width, within.right)
        for (y in ys) for (x in xs) if (mask[x, y]) {
            val c = crop[x, y]; n++; r += (c shr 16) and 0xFF; g += (c shr 8) and 0xFF; b += c and 0xFF
        }
        if (n == 0 && within != null) return meanColor(crop, mask)
        return if (n == 0) 0xFFFFFFFF.toInt() else Raster.rgb((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
    }

    /**
     * Sobel statistics inside [mask], computed over the mask's own pixels and one pixel around them rather than over the
     * whole crop.
     *
     * A Sobel value at a pixel is its neighbours' business, so a window one pixel larger than the mask carries every
     * value the mask reads - and nothing else. The numbers are the same as greying and differencing the whole crop: the
     * edge of the window is one pixel outside the mask, and where the mask reaches the crop's edge the window is clamped
     * to it exactly as the full pass would have been.
     */
    private fun gradientStats(r: Raster, mask: GlyphMask): Stats {
        val box = setBounds(mask) ?: return Stats(0f, 0f, 0)
        val l = max(0, box.left - 1)
        val t = max(0, box.top - 1)
        val rr = min(r.width, box.right + 1)
        val bb = min(r.height, box.bottom + 1)
        val sub = Raster(rr - l, bb - t, IntArray((rr - l) * (bb - t)))
        for (y in t until bb) for (x in l until rr) sub.set(x - l, y - t, r[x, y])
        val local = GlyphMask.empty(0, 0, sub.width, sub.height)
        for (y in box.top until box.bottom) for (x in box.left until box.right) {
            if (mask[x, y]) local.set(x - l, y - t, true)
        }
        return maskStats(sub.toGray().sobelMagnitude(), local)
    }

    /** The box of a mask's set pixels, or null when nothing is set: what a pass over the mask can be limited to. */
    private fun setBounds(mask: GlyphMask): IntRect? {
        var l = Int.MAX_VALUE
        var t = Int.MAX_VALUE
        var r = Int.MIN_VALUE
        var b = Int.MIN_VALUE
        for (y in 0 until mask.height) for (x in 0 until mask.width) if (mask[x, y]) {
            if (x < l) l = x
            if (x + 1 > r) r = x + 1
            if (y < t) t = y
            if (y + 1 > b) b = y + 1
        }
        return if (r <= l || b <= t) null else IntRect(l, t, r, b)
    }

    /** How far past the glyph fill the mask reaches: [glyphDilate] at small sizes, an outline's width on big lettering. */
    internal fun outlineReach(fontSizePx: Float): Int =
        max(glyphDilate, (fontSizePx * OUTLINE_OF_GLYPH).roundToInt()).coerceAtMost(MAX_OUTLINE_PX)

    companion object {
        /** A lettering outline is about this fraction of the glyph height (7–8 px at the 93 px narration measured). */
        const val OUTLINE_OF_GLYPH = 0.08f
        const val MAX_OUTLINE_PX = 12
        /** Share of the ink inside the text box the container fill must cover to count as an erase. */
        const val MIN_INK_COVERED = 0.6f
        const val SMEAR_RATIO_MAX = 2.5f
        const val SMEAR_RATIO_MIN = 0.6f
        const val SMEAR_VAR_LOSS = 0.5f
        /** Mean Sobel magnitude above which the surround counts as textured art rather than flat colour. */
        const val TEXTURED_MEAN = 20f
    }
}

/** For each masked pixel cast 8 rays, take the nearest unmasked value along each, weighted median. */
object RayInpainter {
    private val DX = intArrayOf(1, -1, 0, 0, 1, 1, -1, -1)
    private val DY = intArrayOf(0, 0, 1, -1, 1, -1, 1, -1)

    fun inpaint(raster: Raster, mask: GlyphMask, maxRay: Int = 64) {
        val w = raster.width; val h = raster.height
        val src = raster.argb.copyOf()
        val vals = IntArray(8); val weights = FloatArray(8)
        for (y in 0 until h) for (x in 0 until w) {
            if (!mask[x, y]) continue
            var n = 0
            for (d in 0 until 8) {
                var cx = x; var cy = y; var dist = 0
                while (dist < maxRay) {
                    cx += DX[d]; cy += DY[d]; dist++
                    if (cx < 0 || cy < 0 || cx >= w || cy >= h) { dist = -1; break }
                    if (!mask[cx, cy]) break
                }
                if (dist <= 0 || dist >= maxRay) continue
                vals[n] = src[cy * w + cx]; weights[n] = 1f / dist; n++
            }
            if (n == 0) continue
            raster.argb[y * w + x] = weightedMedian(vals, weights, n)
        }
    }

    private fun weightedMedian(vals: IntArray, weights: FloatArray, n: Int): Int {
        // Per-channel weighted median keeps colours plausible without cross-channel bleeding.
        var out = 0xFF shl 24
        for (shift in intArrayOf(16, 8, 0)) {
            val idx = (0 until n).sortedBy { (vals[it] shr shift) and 0xFF }
            var total = 0f
            for (i in 0 until n) total += weights[i]
            var acc = 0f; var pick = idx.last()
            for (i in idx) { acc += weights[i]; if (acc >= total / 2f) { pick = i; break } }
            out = out or (((vals[pick] shr shift) and 0xFF) shl shift)
        }
        return out
    }
}
