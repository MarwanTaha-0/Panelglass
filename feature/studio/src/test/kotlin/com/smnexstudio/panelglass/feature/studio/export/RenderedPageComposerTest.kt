package com.smnexstudio.panelglass.feature.studio.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.ImportTarget
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.data.studio.SeamLayer
import com.smnexstudio.panelglass.core.data.studio.SeamLayerRole
import com.smnexstudio.panelglass.core.data.studio.SeamLayers
import com.smnexstudio.panelglass.core.data.studio.StudioFiles
import com.smnexstudio.panelglass.core.engine.EngineResolution
import com.smnexstudio.panelglass.core.engine.EngineResolver
import com.smnexstudio.panelglass.core.engine.TranslationEngine
import com.smnexstudio.panelglass.core.model.BrushStroke
import com.smnexstudio.panelglass.core.model.Bubble
import com.smnexstudio.panelglass.core.model.BubbleStyle
import com.smnexstudio.panelglass.core.model.RunLog
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.Pt
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.core.model.StudioStage
import com.smnexstudio.panelglass.core.model.TextLine
import com.smnexstudio.panelglass.core.model.TextRegion
import com.smnexstudio.panelglass.core.model.TranslateConfig
import com.smnexstudio.panelglass.core.pipeline.TranslationPipeline
import com.smnexstudio.panelglass.core.render.StudioRenderer
import com.smnexstudio.panelglass.feature.studio.translate.BitmapPageLoader
import com.smnexstudio.panelglass.feature.studio.translate.LoadedPage
import com.smnexstudio.panelglass.feature.studio.translate.PageLoader
import com.smnexstudio.panelglass.feature.studio.translate.StudioStages
import com.smnexstudio.panelglass.feature.studio.translate.StudioTranslator
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * The page a save writes, for a page longer than the pixel budget.
 *
 * A page over the budget is analysed at half size (a quarter of the pixels) and its clean layer is stored at that size.
 * The export used to write that layer as it was, so a long page came out at half its resolution: the art, the
 * lettering and the line work all at half size, in the file the user keeps. The Studio's output is now at the page's
 * own size, composed in bands so the memory stays the same.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RenderedPageComposerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb
    private lateinit var repo: StudioRepository
    private lateinit var settings: SettingsRepository
    private lateinit var root: File

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        root = File(context.filesDir, "composer-test").apply { deleteRecursively(); mkdirs() }
        repo = StudioRepository(db, StudioFiles(File(root, "studio")))
        settings = SettingsRepository(PreferenceDataStoreFactory.create { File(root, "settings.preferences_pb") })
    }

    @After fun tearDown() {
        db.close()
        root.deleteRecursively()
    }

    private fun png(w: Int, h: Int): ByteArray {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawColor(Color.GRAY)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }

    /** A page whose original is [w]×[h] and whose clean layer was stored at [cleanScale] of that, as the budget does. */
    private suspend fun page(w: Int, h: Int, cleanScale: Float = 0.5f): StudioPage {
        val (rel, dir) = repo.files.newPageDir()
        File(dir, "original.png").writeBytes(png(w, h))
        val mangaId = repo.createManga(Manga(title = "M", srcLang = Lang.JA, tgtLang = Lang.EN))
        val chapterId = repo.import(
            ImportTarget.NewChapter(mangaId, Chapter(mangaId = 0, number = 1f)),
            listOf(StudioPage(chapterId = 0, index = 0, file = "$rel/original.png", width = w, height = h)),
        )
        val page = repo.pageList(chapterId).single()
        val clean = repo.files.file(StudioFiles.layer(page.file, StudioFiles.CLEAN))
        clean.writeBytes(png((w * cleanScale).toInt(), (h * cleanScale).toInt()))
        repo.markCleanIfSfxUnchanged(page.id, emptySet())
        return repo.getPage(page.id)!!
    }

    private fun translator() = StudioTranslator(repo, NoStages, BitmapPageLoader(), NoResolver, settings)

    private fun composer() = RenderedPageComposer(repo, translator(), BitmapPageLoader(), StudioRenderer())

    private fun sizeOf(bytes: ByteArray): Pair<Int, Int> {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        return bounds.outWidth to bounds.outHeight
    }

    @Test fun aLongPagesFileIsWrittenAtThePagesOwnSize() = runBlocking<Unit> {
        val page = page(w = 1200, h = 2400, cleanScale = 0.5f)
        val out = ByteArrayOutputStream()
        composer().write(page, Lang.EN, out, PageQuality.PNG, ExportContent.TRANSLATED)
        assertEquals("the file is the page's own size", 1200 to 2400, sizeOf(out.toByteArray()))
    }

    @Test fun aPageAlreadyInsideTheBudgetIsWrittenAsItIs() = runBlocking<Unit> {
        val page = page(w = 600, h = 800, cleanScale = 1f)
        val out = ByteArrayOutputStream()
        composer().write(page, Lang.EN, out, PageQuality.PNG, ExportContent.TRANSLATED)
        assertEquals(600 to 800, sizeOf(out.toByteArray()))
    }

    /**
     * The unit a page carries is drawn on it, and drawing it does not move the page.
     *
     * The strip is the page's own edge, so the two halves of a line cut by the join land on the two pages that own
     * them, at the page's own pixels: a page written whole and a page written band by band take the same strip and
     * come out the same size they would have without it. A unit translated into another language is not this export's
     * line and changes nothing.
     */
    @Test fun aUnitIsDrawnWithoutMovingThePage() = runBlocking<Unit> {
        for (scale in listOf(1f, 0.5f)) {
            val (page, below) = pair(w = 1200, h = 2400, cleanScale = scale)
            val plain = written(page)
            // A stored line is a row and two files: the export draws what the app knows about, not what a directory holds.
            repo.saveSeam(page, below, unit(Lang.EN))
            val withUnit = written(page)
            assertEquals("at $scale the page keeps its own size", 1200 to 2400, sizeOf(withUnit))
            assertFalse("at $scale the unit is on the page", plain.contentEquals(withUnit))
            // The page above the join draws the rows up to the seam at its bottom edge: the art under the strip is not
            // the art of a page without one.
            val before = BitmapFactory.decodeByteArray(plain, 0, plain.size)
            val after = BitmapFactory.decodeByteArray(withUnit, 0, withUnit.size)
            var changed = 0
            for (y in 2400 - 120 until 2400) for (x in 100 until 400) {
                if (before.getPixel(x, y) != after.getPixel(x, y)) changed++
            }
            assertTrue("at $scale the strip covers the unit's box ($changed pixels)", changed > 1000)
            before.recycle()
            after.recycle()
        }
    }

    /**
     * A cleaned half is drawn at the column it was cut from, not at the unit's own column.
     *
     * The split gives a half as wide as the band, so the column it was cut at is the band's own zero. Drawn at the unit's
     * column instead it is shifted right by that column - the half's left edge lands in the middle of the element and its
     * right edge is clipped at the page's edge. The half here is black with a red strip at its own first ten columns: if
     * the export draws it where it belongs, the page's first ten columns are red and the unit's columns are not.
     */
    @Test fun aCleanedHalfIsDrawnAtTheColumnItWasCutFrom() = runBlocking<Unit> {
        val (page, below) = pair(w = 600, h = 800)
        val layer = unit(Lang.EN).copy(
            box = listOf(100, 0, 400, 120), bandWidth = 600, bandRows = 120, seamRow = 120, abovePageHeight = 800,
            cleanFile = SeamLayers.cleanPathOf(page.file, "seam-test", SeamLayerRole.ABOVE),
        )
        // The half itself: 600 x 120, black, with red on its own first ten columns.
        val half = Bitmap.createBitmap(600, 120, Bitmap.Config.ARGB_8888)
        half.eraseColor(0xFF000000.toInt())
        for (y in 0 until 120) for (x in 0 until 10) half.setPixel(x, y, 0xFFFF0000.toInt())
        val target = repo.files.file(layer.cleanFile!!)
        target.parentFile?.mkdirs()
        target.outputStream().use { out -> half.compress(Bitmap.CompressFormat.PNG, 100, out) }
        half.recycle()

        repo.saveSeam(page, below, layer)
        val bytes = written(page)
        val image = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        val row = 800 - 60
        assertEquals("the half's own first column is the page's first column", 0xFFFF0000.toInt(), image.getPixel(0, row))
        assertNotEquals(
            "and it is not shifted to the unit's column",
            0xFFFF0000.toInt(), image.getPixel(100, row),
        )
        image.recycle()
    }

    /**
     * A cropped unit comes back at the size it was cut and where it was cut, not scaled and not shifted.
     *
     * The crop is a balloon's own columns in the page's space, and a balloon is rarely the page's middle. Read as the
     * band's own columns, the half was shifted right by the column it was cut at and its far end clipped; placed as a
     * centred band, the whole thing landed somewhere else again. The half here is 382 x 40 - black, red on its first ten
     * columns, blue on its last - and the crop is the page's columns 100 to 482: after the export the red is at 100..109
     * and the blue at 481, in forty rows at the page's bottom edge. Any scale or shift moves one of them.
     */
    @Test fun aCroppedHalfComesBackWhereItWasCutAndAtItsOwnSize() = runBlocking<Unit> {
        val (page, below) = pair(w = 940, h = 800)
        val half = Bitmap.createBitmap(382, 40, Bitmap.Config.ARGB_8888)
        half.eraseColor(0xFF000000.toInt())
        for (y in 0 until 40) {
            for (x in 0 until 10) half.setPixel(x, y, 0xFFFF0000.toInt())
            half.setPixel(381, y, 0xFF0000FF.toInt())
        }
        val target = repo.files.file(SeamLayers.cleanPathOf(page.file, "seam-test", SeamLayerRole.ABOVE))
        target.parentFile?.mkdirs()
        target.outputStream().use { out -> half.compress(Bitmap.CompressFormat.PNG, 100, out) }
        half.recycle()
        repo.saveSeam(
            page, below,
            unit(Lang.EN).copy(
                box = listOf(100, 0, 482, 40), bandWidth = 382, bandRows = 40, seamRow = 40, abovePageHeight = 800,
                crop = listOf(100, 0, 482, 40), balloon = listOf(110, 470),
                cleanFile = SeamLayers.cleanPathOf(page.file, "seam-test", SeamLayerRole.ABOVE),
            ),
        )

        val bytes = written(page)
        val image = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        val top = 800 - 40
        assertEquals("the crop's first column is the page's column 100", 0xFFFF0000.toInt(), image.getPixel(100, top + 10))
        assertEquals("and its tenth is 109, at the crop's own width", 0xFFFF0000.toInt(), image.getPixel(109, top + 10))
        assertNotEquals("nothing of the half is drawn left of the crop", 0xFFFF0000.toInt(), image.getPixel(99, top + 10))
        assertNotEquals("and none of it is shifted right", 0xFFFF0000.toInt(), image.getPixel(110, top + 10))
        assertEquals(
            "the half's last column lands at 481, not clipped at the band's edge", 0xFF0000FF.toInt(),
            image.getPixel(481, top + 10),
        )
        assertNotEquals("and not past the crop", 0xFF0000FF.toInt(), image.getPixel(482, top + 10))
        // The rows are the crop's own: forty of them on the page's bottom edge, none of it above.
        assertEquals("the half's first row is the page's row 760", 0xFFFF0000.toInt(), image.getPixel(100, 760))
        assertNotEquals("and nothing of it above that", 0xFFFF0000.toInt(), image.getPixel(100, 759))
        image.recycle()
    }

    /**
     * A crop whose margin was clipped at the page's edge comes back at the edge, with nothing of it off the page.
     *
     * The margin the crop keeps around the balloon is clipped to the page, so a balloon against the edge is cut at column
     * zero - and zero is where its half belongs, at the half's own width.
     */
    @Test fun aCropClippedAtThePageEdgeIsDrawnAtItsOwnColumn() = runBlocking<Unit> {
        val (page, below) = pair(w = 940, h = 800)
        val half = Bitmap.createBitmap(200, 40, Bitmap.Config.ARGB_8888)
        half.eraseColor(0xFF000000.toInt())
        for (y in 0 until 40) {
            for (x in 0 until 10) half.setPixel(x, y, 0xFFFF0000.toInt())
            half.setPixel(199, y, 0xFF0000FF.toInt())
        }
        val target = repo.files.file(SeamLayers.cleanPathOf(page.file, "seam-test", SeamLayerRole.ABOVE))
        target.parentFile?.mkdirs()
        target.outputStream().use { out -> half.compress(Bitmap.CompressFormat.PNG, 100, out) }
        half.recycle()
        repo.saveSeam(
            page, below,
            unit(Lang.EN).copy(
                box = listOf(0, 0, 200, 40), bandWidth = 200, bandRows = 40, seamRow = 40, abovePageHeight = 800,
                crop = listOf(0, 0, 200, 40), balloon = listOf(10, 190),
                cleanFile = SeamLayers.cleanPathOf(page.file, "seam-test", SeamLayerRole.ABOVE),
            ),
        )

        val bytes = written(page)
        val image = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        val top = 800 - 40
        assertEquals("the half starts at the page's own first column", 0xFFFF0000.toInt(), image.getPixel(0, top + 10))
        assertEquals("and ends at 199, its own width", 0xFF0000FF.toInt(), image.getPixel(199, top + 10))
        assertNotEquals("nothing of it is pushed off the edge", 0xFF0000FF.toInt(), image.getPixel(200, top + 10))
        image.recycle()
    }

    /**
     * (7a) The unit's line is fitted to the balloon, the way a page's own line is, not to the box around it.
     *
     * A page's lettering is measured against the cleaned art, so the line stays inside the oval; the unit's was measured
     * with no art at all, so its box was the whole polygon. Two measurements here, both on pixels: the ink the export
     * draws never leaves the oval, and the same bubble measured with no art gives a wider box than the one measured from
     * the balloon - which is the old behaviour, and the reason the export's own box had to change.
     */
    @Test fun aUnitsLineIsFittedToItsBalloonAndNotItsBox() = runBlocking<Unit> {
        val (page, below) = pair(w = 940, h = 800)
        val half = Bitmap.createBitmap(382, 40, Bitmap.Config.ARGB_8888)
        for (y in 0 until 40) for (x in 0 until 382) {
            val dx = (x - 191f) / 170f
            val dy = (y - 20f) / 16f
            half.setPixel(x, y, if (dx * dx + dy * dy <= 1f) 0xFFFFFFFF.toInt() else 0xFF808080.toInt())
        }
        val target = repo.files.file(SeamLayers.cleanPathOf(page.file, "seam-test", SeamLayerRole.ABOVE))
        target.parentFile?.mkdirs()
        target.outputStream().use { out -> half.compress(Bitmap.CompressFormat.PNG, 100, out) }
        repo.saveSeam(
            page, below,
            unit(Lang.EN).copy(
                box = listOf(100, 0, 482, 40), bandWidth = 382, bandRows = 40, seamRow = 40, abovePageHeight = 800,
                crop = listOf(100, 0, 482, 40), balloon = listOf(104, 478),
                // A white balloon, so the line on it is dark and "ink" is a pixel this test can name.
                fillColor = 0xFFFFFFFF.toInt(),
                source = "THIS LINE FILLS THE BALLOON",
                target = "THIS LINE FILLS THE BALLOON",
                cleanFile = SeamLayers.cleanPathOf(page.file, "seam-test", SeamLayerRole.ABOVE),
            ),
        )

        val bytes = written(page)
        val image = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        val top = 800 - 40
        fun ink(x: Int, y: Int): Boolean {
            val c = image.getPixel(x, y)
            val luma = (((c shr 16) and 0xFF) * 299 + ((c shr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
            return luma < 100
        }
        var first = Int.MAX_VALUE
        var last = Int.MIN_VALUE
        var inked = 0
        for (y in top until 800) for (x in 100 until 482) if (ink(x, y)) { inked++; if (x < first) first = x; if (x > last) last = x }
        image.recycle()
        // The oval's own columns on a middle row are 121..461: ink outside them is ink in the polygon's corner.
        assertTrue("the line is lettered ($inked ink pixels)", inked > 40)
        assertTrue("and it does not reach the box's own left corner: ink starts at $first", first > 120)
        assertTrue("nor its right one: ink ends at $last", last < 462)

        // And the measurement itself: the same bubble, the balloon's own pixels against no art at all. The old path had
        // no art, and its box is wider than the balloon - which is what put ink in the corners.
        val renderer = StudioRenderer()
        val bubble = Bubble(
            pageId = page.id, order = 0, kind = RegionKind.ENCLOSED,
            polygon = listOf(Pt(104f, 0f), Pt(478f, 0f), Pt(478f, 40f), Pt(104f, 40f)),
            sourceText = "THIS LINE FILLS THE BALLOON", translatedText = "THIS LINE FILLS THE BALLOON",
            region = TextRegion(
                bbox = IntRect(104, 0, 478, 40), kind = RegionKind.ENCLOSED, text = "THIS LINE FILLS THE BALLOON",
                lines = listOf(TextLine(IntRect(104, 0, 478, 40), "THIS LINE FILLS THE BALLOON", fontSizePx = 40f)),
            ),
            style = BubbleStyle(minPx = 940 * 0.025f),
        )
        val fromTheBalloon = renderer.textBox(bubble, half, 1f)
        val fromTheBox = renderer.textBox(bubble, null, 1f)
        assertNotNull("the balloon gives a text box", fromTheBalloon)
        // With no art the renderer has the polygon and nothing else, so its box is the polygon's or none at all; either
        // way it is not the balloon's, and that is the difference the export had to stop making.
        val wider = fromTheBox == null || fromTheBox.width > fromTheBalloon!!.width
        assertTrue(
            "the box with no art is wider than the balloon's: ${fromTheBox?.width} against ${fromTheBalloon!!.width}",
            wider,
        )
    }

    /** The columns the unit's ink covers, and how much of it there is, on the page an export wrote. */
    private fun inkColumns(bytes: ByteArray, top: Int, bottom: Int, left: Int, right: Int): Triple<Int, Int, Int> {
        val image = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        var first = Int.MAX_VALUE
        var last = Int.MIN_VALUE
        var count = 0
        for (y in top until bottom) for (x in left until right) {
            val c = image.getPixel(x, y)
            val luma = (((c shr 16) and 0xFF) * 299 + ((c shr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
            if (luma < 100) { count++; if (x < first) first = x; if (x > last) last = x }
        }
        image.recycle()
        return Triple(first, last, count)
    }

    /**
     * (7b) The unit's line is lettered with the kind its bubble had, not as free text.
     *
     * The renderer fits a line to the balloon's own paper only for an enclosed bubble; free text and a caption are fitted
     * to the box they are given. The unit was always free, so an enclosed unit was lettered into its rectangle. The same
     * layer, lettered once as the balloon it is and once as a caption, comes out with the caption's ink reaching the
     * box's corners and the balloon's not.
     */
    @Test fun aUnitsLineIsLetteredWithTheKindItsBubbleHad() = runBlocking<Unit> {
        val (page, below) = pair(w = 940, h = 800)
        val half = Bitmap.createBitmap(382, 40, Bitmap.Config.ARGB_8888)
        for (y in 0 until 40) for (x in 0 until 382) {
            val dx = (x - 191f) / 170f
            val dy = (y - 20f) / 16f
            half.setPixel(x, y, if (dx * dx + dy * dy <= 1f) 0xFFFFFFFF.toInt() else 0xFF808080.toInt())
        }
        val target = repo.files.file(SeamLayers.cleanPathOf(page.file, "seam-test", SeamLayerRole.ABOVE))
        target.parentFile?.mkdirs()
        target.outputStream().use { out -> half.compress(Bitmap.CompressFormat.PNG, 100, out) }
        half.recycle()
        val layer = unit(Lang.EN).copy(
            box = listOf(100, 0, 482, 40), bandWidth = 382, bandRows = 40, seamRow = 40, abovePageHeight = 800,
            crop = listOf(100, 0, 482, 40), balloon = listOf(104, 478),
            fillColor = 0xFFFFFFFF.toInt(),
            source = "THIS LINE FILLS THE BALLOON", target = "THIS LINE FILLS THE BALLOON",
            cleanFile = SeamLayers.cleanPathOf(page.file, "seam-test", SeamLayerRole.ABOVE),
        )
        repo.saveSeam(page, below, layer.copy(kind = "ENCLOSED"))
        val balloon = inkColumns(written(page), 760, 800, 100, 482)
        repo.saveSeam(page, below, layer.copy(kind = "CAPTION"))
        val caption = inkColumns(written(page), 760, 800, 100, 482)

        assertTrue("the balloon's line is lettered (${balloon.third} ink pixels)", balloon.third > 40)
        assertTrue("and it stays inside the oval: ink starts at ${balloon.first}", balloon.first > 120)
        assertTrue("a caption's line reaches the box's own corner: ink starts at ${caption.first}", caption.first <= 120)
    }

    /**
     * (7c) The unit's line uses the style the page's own bubble still carries, and the floor only when there is none.
     *
     * A unit's upper half was a bubble on its page, and the page's stored bubble keeps its style - the font, the colour,
     * the size. Lettered with the floor instead, a line the reader had coloured came out in the export's default. The
     * bubble here has red lettering: the unit is red while the bubble is there, and not red once it is gone.
     */
    @Test fun aUnitsLineUsesTheStyleStoredOnItsPage() = runBlocking<Unit> {
        val (page, below) = pair(w = 940, h = 800)
        val half = Bitmap.createBitmap(382, 40, Bitmap.Config.ARGB_8888)
        for (y in 0 until 40) for (x in 0 until 382) {
            val dx = (x - 191f) / 170f
            val dy = (y - 20f) / 16f
            half.setPixel(x, y, if (dx * dx + dy * dy <= 1f) 0xFFFFFFFF.toInt() else 0xFF808080.toInt())
        }
        val target = repo.files.file(SeamLayers.cleanPathOf(page.file, "seam-test", SeamLayerRole.ABOVE))
        target.parentFile?.mkdirs()
        target.outputStream().use { out -> half.compress(Bitmap.CompressFormat.PNG, 100, out) }
        half.recycle()
        repo.saveSeam(
            page, below,
            unit(Lang.EN).copy(
                box = listOf(100, 0, 482, 40), bandWidth = 382, bandRows = 40, seamRow = 40, abovePageHeight = 800,
                crop = listOf(100, 0, 482, 40), balloon = listOf(104, 478),
                fillColor = 0xFFFFFFFF.toInt(),
                source = "A LINE HERE", target = "A LINE HERE",
                cleanFile = SeamLayers.cleanPathOf(page.file, "seam-test", SeamLayerRole.ABOVE),
            ),
        )
        fun red(bytes: ByteArray): Int {
            val image = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            var count = 0
            for (y in 760 until 800) for (x in 100 until 482) {
                val c = image.getPixel(x, y)
                if (((c shr 16) and 0xFF) > 180 && ((c shr 8) and 0xFF) < 80 && (c and 0xFF) < 80) count++
            }
            image.recycle()
            return count
        }
        val withoutABubble = red(written(page))

        // The page's own bubble, with red lettering and a box over the unit's balloon: its style is what the unit draws with.
        repo.addBubble(
            Bubble(
                pageId = page.id, order = 0, kind = RegionKind.ENCLOSED,
                polygon = listOf(Pt(120f, 2f), Pt(460f, 2f), Pt(460f, 38f), Pt(120f, 38f)),
                sourceText = "A LINE HERE", translatedText = "A LINE HERE",
                region = TextRegion(
                    bbox = IntRect(120, 2, 460, 38), kind = RegionKind.ENCLOSED, text = "A LINE HERE",
                    lines = listOf(TextLine(IntRect(120, 2, 460, 38), "A LINE HERE", fontSizePx = 20f)),
                ),
                style = BubbleStyle(textColor = 0xFFFF0000.toInt()),
            ),
        )
        val withABubble = red(written(page))

        assertEquals("with no bubble of the page's, the unit draws with the floor: no red", 0, withoutABubble)
        assertTrue("with the page's bubble, the unit draws in its red ($withABubble pixels)", withABubble > 20)
    }

    /** A line translated into another language is not the line this export asked for, so the page goes out as it is. */
    @Test fun aUnitForAnotherLanguageIsNotDrawn() = runBlocking<Unit> {
        val (page, below) = pair(w = 600, h = 800)
        val plain = written(page)
        repo.saveSeam(page, below, unit(Lang.AR))
        val exported = written(page)
        assertTrue("the page is the page it would have been", plain.contentEquals(exported))
    }

    /**
     * Two pages of different widths: each half is drawn at the column the band was cut at on that page.
     *
     * The band is the narrower page's columns and it is centred in the wider one, so band column 0 is page column
     * (pageW - bandWidth)/2 - 70 on a 940 page joined to an 800 one, and 0 on the 800 page itself. Drawn at the band's
     * own zero on both, the wider page's half lands 70 columns left of where it was cut and the line no longer meets
     * itself at the join. The half here is black with a red strip at its own first ten columns, and the box sits at band
     * columns 300..500: the red is at 70..79 on the 940 page and at 0..9 on the 800 one.
     */
    @Test fun eachHalfIsDrawnAtTheColumnTheBandWasCutAt() = runBlocking<Unit> {
        val above = page(w = 940, h = 1733, cleanScale = 1f)
        val below = page(w = 800, h = 1700, cleanScale = 1f)
        // The two pages the unit joins, as the plan saw them: 940 above, 800 below, so the band is 800 wide.
        // The two halves first: a layer only points at a half that is really there, which is what saveSeam checks - and
        // a half is named for the unit's own id, so a path built with another name is a file no layer points at.
        val id = unit(Lang.EN).id
        for (role in listOf(SeamLayerRole.ABOVE, SeamLayerRole.BELOW)) {
            val half = Bitmap.createBitmap(800, 120, Bitmap.Config.ARGB_8888)
            half.eraseColor(0xFF000000.toInt())
            for (y in 0 until 120) for (x in 0 until 10) half.setPixel(x, y, 0xFFFF0000.toInt())
            val file = if (role == SeamLayerRole.ABOVE) above else below
            val target = repo.files.file(SeamLayers.cleanPathOf(file.file, id, role))
            target.parentFile?.mkdirs()
            target.outputStream().use { out -> half.compress(Bitmap.CompressFormat.PNG, 100, out) }
            half.recycle()
        }
        // One unit across both halves: 120 rows above the join and 120 below it, so each page draws one.
        repo.saveSeam(
            above, below,
            unit(Lang.EN).copy(
                box = listOf(300, 0, 500, 120), bandWidth = 800, bandRows = 240, seamRow = 120,
                abovePageHeight = 1733,
                cleanFile = SeamLayers.cleanPathOf(above.file, id, SeamLayerRole.ABOVE),
            ),
        )

        val bytes = written(above)
        val image = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        val row = 1733 - 60
        assertEquals(
            "the half's first column is 70 columns into a 940 page", 0xFFFF0000.toInt(), image.getPixel(70, row),
        )
        assertNotEquals(
            "and not at the band's own zero, where it would be 70 columns left of the cut",
            0xFFFF0000.toInt(), image.getPixel(0, row),
        )
        image.recycle()

        // The narrower page is the band: its half starts at its own first column, with nothing to shift.
        val under = written(below)
        val underImage = BitmapFactory.decodeByteArray(under, 0, under.size)
        assertEquals(
            "and the 800 page draws it at its own first column", 0xFFFF0000.toInt(), underImage.getPixel(0, 60),
        )
        underImage.recycle()
    }

    /**
     * A layer file with no row behind it is not a unit, and it is not drawn.
     *
     * A file can outlive its row: the partner page deleted, the row pruned, the unit accepted. Drawn anyway, the page
     * carried a line the app knew nothing about - not in the export's record, not in the unfinished list, and with
     * nothing to press to answer or remove it.
     */
    @Test fun aLayerWithNoRowIsNotDrawn() = runBlocking<Unit> {
        val (page, _) = pair(w = 600, h = 800)
        val plain = written(page)
        SeamLayers(repo.files).write(page.file, unit(Lang.EN))
        assertTrue("a file is not a unit", plain.contentEquals(written(page)))
    }

    /** An accepted unit is answered: the page goes out without the line drawn across its join. */
    @Test fun anAcceptedUnitIsNotDrawn() = runBlocking<Unit> {
        val (page, below) = pair(w = 600, h = 800)
        val plain = written(page)
        repo.saveSeam(page, below, unit(Lang.EN))
        repo.acceptSeam(repo.seamRows(page.id).single().id)
        assertTrue("an accepted unit is not this export's line", plain.contentEquals(written(page)))
    }

    /** A chapter of two pages, both inside the pixel budget, each with a clean layer at its own size. */
    private suspend fun pair(w: Int, h: Int, cleanScale: Float = 1f): Pair<StudioPage, StudioPage> {
        val pages = (0..1).map { n ->
            val (rel, dir) = repo.files.newPageDir()
            File(dir, "original.png").writeBytes(png(w, h))
            StudioPage(chapterId = 0, index = n, file = "$rel/original.png", width = w, height = h)
        }
        val mangaId = repo.createManga(Manga(title = "M", srcLang = Lang.JA, tgtLang = Lang.EN))
        val chapterId = repo.import(
            ImportTarget.NewChapter(mangaId, Chapter(mangaId = 0, number = 1f)), pages,
        )
        val (above, below) = repo.pageList(chapterId)
        listOf(above, below).forEach { page ->
            repo.files.file(StudioFiles.layer(page.file, StudioFiles.CLEAN))
                .writeBytes(png((w * cleanScale).toInt(), (h * cleanScale).toInt()))
            repo.markCleanIfSfxUnchanged(page.id, emptySet())
        }
        return repo.getPage(above.id)!! to repo.getPage(below.id)!!
    }

    private suspend fun written(page: StudioPage): ByteArray {
        val out = ByteArrayOutputStream()
        composer().write(page, Lang.EN, out, PageQuality.PNG, ExportContent.TRANSLATED)
        return out.toByteArray()
    }

    private fun bitmapOf(bytes: ByteArray): Bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)

    /**
     * The line is set once over the join and cut, not lettered again into each page's half.
     *
     * A line crossing a join is one line: the page above carries its top rows and the page below its bottom rows, and
     * both come out of the same layout - the same glyphs, cut at the same row. Fitted into each half instead, each page
     * was given a whole line of its own, squeezed into four rows on one page and six on the other, which is the broken
     * line this work exists to remove. Every pixel of the reference layout has to land on the page that owns its row.
     */
    @Test fun theLineIsSetOnceOverTheJoinAndCutAtIt() = runBlocking<Unit> {
        val (above, below) = pair(w = 600, h = 800)
        val layer = unit(Lang.EN).copy(
            box = listOf(100, 100, 400, 140), bandWidth = 600, bandRows = 200, seamRow = 120,
            // The lines the reader found, which is what the export letters a unit by: the reference below is the same
            // line at the same size, so the two are one layout and not two that happen to look alike.
            lines = listOf(TextLine(IntRect(100, 100, 400, 140), "テスト", fontSizePx = 40f)),
        )
        repo.saveSeam(above, below, layer)

        val aboveOut = bitmapOf(written(above))
        val belowOut = bitmapOf(written(below))
        // The same line, lettered once over the whole band: what both pages' rows must come out of.
        val band = Bitmap.createBitmap(600, 200, Bitmap.Config.ARGB_8888)
        StudioRenderer().draw(
            Canvas(band),
            listOf(
                Bubble(
                    pageId = above.id, order = 0, kind = RegionKind.FREE,
                    polygon = listOf(Pt(100f, 100f), Pt(400f, 100f), Pt(400f, 140f), Pt(100f, 140f)),
                    sourceText = layer.source, translatedText = layer.target,
                    // The composer letters the unit by the lines it carries and the page's floor as its minimum; the
                    // reference has to be the same line at the same size or it compares two different layouts.
                    region = TextRegion(
                        bbox = IntRect(100, 100, 400, 140), kind = RegionKind.FREE, text = layer.source,
                        lines = listOf(TextLine(IntRect(100, 100, 400, 140), layer.source, fontSizePx = 40f)),
                    ),
                    style = BubbleStyle(fillColor = layer.fillColor, minPx = 600 * 0.025f),
                ),
            ),
            Lang.EN, 1f, art = null,
        )

        var checked = 0
        for (y in 0 until 200) {
            // The rows above the seam belong to the page above, at its bottom edge; the rest to the page below, at its top.
            val page = if (y < 120) aboveOut else belowOut
            val pageY = if (y < 120) 800 - 120 + y else y - 120
            for (x in 0 until 600) {
                val want = band.getPixel(x, y)
                if (Color.alpha(want) != 255) continue
                assertEquals("band row $y, column $x is on the page that owns it", want, page.getPixel(x, pageY))
                checked++
            }
        }
        assertTrue("the line has ink to compare ($checked pixels)", checked > 1000)
        band.recycle()
        aboveOut.recycle()
        belowOut.recycle()
    }

    /**
     * A unit whose pass kept its shape and style is drawn from them, and a unit written before that says so.
     *
     * The export used to rebuild the unit's shape as the four corners of its box and take the style of whichever bubble
     * of the page still covered it, so a line fitted into a traced oval was fitted into a rectangle. The pass keeps both
     * now; a layer written before it keeps today's path, and which of the two ran is one line in the run's log - a page
     * lettered from a rectangle is never a page nobody can explain.
     */
    @Test fun aUnitIsDrawnFromTheShapeItsPassKeptOrSaysItIsALegacyLayer() = runBlocking<Unit> {
        val (above, below) = pair(w = 600, h = 800)
        val shape = listOf(Pt(120f, 110f), Pt(380f, 110f), Pt(380f, 130f), Pt(120f, 130f))
        val kept = unit(Lang.EN).copy(polygon = shape, style = BubbleStyle(minPx = 10f))
        repo.saveSeam(above, below, kept)
        RunLog.clear()
        written(above)
        assertTrue(
            "the unit is drawn from the shape and style its pass kept: ${RunLog.snapshot().takeLast(4)}",
            RunLog.snapshot().any { it.contains("unit ${kept.id} on page ${above.index} drawn from the shape") },
        )

        // The same unit, written before the pass kept either: today's path, and the line that names it.
        val legacy = kept.copy(polygon = null, style = null)
        repo.saveSeam(above, below, legacy)
        RunLog.clear()
        written(above)
        assertTrue(
            "a legacy layer says which style it took: ${RunLog.snapshot().takeLast(4)}",
            RunLog.snapshot().any { it.contains("unit ${legacy.id}: legacy layer, ") },
        )
    }

    /**
     * The line is set over both cleaned halves, not over the one that happens to be beside the page.
     *
     * A unit's cleaned balloon comes in two halves, one beside each page. A page that draws from its own half alone
     * hands the fit half a balloon: the fit finds the paper it can see, treats it as the whole shape, and the whole line
     * lands inside that half - so both pages print the same line in full. That is the defect the seam pass exists to
     * remove, and it came back the moment a cleaned half was drawn.
     *
     * What is pinned here is the mechanism: the export draws the two halves the layer names together, and only a layer
     * written before it named them falls back to its own half and says so. Which pixels that produces is the device
     * test's question, and a picture of it is not something this harness can be trusted to draw.
     */
    @Test fun aUnitIsDrawnFromBothOfItsCleanedHalves() = runBlocking<Unit> {
        val (above, below) = pair(w = 600, h = 800)
        val id = "seam-test"
        fun half(w: Int, h: Int, path: String) {
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            Canvas(bmp).drawColor(Color.WHITE)
            repo.files.file(path).outputStream().use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 100, out) }
            bmp.recycle()
        }
        val aboveHalf = SeamLayers.cleanPathOf(above.file, id, SeamLayerRole.ABOVE)
        val belowHalf = SeamLayers.cleanPathOf(below.file, id, SeamLayerRole.BELOW)
        half(600, 120, aboveHalf)
        half(600, 80, belowHalf)
        val layer = unit(Lang.EN).copy(
            id = id, box = listOf(100, 100, 400, 140), bandWidth = 600, bandRows = 200, seamRow = 120,
            cleanFile = aboveHalf, aboveHalf = aboveHalf, belowHalf = belowHalf,
            lines = listOf(TextLine(IntRect(100, 100, 400, 140), "テスト", fontSizePx = 40f)),
        )
        repo.saveSeam(above, below, layer)

        RunLog.clear()
        written(above)
        assertFalse(
            "both halves are drawn, not only the one beside the page: ${RunLog.snapshot().takeLast(4)}",
            RunLog.snapshot().any { it.contains("half of its cleaned balloon on disk") },
        )

        // A layer written before the halves were named together draws the same two halves: both files sit beside the two
        // pages, and only the field naming them is missing. Read by the path they are stored at, the line is set once
        // over the whole balloon - the same pixels the named layer produced, which is what an export of a chapter
        // translated by 0.10.4 needs in order not to print its join twice.
        val named = written(above)
        repo.saveSeam(above, below, layer.copy(aboveHalf = null, belowHalf = null))
        RunLog.clear()
        val derived = written(above)
        assertTrue(
            "an unnamed pair is drawn from the two halves on disk, byte for byte as a named one",
            named.contentEquals(derived),
        )

        // A layer that names one half and has the other beside its page draws both - the half it names and the path the
        // pass stores the other at. Read all-or-nothing it drew the named one alone, and one half is the whole line
        // lettered inside half a balloon, once per page.
        repo.saveSeam(above, below, layer.copy(belowHalf = null))
        RunLog.clear()
        val oneNamed = written(above)
        assertTrue(
            "one named half and the other on disk draws the same two halves: ${RunLog.snapshot().takeLast(4)}",
            named.contentEquals(oneNamed),
        )

        // One half on disk is all a build that wrote a single half left behind: the page draws what there is, and the run
        // says how much that was rather than drawing half a balloon in silence.
        repo.files.file(belowHalf).delete()
        repo.saveSeam(above, below, layer.copy(aboveHalf = null, belowHalf = null))
        RunLog.clear()
        written(above)
        assertTrue(
            "one half on disk is said: ${RunLog.snapshot().takeLast(4)}",
            RunLog.snapshot().any { it.contains("has 1 half of its cleaned balloon on disk") },
        )
    }

    /**
     * The line reaches both pages of the join: ink on the page above and ink on the page below.
     *
     * A unit is one line set once over the whole balloon and cut at the join, so each page carries its own part of it.
     * The test beside this one pins the mechanism - both halves drawn, and no fallback to a single one - and this one
     * says the ink is on both sides of the cut, which a page showing half a line would not have.
     */
    @Test fun theLineReachesBothPagesOfTheJoin() = runBlocking<Unit> {
        val (above, below) = pair(w = 600, h = 800)
        val id = "seam-test"
        fun half(path: String, rows: Int) {
            val bmp = Bitmap.createBitmap(600, rows, Bitmap.Config.ARGB_8888)
            Canvas(bmp).drawColor(Color.WHITE)
            repo.files.file(path).outputStream().use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 100, out) }
            bmp.recycle()
        }
        val aboveHalf = SeamLayers.cleanPathOf(above.file, id, SeamLayerRole.ABOVE)
        val belowHalf = SeamLayers.cleanPathOf(below.file, id, SeamLayerRole.BELOW)
        half(aboveHalf, 120)
        half(belowHalf, 80)
        repo.saveSeam(
            above, below,
            unit(Lang.EN).copy(
                id = id, box = listOf(100, 100, 400, 140), bandWidth = 600, bandRows = 200, seamRow = 120,
                fillColor = 0xFFFFFFFF.toInt(),
                cleanFile = aboveHalf, aboveHalf = aboveHalf, belowHalf = belowHalf,
                lines = listOf(TextLine(IntRect(100, 100, 400, 140), "テスト", fontSizePx = 40f)),
            ),
        )

        // The band's rows up to the seam are drawn at the bottom edge of the page above, and the rest at the top edge of
        // the page below: one line, its two ends on the two pages.
        val topInk = inkRows(bitmapOf(written(above)), 800 - 120, 800, 0, 600)
        val bottomInk = inkRows(bitmapOf(written(below)), 0, 80, 0, 600)
        assertTrue("the page above carries the line's top ($topInk rows)", topInk > 0)
        assertTrue("and the page below carries the rest ($bottomInk rows)", bottomInk > 0)
    }

    /**
     * A layer kept before the style check existed does not letter the join white on white.
     *
     * 0.10.4 stored whatever style the page's bubble had. On a white balloon with white lettering set on it - the case he
     * reported as an invisible line on the same run as the doubled one - the export drew the unit in that style, because a
     * stored style was preferred over every other answer. The stored style is dropped when its ink does not read on the
     * paper under it, the page's own bubble answers instead, and the page goes out with ink that reads.
     */
    @Test fun aStoredStyleThatDoesNotReadOnItsFillIsDropped() = runBlocking<Unit> {
        val (above, below) = pair(w = 600, h = 800)
        val white = 0xFFFFFFFF.toInt()
        val shape = listOf(Pt(120f, 100f), Pt(380f, 100f), Pt(380f, 140f), Pt(120f, 140f))
        repo.saveSeam(
            above, below,
            unit(Lang.EN).copy(
                box = listOf(100, 100, 400, 140), bandWidth = 600, bandRows = 200, seamRow = 120,
                fillColor = white, polygon = shape, style = BubbleStyle(textColor = white, minPx = 10f),
                lines = listOf(TextLine(IntRect(100, 100, 400, 140), "テスト", fontSizePx = 40f)),
            ),
        )
        RunLog.clear()
        val image = bitmapOf(written(above))
        assertTrue(
            "the stored style is named as one that does not read: ${RunLog.snapshot().takeLast(4)}",
            RunLog.snapshot().any { it.contains("its stored style does not read on its fill") },
        )
        // The unit's box is band rows 100..140, and the page above draws band rows up to the seam at row 120 of its own
        // bottom edge: the line lands in its last 120 rows. It has to be there in ink the paper can be read against.
        var ink = 0
        for (y in 800 - 120 until 800) {
            for (x in 100 until 400) {
                val px = image.getPixel(x, y)
                if (Color.alpha(px) > 0 && Color.red(px) < 120 && Color.green(px) < 120 && Color.blue(px) < 120) ink++
            }
        }
        assertTrue("the line is drawn in ink that reads on its paper ($ink dark pixels)", ink > 40)
    }

    /**
     * A unit is drawn at a size the page can be read at, not at a quarter of its shortest side.
     *
     * A unit carries no detector region, so the size comes from its lettering: the fit's floor is a share of the page's
     * width (2.5%, 23 px on a 940 px page) and its cap a multiple of the source lettering's height. A wide, flat
     * lettering box - 26 rows of a 307-row band - used to be read as a 6 px glyph, and the line came out at 10 px.
     */
    @Test fun aUnitIsDrawnAtAReadableSize() = runBlocking<Unit> {
        val (page, below) = pair(w = 940, h = 1200)
        repo.saveSeam(
            page, below,
            unit(Lang.EN).copy(
                box = listOf(300, 0, 660, 26), bandWidth = 940, bandRows = 307, seamRow = 307, abovePageHeight = 1200,
                fillColor = 0xFFFFFFFF.toInt(),
            ),
        )
        val image = bitmapOf(written(page))
        var top = -1
        var bottom = -1
        for (y in 1200 - 307 until 1200) {
            var row = false
            for (x in 300 until 660) if (Color.red(image.getPixel(x, y)) < 100) row = true
            if (row) { if (top < 0) top = y; bottom = y }
        }
        assertTrue("the unit has ink on the page", top >= 0)
        val drawn = bottom - top + 1
        assertTrue("the line is drawn at a readable size (${drawn}px tall)", drawn >= 14)
        assertTrue("and not at the whole balloon's height (${drawn}px tall)", drawn <= 60)
        // The floor may not push the line out of the balloon or onto the join: the page's bottom row is the join for
        // the page above it, and a line reaching it would be cut there.
        assertTrue("the line is inside the balloon's rows", top > 1200 - 307 && bottom < 1199)
        for (y in 1200 - 307 until 1200) for (x in 0 until 940) {
            if (x in 300 until 660) continue
            assertNotEquals("the line stays in the balloon's columns ($x, $y)", 0, Color.red(image.getPixel(x, y)))
        }
        image.recycle()
    }

    /**
     * A unit is lettered exactly as a page bubble of the same balloon is: one number, one ceiling, one line.
     *
     * His instruction tonight was that a unit is treated as a page, precisely. The reader's lines are what a page bubble
     * is lettered from - the size is the average of their heights - so the unit carries those same lines, and the size
     * falls out of the same average. Here the same three-line balloon is lettered twice: once as the page's own bubble,
     * once as a seam unit. The ink each draws has to be the same height.
     *
     * Before this the unit carried one line built from its box, and the box of a three-line balloon is three lines tall:
     * the glyph became 110, the renderer's ceiling 110 x 1.4 clamped to 140, and a short Arabic line came out most of
     * the balloon tall against the 42 a page bubble of the same lettering gets.
     */
    @Test fun aUnitIsLetteredExactlyAsAPageBubbleOfTheSameBalloonIs() = runBlocking<Unit> {
        // The balloon's own lettering, three lines of 30 px, in the 534 x 110 box the join cut on his page 28.
        val lines = listOf(
            TextLine(IntRect(340, 8, 840, 38), "これはテストの", fontSizePx = 30f),
            TextLine(IntRect(340, 44, 840, 74), "行です", fontSizePx = 30f),
            TextLine(IntRect(340, 80, 840, 110), "とても", fontSizePx = 30f),
        )

        // (1) The balloon as the page's own bubble, at the top of its page.
        val (bubblePage, _) = pair(w = 940, h = 1200)
        repo.addBubble(
            Bubble(
                pageId = bubblePage.id, order = 0, kind = RegionKind.ENCLOSED,
                polygon = listOf(Pt(325f, 0f), Pt(859f, 0f), Pt(859f, 110f), Pt(325f, 110f)),
                sourceText = "これはテストの行です", translatedText = "أهلاً",
                region = TextRegion(
                    bbox = IntRect(325, 0, 859, 110), kind = RegionKind.ENCLOSED, text = "これはテストの行です",
                    lines = lines,
                ),
                style = BubbleStyle(),
            ),
        )
        // Both halves are exported into Arabic, so the two are drawn with the same typeface and the same text.
        val bubbleOut = ByteArrayOutputStream()
        composer().write(bubblePage, Lang.AR, bubbleOut, PageQuality.PNG, ExportContent.TRANSLATED)
        val bubbleInk = inkRows(bitmapOf(bubbleOut.toByteArray()), from = 0, to = 120, left = 325, right = 859)

        // (2) The same balloon as a seam unit, in the band at the bottom of its page.
        val (page, below) = pair(w = 940, h = 1200)
        repo.saveSeam(
            page, below,
            unit(Lang.AR).copy(
                box = listOf(325, 0, 859, 110), bandWidth = 940, bandRows = 414, seamRow = 414, abovePageHeight = 1200,
                balloon = listOf(325, 859), crop = listOf(325, 0, 859, 414),
                // A white balloon, so the line on it is dark and "ink" is a pixel this test can name.
                fillColor = 0xFFFFFFFF.toInt(),
                lines = lines,
                source = "これはテストの行です", target = "أهلاً",
            ),
        )
        val out = ByteArrayOutputStream()
        composer().write(page, Lang.AR, out, PageQuality.PNG, ExportContent.TRANSLATED)
        val unitInk = inkRows(bitmapOf(out.toByteArray()), from = 1200 - 414, to = 1200, left = 325, right = 859)

        assertTrue("the page's bubble has ink ($bubbleInk rows)", bubbleInk > 0)
        assertTrue("and so does the unit ($unitInk rows)", unitInk > 0)
        assertTrue(
            "the unit is lettered at the size the page's bubble is ($unitInk against $bubbleInk rows)",
            kotlin.math.abs(unitInk - bubbleInk) <= 2,
        )
        // The ceiling both of them are held to: a 30 px glyph is capped at 42, and a short line's ink stays under it.
        assertTrue("and neither outgrows the ceiling ($unitInk rows)", unitInk <= 60)
    }

    /** The rows of dark pixels inside one box of a written page: the height the lettering actually drew at. */
    private fun inkRows(image: Bitmap, from: Int, to: Int, left: Int, right: Int): Int {
        var top = -1
        var bottom = -1
        for (y in from until to) {
            var row = false
            for (x in left until right) if (Color.red(image.getPixel(x, y)) < 100) row = true
            if (row) { if (top < 0) top = y; bottom = y }
        }
        val rows = if (top < 0) 0 else bottom - top + 1
        image.recycle()
        return rows
    }

    /**
     * A unit whose half was cleaned gets no fill: the cleaner's own pixels are the balloon.
     *
     * The fill is a flat rectangle over the unit's box, and on a page whose balloon is dark it is the white box the
     * export used to lay over the art. A cleaned half already covers the balloon with its own pixels, so the fill is
     * only for a unit that has none.
     */
    @Test fun aCleanedUnitDrawsNoFlatFill() = runBlocking<Unit> {
        val (page, below) = pair(w = 600, h = 800)
        val layer = unit(Lang.EN).copy(
            box = listOf(100, 0, 400, 120), bandWidth = 600, bandRows = 120, seamRow = 120, abovePageHeight = 800,
            fillColor = 0xFF203040.toInt(),
            cleanFile = SeamLayers.cleanPathOf(page.file, "seam-test", SeamLayerRole.ABOVE),
        )
        val half = Bitmap.createBitmap(600, 120, Bitmap.Config.ARGB_8888)
        half.eraseColor(0xFF808080.toInt())
        val target = repo.files.file(layer.cleanFile!!)
        target.parentFile?.mkdirs()
        target.outputStream().use { out -> half.compress(Bitmap.CompressFormat.PNG, 100, out) }
        half.recycle()

        repo.saveSeam(page, below, layer)
        val image = bitmapOf(written(page))
        // A column inside the unit's box and clear of the line, which is set in the middle of it.
        assertEquals(
            "the balloon is the cleaner's pixels, not a flat fill",
            0xFF808080.toInt(), image.getPixel(105, 800 - 60),
        )
        // The dark fill colour is the balloon the line is read against, so the ink on it is light.
        var ink = 0
        for (y in 800 - 120 until 800) for (x in 100 until 400) {
            if (minOf(Color.red(image.getPixel(x, y)), Color.green(image.getPixel(x, y)), Color.blue(image.getPixel(x, y))) > 200) ink++
        }
        assertTrue("and the line is still drawn over it ($ink pixels)", ink > 50)
        image.recycle()
    }

    /**
     * A unit's cleaned half is drawn at its crop's own column, not at the band's zero.
     *
     * The canvas is the balloon's own box now, not the page's full width: a half drawn at column zero would be shifted
     * left by the crop's column and the balloon would land on the wrong pixels of the page. Its columns are also the box
     * the line is lettered in, so the line sits in the balloon rather than in the source lettering's rows.
     */
    @Test fun aCroppedHalfIsDrawnAtItsCropsColumn() = runBlocking<Unit> {
        val (page, below) = pair(w = 600, h = 800)
        val layer = unit(Lang.EN).copy(
            box = listOf(100, 0, 400, 120), bandWidth = 600, bandRows = 120, seamRow = 120, abovePageHeight = 800,
            fillColor = 0,
            crop = listOf(200, 0, 500, 120),
            cleanFile = SeamLayers.cleanPathOf(page.file, "seam-test", SeamLayerRole.ABOVE),
        )
        val half = Bitmap.createBitmap(300, 120, Bitmap.Config.ARGB_8888)
        half.eraseColor(0xFFFFFFFF.toInt())
        val target = repo.files.file(layer.cleanFile!!)
        target.parentFile?.mkdirs()
        target.outputStream().use { out -> half.compress(Bitmap.CompressFormat.PNG, 100, out) }
        half.recycle()

        repo.saveSeam(page, below, layer)
        val image = bitmapOf(written(page))
        // A row inside the strip and clear of the line, which is set in the middle of the balloon.
        val row = 800 - 110
        assertEquals("the half starts at the crop's column", 0xFFFFFFFF.toInt(), image.getPixel(200, row))
        assertEquals("and not one column before it", 0xFF888888.toInt(), image.getPixel(199, row))
        assertEquals("and it ends where the crop ends", 0xFF888888.toInt(), image.getPixel(500, row))
        image.recycle()
    }

    /**
     * A unit on a dark balloon is lettered in ink that reads against it.
     *
     * The unit's region used to be built with the default white background, so the renderer asked for black ink on the
     * dark balloon as well - a line nobody could see. The region now carries the balloon's own colour.
     */
    @Test fun aDarkBalloonGetsLightInk() = runBlocking<Unit> {
        val (page, below) = pair(w = 600, h = 800)
        val dark = 0xFF383C6B.toInt()
        val layer = unit(Lang.EN).copy(
            box = listOf(100, 0, 400, 120), bandWidth = 600, bandRows = 120, seamRow = 120, abovePageHeight = 800,
            fillColor = dark,
            cleanFile = SeamLayers.cleanPathOf(page.file, "seam-test", SeamLayerRole.ABOVE),
        )
        val half = Bitmap.createBitmap(600, 120, Bitmap.Config.ARGB_8888)
        half.eraseColor(dark)
        val target = repo.files.file(layer.cleanFile!!)
        target.parentFile?.mkdirs()
        target.outputStream().use { out -> half.compress(Bitmap.CompressFormat.PNG, 100, out) }
        half.recycle()

        repo.saveSeam(page, below, layer)
        val image = bitmapOf(written(page))
        var light = 0
        var black = 0
        for (y in 800 - 120 until 800) for (x in 100 until 400) {
            val p = image.getPixel(x, y)
            if (minOf(Color.red(p), Color.green(p), Color.blue(p)) > 200) light++
            if (maxOf(Color.red(p), Color.green(p), Color.blue(p)) < 30) black++
        }
        assertTrue("the line is light on a dark balloon ($light pixels)", light > 50)
        assertEquals("and no black ink was drawn on it", 0, black)
        image.recycle()
    }

    /**
     * A unit whose source lettering is tiny is still drawn at the readable floor, not at the cap its own size allows.
     *
     * The cap keeps a short word from filling a huge balloon, but a source of ten rows capped the line below the floor
     * - the one case the floor exists for. The floor now wins.
     */
    @Test fun aTinySourceLetteringStillGetsTheReadableFloor() = runBlocking<Unit> {
        val (page, below) = pair(w = 940, h = 1200)
        repo.saveSeam(
            page, below,
            unit(Lang.EN).copy(
                box = listOf(300, 0, 660, 10), bandWidth = 940, bandRows = 307, seamRow = 307, abovePageHeight = 1200,
                fillColor = 0xFFFFFFFF.toInt(),
            ),
        )
        val image = bitmapOf(written(page))
        var top = -1
        var bottom = -1
        for (y in 1200 - 307 until 1200) {
            var row = false
            for (x in 300 until 660) if (Color.red(image.getPixel(x, y)) < 100) row = true
            if (row) { if (top < 0) top = y; bottom = y }
        }
        assertTrue("the unit has ink on the page", top >= 0)
        val drawn = bottom - top + 1
        assertTrue("the line is drawn at the floor and not at its own source size (${drawn}px tall)", drawn >= 14)
        image.recycle()
    }

    /**
     * A unit with no line leaves the page as it was: no strip, and no emptied balloon where the lettering was.
     *
     * A unit the engine skipped by its own rules - a "?!" balloon is two marks and no letters - has a row but no
     * translation. Drawing its cleaned half would cover the balloon with pixels that have nothing in them.
     */
    @Test fun aUnitWithNoLineLeavesThePageAsItWas() = runBlocking<Unit> {
        val (page, below) = pair(w = 600, h = 800)
        val plain = written(page)
        repo.saveSeam(page, below, unit(Lang.EN).copy(target = ""))
        assertTrue("the page is the page it would have been", plain.contentEquals(written(page)))
    }

    /**
     * A unit as the reader stores it: the rows up to the seam, at the page's bottom edge, with its line inside them.
     *
     * The band is 1200 wide and 200 rows; the seam sits at row 120, so the page above draws those 120 rows and the
     * unit's line - band rows 100..140 - falls inside them, clipped at the seam.
     */
    private fun unit(tgt: Lang) = SeamLayer(
        id = "seam-test",
        box = listOf(100, 100, 400, 140),
        bandWidth = 1200,
        bandRows = 200,
        seamRow = 120,
        abovePageHeight = 2400,
        source = "テスト",
        target = "A LINE",
        role = SeamLayerRole.ABOVE,
        fillColor = 0xFF203040.toInt(),
        tgt = tgt.code,
    )

    /**
     * A band is a few megabytes whatever the page's width: the page's own size is written without ever holding it.
     *
     * The budget exists so a long page does not take the phone down with it; writing the file at full size must not
     * undo that. A band is about a megapixel of ARGB.
     */
    @Test fun aBandIsAFewMegabytesWhateverThePageWidth() {
        val composer = composer()
        for (w in listOf(400, 1200, 2400, 4000)) {
            val bytes = composer.bandHeight(w) * w * 4
            assertTrue("a band of a $w-wide page is ${bytes / 1024 / 1024} MB", bytes <= 4 * 1024 * 1024)
            assertTrue("and it is a whole number of MCU rows", composer.bandHeight(w) % 8 == 0)
        }
    }

    /**
     * The estimate follows the file that will be written, not the reduced clean layer.
     *
     * A page over the budget keeps a clean layer at half size. The export writes the page's own size, so an estimate
     * taken from the reduced file is a quarter of the truth, and the free-space check would pass on it.
     */
    @Test fun theEstimateOfALongPageIsTheSizeOfTheFileItWrites() = runBlocking<Unit> {
        val page = page(w = 1200, h = 2400, cleanScale = 0.5f)
        val estimated = composer().estimateBytes(page, PageQuality.PNG)
        assertTrue("the estimate is at the page's own pixels ($estimated)", estimated >= 1200L * 2400L)
    }

    /** The reader's own ceiling, which A5 does not touch: a page is still never decoded above it. */
    @Test fun theReadersDecodeCeilingIsUnchanged() {
        assertEquals("the reader's ceiling", 24_000_000L, BitmapPageLoader.MAX_PIXELS)
    }

    /** Nothing in this test detects, translates or resolves an engine: the composer's own work is what is measured. */
    private object NoStages : StudioStages {
        override suspend fun detect(bitmap: Bitmap, cfg: TranslateConfig) = error("no detection in this test")
        override suspend fun translate(
            bitmap: Bitmap, regions: List<TextRegion>, cfg: TranslateConfig, prior: List<com.smnexstudio.panelglass.core.model.ContextPair>, chapterId: Long?,
        ): TranslationPipeline.StudioTranslation = error("no translation in this test")
        override suspend fun read(bitmap: Bitmap, rect: IntRect, cfg: TranslateConfig, kind: RegionKind) = error("no read in this test")
        override fun clean(bitmap: Bitmap, bubbles: List<Bubble>, strokes: List<BrushStroke>) = bitmap
    }

    private object NoResolver : EngineResolver {
        override suspend fun resolveSelected(): EngineResolution = error("no engine in this test")
        override suspend fun resolve(id: EngineId): EngineResolution = error("no engine in this test")
    }
}
