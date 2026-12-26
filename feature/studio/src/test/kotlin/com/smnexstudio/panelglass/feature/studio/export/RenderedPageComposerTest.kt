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
import com.smnexstudio.panelglass.core.data.studio.StudioFiles
import com.smnexstudio.panelglass.core.engine.EngineResolution
import com.smnexstudio.panelglass.core.engine.EngineResolver
import com.smnexstudio.panelglass.core.engine.TranslationEngine
import com.smnexstudio.panelglass.core.model.BrushStroke
import com.smnexstudio.panelglass.core.model.Bubble
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.core.model.StudioStage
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
