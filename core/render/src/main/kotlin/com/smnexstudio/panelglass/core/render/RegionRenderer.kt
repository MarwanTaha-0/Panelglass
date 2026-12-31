package com.smnexstudio.panelglass.core.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import com.smnexstudio.panelglass.core.model.FontRole
import com.smnexstudio.panelglass.core.model.FreeTextMode
import com.smnexstudio.panelglass.core.model.GlyphMask
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Patch
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.SfxMode
import com.smnexstudio.panelglass.core.model.RoleFonts
import com.smnexstudio.panelglass.core.model.TextRegion
import com.smnexstudio.panelglass.core.model.TranslateConfig
import com.smnexstudio.panelglass.core.ocr.raster.PixelSource
import com.smnexstudio.panelglass.core.ocr.raster.Gray
import com.smnexstudio.panelglass.core.ocr.raster.Raster
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Erases and redraws one region, returning a small WEBP patch positioned in page-percentage space.
 * Paints are per-thread so the two render workers never share mutable state.
 */
@Singleton
class RegionRenderer @Inject constructor(
    private val eraser: TextEraser,
    private val encoder: PatchEncoder,
) {
    private class Paints {
        val text = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
        val stroke = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    }
    private val paints = ThreadLocal.withInitial { Paints() }

    /**
     * Only erases [region]: a sound effect nothing could read ([TextRegion.unreadable]) when the user replaces sound
     * effects. Null when the eraser refuses (art too busy to repaint): unlike text, nothing is drawn in its place, so
     * a masking panel over the art would only be a blank box.
     */
    fun eraseOnly(page: PixelSource, region: TextRegion, cfg: TranslateConfig, debug: ((String) -> Unit)? = null): Patch? {
        val pad = max(MASK_PAD * 4, (minOf(region.bbox.width, region.bbox.height) * 0.1f).toInt())
        val cropRect = region.bbox.inflate(pad).clamp(page.width, page.height)
        if (cropRect.isEmpty) return null
        val crop = page.crop(cropRect)
        val erase = eraser.erase(crop, cropRect, region)
        debug?.invoke("eraseOnly crop=$cropRect erase=${erase.method} erased=${erase.erased}")
        if (!erase.erased) return null
        val pixels = IntArray(crop.width * crop.height)
        var changed = 0
        for (i in pixels.indices) if (erase.raster.argb[i] != crop.argb[i]) { pixels[i] = erase.raster.argb[i]; changed++ }
        if (changed == 0) return null
        val bmp = Bitmap.createBitmap(pixels, crop.width, crop.height, Bitmap.Config.ARGB_8888)
        return patchOf(bmp, cropRect, page, cfg)
    }

    /**
     * @param energy Sobel energy map of the page at 1/8 scale, used only for FREE placement; null skips placement.
     */
    /**
     * @param avoid Boxes belonging to other regions (their text and balloons): a widened layout keeps out of them.
     */
    fun render(
        page: PixelSource,
        region: TextRegion,
        translated: String,
        cfg: TranslateConfig,
        energy: Gray?,
        avoid: List<IntRect> = emptyList(),
        // The font for this region's text type; the caller's single choice when it made none (see [RoleFonts]).
        fonts: RoleFonts = RoleFonts.single(cfg.fontId),
        debug: ((String) -> Unit)? = null,
        faceOverride: StudioFonts.ResolvedFace? = null,
    ): Patch? {
        val text = translated.trim()
        if (text.isEmpty()) return null
        val face = faceOverride ?: StudioFonts.resolveFace(fonts.forKind(region.kind), cfg.tgt, false, false, region.kind.letteringRole())
        val typeface = face.typeface
        when (region.kind) {
            RegionKind.FREE, RegionKind.IN_SCENE -> if (cfg.freeTextMode == FreeTextMode.OFF) return null
            RegionKind.SFX -> {
                if (cfg.sfxMode == SfxMode.SKIP) return null
                // An effect is lettered in the target script's own display face (Settings › Fonts, sound effects). A face
                // that does not draw that script would put a fallback face - or empty boxes - where a large drawn word
                // belongs, and by the time it is drawn the original lettering is already gone: the effect stays as drawn
                // instead. Judged by script, so it holds for Arabic, Japanese, Thai and every other non-Latin target.
                if (!StudioFonts.fits(face.entry, cfg.tgt)) return null
            }
            else -> Unit
        }
        val pad = max(8, (region.fontSizePx * 0.4f).toInt())
        var cropRect = region.bbox.inflate(pad).clamp(page.width, page.height)
        // An effect's label lies along its axis but is never drawn on its side, so a tall effect gets a wide label:
        // give it a square crop, or the label is cut at the crop edge.
        if (region.kind == RegionKind.SFX) {
            val half = (max(region.bbox.width, region.bbox.height) * SFX_CROP_HALF).toInt()
            val cx = region.bbox.centerX.toInt(); val cy = region.bbox.centerY.toInt()
            cropRect = IntRect(cx - half, cy - half, cx + half, cy + half).clamp(page.width, page.height)
        }
        if (cropRect.isEmpty) return null

        // Free text may drift toward emptier art; expand the crop to include the destination.
        var target = region.bbox
        // Balloon text lays out in the balloon, inset so it stays off the outline and out of the tail corners.
        val balloon = region.container?.takeIf { region.kind == RegionKind.ENCLOSED && it.width > region.bbox.width }
        if (balloon != null) {
            val inset = (minOf(balloon.width, balloon.height) * BALLOON_INSET).toInt()
            var t = balloon.inflate(-inset).union(region.bbox)
            // Joined balloons come as one wide box: keep the layout near its own text, not across the neighbour's.
            val maxW = (region.bbox.width * BALLOON_MAX_WIDTH_X).toInt()
            if (t.width > maxW) {
                val left = (region.bbox.centerX - maxW / 2f).toInt().coerceIn(t.left, t.right - maxW)
                t = IntRect(left, t.top, left + maxW, t.bottom)
            }
            target = t.clamp(page.width, page.height)
            cropRect = cropRect.union(target.inflate(pad)).clamp(page.width, page.height)
        }
        // The erase covers the whole balloon, not only the text box: a line the reading left out ("……" above the
        // dialogue) is lettering too and stayed on the page next to the translation. The balloon's outline is kept
        // (it touches the outside, see TextEraser); joined balloons, far wider than the text, are not taken whole.
        val ownBalloon = region.container?.takeIf { region.kind == RegionKind.ENCLOSED && it.width <= region.bbox.width * BALLOON_MAX_WIDTH_X }
        if (ownBalloon != null) cropRect = cropRect.union(ownBalloon.inflate(pad)).clamp(page.width, page.height)
        if ((region.kind == RegionKind.FREE) && energy != null) {
            target = FreeTextPlacer.place(energy, ENERGY_SCALE, region.bbox, region.fontSizePx.toInt(), page.width, page.height)
            cropRect = cropRect.union(target.inflate(pad)).clamp(page.width, page.height)
        }
        // A vertical column of free text is a poor box for a horizontal sentence: the fit ends at a few pixels.
        // Only then does the box widen, by the least that makes the text legible, and the mask grows with it.
        val widened = if (balloon == null && region.vertical && region.kind != RegionKind.SFX) legibleBox(region, text, page.width, page.height, avoid, typeface) else null
        if (widened != null) cropRect = cropRect.union(widened.inflate(pad)).clamp(page.width, page.height)
        // Should the eraser refuse, the fallback is a mask over the source text's own footprint - and over the balloon's
        // interior when there is one, inset by the outline's own width so the outline is never painted over. A line the
        // detector missed lies outside the text box and stayed on the page beside the translation otherwise.
        val crop = page.crop(cropRect)
        val wantErase = when (region.kind) {
            RegionKind.ENCLOSED, RegionKind.CAPTION -> true
            RegionKind.FREE, RegionKind.IN_SCENE -> cfg.freeTextMode == FreeTextMode.ERASE
            RegionKind.SFX -> cfg.sfxMode == SfxMode.REPLACE
        }
        val erase = if (wantErase || region.kind == RegionKind.SFX) eraser.erase(crop, cropRect, region) else null
        // The box a mask takes when the pixels could not be restored: the balloon's interior when the region has one,
        // inset by the outline's own width so the outline is never painted over. Without a balloon it is the ink the
        // eraser actually found, not the OCR box: a descender the box clipped or a last line the detector cut lies
        // outside it and showed under the patch, which reads as a patch sitting a little too high.
        val inkBox = erase?.glyphMask?.let { inkBounds(it, cropRect) }
        val maskBase = widened?.let { region.bbox.union(it) } ?: inkBox?.let { region.bbox.union(it) } ?: region.bbox
        val maskBox = (ownBalloon?.let { maskBase.union(it.inflate(-2)) } ?: maskBase)
            .inflate(MASK_PAD).clamp(page.width, page.height)
        val raster = if (erase != null && erase.erased && wantErase) erase.raster else crop
        val erased = erase?.erased == true && wantErase
        // Repaint even when the pixels could not be restored: cover the source text with an opaque panel.
        // (FreeTextMode.OVERLAY skips the inpaint attempt and goes straight to the panel.)
        val panel = !erased && region.kind != RegionKind.SFX
        // Balloon text goes where the Studio puts it: inside the balloon's paper, found on the erased pixels, not in its
        // box, whose corners on an oval, a spiky shout or a slanted balloon are art (text fitted to the box ran over the
        // outline). Of the rectangles of several shapes that fit on the paper, the one the translation letters largest
        // in wins (one shaped like the box is small in a spiky balloon), and the lettering is clipped to the outline. A
        // balloon whose paper is not found (a caption on art, a dark balloon) keeps its box.
        val shape = if (erased && ownBalloon != null && region.kind == RegionKind.ENCLOSED) balloonShapeOf(raster, cropRect, ownBalloon) else null
        val shaped = shape?.boxes
            ?.filter { legibleIn(it, text, typeface) }
            ?.maxByOrNull { fittedSize(it, text, region, cfg, typeface) }
        debug?.invoke("render crop=$cropRect target=$target balloon=$balloon shaped=$shaped of ${shape?.boxes?.size ?: 0} erase=${erase?.method} erased=$erased panel=$panel maskBox=$maskBox")

        // The patch is transparent wherever the page is unchanged: only erased pixels, masks and lettering are
        // opaque, so overlapping patches never paint one bubble's surroundings over its neighbour's translation.
        val pixels = IntArray(raster.width * raster.height)
        if (erased) for (i in pixels.indices) if (raster.argb[i] != crop.argb[i]) pixels[i] = raster.argb[i]
        // One bitmap, not two: createBitmap(int[]) hands back an immutable bitmap, which had to be copied before it
        // could be drawn on. That doubled the allocation for every region of every page, and a copy that came back null
        // (out of memory) reached the Canvas as a null bitmap.
        val bmp = Bitmap.createBitmap(raster.width, raster.height, Bitmap.Config.ARGB_8888)
        bmp.setPixels(pixels, 0, raster.width, 0, 0, raster.width, raster.height)
        try {
            val canvas = Canvas(bmp)
            // Free text moves toward calmer art only when it is drawn over the untouched art; once its footprint is
            // erased or masked, that is where it goes (moved away, it sat over the art above a wiped strip).
            val placed = if (balloon == null && (panel || erased)) region.bbox else target
            val local = (widened ?: shaped ?: placed).offset(-cropRect.left, -cropRect.top)
            // The translation takes the source text's place, at whatever size fits there: the art around it is untouched.
            if (panel) {
                // The mask takes the paper's own colour, measured inside the balloon the way the fill would have, and only
                // falls back to the classifier's average when there is no paper to measure.
                val fill = eraser.paperColor(crop, cropRect, region) ?: maskColor(region)
                drawMask(canvas, maskBox.offset(-cropRect.left, -cropRect.top), region, fill)
            }
            val outline = !erased && !panel
            when (region.kind) {
                RegionKind.ENCLOSED, RegionKind.CAPTION -> {
                    val clip = if (shaped != null) shape?.outline?.takeIf { it.size >= 3 }?.let { pts ->
                        Path().apply {
                            pts.forEachIndexed { i, (x, y) -> if (i == 0) moveTo(x - cropRect.left, y - cropRect.top) else lineTo(x - cropRect.left, y - cropRect.top) }
                            close()
                        }
                    } else null
                    if (clip != null) { canvas.save(); canvas.clipPath(clip) }
                    drawFitted(canvas, local, text, region, cfg, typeface, outline = outline, onPanel = panel, debug = debug)
                    if (clip != null) canvas.restore()
                }
                RegionKind.FREE -> drawFitted(canvas, local, text, region, cfg, typeface, outline = outline, onPanel = panel, debug = debug)
                RegionKind.IN_SCENE -> {
                    canvas.save(); canvas.rotate(region.angle, local.centerX, local.centerY)
                    drawFitted(canvas, local, text, region, cfg, typeface, outline = outline, onPanel = panel, debug = debug); canvas.restore()
                }
                RegionKind.SFX -> drawSfx(
                    canvas, local, text, region, erase?.glyphMask, typeface,
                )
            }
            return patchOf(bmp, cropRect, page, cfg)
        } catch (t: Throwable) {
            bmp.recycle()
            throw t
        }
    }

    /**
     * [bmp] at [cropRect] as a patch that owns it: the reader shows the pixels as they are, and the WEBP is encoded only
     * when the patch cache (or the dump) asks. [bmp] is never drawn on again.
     */
    private fun patchOf(bmp: Bitmap, cropRect: IntRect, page: PixelSource, cfg: TranslateConfig): Patch = Patch(
        xPct = cropRect.left * 100f / page.width, yPct = cropRect.top * 100f / page.height,
        wPct = cropRect.width * 100f / page.width, hPct = cropRect.height * 100f / page.height,
        image = bmp,
    ) { encoder.encode(bmp, cfg.patchQuality) }

    // ---- dialogue / captions / free text ---------------------------------------------------

    /**
     * Flat mask over the source text when its pixels could not be restored: the balloon's own colour inside a
     * balloon or caption box, plain white on open art. No border, no widening — the footprint of the original
     * lettering is all that changes.
     */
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

    private fun drawMask(canvas: Canvas, box: IntRect, region: TextRegion, color: Int = maskColor(region)) {
        val p = paints.get()!!
        p.fill.color = color
        val r = (region.fontSizePx * 0.15f).coerceIn(1f, 6f)
        canvas.drawRoundRect(android.graphics.RectF(box.left.toFloat(), box.top.toFloat(), box.right.toFloat(), box.bottom.toFloat()), r, r, p.fill)
    }

    private fun maskColor(region: TextRegion): Int = when (region.kind) {
        RegionKind.ENCLOSED, RegionKind.CAPTION -> region.bgColor or 0xFF000000.toInt()
        else -> Color.WHITE
    }

    /** Ink that reads on the mask: the region's own when it contrasts, else black on a light mask, white on a dark one. */
    private fun panelInk(region: TextRegion): Int = panelInk(region.fgColor, maskColor(region))

    /** The size [drawFitted] letters [text] at in [box]. */
    private fun fittedSize(box: IntRect, text: String, region: TextRegion, cfg: TranslateConfig, typeface: Typeface): Float {
        val tp = paints.get()!!.text
        tp.typeface = typeface
        val inset = max(1, (min(box.width, box.height) * 0.04f).toInt())
        val inner = box.inflate(-inset)
        val maxSize = max(10f, region.fontSizePx * (if (region.container != null) 1.3f else 1.2f))
        TextFit.fit(text, inner.width.coerceAtLeast(8), inner.height.coerceAtLeast(8), tp, maxSize, min(MIN_LEGIBLE_PX, maxSize), null, rtl = cfg.tgt == Lang.AR)
        return tp.textSize
    }

    /** Whether [text] fits [box] (inset as [drawFitted] insets it) at [MIN_LEGIBLE_PX], whole words and all. */
    private fun legibleIn(box: IntRect, text: String, typeface: Typeface): Boolean {
        val tp = paints.get()!!.text
        tp.typeface = typeface
        tp.textSize = MIN_LEGIBLE_PX
        val inset = max(1, (min(box.width, box.height) * 0.04f).toInt())
        val inner = box.inflate(-inset)
        return TextFit.fitsAt(text, inner.width.coerceAtLeast(8), inner.height.coerceAtLeast(8), tp)
    }

    private fun drawFitted(
        canvas: Canvas, box: IntRect, text: String, region: TextRegion, cfg: TranslateConfig, typeface: Typeface,
        outline: Boolean, onPanel: Boolean = false, debug: ((String) -> Unit)? = null,
    ) {
        val p = paints.get()!!
        val tp = p.text
        tp.typeface = typeface
        tp.color = when { onPanel -> panelInk(region); outline -> darkOrLight(region.fgColor); else -> region.fgColor }
        val inset = max(1, (min(box.width, box.height) * 0.04f).toInt())
        val inner = box.inflate(-inset)
        // Latin lettering reads smaller than kanji of the same em; allow the fit to grow past the source size.
        val maxSize = max(10f, region.fontSizePx * (if (region.container != null) 1.3f else 1.2f))
        val why = if (debug != null) StringBuilder() else null
        // An Arabic target reads right to left, as the Studio's own renderer already lays it out: the reader used the
        // LTR base direction for every language, so a line's punctuation and its digits fell at the wrong end.
        val rtl = cfg.tgt == Lang.AR
        // The reader draws the same line spacing the export does: Arabic gets more air between its lines.
        val spacing = TextFit.lineSpacingFor(cfg.tgt)
        val layout = TextFit.fit(
            text, inner.width.coerceAtLeast(8), inner.height.coerceAtLeast(8), tp, maxSize, min(MIN_LEGIBLE_PX, maxSize),
            why, rtl = rtl, spacing = spacing,
        )
        debug?.invoke("fit box=${inner.width}x${inner.height} max=${maxSize.toInt()} size=${tp.textSize.toInt()} lines=${layout.lineCount} tried:$why")
        val x = inner.left + (inner.width - layout.width) / 2f
        val y = inner.top + (inner.height - layout.height) / 2f
        canvas.save(); canvas.translate(x, y)
        if (outline) {
            val sp = p.stroke
            sp.typeface = tp.typeface; sp.textSize = tp.textSize
            sp.strokeWidth = (tp.textSize * 0.16f).coerceIn(3f, 4.5f)
            sp.color = if (Raster.lum(tp.color) < 128) Color.WHITE else Color.BLACK
            StaticLayout.Builder.obtain(text, 0, text.length, sp, layout.width)
                .setAlignment(Layout.Alignment.ALIGN_CENTER).setLineSpacing(0f, spacing).setIncludePad(false)
                // The outline has to break lines the same way the fill does, or the stroke sits off the glyphs.
                .setTextDirection(if (rtl) TextDirectionHeuristics.FIRSTSTRONG_RTL else TextDirectionHeuristics.FIRSTSTRONG_LTR)
                .build().draw(canvas)
        }
        layout.draw(canvas)
        canvas.restore()
    }

    /**
     * The source box when the translation fits it at a legible size; otherwise the narrowest box, centred on the
     * source and no wider than [MAX_WIDEN] times it, in which the text lays out at that size within the source
     * height. Kept inside the page.
     */
    private fun legibleBox(
        region: TextRegion, text: String, pageW: Int, pageH: Int, avoid: List<IntRect>, typeface: Typeface,
    ): IntRect? {
        val box = region.bbox
        val tp = paints.get()!!.text
        tp.typeface = typeface
        val inset = max(1, (min(box.width, box.height) * 0.04f).toInt())
        val minLegible = max(MIN_LEGIBLE_PX, region.fontSizePx * MIN_LEGIBLE_OF_SOURCE)
        val w0 = box.width - 2 * inset; val h0 = box.height - 2 * inset
        tp.textSize = minLegible
        if (TextFit.fitsAt(text, w0, h0, tp)) return null
        val maxW = (box.width * MAX_WIDEN).toInt().coerceAtMost(pageW)
        var w = box.width
        val step = max(4, box.width / 8)
        while (w < maxW) {
            w = min(maxW, w + step)
            if (TextFit.fitsAt(text, w - 2 * inset, h0, tp)) break
        }
        var left = box.centerX.toInt() - w / 2
        left = left.coerceIn(0, max(0, pageW - w))
        var out = IntRect(left, box.top, min(pageW, left + w), box.bottom)
        // Never over a neighbour: trim the widened box back to the nearest other region on each side.
        for (o in avoid) {
            if (!o.intersects(out) || o.intersects(box)) continue
            if (o.right <= box.left) out = out.copy(left = max(out.left, o.right + MASK_PAD + 1))
            else if (o.left >= box.right) out = out.copy(right = min(out.right, o.left - MASK_PAD - 1))
        }
        return if (out.width > box.width) out else null
    }

    // Fitting (`fit`, `fitsAt`, `layout`) lives in [TextFit], shared with the Studio's renderer.

    // ---- sound effects ---------------------------------------------------------------------

    // Reached by the reader: a request built from Settings carries the sound-effect setting, so this draws an effect's
    // label on a page the reader translates (a private window still forces Skip, inside the pipeline). The Studio draws
    // effects with SfxRenderer instead.
    /**
     * Overlay the English effect on the original lettering. Geometry comes from PCA over the glyph
     * mask: rotation from the principal axis, size from the extents, area matched to the original.
     */
    private fun drawSfx(canvas: Canvas, box: IntRect, text: String, region: TextRegion, mask: GlyphMask?, face: Typeface) {
        val p = paints.get()!!
        val tp = p.text; val sp = p.stroke
        tp.typeface = face; sp.typeface = face
        tp.textSkewX = -0.12f; sp.textSkewX = -0.12f
        tp.color = if (Raster.lum(region.fgColor) < 128) Color.BLACK else Color.WHITE
        sp.color = if (tp.color == Color.BLACK) Color.WHITE else Color.BLACK
        tp.textAlign = Paint.Align.CENTER; sp.textAlign = Paint.Align.CENTER
        val label = text.uppercase()

        val geom = mask?.let { MaskGeometry.of(it) }
        val cx = geom?.cx ?: box.centerX; val cy = geom?.cy ?: box.centerY
        var angle = geom?.angleDeg ?: (if (region.vertical) 90f else 0f)
        if (abs(angle) > 80f) angle = if (angle > 0) angle - 90f else angle + 90f // never lay text on its side
        val length = geom?.length ?: max(box.width, box.height).toFloat()
        val thickness = geom?.thickness ?: min(box.width, box.height).toFloat()

        // Start from the cross-axis extent and scale so the drawn glyph area approximates the mask area.
        tp.textSize = thickness.coerceIn(12f, 400f)
        var measured = tp.measureText(label)
        if (measured > length * 1.15f) tp.textSize *= length * 1.15f / measured
        if (geom != null) {
            measured = tp.measureText(label)
            val drawnArea = measured * tp.textSize * 0.55f
            val s = sqrt(geom.area / max(1f, drawnArea)).coerceIn(0.7f, 1.4f)
            tp.textSize *= s
        }
        sp.textSize = tp.textSize
        sp.strokeWidth = (tp.textSize * 0.14f).coerceIn(3f, 8f)

        canvas.save()
        canvas.rotate(angle, cx, cy)
        val baseline = cy - (tp.ascent() + tp.descent()) / 2f
        if (geom != null && geom.isCurved) {
            val half = tp.measureText(label) / 2f + tp.textSize * 0.3f
            val bend = geom.curvature * half * half
            val path = Path().apply { moveTo(cx - half, baseline + bend); quadTo(cx, baseline - bend, cx + half, baseline + bend) }
            canvas.drawTextOnPath(label, path, 0f, 0f, sp)
            canvas.drawTextOnPath(label, path, 0f, 0f, tp)
        } else {
            canvas.drawText(label, cx, baseline, sp)
            canvas.drawText(label, cx, baseline, tp)
        }
        canvas.restore()
        tp.textSkewX = 0f; sp.textSkewX = 0f
        tp.textAlign = Paint.Align.LEFT; sp.textAlign = Paint.Align.LEFT
    }

    private fun darkOrLight(fg: Int) = if (Raster.lum(fg) < 128) Color.BLACK else Color.WHITE

    companion object {
        /** A balloon found on erased pixels, in page pixels: rectangles text may go in, and its traced outline. */
        internal class BalloonShape(val boxes: List<IntRect>, val outline: List<Pair<Float, Float>>)

        /**
         * [balloon] (page pixels) on the erased [raster] (the crop at [cropRect]): the largest centred rectangle of each
         * shape in [BALLOON_ASPECTS] on its paper ([BalloonFit.shape]) and its outline. Null when the balloon is not in the
         * crop or its paper is not found from near its centre. The rectangles are not inset: [drawFitted] insets once.
         */
        internal fun balloonShapeOf(raster: Raster, cropRect: IntRect, balloon: IntRect): BalloonShape? {
            val b = balloon.intersect(cropRect)?.takeIf { !it.isEmpty } ?: return null
            val bx = b.left - cropRect.left; val by = b.top - cropRect.top
            if (bx + b.width > raster.width || by + b.height > raster.height) return null
            val px = IntArray(b.width * b.height)
            for (y in 0 until b.height) System.arraycopy(raster.argb, (by + y) * raster.width + bx, px, y * b.width, b.width)
            val s = BalloonFit.shape(px, b.width, b.height, BALLOON_ASPECTS, insetShare = 0f) ?: return null
            val boxes = s.boxes
                .filter { it.width >= MIN_BALLOON_BOX_PX && it.height >= MIN_BALLOON_BOX_PX }
                .map { r -> IntRect(b.left + r.left.toInt(), b.top + r.top.toInt(), b.left + r.right.toInt(), b.top + r.bottom.toInt()) }
            if (boxes.isEmpty()) return null
            return BalloonShape(boxes, s.outline.map { (x, y) -> (b.left + x) to (b.top + y) })
        }

        /** Width : height ratios tried inside a balloon (null: the box's own). */
        private val BALLOON_ASPECTS = listOf(null, 0.5f, 0.75f, 1f, 1.33f, 2f)

        /** A rectangle narrower or lower than this is no place to letter. */
        private const val MIN_BALLOON_BOX_PX = 16f

        /**
         * [fg] when it stands out from [bg]; otherwise the opposite of [bg]. (Not [darkOrLight] of the background:
         * that matches its tone, and a light-grey caption on a white mask came out white on white — a blank bar.)
         */
        internal fun panelInk(fg: Int, bg: Int): Int =
            if (abs(Raster.lum(fg) - Raster.lum(bg)) >= 100) fg else if (Raster.lum(bg) < 128) Color.WHITE else Color.BLACK

        /**
         * The widest run a line break may not split, by [width] of `[start, end)`: words between whitespace, and each
         * kanji / kana / fullwidth mark alone (Japanese and Chinese break between any two of them). A hyphen ends a
         * run, since the layout may break after it.
         */
        internal fun longestRun(text: String, width: (Int, Int) -> Float): Float {
            var best = 0f
            var start = -1
            for (i in text.indices) {
                val c = text[i]
                val cjk = breaksAnywhere(c)
                if (c.isWhitespace() || cjk) {
                    if (start >= 0) { best = max(best, width(start, i)); start = -1 }
                    if (cjk) best = max(best, width(i, i + 1))
                } else {
                    if (start < 0) start = i
                    if (c == '-') { best = max(best, width(start, i + 1)); start = -1 }
                }
            }
            if (start >= 0) best = max(best, width(start, text.length))
            return best
        }

        private fun breaksAnywhere(c: Char): Boolean {
            val b = Character.UnicodeBlock.of(c) ?: return false
            return b == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS || b == Character.UnicodeBlock.HIRAGANA ||
                b == Character.UnicodeBlock.KATAKANA || b == Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION ||
                b == Character.UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS || b == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A
        }

        const val ENERGY_SCALE = 8
        /** Pixels the mask extends past the source text box, to cover anti-aliased edges. */
        const val MASK_PAD = 2
        /** Fraction of a balloon's short side kept clear inside its box: balloons are round, boxes are not. */
        const val BALLOON_INSET = 0.14f
        /** Widest the balloon layout may get, as a multiple of the source text box (vertical Japanese is narrow). */
        const val BALLOON_MAX_WIDTH_X = 3.5f
        /** A vertical column widens rather than letter the translation below this fraction of the source glyph size (nor [MIN_LEGIBLE_PX]). */
        const val MIN_LEGIBLE_OF_SOURCE = 0.55f
        const val MIN_LEGIBLE_PX = 12f
        /** How far a vertical free-text column may widen for a horizontal translation. */
        const val MAX_WIDEN = 2.5f
        /** Half-side of an effect's crop as a multiple of its longer side. */
        const val SFX_CROP_HALF = 0.75f
    }
}

