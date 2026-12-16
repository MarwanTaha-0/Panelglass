package com.smnexstudio.panelglass.core.render

import com.smnexstudio.panelglass.core.model.BrushMode
import com.smnexstudio.panelglass.core.model.BrushStroke
import com.smnexstudio.panelglass.core.model.Bubble
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Pt
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.SfxEdit
import com.smnexstudio.panelglass.core.model.SfxEditMode
import com.smnexstudio.panelglass.core.model.SfxTransform
import com.smnexstudio.panelglass.core.model.TextLine
import com.smnexstudio.panelglass.core.model.TextRegion
import com.smnexstudio.panelglass.core.ocr.Inpainter
import com.smnexstudio.panelglass.core.ocr.raster.Raster
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.security.MessageDigest
import kotlin.random.Random

/**
 * The clean pass's pixels, pinned. Nine fixed pages go through the same code a batch runs, and every pixel of each
 * result is hashed; the hashes were recorded from the baseline commit (`00fbcf84`, see docs/CLEAN_PERF.md) and are
 * compared on every run.
 *
 * The point is the speed work: an optimisation that is supposed to change no pixel has to leave every one of these
 * hashes where it is, and one that moves a hash is fixed or dropped. This is the proof, not the reasoning - a claim
 * about pixels that is not a comparison of pixels is a claim that has already had to be walked back once.
 *
 * With no golden file beside it the test prints the hashes and passes, which is how the baseline's own values were
 * recorded; with one it compares, and a page that is missing from the file or extra in it fails too.
 */
class CleanGoldenTest {

    private val cleaner = PageCleaner(TextEraser(), Inpainter.NONE)
    private val white = Raster.rgb(255, 255, 255)
    private val black = Raster.rgb(0, 0, 0)

    /** A 300 x 300 page of hatched art with a white balloon (60..240) holding black glyph bars (104..196 x 110..190). */
    private fun page(): Raster {
        val rnd = Random(3)
        val r = Raster(300, 300, IntArray(300 * 300) { val v = 90 + rnd.nextInt(60); Raster.rgb(v, v, v) })
        for (y in 60 until 240) for (x in 60 until 240) r.set(x, y, white)
        for (i in 60 until 240) { r.set(i, 60, black); r.set(i, 239, black); r.set(60, i, black); r.set(239, i, black) }
        var x = 104
        while (x < 196) { for (y in 110 until 190) for (k in 0 until 4) r.set(x + k, y, black); x += 12 }
        return r
    }

    private val textBox = IntRect(100, 105, 200, 195)
    private val region = TextRegion(
        bbox = textBox, kind = RegionKind.ENCLOSED, text = "テスト", container = IntRect(60, 60, 240, 240),
        bgColor = white, fgColor = black, lines = listOf(TextLine(textBox, "テスト", fontSizePx = 30f)),
    )

    private fun rect(l: Float, t: Float, r: Float, b: Float) = listOf(Pt(l, t), Pt(r, t), Pt(r, b), Pt(l, b))

    private fun bubble(
        poly: List<Pt> = rect(70f, 70f, 230f, 230f),
        ignored: Boolean = false,
        kind: RegionKind = RegionKind.ENCLOSED,
        sfx: SfxEdit? = null,
        translated: String = "Test",
    ) = Bubble(
        id = 1, pageId = 1, order = 0, kind = kind, polygon = poly, sourceText = "テスト", translatedText = translated,
        region = region.copy(kind = kind), ignored = ignored, sfx = sfx,
    )

    /** One named page: the raster, its bubbles and its strokes. */
    private class Page(val name: String, val raster: Raster, val bubbles: List<Bubble>, val strokes: List<BrushStroke>)

    private fun pages(): List<Page> {
        val flat = Page("balloon-flat", page(), listOf(bubble()), emptyList())
        val half = Page("balloon-half", page(), listOf(bubble(rect(70f, 70f, 150f, 230f))), emptyList())
        // Free text on the balloon's flat paper: the halo path.
        val freePaper = page().also { r -> for (y in 40 until 60) for (x in 100 until 200) r.set(x, y, black) }
        val free = Page(
            "free-paper", freePaper, listOf(bubble(kind = RegionKind.FREE, poly = rect(100f, 40f, 200f, 60f))), emptyList(),
        )
        // Free text over the hatching itself: the ray fill, or the mask when the fill would smear.
        val art = Page("free-art", page(), listOf(bubble(kind = RegionKind.FREE, poly = rect(20f, 20f, 80f, 50f))), emptyList())
        val sfx = Page(
            "sfx-replace", page(),
            listOf(
                bubble(
                    kind = RegionKind.SFX, poly = rect(100f, 40f, 200f, 60f), translated = "Boom",
                    sfx = SfxEdit(mode = SfxEditMode.REPLACE, transform = SfxTransform(cx = 150f, cy = 50f)),
                ),
            ),
            emptyList(),
        )
        val dismissed = Page(
            "dismissed", page(),
            listOf(bubble(ignored = true), bubble(kind = RegionKind.SFX, translated = " ")),
            emptyList(),
        )
        val tiny = Page("tiny-shape", page(), listOf(bubble(poly = rect(150f, 150f, 152f, 152f))), emptyList())
        val strokes = Page(
            "strokes", page(), listOf(bubble()),
            listOf(
                BrushStroke(BrushMode.CLEAN, 14f, listOf(Pt(25f, 270f), Pt(35f, 270f))),
                BrushStroke(BrushMode.RESTORE, 10f, listOf(Pt(110f, 130f), Pt(110f, 170f))),
            ),
        )
        val empty = Page("no-bubbles", page(), emptyList(), emptyList())
        return listOf(flat, half, free, art, sfx, dismissed, tiny, strokes, empty)
    }

    /** The clean layer of one page, hashed: the size and every pixel, so nothing about the result is left out. */
    private fun hash(r: Raster): String {
        val md = MessageDigest.getInstance("SHA-256")
        val head = "${r.width}x${r.height}:".toByteArray()
        md.update(head)
        for (y in 0 until r.height) for (x in 0 until r.width) {
            val v = r[x, y]
            md.update(byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte()))
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun goldenFile() = java.io.File("src/test/resources/clean-golden.txt")

    /** "name hash" per line, blank lines and # comments ignored. */
    private fun recorded(): Map<String, String> =
        goldenFile().takeIf { it.isFile }?.readLines().orEmpty()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .associate { line -> line.split(' ').let { it[0] to it[1] } }

    @Test fun everyPageHashesToTheRecordedValue() {
        val results = pages().associate { it.name to hash(cleaner.clean(it.raster, it.bubbles, it.strokes)) }
        // Printed on every run: this is how the baseline's own values were recorded, and how a moved hash is read.
        for ((name, hash) in results) println("GOLDEN $name $hash")
        val recorded = recorded()
        if (recorded.isEmpty()) {
            println("GOLDEN no golden file beside this test; the values above are the baseline's")
            return
        }
        assertEquals(recorded.keys, results.keys, "the recorded pages and the pages this test cleans")
        for ((name, hash) in results) assertEquals(recorded[name], hash, "the clean layer of $name changed")
    }

    /** A page with nothing to clean comes out pixel for pixel as it went in. */
    @Test fun aPageWithNothingToCleanIsUntouched() {
        val original = page()
        val out = cleaner.clean(original, emptyList(), emptyList())
        assertTrue(out.argb.contentEquals(original.argb), "nothing to clean changed the page")
    }
}
