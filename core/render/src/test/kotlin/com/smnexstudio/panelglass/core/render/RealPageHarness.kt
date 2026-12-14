package com.smnexstudio.panelglass.core.render

import android.graphics.Bitmap
import android.graphics.Canvas
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.ReadState
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TextLine
import com.smnexstudio.panelglass.core.model.TextRegion
import com.smnexstudio.panelglass.core.model.TranslateConfig
import com.smnexstudio.panelglass.core.ocr.raster.Raster
import com.smnexstudio.panelglass.core.ocr.raster.RasterPixelSource
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * Temporary harness: runs the real [RegionRenderer] on real page files and writes the before/after pictures, so the
 * result can be looked at instead of argued about. Not a test of anything; deleted before the next push.
 *
 * The region is measured here rather than by ML Kit: the paper is flooded from a bright seed to find the balloon, and
 * the ink inside it gives the text box. Two cases come out of each page - the box the detector would produce, and the
 * same box with its last line missing, which is the defect where the reader missed a line.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RealPageHarness {
    private val renderer = RegionRenderer(TextEraser(), PatchEncoder())
    private val cfg = TranslateConfig(Lang.EN, Lang.AR, EngineId.GOOGLE)
    private val arabic = "هذه ترجمة عربية للنص الأصلي في هذه الفقاعة"

    private fun load(path: String): Raster {
        val bmp = android.graphics.BitmapFactory.decodeFile(path)
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        return Raster(w, h, px)
    }

    private fun lum(c: Int) = ((c shr 16 and 0xFF) * 299 + (c shr 8 and 0xFF) * 587 + (c and 0xFF) * 114) / 1000

    /** The biggest bright area that is not the page margin: the balloon the reader would find first. */
    private fun biggestBalloon(r: Raster): IntRect? {
        val w = r.width
        val h = r.height
        val seen = BooleanArray(w * h)
        var best: IntRect? = null
        var bestArea = 0
        val stack = IntArray(w * h)
        for (sy in 0 until h step 3) for (sx in 0 until w step 3) {
            val i = sy * w + sx
            if (seen[i] || lum(r.argb[i]) < 200) continue
            var top = h; var left = w; var bottom = 0; var right = 0; var count = 0
            var sp = 0
            stack[sp++] = i
            seen[i] = true
            while (sp > 0) {
                val p = stack[--sp]
                val x = p % w
                val y = p / w
                count++
                if (x < left) left = x; if (x > right) right = x
                if (y < top) top = y; if (y > bottom) bottom = y
                if (x > 0) { val n = p - 1; if (!seen[n] && lum(r.argb[n]) >= 200) { seen[n] = true; stack[sp++] = n } }
                if (x < w - 1) { val n = p + 1; if (!seen[n] && lum(r.argb[n]) >= 200) { seen[n] = true; stack[sp++] = n } }
                if (y > 0) { val n = p - w; if (!seen[n] && lum(r.argb[n]) >= 200) { seen[n] = true; stack[sp++] = n } }
                if (y < h - 1) { val n = p + w; if (!seen[n] && lum(r.argb[n]) >= 200) { seen[n] = true; stack[sp++] = n } }
            }
            val bw = right - left + 1
            val bh = bottom - top + 1
            // A balloon, not the page: wide enough to hold text, not the whole sheet.
            if (count > 20000 && bw > 120 && bh > 80 && bw < w * 0.95 && bh < h * 0.6 && count > bestArea) {
                bestArea = count
                best = IntRect(left, top, right + 1, bottom + 1)
            }
        }
        return best
    }

    /** The ink inside [balloon]: what the detector would call the text box, and the last line it could have missed. */
    private fun inkBox(r: Raster, balloon: IntRect): IntRect? {
        var left = balloon.right; var top = balloon.bottom; var right = balloon.left; var bottom = balloon.top
        var any = false
        for (y in balloon.top + 3 until balloon.bottom - 3) for (x in balloon.left + 3 until balloon.right - 3) {
            if (lum(r.argb[y * r.width + x]) > 120) continue
            any = true
            if (x < left) left = x; if (x > right) right = x
            if (y < top) top = y; if (y > bottom) bottom = y
        }
        if (!any) return null
        return IntRect(left - 2, top - 2, right + 3, bottom + 3)
    }

    private fun draw(raster: Raster, region: TextRegion, out: File, label: String) {
        val w = raster.width
        val h = raster.height
        val page = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        page.setPixels(raster.argb, 0, w, 0, 0, w, h)
        val patch = renderer.render(RasterPixelSource(raster), region, arabic, cfg, null)
        if (patch != null) {
            val bmp = patch.image as Bitmap
            Canvas(page).drawBitmap(bmp, patch.xPct * w / 100f, patch.yPct * h / 100f, null)
        }
        val box = (region.container ?: region.bbox).inflate(12)
        val crop = Bitmap.createBitmap(page, box.left.coerceAtLeast(0), box.top.coerceAtLeast(0),
            (box.width).coerceAtMost(w - box.left), (box.height).coerceAtMost(h - box.top))
        FileOutputStream(File(out, "$label.png")).use { crop.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("HARNESS $label region=${region.bbox} container=${region.container} patch=${patch != null} out=$label.png")
    }

    @Test fun realPages() {
        val out = File("/downloads/realpages/out").apply { mkdirs() }
        val pages = File("/downloads/realpages").listFiles()?.filter {
            it.name.endsWith(".jpg") || it.name.endsWith(".png")
        }.orEmpty()
        for (f in pages) {
            val raster = load(f.path)
            val balloon = biggestBalloon(raster)
            if (balloon == null) { println("HARNESS ${f.name}: no balloon"); continue }
            val ink = inkBox(raster, balloon)
            if (ink == null) { println("HARNESS ${f.name}: no ink"); continue }
            val stem = f.nameWithoutExtension.take(18)
            // What the detector would hand over: the balloon, and the box its lines gave.
            draw(raster, TextRegion(
                bbox = ink, kind = RegionKind.ENCLOSED, text = "source text",
                lines = listOf(TextLine(ink, "source text", fontSizePx = (ink.height / 4).toFloat())),
                container = balloon, state = ReadState.READ,
            ), out, "$stem-full")
            // The defect: the last line was not read, so the box stops short of it.
            val missed = IntRect(ink.left, ink.top, ink.right, ink.bottom - ink.height / 4)
            run {
                val r = TextRegion(
                    bbox = missed, kind = RegionKind.ENCLOSED, text = "source text",
                    lines = listOf(TextLine(missed, "source text", fontSizePx = (missed.height / 4).toFloat())),
                    container = balloon, state = ReadState.READ,
                )
                val probe = TextEraser().erase(raster, IntRect(0, 0, raster.width, raster.height), r)
                println("HARNESS ${f.name} missed: erase method=${probe.method} erased=${probe.erased}")
            }
            draw(raster, TextRegion(
                bbox = missed, kind = RegionKind.ENCLOSED, text = "source text",
                lines = listOf(TextLine(missed, "source text", fontSizePx = (missed.height / 4).toFloat())),
                container = balloon, state = ReadState.READ,
            ), out, "$stem-missed")
        }
    }
}
