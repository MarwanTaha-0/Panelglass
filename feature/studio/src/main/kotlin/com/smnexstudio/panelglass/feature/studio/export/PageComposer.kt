package com.smnexstudio.panelglass.feature.studio.export

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.data.studio.StudioFiles
import com.smnexstudio.panelglass.core.data.studio.SeamLayerRole
import com.smnexstudio.panelglass.core.data.studio.SeamLayers
import com.smnexstudio.panelglass.feature.studio.translate.styleReadsOn
import com.smnexstudio.panelglass.core.ocr.seam.bandLeftOn
import com.smnexstudio.panelglass.core.ocr.seam.fillColourInArgb
import com.smnexstudio.panelglass.core.ocr.seam.luminanceToArgb
import com.smnexstudio.panelglass.core.model.Bubble
import com.smnexstudio.panelglass.core.model.BubbleStyle
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Pt
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.RunLog
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.core.model.StudioStage
import com.smnexstudio.panelglass.core.model.TextLine
import com.smnexstudio.panelglass.core.model.TextRegion
import com.smnexstudio.panelglass.core.render.PageCleaner
import com.smnexstudio.panelglass.core.render.PolygonFit
import com.smnexstudio.panelglass.core.render.StreamingJpeg
import com.smnexstudio.panelglass.core.render.StreamingPng
import com.smnexstudio.panelglass.core.render.StudioRenderer
import com.smnexstudio.panelglass.feature.studio.translate.PageLoader
import com.smnexstudio.panelglass.feature.studio.translate.StrokeStore
import com.smnexstudio.panelglass.feature.studio.translate.StudioTranslator
import java.io.File
import java.io.OutputStream
import kotlin.math.roundToInt
import javax.inject.Inject
import javax.inject.Singleton

/** Writes one finished page as PNG or JPEG. A seam: tests check the exporter without decoding or drawing pixels. */
interface PageComposer {
    /**
     * Writes [page] to [out] in [quality], lettered in [tgt], or only cleaned for [ExportContent.CLEAN]; false when the
     * page cannot be read.
     */
    suspend fun write(
        page: StudioPage, tgt: Lang, out: OutputStream, quality: PageQuality = PageQuality.PNG,
        content: ExportContent = ExportContent.TRANSLATED,
        /** Draw the accepted-page mark: a page he chose to keep as it is carries it on the written image. */
        accepted: Boolean = false,
    ): Boolean

    /** About how many bytes [write] will produce for [page], for the free space check and the size shown. */
    fun estimateBytes(page: StudioPage, quality: PageQuality = PageQuality.PNG): Long
}

/**
 * The exported page is the Final layer at full size: the clean layer (rebuilt first when an edit cleared it) with
 * every bubble lettered by [StudioRenderer], the same drawing the editor shows; a clean export stops before the
 * lettering, as the editor's Clean layer. A page that was never read is written as it is. One page is in memory at a
 * time, and its bitmap is recycled before the next.
 */
