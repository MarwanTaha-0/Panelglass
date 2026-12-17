package com.smnexstudio.panelglass.core.render

import com.smnexstudio.panelglass.core.model.BrushMode
import com.smnexstudio.panelglass.core.model.BrushStroke
import com.smnexstudio.panelglass.core.model.Bubble
import com.smnexstudio.panelglass.core.model.GlyphMask
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Pt
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TextLine
import com.smnexstudio.panelglass.core.model.TextRegion
import com.smnexstudio.panelglass.core.ocr.Inpainter
import com.smnexstudio.panelglass.core.ocr.raster.Raster
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.security.MessageDigest
import kotlin.math.cos
import kotlin.math.sin

/**
 * The campaign the user asked for: every shape class on every consuming path, the baseline's code and this branch's code
 * run over the same page, and the two results compared byte for byte.
 *
 * A hash test says a page's pixels did not move; it cannot say whether the pages cover the code. So this runs a matrix -
 * ten shape classes against six paths - and for each cell it prints which path the cleaner actually took, then compares
 * the two implementations' pixels and names the first pixel they disagree on. A cell whose path was not taken is not
 * evidence of anything, so the coverage test fails if a path has no cell that reaches it.
 *
 * The baseline is the real code from `00fbcf84`, copied into the `baseline` package (see that package's files) rather
 * than re-described here, so "the old code" means the old code. [theBaselineCopyIsTheOneThatWasRecorded] pins the two
 * copied files by hash so the reference cannot be quietly edited to make a disagreement go away.
 */
class CleanMatrixTest {

    private val now = PageCleaner(TextEraser(), Inpainter.NONE)
    private val then = com.smnexstudio.panelglass.core.render.baseline.PageCleaner(
        com.smnexstudio.panelglass.core.render.baseline.TextEraser(), Inpainter.NONE,
    )

    private val white = Raster.rgb(255, 255, 255)
    private val black = Raster.rgb(0, 0, 0)

    // ---- the pages --------------------------------------------------------------------------

    /** A flat grey surround: the halo test wants brighter than this, so the ray fill is what runs. */
    private fun art(): Raster = Raster(300, 300, IntArray(300 * 300) { Raster.rgb(120, 120, 120) })

    /** Dense diagonal hatching: the ray fill smears in it, so the eraser refuses and the flat mask goes down. */
    private fun dense(): Raster = Raster(300, 300, IntArray(300 * 300) { i ->
        val x = i % 300
        val y = i / 300
        val v = if ((x + y) % 6 < 3) 40 else 210
        Raster.rgb(v, v, v)
    })

    /** Black glyph bars inside the text box: what the eraser has to find and remove. */
    private fun bars(r: Raster) {
        var x = 104
        while (x < 196) {
            for (y in 110 until 190) for (k in 0 until 4) r.set(x + k, y, black)
            x += 12
        }
    }

    /** A white balloon with a black outline, the bars inside it: the container fill's own page. */
    private fun balloon(): Raster = art().also { r ->
        for (y in 60 until 240) for (x in 60 until 240) r.set(x, y, white)
        for (i in 60 until 240) { r.set(i, 60, black); r.set(i, 239, black); r.set(60, i, black); r.set(239, i, black) }
        bars(r)
    }

    /** Flat white paper around the bars: an even bright surround, which is what the halo test looks for. */
    private fun panel(): Raster = art().also { r ->
        for (y in 95 until 205) for (x in 90 until 210) r.set(x, y, white)
        bars(r)
    }

    private val box = IntRect(100, 105, 200, 195)

    private fun region(kind: RegionKind, container: IntRect? = null) = TextRegion(
        bbox = box, kind = kind, text = "テスト", container = container,
        bgColor = white, fgColor = black, lines = listOf(TextLine(box, "テスト", fontSizePx = 30f)),
    )

    private fun bubble(poly: List<Pt>, region: TextRegion) = Bubble(
        id = 1, pageId = 1, order = 0, kind = region.kind, polygon = poly, sourceText = "テスト",
        translatedText = "Test", region = region, ignored = false, sfx = null,
    )

