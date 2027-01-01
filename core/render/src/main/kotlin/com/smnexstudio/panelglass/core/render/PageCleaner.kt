package com.smnexstudio.panelglass.core.render

import android.graphics.Bitmap
import com.smnexstudio.panelglass.core.model.Bubble
import com.smnexstudio.panelglass.core.model.BrushMode
import com.smnexstudio.panelglass.core.model.BrushStroke
import com.smnexstudio.panelglass.core.model.GlyphMask
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TextRegion
import com.smnexstudio.panelglass.core.ocr.Inpainter
import com.smnexstudio.panelglass.core.ocr.raster.Raster
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The Studio's clean layer (docs/STUDIO_PLAN.md › Cleanup): the original page with the source text removed, then the
 * user's brush strokes applied. Rebuilt from scratch every time (original + bubbles + strokes), so it is never edited
 * in place and an undo only has to change the inputs.
 *
 * Per bubble, the reader's [TextEraser] runs on a crop around it (flood fill inside a balloon, halo fill or inpaint on
 * art) and only pixels inside the bubble's polygon are taken. Where the eraser refuses (busy art it would smear), the
 * text's footprint is masked flat inside the polygon, as the reader does. A brush stroke then inpaints what it covers
 * ([BrushMode.CLEAN]) or brings the original back ([BrushMode.RESTORE]); later strokes win. LaMa (phase 4b) will
 * replace the inpaint where it is installed.
 */
@Singleton
class PageCleaner @Inject constructor(private val eraser: TextEraser, private val inpainter: Inpainter) {

    /**
     * The page with its text removed.
     *
     * A **mutable** bitmap is cleaned where it lies and handed back: the caller decoded it for this and is done with it,
     * so the pass writes the cleaned pixels into the same bitmap and returns it. That is one page-sized bitmap and one
     * page-sized pixel array, where building a new bitmap left three full-page buffers alive at the peak of a clean on
     * a page that is already near the phone's budget. An **immutable** bitmap is never written to: the page is built
     * fresh (Bitmap.createBitmap(int[]), also immutable), so a caller that draws on it must copy it first, as
     * [StudioRenderer.render] does.
     *
     * [timing] is filled as the work happens so the run can write one line with the whole page in it: the pixels, the
     * eraser and the model are timed here, the decode and the PNG write by the caller. This function writes no log line
     * of its own for that reason - one page, one line.
     */
    fun clean(
        original: Bitmap,
        bubbles: List<Bubble>,
        strokes: List<BrushStroke>,
        timing: CleanTiming = CleanTiming(),
    ): Bitmap {
        val w = original.width
        val h = original.height
        val px = IntArray(w * h)
        val pixelsStarted = System.nanoTime()
        original.getPixels(px, 0, w, 0, 0, w, h)
        val raster = Raster(w, h, px)
        // The pixels just read out of the bitmap are this call's own, so the copy [clean] makes buys nothing here: it is
        // a second full-page buffer, and on a big page that is the difference between holding one and holding two. A
        // brush that brings the original back needs the original, so that case keeps the copy.
        val restores = strokes.any { it.mode == BrushMode.RESTORE }
        timing.pixelsMs += (System.nanoTime() - pixelsStarted) / 1_000_000
        if (original.isMutable && !restores) {
            // In place: the same array, written back into the page the caller handed over. No second bitmap is made.
            cleanInto(raster, raster, bubbles, strokes, timing)
            val writeStarted = System.nanoTime()
            original.setPixels(px, 0, w, 0, 0, w, h)
            timing.pixelsMs += (System.nanoTime() - writeStarted) / 1_000_000
            return original
        }
        val out = if (restores) clean(raster, bubbles, strokes, timing) else raster.also { cleanInto(it, it, bubbles, strokes, timing) }
        return Bitmap.createBitmap(out.argb, w, h, Bitmap.Config.ARGB_8888)
    }

    /** The same on plain pixels: what the unit tests run. [original] is not changed. */
    fun clean(
        original: Raster,
        bubbles: List<Bubble>,
        strokes: List<BrushStroke>,
        timing: CleanTiming = CleanTiming(),
    ): Raster = original.copy().also { cleanInto(it, original, bubbles, strokes, timing) }