@Singleton
class RenderedPageComposer @Inject constructor(
    private val repo: StudioRepository,
    private val translator: StudioTranslator,
    private val loader: PageLoader,
    private val renderer: StudioRenderer,
) : PageComposer {
    override suspend fun write(
        page: StudioPage, tgt: Lang, out: OutputStream, quality: PageQuality, content: ExportContent, accepted: Boolean,
    ): Boolean {
        if (StudioStage.DETECTED in page.stages && translator.needsCurrentClean(page)) translator.cleanPage(page.id)
        val fresh = repo.getPage(page.id) ?: return false
        val original = repo.files.file(fresh.file)
        val pageW = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeFile(original.path, it) }.outWidth
        if (pageW <= 0) return false
        val clean = repo.files.file(StudioFiles.layer(fresh.file, StudioFiles.CLEAN))
        // One bitmap: the clean layer is decoded straight into a mutable one, and a page with no clean layer yet is
        // decoded that way in the first place (the loader's own copy was a second full-size allocation, which is what a
        // 40 MP page on a small phone could not afford).
        val base = (if (StudioStage.CLEANED in fresh.stages && clean.isFile) decodeMutable(clean) else null)
            ?: loader.loadMutable(original)?.bitmap
            ?: return false
        try {
            // The clean layer is at the analysis resolution: full size, or 1/2ⁿ for a page over the pixel budget.
            val scale = base.width.toFloat() / pageW
            val pageH = (base.height / scale).roundToInt()
            // The file the user keeps is the page's own size, and nothing the composer draws - the lettering, the
            // accepted mark, a unit's line across the join - moves it: a page written at another size is a page whose
            // lettering the reader's own viewer will place differently. Said in the run's log rather than thrown,
            // because a page already on disk is the user's and a save that stops over a size is worse than a line.
            if (fresh.width > 0 && fresh.height > 0 && (fresh.width != pageW || fresh.height != pageH)) {
                RunLog.add("export: page ${fresh.index} was written ${pageW}x$pageH, its row says ${fresh.width}x${fresh.height}")
            }
            // One line per page for the case a sliver shows up under a translation: which path wrote the page, at what
            // size, from a layer of what size. A sliver that scales with the page is the layer, one that does not is a
            // clamp or a band, and without this line the difference is guessed at from a screenshot.
            RunLog.add(
                "export: page ${fresh.index} wrote ${pageW}x$pageH from layer ${base.width}x${base.height} " +
                    "scale=$scale banded=${scale < 1f}",
            )
            if (scale < 1f) {
                // A page over the budget is analysed at half size, and the file the user keeps is the page's own size:
                // written from the reduced layer it came out at half its resolution, art and lettering both. It is
                // composed band by band instead - the original's pixels at full size, with the cleaned balloons taken
                // from the reduced layer and drawn inside their own shapes - so the memory stays one band.
                return writeBanded(fresh, original, base, pageW, pageH, tgt, out, quality, content, accepted)
            }
            val canvas = Canvas(base)
            if (content == ExportContent.TRANSLATED) {
                renderer.draw(canvas, repo.bubbleList(page.id), tgt, scale, art = base)
                val strips = seamStrips(fresh, base.width, base.height, tgt)
                try {
                    for (strip in strips) drawSeamStrip(canvas, strip, base.height)
                } finally {
                    strips.forEach { it.bitmap.recycle() }
                }
            }
            // The mark goes on the written image and nowhere else: never on the source, never on the clean layer on
            // disk, and never before the lettering, so it cannot sit under a bubble it was meant to sit beside.
            if (accepted) drawAcceptedMark(canvas, base.width)
            return when (quality) {
                PageQuality.PNG -> base.compress(Bitmap.CompressFormat.PNG, 100, out)
                PageQuality.JPEG -> base.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            }
        } finally {
            base.recycle()
        }
    }

    /** One unit's band, lettered once: the rows above the seam and the rows below it come out of this one picture. */
    /**
     * One page's half of a unit, lettered and cut: the rows it draws, the pixels, and the column they start at.
     *
     * [left] is where the band sits on this page - `(pageW - bandWidth)/2`, the rule the two pages were cut to their
     * common columns by. The bitmap is band-wide, so the page's own pixels outside the band are not covered by it.
     */
    private class SeamStrip(val above: Boolean, val rows: Int, val bitmap: Bitmap, val left: Int)

    /**
     * The strips this page draws, lettered once each: the line a unit carries, set over the whole band and cut at the join.
     *
     * A unit straddles the join, so the page above draws the band's rows up to the seam at its bottom edge and the page
     * below draws the rest at its top edge; each page reads only the layers stored beside it, and a page with none gets
     * no strip.
     *
     * The line is set once, over the unit's own box in the band's coordinates, and only then cut: each page takes its
     * rows out of that one layout. Fitted into each page's half instead, the whole line was lettered twice - squeezed
     * into four rows on one page and six on the other - which is the one thing a line crossing a join must not be.
     *
     * Built once per page and drawn wherever the page is drawn: a page over the pixel budget is written band by band,
     * and lettering the same line again for every band was a bitmap and a render per band.
     */
    private suspend fun seamStrips(page: StudioPage, pageW: Int, pageH: Int, tgt: Lang): List<SeamStrip> {
        val layers = SeamLayers(repo.files).read(page.file)
        if (layers.isEmpty()) return emptyList()
        // A file is not a unit. A layer left beside a page whose row is gone - its partner page deleted, the row pruned,
        // the unit accepted - was still drawn, so the page carried a line the app knew nothing about: not in the export's
        // record, not in the unfinished list, and impossible to answer or remove. The rows are the record; a file is only
        // how the line is drawn.
        // A unit he accepted is the page's as it is, and one he ignored is not wanted: neither is drawn, so the original
        // balloon stays exactly as it was - no fill under a line that is not there, and no empty oval.
        // By unit id, and the row itself rather than its id: the row names the page below the join, and a layer written
        // before the halves were named together has to be read beside that page to find the half it does not name.
        val rows = repo.seamRows(page.id).filter { !it.accepted && !it.ignored }.associateBy { it.unitId }
        if (rows.isEmpty()) return emptyList()
        val out = ArrayList<SeamStrip>()
        try {
            for (layer in layers) {
                val row = rows[layer.id] ?: continue
                // A line drawn for another language is not this export's line: the page goes out as it is rather than with
                // a translation the reader did not ask for drawn over it.
                if (layer.tgt.isNotEmpty() && layer.tgt != tgt.code) continue
                // A unit with no line has nothing to draw, and its cleaned half would still cover the balloon: the page
                // would go out with an emptied oval where the original lettering was. No line, no strip - the page keeps
                // its own pixels, which is what the reader was left looking at.
                if (layer.target.isBlank()) continue
                val rows = layer.rows.coerceAtLeast(0)
                if (rows <= 0) continue
                // A band is cut out of the pages it joins, so it cannot be taller than twice the page it is drawn on: the
                // stored figure is a file's, and a file that says otherwise asked for a bitmap of whatever size it named.
                val bandRows = layer.bandRows.coerceIn(1, pageH.coerceAtLeast(1) * 2)
                // The box is read before anything is allocated - a box that is not four numbers is not a unit to draw, and a
                // bitmap made first would be left behind by the `continue` - and it is clipped to the band, so a box that
                // reaches past it cannot letter outside the picture the rows come from.
                // The band's own columns, which is what the box was measured in - and the band is never wider than the page.
                val bandWidth = layer.bandWidth.coerceIn(1, pageW)
                // The band is the narrower page's columns, and it sits centred in the page it is drawn on: band column 0
                // is page column (pageW - bandWidth)/2, which is the rule SeamCanvas.join cut the two pages by. The bitmap
                // is the band's own size, so everything in it is in band columns - the half at 0, the lettering at the
                // box - and the page's pixels outside the band are not covered by a wider transparent strip.
                // A cropped layer is the exception, and it is the one that made a unit land on the wrong pixels: its crop
                // is the balloon's own columns in the page's space, which is rarely the page's middle, and its band is
                // the crop. So its band is placed where the crop was cut, not centred, and every column the layer names
                // is turned into the band's own by [intoBand]. Every layer written before the crop existed has none, and
                // keeps the centred band its columns were measured in.
                val cropLeft = layer.crop?.getOrNull(0)?.coerceIn(0, pageW - 1)
                val bandLeft = cropLeft ?: bandLeftOn(pageW, bandWidth)
                // One line per unit drawn, for the case a line lands on the wrong pixels: the column its band was
                // placed at, and whether that column is the crop the layer carries or the page's middle, which is all a
                // layer written before the crop has to go on. A unit drawn on the wrong columns and one lettered into
                // the wrong box read the same in a screenshot, and this line is what tells them apart without guessing.
                RunLog.add(
                    "export: page ${page.index} unit ${layer.id} half ${layer.role.name.lowercase()} " +
                        (if (cropLeft != null) "at its crop column $cropLeft" else "centred at $bandLeft") +
                        " in a band ${bandWidth}x$bandRows",
                )
                // A column of the page as a column of the band this layer draws in: the crop's own zero on a cropped
                // layer, and the column itself on the band that was cut centred.
                fun intoBand(column: Int): Int = if (cropLeft != null) column - cropLeft else column
                val left = layer.box.getOrNull(0)?.let { intoBand(it).coerceIn(0, bandWidth) }?.toFloat() ?: continue
                val right = (layer.box.getOrNull(2) ?: continue).let { intoBand(it).coerceIn(left.toInt() + 1, bandWidth) }
                    .toFloat()
                val top = (layer.box.getOrNull(1) ?: continue).coerceIn(0, bandRows - 1).toFloat()
                val bottom = (layer.box.getOrNull(3) ?: continue).coerceIn(top.toInt() + 1, bandRows).toFloat()
                // A fill written by a build that stored a luminance here is a colour with no alpha: the export would draw
                // nothing under the line and the source lettering would stay visible through it. Packed where it is read, the
                // layers written before the packing still draw their fill.
                val fill = layer.fillColor.let { if (Color.alpha(it) == 0 && it != 0) luminanceToArgb(intArrayOf(it))[0] else it }
                val band = Bitmap.createBitmap(bandWidth, bandRows, Bitmap.Config.ARGB_8888)
                val strip = Canvas(band)
                try {
                    // The half the pass cleaned, over the page's own pixels and under the lettering: the join's balloon is
                    // covered by the cleaner's own work rather than by a flat colour, and the two halves were cut at the
                    // join on the cleaned pixels, so what one page draws above the seam the other continues below it.
                    var cleaned = false
                    // The colour the line sits on, when the unit itself has none measured: the half is the balloon's own
                    // pixels, so its border is that colour. Without it the ink was picked against white and a dark
                    // balloon got dark lettering on it.
                    var halfFill = 0
                    // Both halves of the cleaned balloon, not only the one beside this page: the line is set once over
                    // the whole balloon and cut at the join, so the band has to be the whole balloon before it is drawn.
                    // With one half the fit sees half the paper, calls it the balloon, and each page letters the whole
                    // line inside its own half - the same line printed twice, which is what the comment above says this
                    // design prevents. A layer written before the halves were named together has only its own, and the
                    // run says so.
                    val halves = listOfNotNull(
                        layer.aboveHalf?.let { it to 0 },
                        layer.belowHalf?.let { it to null },
                    ).ifEmpty {
                        // A layer written before the halves were named together still has both files on disk: the pass
                        // wrote each half beside the page it belongs to, and only the field naming them is missing. Read
                        // by the path they are stored at, an export of a chapter from an older build draws the same two
                        // halves the current pass names - one line, not one per page.
                        val aboveFile = runCatching { repo.getPage(row.hostPageId)?.file }.getOrNull()
                        val belowFile = runCatching { repo.getPage(row.belowPageId)?.file }.getOrNull()
                        listOfNotNull(
                            aboveFile?.let { SeamLayers.cleanPathOf(it, layer.id, SeamLayerRole.ABOVE) }
                                ?.takeIf { repo.files.file(it).isFile }?.let { it to 0 },
                            belowFile?.let { SeamLayers.cleanPathOf(it, layer.id, SeamLayerRole.BELOW) }
                                ?.takeIf { repo.files.file(it).isFile }?.let { it to null },
                        )
                    }
                    if (halves.size < 2 && layer.cleanFile != null) {
                        RunLog.add(
                            "seam: unit ${layer.id} has ${halves.size} half of its cleaned balloon on disk: " +
                                "it is drawn from what there is",
                        )
                    }
                    for ((path, atRow) in halves) {
                        val clean = runCatching { BitmapFactory.decodeFile(repo.files.file(path).path) }.getOrNull()
                            ?: continue
                        // The upper half's rows are the band's first and the lower half's are its last, which is where
                        // drawSeamStrip reads each of them from.
                        val at = atRow ?: (bandRows - clean.height).coerceAtLeast(0)
                        // The colour the line sits on, measured once, from the first half drawn: both pages draw the
                        // same two halves now, so the ink is picked against the same paper on both of them.
                        if (Color.alpha(fill) == 0 && halfFill == 0 && clean.height > 0) {
                            val px = IntArray(clean.width * clean.height)
                            clean.getPixels(px, 0, clean.width, 0, 0, clean.width, clean.height)
                            halfFill = fillColourInArgb(px, clean.width, IntRect(0, 0, clean.width, clean.height))
                        }
                        strip.drawBitmap(clean, 0f, at.toFloat(), null)
                        clean.recycle()
                        cleaned = true
                    }
                    // A layer with no named halves falls back to the one beside this page, exactly as before.
                    layer.cleanFile?.takeIf { halves.isEmpty() }?.let { path ->
                        val clean = runCatching { BitmapFactory.decodeFile(repo.files.file(path).path) }.getOrNull()
                        if (clean != null) {
                            // Its own size, at the rows it belongs to: the upper half's rows are the band's first and the
                            // lower half's are its last, which is where drawSeamStrip reads each of them from. Column zero
                            // on both, because the band is the half's own width - the whole band on a layer written before
                            // the crop, and the crop itself after it, placed on the page by [bandLeft]. Stretched to the
                            // band instead, it would hide a half that does not match.
                            val at = if (layer.role == SeamLayerRole.ABOVE) 0 else (bandRows - clean.height).coerceAtLeast(0)
                            if (Color.alpha(fill) == 0) {
                                val px = IntArray(clean.width * clean.height)
                                clean.getPixels(px, 0, clean.width, 0, 0, clean.width, clean.height)
                                halfFill = fillColourInArgb(px, clean.width, IntRect(0, 0, clean.width, clean.height))
                            }
                            strip.drawBitmap(clean, 0f, at.toFloat(), null)
                            clean.recycle()
                            cleaned = true
                        }
                    }
                    // The box the line is drawn in is the balloon the reader saw, not the source lettering's rows: the
                    // unit's columns, from the line to the join it crosses (SeamPageWork.extent cut the same way). The
                    // source rows alone are a few pixels tall, and a line fitted into them came out unreadable however
                    // much room the balloon had.
                    val halfRows = rows.coerceAtMost(bandRows)
                    val join = if (layer.role == SeamLayerRole.ABOVE) halfRows else (bandRows - halfRows).coerceAtLeast(0)
                    val letterTop = top.toInt()
                    val letterBottom = bottom.toInt()
                    val boxTop = if (layer.role == SeamLayerRole.ABOVE) letterTop else minOf(letterTop, join)
                    val boxBottom = if (layer.role == SeamLayerRole.ABOVE) {
                        maxOf(letterBottom, join).coerceAtMost(bandRows)
                    } else {
                        letterBottom
                    }
                    // A box the balloon's own shape could not give - the line already reaches the join - keeps the
                    // lettering's rows rather than becoming a line with no height.
                    val drawnTop = if (boxBottom > boxTop) boxTop else letterTop
                    val drawnBottom = if (boxBottom > boxTop) boxBottom else letterBottom
                    // The box the line is lettered in: the unit's own columns when its canvas was cut as the balloon - the
                    // space the balloon occupies on the page - and the lettering's columns on a layer written before the
                    // crop. The fill below still covers only the source lettering's own box: the balloon's width of fill is
                    // the flat rectangle over the art this work removes.
                    // The balloon's own columns when the layer has them, else the crop's, else the lettering's: the
                    // margin the crop carries is for the outline, and a line lettered into it is the size problem back.
                    val drawnLeft = (layer.balloon?.getOrNull(0) ?: layer.crop?.getOrNull(0) ?: left.toInt())
                        .let { intoBand(it).coerceIn(0, bandWidth) }
                    val drawnRight = (layer.balloon?.getOrNull(1) ?: layer.crop?.getOrNull(2) ?: right.toInt())
                        .let { intoBand(it).coerceIn(drawnLeft + 1, bandWidth) }
                    val lettering = IntRect(left.toInt(), letterTop, right.toInt(), letterBottom)
                    // A unit with no cleaned half still has its source lettering in the page's pixels, so the fill is
                    // drawn over those rows and only those: the lettering's own box, never the balloon. Filling the
                    // balloon is the flat rectangle over the art this work removes - and the cleaner's half, when there
                    // is one, is the balloon's own pixels and needs nothing under the line.
                    if (!cleaned && Color.alpha(fill) > 0) {
                        strip.drawRect(
                            lettering.left.toFloat(), lettering.top.toFloat(),
                            lettering.right.toFloat(), lettering.bottom.toFloat(),
                            Paint().apply { color = fill; style = Paint.Style.FILL },
                        )
                    }
                    // One region, drawn by the same renderer a bubble uses: the unit's line is lettered, fitted and coloured
                    // the way every other line of the page is - over the whole box, so the cut falls through the glyphs
                    // rather than between two layouts. A unit carries no detector region, so the source size comes from
                    // the lettering's own height; the old fallback, a quarter of the shorter side, read a wide flat box
                    // as a tiny glyph.
                    // The unit's upper half is a bubble on its own page, and its style is stored there: the real one is
                    // used when a bubble of that page still covers the balloon's columns, and the floor only when none
                    // does - a unit whose bubble the page gave up has no style left to read.
                    // The shape and the style the line is lettered with come from the layer when the pass that traced it
                    // kept them: a unit is a page bubble, and a page bubble carries its own outline and its own style.
                    // A layer written before the pass kept them keeps today's path - the box's four corners, and the
                    // style of whichever bubble of the page still covers the unit - and the run says which of the two it
                    // took, so a page lettered from a rectangle is never a page nobody can explain.
                    val storedShape = layer.polygon?.takeIf { it.size >= 3 }
                    // The paper the line is set on: the layer's own fill when it measured one, and the balloon's own
                    // colour read off the first half drawn when it did not.
                    val underLine = if (Color.alpha(fill) == 0) halfFill else fill
                    // A stored style is taken only when its ink reads on that paper. A layer kept before the pass checked
                    // carries whatever the page's bubble had - white lettering set for a dark balloon, or left over from
                    // one - and the export preferred it over every other answer, so the join was lettered white on white.
                    val keptStyle = layer.style?.takeIf { styleReadsOn(it, underLine) }
                    val storedStyle = if (storedShape != null && keptStyle != null) {
                        keptStyle
                    } else {
                        layer.balloon?.let { balloon ->
                            val from = balloon.getOrNull(0) ?: return@let null
                            val to = balloon.getOrNull(1) ?: return@let null
                            repo.bubbleList(page.id)
                                .filter { it.polygon.isNotEmpty() }
                                .map { b ->
                                    b to (
                                        minOf(b.polygon.maxOf { it.x }, to.toFloat()) -
                                            maxOf(b.polygon.minOf { it.x }, from.toFloat())
                                        )
                                }
                                .filter { it.second > 0f }
                                .maxByOrNull { it.second }?.first?.style
                        }
                    }
                    RunLog.add(
                        when {
                            storedShape != null && keptStyle != null ->
                                "seam: unit ${layer.id} on page ${page.index} drawn from the shape and style its pass kept"
                            layer.style != null ->
                                "seam: unit ${layer.id}: legacy layer, its stored style does not read on its fill, " + (
                                    if (storedStyle != null) "style taken from page bubble" else "no style found"
                                    )
                            else -> "seam: unit ${layer.id}: legacy layer, " + (
                                if (storedStyle != null) "style taken from page bubble" else "no style found"
                                )
                        },
                    )
                    // The balloon's own outline when the layer kept it - in the band's columns and rows, the columns by
                    // the crop's offset - and the box's four corners on a layer written before that.
                    val polygon = storedShape?.map { Pt(intoBand(it.x.toInt()).toFloat(), it.y) } ?: listOf(
                        Pt(drawnLeft.toFloat(), drawnTop.toFloat()),
                        Pt(drawnRight.toFloat(), drawnTop.toFloat()),
                        Pt(drawnRight.toFloat(), drawnBottom.toFloat()),
                        Pt(drawnLeft.toFloat(), drawnBottom.toFloat()),
                    )
                    // The kind the page's own bubble had: the renderer letters a caption and a balloon differently.
                    val kind = runCatching { RegionKind.valueOf(layer.kind) }.getOrDefault(RegionKind.ENCLOSED)
                    val bubble = Bubble(
                        pageId = page.id,
                        order = 0,
                        kind = kind,
                        polygon = polygon,
                        sourceText = layer.source,
                        translatedText = layer.target,
                        region = TextRegion(
                            bbox = lettering,
                            // The unit's own kind where its shape was kept, and FREE on the legacy path, which is what
                            // every unit drawn before the shape was stored was drawn as.
                            kind = if (storedShape != null) kind else RegionKind.FREE,
                            text = layer.source,
                            // The colour the line sits on, so the renderer picks ink that reads against it: the fill when
                            // the unit has one, and the cleaned half's own balloon colour when it does not. Without it
                            // the region's default white asked for black ink on a dark balloon.
                            bgColor = when {
                                Color.alpha(fill) > 0 -> fill
                                halfFill != 0 -> halfFill
                                else -> Color.WHITE
                            },
                            // The lines the reader found, as a page's own bubble keeps them: the unit is lettered by the
                            // same numbers, so the size it gets is the size a page bubble of this balloon gets. One
                            // line built from the box is the defect this removes - the box is the element, and on a
                            // balloon of three lines it is three lines tall, so a short line was handed three times a
                            // page bubble's ceiling and grew until it left the balloon. A layer written before the
                            // lines were kept has none, and its size or half its box is the estimate.
                            lines = layer.lines?.takeIf { it.isNotEmpty() } ?: listOf(
                                TextLine(
                                    bbox = lettering,
                                    text = layer.source,
                                    fontSizePx = layer.glyphPx
                                        ?: ((bottom - top) * OLD_LAYER_GLYPH_OF_BOX).coerceAtLeast(1f),
                                ),
                            ),
                        ),
                        // No fill under the line: a cleaned half is the balloon's own pixels, and without one the fill
                        // above covers exactly the source rows the line replaces.
                        style = storedStyle ?: BubbleStyle(minPx = pageW * READABLE_OF_PAGE),
                    )
                    // The band is the balloon's own pixels by now - the cleaned half is drawn into it above - so the line
                    // is measured and fitted from the balloon itself, which is what a page's own lettering gets. Without
                    // it the box alone decided, and a line was lettered into the rectangle rather than the oval.
                    renderer.draw(strip, listOf(bubble), tgt, 1f, art = band)
                    out += SeamStrip(layer.role == SeamLayerRole.ABOVE, rows.coerceAtMost(bandRows), band, bandLeft)
                } catch (e: Exception) {
                    band.recycle()
                    throw e
                }
            }
        } catch (e: Exception) {
            // Whatever was lettered before the failure goes with it: a page that cannot be written is not a page that
            // keeps a few band-sized bitmaps alive.
            out.forEach { it.bitmap.recycle() }
            throw e
        }
        return out
    }

    /** One strip's own rows, set on the page's own edge: the top of it for the page above, the bottom for the page below. */
    private fun drawSeamStrip(canvas: Canvas, strip: SeamStrip, pageH: Int) {
        val srcTop = if (strip.above) 0 else (strip.bitmap.height - strip.rows).coerceAtLeast(0)
        val dstTop = if (strip.above) (pageH - strip.rows).coerceAtLeast(0) else 0
        val width = strip.bitmap.width
        canvas.drawBitmap(
            strip.bitmap,
            Rect(0, srcTop, width, (srcTop + strip.rows).coerceAtMost(strip.bitmap.height)),
            Rect(strip.left, dstTop, strip.left + width, (dstTop + strip.rows).coerceAtMost(pageH)),
            null,
        )
    }

    /**
     * The page written at its own size, one band at a time.
     *
     * Each band is the original's pixels decoded at full resolution ([BitmapRegionDecoder], so only the band is held),
     * with every balloon the cleaner worked on drawn back over it from the reduced clean layer, scaled up and clipped to
     * its own shape: inside a balloon the pixels are the cleaner's either way, and everywhere else the page keeps the
     * detail the source had. The lettering is drawn per band from text boxes measured once over the whole page.
     */
    private suspend fun writeBanded(
        page: StudioPage,
        original: File,
        base: Bitmap,
        pageW: Int,
        pageH: Int,
        tgt: Lang,
        out: OutputStream,
        quality: PageQuality,
        content: ExportContent,
        accepted: Boolean,
    ): Boolean {
        val cleanScale = base.width.toFloat() / pageW
        val bubbles = if (content == ExportContent.TRANSLATED || accepted) repo.bubbleList(page.id) else emptyList()
        // Measured once, from the reduced layer: a box measured from a band would use page coordinates against a band's
        // own pixels. Same figure the whole-page path uses, so the lettering does not move.
        val boxes = bubbles.associate { it.id to renderer.textBox(it, base, cleanScale) }
        val cleaned = bubbles.filter { PageCleaner.cleansable(it) }
        val strokes = StrokeStore.read(repo.files.file(StudioFiles.layer(page.file, StudioFiles.STROKES)))
        // The page's seam strips are lettered once, before the bands: the same line for every band, and one render for
        // the page instead of one per band.
        val strips = if (content == ExportContent.TRANSLATED) seamStrips(page, pageW, pageH, tgt) else emptyList()
        val decoder = BitmapRegionDecoder.newInstance(original.path, false) ?: run {
            strips.forEach { it.bitmap.recycle() }
            return false
        }
        var bands = 0
        var lastRows = 0
        var shapesClipped = 0
        try {
            val writer: BandWriter = if (quality == PageQuality.JPEG) JpegBands(out, pageW, pageH) else PngBands(out, pageW, pageH)
            val bandH = bandHeight(pageW)
            var top = 0
            while (top < pageH) {
                val height = minOf(bandH, pageH - top)
                val band = Bitmap.createBitmap(pageW, height, Bitmap.Config.ARGB_8888)
                try {
                    val region = decoder.decodeRegion(Rect(0, top, pageW, top + height), BitmapFactory.Options().apply {
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }) ?: return false
                    val canvas = Canvas(band)
                    canvas.drawBitmap(region, 0f, 0f, null)
                    region.recycle()
                    // The cleaned balloons, back over the original's pixels inside their own shapes.
                    if (cleaned.isNotEmpty() || strokes.isNotEmpty()) {
                        val clip = Path()
                        for (b in cleaned) {
                            if (b.polygon.size < 3) continue
                            if (bottomOf(b) < top || topOf(b) > top + height) continue
                            // The shape the cleaner filled: a balloon the page was cut through reaches the page's edge,
                            // and a clip drawn inside the traced outline would put the original lettering back over the
                            // last rows of it.
                            clip.op(
                                renderer.shapePath(
                                    PolygonFit.atPageEdge(b.polygon, pageW, pageH), b.style.cornerRoundness, 1f,
                                ),
                                Path.Op.UNION,
                            )
                        }
                        for (s in strokes) {
                            if (s.points.isEmpty()) continue
                            val xs = s.points.map { it.x }
                            val ys = s.points.map { it.y }
                            if (ys.max() < top || ys.min() > top + height) continue
                            clip.addRect(xs.min() - s.radius, ys.min() - s.radius, xs.max() + s.radius, ys.max() + s.radius, Path.Direction.CW)
                        }
                        if (!clip.isEmpty) {
                            val scaled = Bitmap.createBitmap(pageW, height, Bitmap.Config.ARGB_8888)
                            val scaledCanvas = Canvas(scaled)
                            scaledCanvas.drawBitmap(
                                base, null,
                                RectF(0f, 0f, pageW.toFloat(), pageH.toFloat()).let { full ->
                                    RectF(full.left, full.top - top, full.right, full.bottom - top)
                                },
                                null,
                            )
                            canvas.save()
                            canvas.translate(0f, -top.toFloat())
                            canvas.clipPath(clip)
                            canvas.drawBitmap(scaled, 0f, top.toFloat(), null)
                            canvas.restore()
                            scaled.recycle()
                            // One band with cleaned shapes drawn back over it, not one shape: the shapes are many per
                            // band and the line names what it counts.
                            shapesClipped++
                        }
                    }
                    if (content == ExportContent.TRANSLATED && bubbles.isNotEmpty()) {
                        canvas.save()
                        canvas.translate(0f, -top.toFloat())
                        renderer.drawBoxed(canvas, bubbles, tgt, 1f, boxes)
                        canvas.restore()
                    }
                    // The unit's halves are page-sized: the band canvas is in page coordinates here, so the same call
                    // that draws them on a whole page draws them across the bands, and the canvas clips the rest.
                    if (strips.isNotEmpty()) {
                        canvas.save()
                        canvas.translate(0f, -top.toFloat())
                        for (strip in strips) drawSeamStrip(canvas, strip, pageH)
                        canvas.restore()
                    }
                    if (accepted && top + height >= pageH) drawAcceptedMark(canvas, pageW)
                    val pixels = IntArray(pageW * height)
                    band.getPixels(pixels, 0, pageW, 0, 0, pageW, height)
                    writer.write(pixels, height)
                } finally {
                    band.recycle()
                }
                top += height
                bands++
                lastRows = height
            }
            writer.finish()
            // The banded path's own line: how many bands, what the last one held, and how many bands had cleaned shapes
            // drawn back over them. A sliver at the bottom is a last band or a shape here, and this says which.
            RunLog.add(
                "export: page ${page.index} bands=$bands lastBand=${lastRows} rows " +
                    "bandsWithShapes=$shapesClipped of $bands band(s), ${cleaned.size} cleaned",
            )
            return true
        } finally {
            strips.forEach { it.bitmap.recycle() }
            decoder.recycle()
        }
    }

    private fun topOf(b: com.smnexstudio.panelglass.core.model.Bubble): Float = b.polygon.minOf { it.y }
    private fun bottomOf(b: com.smnexstudio.panelglass.core.model.Bubble): Float = b.polygon.maxOf { it.y }

    /** A band's height: about a megapixel of page, so the two bitmaps a band holds stay a few megabytes. */
    internal fun bandHeight(pageW: Int): Int {
        val rows = (BAND_PIXELS / pageW).coerceAtLeast(16)
        return (rows / 8) * 8
    }

    private interface BandWriter {
        fun write(pixels: IntArray, rows: Int)
        fun finish()
    }

    private class JpegBands(out: OutputStream, w: Int, h: Int) : BandWriter {
        private val jpeg = StreamingJpeg(out, w, h, JPEG_QUALITY)
        override fun write(pixels: IntArray, rows: Int) = jpeg.writeRows(pixels, rows)
        override fun finish() = jpeg.finish()
    }

    private class PngBands(out: OutputStream, w: Int, h: Int) : BandWriter {
        private val png = StreamingPng(out, w, h)
        override fun write(pixels: IntArray, rows: Int) = png.writeRows(pixels, rows)
        override fun finish() = png.finish()
    }

    /**
     * About how many bytes this page's export takes.
     *
     * The exported page is the clean layer's pixels with the lettering drawn over them, compressed again, so a clean
     * layer already on disk is the measure itself. A page not cleaned yet is the case that matters: it used to count
     * twice the original's length, which only holds when the original is already a PNG. The pages this app is given are
     * usually JPEG or WebP, and a cleaned page written losslessly comes out several times larger than the source it came
     * from - so that figure could be a quarter of what the export was about to write, the free-space check passed on it,
     * and the disk filled in the middle of a chapter. It now comes from the page's own pixels.
     *
     * A JPEG page counts a third of the PNG: screentone and lettering keep a page at quality 90 well above the usual
     * tenth, so this stays on the asking-for-room side too.
     */
    override fun estimateBytes(page: StudioPage, quality: PageQuality): Long {
        val clean = repo.files.file(StudioFiles.layer(page.file, StudioFiles.CLEAN))
        // The clean layer's own length is only the measure when it is the whole page: a page over the budget keeps a
        // reduced layer, and the file written from it is the page's own size - four times the pixels of a page halved
        // once. Counting the reduced file would pass the free-space check on a quarter of what the write is about to
        // put on the disk.
        val cleanBytes = clean.length().takeIf { clean.isFile && !isReduced(clean, page) }
        return estimateExportBytes(
            cleanBytes = cleanBytes,
            pageW = page.width,
            pageH = page.height,
            sourceBytes = repo.files.file(page.file).length(),
            jpeg = quality == PageQuality.JPEG,
        )
    }

    /** Whether the clean layer on disk is smaller than the page, as the pixel budget leaves it. */
    private fun isReduced(clean: File, page: StudioPage): Boolean {
        if (page.width <= 0) return false
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(clean.path, bounds)
        return bounds.outWidth in 1 until page.width
    }

    /** The accepted-page mark, drawn on the written image only. Its own object so a render can be produced without a
     * page, a repository or an engine: the mark is geometry, and what it looks like is worth checking on its own. */
    private fun drawAcceptedMark(canvas: Canvas, pageWidth: Int) = AcceptedMark.draw(canvas, pageWidth)

    private companion object {
        const val JPEG_QUALITY = 90

        /** How many pixels a band holds: 4 MB of ARGB, small enough that a long page is still written on a small phone. */
        const val BAND_PIXELS = 1_000_000

        /** The smallest lettering an exported page may carry, as a share of its width: 2.5% is 23 px on a 940 px page. */
        const val READABLE_OF_PAGE = 0.025f

        /**
         * What a unit's lettering is estimated at on a layer that kept no size of its own: half the box it was found in.
         *
         * The box is the whole element, so half of it is still too tall for a balloon of three lines - and too short for
         * one line, which is the commoner case. It is the estimate that can only make a line smaller, and the readable
         * floor is what recovers the one it makes too small; the whole box, which is what it replaces, handed a short
         * line a ceiling of a hundred and forty pixels.
         */
        const val OLD_LAYER_GLYPH_OF_BOX = 0.5f
    }

    private fun decodeMutable(f: File): Bitmap? = BitmapFactory.decodeFile(
        f.path,
        BitmapFactory.Options().apply {
            inMutable = true
            inPreferredConfig = Bitmap.Config.ARGB_8888
        },
    )
}