    // ---- the matrix -------------------------------------------------------------------------

    private enum class Path { CONTAINER, HALO, RAY, REJECTED, STROKE_CLEAN, STROKE_RESTORE }

    private val paths = listOf(
        Path.CONTAINER, Path.HALO, Path.RAY, Path.REJECTED, Path.STROKE_CLEAN, Path.STROKE_RESTORE,
    )

    /** One cell: the page, its bubbles and its strokes. Nothing about the shape lives here; the polygon does. */
    private class Cell(val raster: Raster, val bubbles: List<Bubble>, val strokes: List<BrushStroke>)

    private fun cell(path: Path, poly: List<Pt>): Cell {
        val enclosed = region(RegionKind.ENCLOSED, IntRect(60, 60, 240, 240))
        val free = region(RegionKind.FREE)
        val across = listOf(Pt(95f, 150f), Pt(205f, 150f))
        return when (path) {
            Path.CONTAINER -> Cell(balloon(), listOf(bubble(poly, enclosed)), emptyList())
            Path.HALO -> Cell(panel(), listOf(bubble(poly, free)), emptyList())
            Path.RAY -> Cell(art().also { bars(it) }, listOf(bubble(poly, free)), emptyList())
            Path.REJECTED -> Cell(dense().also { bars(it) }, listOf(bubble(poly, free)), emptyList())
            Path.STROKE_CLEAN -> Cell(
                balloon(), listOf(bubble(poly, enclosed)), listOf(BrushStroke(BrushMode.CLEAN, 12f, across)),
            )
            Path.STROKE_RESTORE -> Cell(
                balloon(), listOf(bubble(poly, enclosed)), listOf(BrushStroke(BrushMode.RESTORE, 12f, across)),
            )
        }
    }

    private fun rect(l: Float, t: Float, r: Float, b: Float) = listOf(Pt(l, t), Pt(r, t), Pt(r, b), Pt(l, b))

    private fun star(cx: Float, cy: Float, outer: Float, inner: Float, points: Int = 5): List<Pt> =
        (0 until points * 2).map { i ->
            val radius = if (i % 2 == 0) outer else inner
            val a = -Math.PI / 2 + i * Math.PI / points
            Pt((cx + radius * cos(a)).toFloat(), (cy + radius * sin(a)).toFloat())
        }

    /**
     * The shape classes. Each one is a different answer to "which pixels are inside": a plain box, a rotated one, a
     * concave outline, a vertex landing exactly on a row's centre line, a horizontal edge landing on one, a shape that
     * runs off the page so the crop is clipped, a contour that crosses itself, a star, a narrow sliver, and a box small
     * enough that the crop is all padding.
     */
    private val shapes: List<Pair<String, List<Pt>>> = listOf(
        "rectangle" to rect(100f, 105f, 200f, 195f),
        "diamond" to listOf(Pt(150f, 100f), Pt(205f, 150f), Pt(150f, 200f), Pt(95f, 150f)),
        "concave-L" to listOf(Pt(100f, 100f), Pt(200f, 100f), Pt(200f, 130f), Pt(130f, 130f), Pt(130f, 200f), Pt(100f, 200f)),
        "vertex-on-centre" to listOf(Pt(150f, 105.5f), Pt(205f, 150.5f), Pt(150f, 195.5f), Pt(95f, 150.5f)),
        "edge-on-centre" to rect(100f, 105.5f, 200f, 195.5f),
        "clipped" to rect(-30f, -20f, 120f, 130f),
        "bowtie" to listOf(Pt(100f, 105f), Pt(200f, 195f), Pt(100f, 195f), Pt(200f, 105f)),
        "star" to star(150f, 150f, 55f, 22f),
        "sliver" to rect(140f, 105f, 160f, 195f),
        "tiny" to rect(148f, 148f, 156f, 156f),
    )