    /**
     * Cleans [out] from [original], which may be the same raster when the caller owns both.
     *
     * [original] is read only for the strokes that put the page back ([BrushMode.RESTORE]); with [out] and [original]
     * the same, those would put back what has already been cleaned away, which is why the caller that passes one raster
     * twice is the one that has no restore stroke.
     */
    private fun cleanInto(
        out: Raster,
        original: Raster,
        bubbles: List<Bubble>,
        strokes: List<BrushStroke>,
        timing: CleanTiming,
    ) {
        for (b in bubbles) if (cleans(b)) cleanBubble(out, b, timing)
        for (s in strokes) applyStroke(out, original, s, timing)
    }

    /** Dismissed bubbles and sound effects not set to Replace keep their original pixels. */
    fun cleans(b: Bubble): Boolean = cleansable(b)

    private fun cleanBubble(out: Raster, b: Bubble, timing: CleanTiming) {
        // A balloon the page was cut through runs to the page's edge, and its fill has to as well: the traced outline
        // stops at the ink, a row or two short, and the rows between it and the edge kept their lettering.
        val poly = PolygonFit.atPageEdge(b.polygon, out.width, out.height)
        val bounds = PolygonFit.bounds(poly)
        val shape = IntRect(floor(bounds.left).toInt(), floor(bounds.top).toInt(), ceil(bounds.right).toInt(), ceil(bounds.bottom).toInt())
            .clamp(out.width, out.height)
        if (shape.isEmpty) return
        // The detected region keeps the colours and glyph size the eraser needs; a drawn bubble gets one from its shape.
        val region = (b.region ?: TextRegion(bbox = shape, kind = b.kind, text = b.sourceText, container = shape))
            .let { r -> r.copy(bbox = (r.bbox.intersect(shape) ?: shape)) }
        val pad = max(8, (region.fontSizePx * 0.4f).roundToInt())
        val cropRect = shape.union(region.bbox).inflate(pad).clamp(out.width, out.height)
        val crop = RasterCrop.of(out, cropRect)
        val eraseStarted = System.nanoTime()
        // A balloon's own fill is the one path whose crop nobody reads again: the model is skipped for it, and the mask
        // fallback is the eraser's refusal, which leaves the crop untouched. So the fill writes into the crop itself
        // instead of a copy of it - one crop of copying per balloon, on every page.
        val balloonFill = b.kind == RegionKind.ENCLOSED || b.kind == RegionKind.CAPTION
        // The page's size goes with the crop: a crop whose border is the page's own edge has no padding around the
        // balloon there, and the eraser has to know the difference or the last row of an edge-touching bubble is read as
        // outline and left on the page.
        val result = eraser.erase(crop, cropRect, region, inPlace = balloonFill, pageWidth = out.width, pageHeight = out.height)
        timing.eraseMs += (System.nanoTime() - eraseStarted) / 1_000_000
        timing.addErase(result.method)
        // A plain balloon's flat fill is exact; anything over art (free text, a replaced effect, a halo or ray fill)
        // goes to LaMa when it is installed, on exactly the pixels the eraser decided were text.
        // A sound effect's lettering carries thick outlines the glyph test does not count: its mask grows with it.
        val grow = if (b.kind == RegionKind.SFX) max(LAMA_GROW, (region.fontSizePx * SFX_GROW_OF_GLYPH).roundToInt()) else LAMA_GROW
        if (inpainter.available && result.method != EraseResult.Method.CONTAINER_FILL) {
            val lamaStarted = System.nanoTime()
            val filled = lama(out, crop, cropRect, poly, result, grow)
            timing.lamaMs += (System.nanoTime() - lamaStarted) / 1_000_000
            if (filled) return
        }
        if (result.erased) {
            forEachInside(poly, cropRect) { x, y -> out.set(x, y, result.raster[x - cropRect.left, y - cropRect.top]) }
        } else {
            // The flat mask: the paper's own colour, measured inside the balloon the way the fill would have, and only
            // the classifier's average when there is no paper to measure. The box is the balloon's interior when the
            // region has one, so a line the detector missed is still covered; white on art, as before.
            val color = when (b.kind) {
                RegionKind.ENCLOSED, RegionKind.CAPTION ->
                    eraser.paperColor(crop, cropRect, region) ?: (region.bgColor or 0xFF000000.toInt())
                else -> 0xFFFFFFFF.toInt()
            }
            // Without a balloon the panel covers the ink the eraser found, not only the OCR box: a clipped descender
            // or a line the detector cut lies outside the box and stayed on the page under the translation.
            val ink = result.glyphMask?.let { inkBounds(it, cropRect) }
            val base = region.container?.let { region.bbox.union(it.inflate(-2)) }
                ?: ink?.let { region.bbox.union(it) } ?: region.bbox
            val box = base.inflate(RegionRenderer.MASK_PAD).clamp(out.width, out.height)
            fillInside(poly, box, out, color)
        }
    }