/**
 * About what one page's export takes, from what is known before anything is written.
 *
 * [cleanBytes] is the clean layer's own length when it is on disk, which is exact: the export compresses the same
 * pixels. Without it the page has yet to be cleaned, and its size comes from its pixels rather than from its source
 * file - a JPEG source is several times smaller than the lossless page it becomes. [sourceBytes] is only the fallback
 * for a row with no dimensions. [jpeg] applies the divisor a JPEG page needs against its PNG.
 */
internal fun estimateExportBytes(cleanBytes: Long?, pageW: Int, pageH: Int, sourceBytes: Long, jpeg: Boolean): Long {
    val png = when {
        cleanBytes != null -> cleanBytes
        pageW > 0 && pageH > 0 -> pngEstimate(pageW, pageH)
        else -> sourceBytes * 2
    }
    return if (jpeg) png / JPEG_OF_PNG else png
}

/**
 * About what [pageW] x [pageH] pixels take as a lossless PNG of a cleaned comic page: about a byte a pixel.
 *
 * The clean layer is the page with its text painted out, at the size it was analysed at, and a manga page of screentone
 * and line art lands around that figure once the flat background has compressed. It is an estimate for a warning and a
 * free-space check, so it is written to be a figure the export fits inside rather than the best case. A page whose clean
 * layer is already on disk uses that file's own length instead, which is exact.
 */
internal fun pngEstimate(pageW: Int, pageH: Int): Long = maxOf(pageW.toLong() * pageH, MIN_PNG_BYTES)

/** Below this the estimate is not a picture: a page too small to measure still needs room for its file. */
private const val MIN_PNG_BYTES = 64L * 1024

/** What a JPEG export of the same page takes against its PNG: the divisor the estimate has always used. */
private const val JPEG_OF_PNG = 3