    private fun took(path: Path, t: CleanTiming): Boolean = when (path) {
        Path.CONTAINER -> t.fill > 0
        Path.HALO -> t.halo > 0
        Path.RAY -> t.inpaint > 0
        Path.REJECTED -> t.rejected > 0
        Path.STROKE_CLEAN -> t.strokeClean > 0
        Path.STROKE_RESTORE -> t.strokeRestore > 0
    }

    private fun counts(t: CleanTiming) =
        "fill=${t.fill} inpaint=${t.inpaint} halo=${t.halo} mask=${t.mask} rejected=${t.rejected} " +
            "none=${t.none} strokeClean=${t.strokeClean} strokeRestore=${t.strokeRestore}"

    /** Every pixel the two results disagree on, or a one-line account of the first one and how many there are. */
    private fun difference(a: Raster, b: Raster): String? {
        if (a.width != b.width || a.height != b.height) return "size ${a.width}x${a.height} against ${b.width}x${b.height}"
        var differing = 0
        var first = ""
        for (i in a.argb.indices) {
            if (a.argb[i] == b.argb[i]) continue
            differing++
            if (first.isEmpty()) {
                first = "first at x=${i % a.width} y=${i / a.width} baseline=%08x now=%08x".format(a.argb[i], b.argb[i])
            }
        }
        return if (differing == 0) null else "$first, $differing pixels differ"
    }

    @Test fun everyShapeOnEveryPathIsTheSameAsTheBaseline() {
        var compared = 0
        var differing = 0
        val reached = paths.associateWith { mutableListOf<String>() }
        val perPath = paths.associateWith { IntArray(3) }
        val perShape = shapes.associate { it.first to IntArray(2) }
        val failures = mutableListOf<String>()
        for (path in paths) for ((name, poly) in shapes) {
            val c = cell(path, poly)
            val before = then.clean(c.raster, c.bubbles, c.strokes)
            val timing = CleanTiming()
            val after = now.clean(c.raster, c.bubbles, c.strokes, timing)
            val diff = difference(before, after)
            compared++
            perPath.getValue(path)[0]++
            perShape.getValue(name)[0]++
            if (took(path, timing)) {
                perPath.getValue(path)[2]++
                reached.getValue(path) += name
            }
            if (diff != null) {
                perPath.getValue(path)[1]++
                perShape.getValue(name)[1]++
                differing++
                failures += "$path/$name: $diff"
            }
            println("CELL $path/$name took=${counts(timing)} diff=${diff ?: "none"}")
        }
        for (path in paths) {
            val c = perPath.getValue(path)
            println("MATRIX path $path cells=${c[0]} differing=${c[1]} tookPath=${c[2]} shapes=${reached.getValue(path)}")
        }
        for ((name, c) in perShape) println("MATRIX shape $name cells=${c[0]} differing=${c[1]}")
        println("MATRIX total compared=$compared differing=$differing")
        val unreached = paths.filter { perPath.getValue(it)[2] == 0 }
        assertTrue(unreached.isEmpty(), "no cell reaches these paths, so they are not covered: $unreached")
        assertTrue(
            differing == 0,
            "cells where this branch and the baseline disagree: " + failures.take(6).joinToString(" | "),
        )
    }

    /**
     * The two copied files are the baseline's own code, and this is what keeps them that: a hash of each, so nobody can
     * make a disagreement go away by editing the reference.
     */
    @Test fun theBaselineCopyIsTheOneThatWasRecorded() {
        val recorded = mapOf(
            "PageCleaner.kt" to "c142cede32ea654859b0a8f4132ae476c6f0787808c894b4b5c1133fe919ecca",
            "TextEraser.kt" to "59f33eee66325ec5e3159f0b17bb771d301bb9246fc4e12a25482762a425692e",
        )
        for ((name, want) in recorded) {
            val file = java.io.File("src/test/kotlin/com/smnexstudio/panelglass/core/render/baseline/$name")
            val got = MessageDigest.getInstance("SHA-256").digest(file.readBytes())
                .joinToString("") { "%02x".format(it) }
            assertEquals(want, got, "$name has been edited since it was copied from 00fbcf84")
        }
    }