    /**
     * Paints [within] with [color] inside [poly], a row at a time instead of a point-in-polygon test per pixel.
     *
     * The rule is the one [PolygonFit.contains] applies, crossing for crossing: for a row's centre, every edge that
     * straddles it contributes the x where it crosses, the same expression in the same order, and a pixel is inside when
     * an odd number of those crossings lie to its right. Sorting the crossings turns that into the spans between them,
     * which is the same set of pixels the per-pixel test found - and a mask over a box that is mostly outside the shape
     * costs the shape's own width instead of the box's area.
     *
     * A row with an odd number of crossings is one the pairing cannot describe (a horizontal edge exactly on the centre
     * line, or a self-touching shape); that row keeps the per-pixel test, so the result never depends on which of the two
     * ran.
     */
    internal fun fillInside(poly: List<com.smnexstudio.panelglass.core.model.Pt>, within: IntRect, out: Raster, color: Int) {
        if (poly.size < 3) return
        val crossings = FloatArray(poly.size)
        for (y in within.top until within.bottom) {
            val fy = y + 0.5f
            var n = 0
            var j = poly.size - 1
            for (i in poly.indices) {
                val a = poly[i]
                val b = poly[j]
                if ((a.y > fy) != (b.y > fy)) {
                    crossings[n++] = (b.x - a.x) * (fy - a.y) / (b.y - a.y) + a.x
                }
                j = i
            }
            if (n % 2 != 0) {
                for (x in within.left until within.right) {
                    if (PolygonFit.contains(poly, x + 0.5f, fy)) out.set(x, y, color)
                }
                continue
            }
            if (n == 0) continue
            java.util.Arrays.sort(crossings, 0, n)
            // The spans inside are the pairs counted from the right: [c[n-2], c[n-1]), [c[n-4], c[n-3]) and so on.
            var k = n - 2
            while (k >= 0) {
                // The rule compares a pixel centre, x + 0.5, with the crossing, so a span starts at the smallest x with
                // x + 0.5 >= c: ceil(c - 0.5), not ceil(c), which is one pixel late.
                val from = ceil(crossings[k] - 0.5f).toInt().coerceAtLeast(within.left)
                val to = (ceil(crossings[k + 1] - 0.5f).toInt() - 1).coerceAtMost(within.right - 1)
                if (from <= to) for (x in from..to) out.set(x, y, color)
                k -= 2
            }
        }
    }

