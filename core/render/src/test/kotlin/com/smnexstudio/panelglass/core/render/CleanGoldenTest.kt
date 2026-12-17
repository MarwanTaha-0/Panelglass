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
 * The clean pass's pixels, pinned, and the paths those pixels were made by.
 *
 * Each fixed page goes through the same code a batch runs and every pixel of the result is hashed; the hashes were
 * recorded from the baseline commit (`00fbcf84`, see docs/CLEAN_PERF.md) and are compared on every run. The point is the
 * speed work: an optimisation that is supposed to change no pixel has to leave every hash where it is, and one that
 * moves a hash is fixed or dropped.
 *
 * The paths matter as much as the hashes. The first nine pages turned out to reach only the balloon fill and the ray
 * fill - `mask=0` on all of them - so a green run said nothing about the flat mask at all. Each page therefore records
 * which erase paths it took, and [everyPathIsReachedBySomePage] fails if any path stops being reached, which is what a
 * fixture set going blind to a path looks like.
 *
 * With no golden file beside it the test prints the hashes and passes, which is how a new page's values are recorded;
 * with one it compares every page it holds, prints the ones it does not hold yet as NEW, and fails if a recorded page is
 * no longer cleaned.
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

    /** Dense diagonal hatching with thick black bars in it: a surround the ray fill cannot help but smear. */
    private fun hatched(): Raster {
        val r = Raster(300, 300, IntArray(300 * 300) { i ->
            val x = i % 300
            val y = i / 300
            val v = if ((x + y) % 6 < 3) 40 else 210
            Raster.rgb(v, v, v)
        })
        for (y in 120 until 190) for (x in 100 until 200) if ((x / 6 + y / 6) % 2 == 0) r.set(x, y, black)
        return r
    }

    private val textBox = IntRect(100, 105, 200, 195)

    /**
     * A flat white panel on the hatching with black bars on it: free text whose surround is bright and even, which is the
     * one thing that sends the eraser down the halo path instead of the ray fill. The panel is wide enough that the ring
     * the halo test measures - the glyphs grown by the outline reach and then by the halo's own reach - lies inside it and
     * is pure paper, so the test is not a near miss on a threshold.
     */
    private fun panelled(): Raster {
        val r = hatched()
        for (y in 25 until 85) for (x in 85 until 215) r.set(x, y, white)
        var x = 100
        while (x < 196) { for (y in 45 until 65) for (k in 0 until 4) r.set(x + k, y, black); x += 12 }
        return r
    }

    /** The region of the page drawn on dense hatching: its own box, no balloon around it. */
    private val hatchedRegion = TextRegion(
        bbox = IntRect(100, 120, 200, 190), kind = RegionKind.FREE, text = "テスト",
        bgColor = Raster.rgb(210, 210, 210), fgColor = black,
        lines = listOf(TextLine(IntRect(100, 120, 200, 190), "テスト", fontSizePx = 30f)),
    )
    private val region = TextRegion(
        bbox = textBox, kind = RegionKind.ENCLOSED, text = "テスト", container = IntRect(60, 60, 240, 240),
        bgColor = white, fgColor = black, lines = listOf(TextLine(textBox, "テスト", fontSizePx = 30f)),
    )

    /** The same, on the panelled page: free text on flat paper, which is what the halo test looks for. */
    private val panelledRegion = TextRegion(
        bbox = IntRect(100, 45, 196, 65), kind = RegionKind.FREE, text = "テスト",
        bgColor = white, fgColor = black,
        lines = listOf(TextLine(IntRect(100, 45, 196, 65), "テスト", fontSizePx = 30f)),
    )

    private fun rect(l: Float, t: Float, r: Float, b: Float) = listOf(Pt(l, t), Pt(r, t), Pt(r, b), Pt(l, b))

    /**
     * One bubble. [regionOverride] is only for the pages added after the baseline: every page that was already there
     * keeps exactly the region it had, because its hash was recorded from it.
     */
    private fun bubble(
        poly: List<Pt> = rect(70f, 70f, 230f, 230f),
        ignored: Boolean = false,
        kind: RegionKind = RegionKind.ENCLOSED,
        sfx: SfxEdit? = null,
        translated: String = "Test",
        regionOverride: TextRegion? = null,
    ) = Bubble(
        id = 1, pageId = 1, order = 0, kind = kind, polygon = poly, sourceText = "テスト", translatedText = translated,
        region = regionOverride ?: region.copy(kind = kind), ignored = ignored, sfx = sfx,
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
        // Free text over the hatching itself: the ray fill.
        val art = Page(
            "free-art", page(), listOf(bubble(kind = RegionKind.FREE, poly = rect(20f, 20f, 80f, 50f))), emptyList(),
        )
        // Free text over dense hatching: the ray fill smears, the eraser refuses, and the flat mask goes down.
        val mask = Page(
            "mask-hatch", hatched(), listOf(bubble(kind = RegionKind.FREE, poly = rect(100f, 120f, 200f, 190f), regionOverride = hatchedRegion)), emptyList(),
        )
        // Free text on a flat white panel: the halo fill, which no other page reaches.
        val halo = Page(
            "halo-panel", panelled(), listOf(bubble(kind = RegionKind.FREE, poly = rect(100f, 45f, 196f, 65f), regionOverride = panelledRegion)), emptyList(),
        )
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
        // Only a restore: the page's original has to stay readable, so the pass works on a copy and builds a second
        // bitmap - the branch the other pages do not take.
        val restoreOnly = Page(
            "stroke-restore-only", page(), emptyList(),
            listOf(BrushStroke(BrushMode.RESTORE, 10f, listOf(Pt(110f, 130f), Pt(110f, 170f)))),
        )
        // Only a clean stroke on the art outside the balloon.
        val cleanOnly = Page(
            "stroke-clean-only", page(), emptyList(),
            listOf(BrushStroke(BrushMode.CLEAN, 14f, listOf(Pt(25f, 270f), Pt(35f, 270f)))),
        )
        val empty = Page("no-bubbles", page(), emptyList(), emptyList())
        return listOf(flat, half, free, art, mask, halo, sfx, dismissed, tiny, strokes, restoreOnly, cleanOnly, empty)
    }

    /** The clean layer of one page, hashed: the size and every pixel, so nothing about the result is left out. */
    private fun hash(r: Raster): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update("${r.width}x${r.height}:".toByteArray())
        for (y in 0 until r.height) for (x in 0 until r.width) {
            val v = r[x, y]
            md.update(byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte()))
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun file(name: String) = java.io.File("src/test/resources/$name")

    /** "name value" per line, blank lines and # comments ignored; the value is everything after the first space. */
    private fun read(name: String): Map<String, String> =
        file(name).takeIf { it.isFile }?.readLines().orEmpty()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .associate { line -> line.substringBefore(' ') to line.substringAfter(' ') }

    private fun paths(t: CleanTiming) =
        "fill=${t.fill} inpaint=${t.inpaint} halo=${t.halo} mask=${t.mask} " +
            "strokeClean=${t.strokeClean} strokeRestore=${t.strokeRestore}"

    @Test fun everyPageHashesToTheRecordedValue() {
        val recorded = read("clean-golden.txt")
        val results = pages().associate { page ->
            val timing = CleanTiming()
            val hash = hash(cleaner.clean(page.raster, page.bubbles, page.strokes, timing))
            // Printed on every run: this is how a page's own values are recorded, and how a moved hash is read.
            println("GOLDEN ${page.name} $hash")
            println("PATHS ${page.name} ${paths(timing)}")
            page.name to hash
        }
        for ((name, hash) in results) {
            val want = recorded[name]
            if (want == null) println("NEW $name $hash") else assertEquals(want, hash, "the clean layer of $name changed")
        }
        val gone = recorded.keys - results.keys
        assertTrue(gone.isEmpty(), "recorded pages that are no longer cleaned: $gone")
    }

    /**
     * Every erase path and both stroke kinds are reached by some page.
     *
     * This is the check that would have caught the first fixture set: it reached the balloon fill and the ray fill only,
     * so the flat mask and the halo had no coverage at all while the hashes stayed green. The stroke counts come from the
     * cleaner itself rather than from the fixtures, because a page that carries a stroke and a page that applies one are
     * not the same thing.
     */
    @Test fun everyPathIsReachedBySomePage() {
        val totals = CleanTiming()
        for (page in pages()) {
            val t = CleanTiming()
            cleaner.clean(page.raster, page.bubbles, page.strokes, t)
            totals.fill += t.fill
            totals.inpaint += t.inpaint
            totals.halo += t.halo
            totals.mask += t.mask
            totals.strokeClean += t.strokeClean
            totals.strokeRestore += t.strokeRestore
        }
        val reached = buildMap {
            put("fill", totals.fill)
            put("inpaint", totals.inpaint)
            put("halo", totals.halo)
            put("mask", totals.mask)
            put("strokeClean", totals.strokeClean)
            put("strokeRestore", totals.strokeRestore)
        }
        println("PATHS total ${reached.entries.joinToString(" ") { "${it.key}=${it.value}" }}")
        val unreached = reached.filterValues { it == 0 }.keys
        assertTrue(unreached.isEmpty(), "no page reaches these erase paths: $unreached")
        assertTrue(pages().any { p -> p.strokes.any { it.mode == BrushMode.CLEAN } }, "no page has a Clean stroke")
        assertTrue(pages().any { p -> p.strokes.any { it.mode == BrushMode.RESTORE } }, "no page has a Restore stroke")
    }

    /** The recorded path counts, once they exist, so a page cannot quietly stop taking the path it was added for. */
    @Test fun everyPageTakesTheRecordedPaths() {
        val recorded = read("clean-paths.txt")
        if (recorded.isEmpty()) {
            println("PATHS no paths file beside this test; the counts above are the baseline's")
            return
        }
        // A page with no line is a page whose path nobody recorded: the file has to keep up with the fixtures.
        val missing = pages().map { it.name } - recorded.keys
        assertTrue(missing.isEmpty(), "pages with no recorded paths in clean-paths.txt: $missing")
        for (page in pages()) {
            val t = CleanTiming()
            cleaner.clean(page.raster, page.bubbles, page.strokes, t)
            assertEquals(recorded[page.name], paths(t), "the erase paths of ${page.name} changed")
        }
    }

    /** A page with nothing to clean comes out pixel for pixel as it went in. */
    @Test fun aPageWithNothingToCleanIsUntouched() {
        val original = page()
        val out = cleaner.clean(original, emptyList(), emptyList())
        assertTrue(out.argb.contentEquals(original.argb), "nothing to clean changed the page")
    }
}