    /**
     * A stand-in for the cleanup model. The real LaMa cannot run in a unit test - it needs its 200 MB of weights - but the
     * cleaner's side of the bargain can be checked without it: what matters is the mask the model is handed and what the
     * cleaner does with the pixels that come back. This records the mask as a hash and fills it with one flat colour, so
     * the two implementations are compared on the mask itself and not only on the picture.
     */
    private class RecordingInpainter : Inpainter {
        override val available = true
        val masks = mutableListOf<String>()

        override fun inpaint(crop: Raster, mask: GlyphMask): Boolean {
            val md = MessageDigest.getInstance("SHA-256")
            md.update("${mask.width}x${mask.height}:".toByteArray())
            var any = false
            for (y in 0 until mask.height) for (x in 0 until mask.width) {
                val on = mask[x, y]
                md.update(byteArrayOf(if (on) 1 else 0))
                if (on) { any = true; crop.set(x, y, filled) }
            }
            masks += md.digest().joinToString("") { "%02x".format(it) }
            return any
        }

        private companion object { val filled = 0xFFFF00FF.toInt() }
    }

    /**
     * The model's own path, proved where the matrix cannot: a fake model that records the mask it is given.
     *
     * This is the branch item 5 rewrote - which pixels of the crop are inside the shape, and how far the mask grows -
     * so a mask that comes out different is the optimisation changing what the model sees, whether or not the pixels
     * still agree afterwards.
     */
    @Test fun theModelIsHandedTheSameMaskAsBefore() {
        var compared = 0
        var withWork = 0
        val failures = mutableListOf<String>()
        for (path in listOf(Path.HALO, Path.RAY, Path.REJECTED)) for ((name, poly) in shapes) {
            val c = cell(path, poly)
            val oldModel = RecordingInpainter()
            val newModel = RecordingInpainter()
            val before = com.smnexstudio.panelglass.core.render.baseline.PageCleaner(
                com.smnexstudio.panelglass.core.render.baseline.TextEraser(), oldModel,
            ).clean(c.raster, c.bubbles, c.strokes)
            val after = PageCleaner(TextEraser(), newModel).clean(c.raster, c.bubbles, c.strokes, CleanTiming())
            compared++
            if (newModel.masks.isNotEmpty()) withWork++
            if (oldModel.masks != newModel.masks) {
                failures += "$path/$name: the mask differs, ${oldModel.masks} against ${newModel.masks}"
            }
            difference(before, after)?.let { failures += "$path/$name: $it" }
        }
        println("LAMA cells=$compared handedWork=$withWork failures=${failures.size}")
        assertTrue(withWork >= compared / 2, "only $withWork of $compared cells gave the model any work: the comparison is thin")
        assertTrue(failures.isEmpty(), "the model path differs from the baseline: " + failures.take(4).joinToString(" | "))
    }

    /**
     * The comparison itself, proved: a difference of one pixel has to be found, named by its coordinates, and counted.
     * Without this, "no difference" is a claim about code nobody has seen fail.
     */
    @Test fun theComparisonCatchesADifference() {
        val c = cell(Path.RAY, shapes.first { it.first == "rectangle" }.second)
        val a = then.clean(c.raster, c.bubbles, c.strokes)
        val b = now.clean(c.raster, c.bubbles, c.strokes)
        assertEquals(null, difference(a, b), "the two implementations already differ on this page")
        b.set(37, 41, b[37, 41] xor 0x000000FF)
        val diff = difference(a, b)
        assertTrue(diff != null, "a page with one pixel changed compared equal")
        assertTrue(diff!!.contains("x=37 y=41"), "the comparison did not name the pixel that changed: $diff")
        assertTrue(diff.contains("1 pixels differ"), "the comparison did not count the pixels that changed: $diff")
    }
}