/**
 * The reader's sound-effect face, and the one question that decides whether an effect may be lettered at all.
 *
 * The face is the target script's own display font (Settings › Fonts, the sound-effect role: Lalezar for Arabic, Dela
 * Gothic One for Japanese, Kanit Black for Thai, …), the table the Studio letters effects from. It used to be
 * `sans-serif-black`, a Latin family, which nothing noticed while the reader forced the sound-effect setting to Skip.
 */
object Fonts {
    /**
     * Whether an effect in [tgt] may be lettered with [face]: the face has to draw that script. A fallback face among a
     * comic's lettering reads as a mistake and an empty box reads worse, so an effect this answers no to is left as
     * drawn rather than erased for something the face cannot write.
     */
    fun canLetter(face: FontEntry?, tgt: Lang): Boolean =
        face != null && StudioFonts.canLetter(face) && StudioFonts.fits(face, tgt)

    /** The face an effect in [tgt] is lettered with. */
    fun sfx(tgt: Lang, id: String? = null): Typeface =
        StudioFonts.typeface(id, tgt, bold = false, italic = false, role = FontRole.SFX)
}


/** Reader fitting and cache lookup must use the same role for every region. */
fun RegionKind.letteringRole(): FontRole = when (this) {
    RegionKind.CAPTION -> FontRole.CAPTION
    RegionKind.SFX -> FontRole.SFX
    else -> FontRole.DIALOGUE
}
