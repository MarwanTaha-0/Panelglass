// The clean pass exactly as it was at the baseline commit 00fbcf84, copied here so a test can run the old code and
// the new code over the same page and compare the pixels. Only the package line and the imports the original got for
// free by living beside PolygonFit and RegionRenderer are different; not a line of the logic is touched.
// CleanMatrixTest pins this file's SHA-256 so the reference cannot be edited to make a disagreement go away.
package com.smnexstudio.panelglass.core.render.baseline

import com.smnexstudio.panelglass.core.render.PolygonFit
import com.smnexstudio.panelglass.core.render.RegionRenderer
import android.graphics.Bitmap
import android.util.Log
import com.smnexstudio.panelglass.core.model.Bubble
import com.smnexstudio.panelglass.core.model.BrushMode
import com.smnexstudio.panelglass.core.model.BrushStroke
import com.smnexstudio.panelglass.core.model.GlyphMask
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.RunLog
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
    /** Which erase path each bubble of the page being cleaned took, for the one log line [clean] writes. */
    private val methodCounts = HashMap<EraseResult.Method, Int>()

    /**
     * The page with its text removed.
     *
     * A **mutable** bitmap is cleaned where it lies and handed back: the caller decoded it for this and is done with it,
     * so the pass writes the cleaned pixels into the same bitmap and returns it. That is one page-sized bitmap and one
     * page-sized pixel array, where building a new bitmap left three full-page buffers alive at the peak of a clean on
     * a page that is already near the phone's budget. An **immutable** bitmap is never written to: the page is built
     * fresh (Bitmap.createBitmap(int[]), also immutable), so a caller that draws on it must copy it first, as
     * [StudioRenderer.render] does.
     */
    fun clean(original: Bitmap, bubbles: List<Bubble>, strokes: List<BrushStroke>): Bitmap {
        val w = original.width
        val h = original.height
        val px = IntArray(w * h)
        original.getPixels(px, 0, w, 0, 0, w, h)
        val raster = Raster(w, h, px)
        // The pixels just read out of the bitmap are this call's own, so the copy [clean] makes buys nothing here: it is
        // a second full-page buffer, and on a big page that is the difference between holding one and holding two. A
        // brush that brings the original back needs the original, so that case keeps the copy.
        val restores = strokes.any { it.mode == BrushMode.RESTORE }
        val started = System.currentTimeMillis()
        methodCounts.clear()
        if (original.isMutable && !restores) {
            // In place: the same array, written back into the page the caller handed over. No second bitmap is made.
            cleanInto(raster, raster, bubbles, strokes)
            original.setPixels(px, 0, w, 0, 0, w, h)
            logClean(w, h, bubbles, strokes, started)
            return original
        }
        val out = if (restores) clean(raster, bubbles, strokes) else raster.also { cleanInto(it, it, bubbles, strokes) }
        logClean(w, h, bubbles, strokes, started)
        return Bitmap.createBitmap(out.argb, w, h, Bitmap.Config.ARGB_8888)
    }

    /**
     * One line per page for the Studio's cleaning pass: the size, the bubbles, the milliseconds, and how many bubbles
     * took each erase path. The paths cost very different amounts - a container fill is a flood, an inpaint is a model -
     * so a page that suddenly takes seconds says here which one it was, instead of being guessed at.
     */
    private fun logClean(w: Int, h: Int, bubbles: List<Bubble>, strokes: List<BrushStroke>, started: Long) {
        val line = "clean ${w}x$h bubbles=${bubbles.size} strokes=${strokes.size} ms=${System.currentTimeMillis() - started} " +
            "fill=${methodCounts[EraseResult.Method.CONTAINER_FILL] ?: 0} " +
            "inpaint=${methodCounts[EraseResult.Method.INPAINT] ?: 0} " +
            "halo=${methodCounts[EraseResult.Method.HALO_FILL] ?: 0} " +
            "mask=${methodCounts[EraseResult.Method.NONE] ?: 0}"
        Log.i(TAG, line)
        // The same line where the settings screen can reach it: the app's own log cannot be read on the phone.
        RunLog.add(line)
    }

    /** The same on plain pixels: what the unit tests run. [original] is not changed. */
    fun clean(original: Raster, bubbles: List<Bubble>, strokes: List<BrushStroke>): Raster =
        original.copy().also { cleanInto(it, original, bubbles, strokes) }

    /**
     * Cleans [out] from [original], which may be the same raster when the caller owns both.
     *
     * [original] is read only for the strokes that put the page back ([BrushMode.RESTORE]); with [out] and [original]
     * the same, those would put back what has already been cleaned away, which is why the caller that passes one raster
     * twice is the one that has no restore stroke.
     */
    private fun cleanInto(out: Raster, original: Raster, bubbles: List<Bubble>, strokes: List<BrushStroke>) {
        for (b in bubbles) if (cleans(b)) cleanBubble(out, b)
        for (s in strokes) applyStroke(out, original, s)
    }

    /** Dismissed bubbles and sound effects not set to Replace keep their original pixels. */
    fun cleans(b: Bubble): Boolean = cleansable(b)

    private fun cleanBubble(out: Raster, b: Bubble) {
        val poly = b.polygon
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
        val result = eraser.erase(crop, cropRect, region)
        methodCounts[result.method] = (methodCounts[result.method] ?: 0) + 1
        // A plain balloon's flat fill is exact; anything over art (free text, a replaced effect, a halo or ray fill)
        // goes to LaMa when it is installed, on exactly the pixels the eraser decided were text.
        // A sound effect's lettering carries thick outlines the glyph test does not count: its mask grows with it.
        val grow = if (b.kind == RegionKind.SFX) max(LAMA_GROW, (region.fontSizePx * SFX_GROW_OF_GLYPH).roundToInt()) else LAMA_GROW
        if (inpainter.available && result.method != EraseResult.Method.CONTAINER_FILL && lama(out, crop, cropRect, poly, result, grow)) return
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
            forEachInside(poly, box) { x, y -> out.set(x, y, color) }
        }
    }

    /**
     * Fills with LaMa what the eraser changed (or, when it refused, the text box), grown by [growBy] pixels and kept
     * inside the bubble's polygon. False when there was nothing to fill or the model did not run.
     */
    private fun lama(out: Raster, crop: Raster, cropRect: IntRect, poly: List<com.smnexstudio.panelglass.core.model.Pt>, result: EraseResult, growBy: Int): Boolean {
        val mask = GlyphMask.empty(0, 0, crop.width, crop.height)
        var any = false
        for (y in 0 until crop.height) for (x in 0 until crop.width) {
            val inside = PolygonFit.contains(poly, cropRect.left + x + 0.5f, cropRect.top + y + 0.5f)
            if (inside && (!result.erased || result.raster[x, y] != crop[x, y])) { mask.set(x, y, true); any = true }
        }
        if (!any) return false
        val grown = grow(mask, growBy)
        // Grown pixels stay inside the polygon too.
        for (y in 0 until crop.height) for (x in 0 until crop.width) {
            if (grown[x, y] && !PolygonFit.contains(poly, cropRect.left + x + 0.5f, cropRect.top + y + 0.5f)) grown.set(x, y, false)
        }
        val work = crop.copy()
        if (!inpainter.inpaint(work, grown)) return false
        for (y in 0 until crop.height) for (x in 0 until crop.width) if (grown[x, y]) out.set(cropRect.left + x, cropRect.top + y, work[x, y])
        return true
    }

    /** [m] dilated by [r] pixels (a square neighbourhood). */
    private fun grow(m: GlyphMask, r: Int): GlyphMask {
        val g = GlyphMask.empty(0, 0, m.width, m.height)
        for (y in 0 until m.height) for (x in 0 until m.width) if (m[x, y]) {
            for (dy in -r..r) for (dx in -r..r) {
                val nx = x + dx; val ny = y + dy
                if (nx in 0 until m.width && ny in 0 until m.height) g.set(nx, ny, true)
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

    private fun applyStroke(out: Raster, original: Raster, s: BrushStroke) {
        val mask = StrokeMask.of(s, out.width, out.height) ?: return
        val area = mask.bounds
        when (s.mode) {
            BrushMode.RESTORE -> {
                for (y in 0 until mask.height) for (x in 0 until mask.width) {
                    if (mask[x, y]) out.set(area.left + x, area.top + y, original[area.left + x, area.top + y])
                }
            }
            BrushMode.CLEAN -> {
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
        /** The tag the cleaning pass logs under: one line per page, with the erase path each bubble took. */
        const val TAG = "PanelglassClean"

        /** How far an inpaint ray reaches for a pixel to copy (page pixels). */
        const val INPAINT_REACH = 64
        /** Pixels LaMa's mask reaches past the text the eraser found (anti-aliased edges, outlines). */
        const val LAMA_GROW = 3
        /** A sound effect's mask grows by this share of its glyph size (its outline is about that thick). */
        const val SFX_GROW_OF_GLYPH = 0.2f

        /**
         * Whether [clean] touches this bubble at all: a dismissed bubble, a shape too small to hold a region and a
         * sound effect not set to Replace all keep their original pixels. A page where nothing passes this test has
         * nothing to clean, and the caller can copy the original instead of decoding and rebuilding it.
         */
        fun cleansable(b: Bubble): Boolean =
            !b.ignored && b.polygon.size >= 3 && (b.kind != RegionKind.SFX || b.replacesSfxArt)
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