    /**
     * Fills with LaMa what the eraser changed (or, when it refused, the text box), grown by [growBy] pixels and kept
     * inside the bubble's polygon. False when there was nothing to fill or the model did not run.
     */
    private fun lama(out: Raster, crop: Raster, cropRect: IntRect, poly: List<com.smnexstudio.panelglass.core.model.Pt>, result: EraseResult, growBy: Int): Boolean {
        val mask = GlyphMask.empty(0, 0, crop.width, crop.height)
        // Which pixels of the crop lie inside the shape, worked out once: both passes below need it, and it is the same
        // question about the same polygon - asking it twice was two polygon tests per pixel of every filled bubble.
        val inside = BooleanArray(crop.width * crop.height)
        var any = false
        for (y in 0 until crop.height) for (x in 0 until crop.width) {
            val within = PolygonFit.contains(poly, cropRect.left + x + 0.5f, cropRect.top + y + 0.5f)
            inside[y * crop.width + x] = within
            if (within && (!result.erased || result.raster[x, y] != crop[x, y])) { mask.set(x, y, true); any = true }
        }
        if (!any) return false
        val grown = grow(mask, growBy)
        // Grown pixels stay inside the polygon too.
        for (y in 0 until crop.height) for (x in 0 until crop.width) {
            if (grown[x, y] && !inside[y * crop.width + x]) grown.set(x, y, false)
        }
        val work = crop.copy()
        if (!inpainter.inpaint(work, grown)) return false
        for (y in 0 until crop.height) for (x in 0 until crop.width) if (grown[x, y]) out.set(cropRect.left + x, cropRect.top + y, work[x, y])
        return true
    }

    /**
     * [m] dilated by [r] pixels (a square neighbourhood), a row at a time and then a column at a time.
     *
     * A square of side 2r+1 is the same dilation applied along x and then along y, and doing it that way costs 2(2r+1)
     * writes per set pixel instead of (2r+1)^2 - 7 and 14 against 49 at the 3 px the balloon path grows by. The set of
     * pixels it marks is the same set: every pixel within r in both axes is reached either way.
     */
    internal fun grow(m: GlyphMask, r: Int): GlyphMask {
        if (r <= 0) return m
        val rows = GlyphMask.empty(0, 0, m.width, m.height)
        for (y in 0 until m.height) for (x in 0 until m.width) {
            if (!m[x, y]) continue
            for (dx in -r..r) {
                val nx = x + dx
                if (nx in 0 until m.width) rows.set(nx, y, true)
            }
        }
        val g = GlyphMask.empty(0, 0, m.width, m.height)
        for (y in 0 until rows.height) for (x in 0 until rows.width) {
            if (!rows[x, y]) continue
            for (dy in -r..r) {
                val ny = y + dy
                if (ny in 0 until rows.height) g.set(x, ny, true)
            }
        }
        return g
    }

    /** The bounding box of a crop-sized mask's set pixels, in page coordinates, or null when it is empty. */
    private fun inkBounds(mask: GlyphMask, cropRect: IntRect): IntRect? {
        var l = Int.MAX_VALUE; var t = Int.MAX_VALUE; var r = Int.MIN_VALUE; var b = Int.MIN_VALUE
        for (y in 0 until mask.height) for (x in 0 until mask.width) if (mask[x, y]) {
            if (x < l) l = x
            if (x + 1 > r) r = x + 1
            if (y < t) t = y
            if (y + 1 > b) b = y + 1
        }
        if (r <= l || b <= t) return null
        return IntRect(l + cropRect.left, t + cropRect.top, r + cropRect.left, b + cropRect.top)
    }

    /** Calls [f] for every pixel centre of [within] that lies inside [poly]. */
    private inline fun forEachInside(poly: List<com.smnexstudio.panelglass.core.model.Pt>, within: IntRect, f: (Int, Int) -> Unit) {
        for (y in within.top until within.bottom) for (x in within.left until within.right) {
            if (PolygonFit.contains(poly, x + 0.5f, y + 0.5f)) f(x, y)
        }
    }

    private fun applyStroke(out: Raster, original: Raster, s: BrushStroke, timing: CleanTiming) {
        val mask = StrokeMask.of(s, out.width, out.height) ?: return
        val area = mask.bounds
        when (s.mode) {
            BrushMode.RESTORE -> {
                timing.strokeRestore++
                for (y in 0 until mask.height) for (x in 0 until mask.width) {
                    if (mask[x, y]) out.set(area.left + x, area.top + y, original[area.left + x, area.top + y])
                }
            }
            BrushMode.CLEAN -> {
                timing.strokeClean++
                // Inpaint a crop around the stroke (rays need unmasked pixels to reach), then write the stroke back.
                val reach = INPAINT_REACH
                val cropRect = area.inflate(reach).clamp(out.width, out.height)
                val crop = RasterCrop.of(out, cropRect)
                val local = GlyphMask.empty(0, 0, crop.width, crop.height)
                for (y in 0 until mask.height) for (x in 0 until mask.width) {
                    if (mask[x, y]) local.set(area.left + x - cropRect.left, area.top + y - cropRect.top, true)
                }
                // LaMa where it is installed (it sees the art around the stroke); the ray fill otherwise.
                if (!inpainter.inpaint(crop, local)) RayInpainter.inpaint(crop, local, reach)
                for (y in 0 until mask.height) for (x in 0 until mask.width) {
                    if (mask[x, y]) out.set(area.left + x, area.top + y, crop[area.left + x - cropRect.left, area.top + y - cropRect.top])
                }
            }
        }
    }

    companion object {
        /** How far an inpaint ray reaches for a pixel to copy (page pixels). */
        const val INPAINT_REACH = 64
        /** Pixels LaMa's mask reaches past the text the eraser found (anti-aliased edges, outlines). */
        const val LAMA_GROW = 3
        /** A sound effect's mask grows by this share of its glyph size (its outline is about that thick). */
        const val SFX_GROW_OF_GLYPH = 0.2f

        /**
         * Whether [clean] touches this bubble at all: a dismissed bubble, a shape too small to hold a region, a
         * sound effect not set to Replace all and a bubble with no translation keep their original pixels. A page
         * where nothing passes this test has nothing to clean, and the caller can copy the original instead of
         * decoding and rebuilding it.
         *
         * The translation is part of it because cleaning is only worth anything when a line replaces what it took
         * away: a balloon the cleaner emptied and no line drawn into is an empty oval on the exported page.
         */
        fun cleansable(b: Bubble): Boolean =
            !b.ignored && b.polygon.size >= 3 && (b.kind != RegionKind.SFX || b.replacesSfxArt) &&
                b.translatedText.isNotBlank()
    }
}

/** A brush stroke as a bit mask: discs of the stroke's radius stamped along its polyline. Pure. */
object StrokeMask {
    fun of(s: BrushStroke, pageW: Int, pageH: Int): GlyphMask? {
        if (s.points.isEmpty() || s.radius <= 0f) return null
        val r = s.radius
        val left = max(0, floor(s.points.minOf { it.x } - r).toInt())
        val top = max(0, floor(s.points.minOf { it.y } - r).toInt())
        val right = min(pageW, ceil(s.points.maxOf { it.x } + r).toInt() + 1)
        val bottom = min(pageH, ceil(s.points.maxOf { it.y } + r).toInt() + 1)
        if (right <= left || bottom <= top) return null
        val mask = GlyphMask.empty(left, top, right - left, bottom - top)
        fun stamp(cx: Float, cy: Float) {
            val x0 = max(left, floor(cx - r).toInt()); val x1 = min(right - 1, ceil(cx + r).toInt())
            val y0 = max(top, floor(cy - r).toInt()); val y1 = min(bottom - 1, ceil(cy + r).toInt())
            for (y in y0..y1) for (x in x0..x1) {
                if (hypot(x + 0.5f - cx, y + 0.5f - cy) <= r) mask.set(x - left, y - top, true)
            }
        }
        stamp(s.points[0].x, s.points[0].y)
        for (i in 1 until s.points.size) {
            val a = s.points[i - 1]
            val b = s.points[i]
            val steps = max(1, (hypot(b.x - a.x, b.y - a.y) / max(1f, r / 2f)).toInt())
            for (k in 1..steps) {
                val t = k / steps.toFloat()
                stamp(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
            }
        }
        return mask
    }
}

/** A copy of [rect] of a raster, in the crop's own coordinates. */
internal object RasterCrop {
    fun of(r: Raster, rect: IntRect): Raster {
        val out = IntArray(rect.width * rect.height)
        for (y in 0 until rect.height) System.arraycopy(r.argb, (rect.top + y) * r.width + rect.left, out, y * rect.width, rect.width)
        return Raster(rect.width, rect.height, out)
    }
}
