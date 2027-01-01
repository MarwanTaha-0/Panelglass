package com.smnexstudio.panelglass.feature.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.LayoutDirection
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
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.model.BrushStroke
import com.smnexstudio.panelglass.core.model.Bubble
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.core.model.TextRegion
import com.smnexstudio.panelglass.core.model.TranslateConfig
import com.smnexstudio.panelglass.core.pipeline.TranslationPipeline
import com.smnexstudio.panelglass.core.render.CleanTiming
import com.smnexstudio.panelglass.core.render.StudioRenderer
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import com.smnexstudio.panelglass.feature.studio.export.RenderedPageComposer
import com.smnexstudio.panelglass.feature.studio.translate.BitmapPageLoader
import com.smnexstudio.panelglass.feature.studio.translate.LoadedPage
import com.smnexstudio.panelglass.feature.studio.translate.PageLoader
import com.smnexstudio.panelglass.feature.studio.translate.StudioStages
import com.smnexstudio.panelglass.feature.studio.translate.StudioTranslator
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The unit's screen with the export's own picture on it.
 *
 * The other captures of this screen draw the crop by hand, so they say what the layout looks like and nothing about
 * where the line lands. This one composes both pages through `RenderedPageComposer` - the export's own path, the same
 * strip on each page's edge - crops the unit out of what it wrote, and draws the screen with that. What it shows is the
 * picture the app would show him.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h900dp-xxhdpi")
class SeamReviewRenderedScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb
    private lateinit var repo: StudioRepository
    private lateinit var settings: SettingsRepository
    private lateinit var root: File

    /** The band the two pages were cut at: the narrower page's width, and the rows the unit lives in. */
    private val bandWidth = 800
    private val bandRows = 240
    private val seamRow = 120

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        root = File(context.filesDir, "seam-review-rendered").apply { deleteRecursively(); mkdirs() }
        repo = StudioRepository(db, StudioFiles(File(root, "studio")))
        settings = SettingsRepository(PreferenceDataStoreFactory.create { File(root, "settings.preferences_pb") })
    }

    @After fun tearDown() {
        db.close()
        root.deleteRecursively()
    }

    /** A page of the given size, white with a grey line down one side, so the crop has something to be cut from. */
    private fun pageImage(w: Int, h: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(PAPER)
        canvas.drawRect(w - 30f, 0f, w.toFloat(), h.toFloat(), Paint().apply { color = 0xFF9AA0A6.toInt() })
        val out = java.io.ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        bitmap.recycle()
        return out.toByteArray()
    }

    /**
     * The unit's own band: one bubble straddling the join, so its top half is on the page above and its bottom half on
     * the page below - which is what a join cut through a bubble looks like, and what the export has to draw.
     */
    private fun bandHalves(): Pair<Bitmap, Bitmap> {
        val band = Bitmap.createBitmap(bandWidth, bandRows, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(band)
        // The paper first: a half that is transparent where the bubble is not is a half the crop shows as a hole.
        canvas.drawColor(PAPER)
        val oval = RectF(150f, 20f, 650f, 220f)
        canvas.drawOval(oval, Paint().apply { color = 0xFFFFFFFF.toInt(); style = Paint.Style.FILL })
        // A dark blue, not black: the line the renderer draws is black, and the outline must not be countable as one.
        canvas.drawOval(
            oval,
            Paint().apply { color = 0xFF1B3A6B.toInt(); style = Paint.Style.STROKE; strokeWidth = 4f },
        )
        return Bitmap.createBitmap(band, 0, 0, bandWidth, seamRow) to
            Bitmap.createBitmap(band, 0, seamRow, bandWidth, bandRows - seamRow)
    }

    /** The unit's screen with the export's own picture, in the state the unit is in. */
    @Test
    fun theUnitScreenDrawnFromTheExportersOwnPicture() = runBlocking<Unit> {
        draw(ignored = false, name = "seam-review-rendered-ar")
    }

    /**
     * The same screen for the unit he answered as not wanted, drawn the same way.
     *
     * The ignored capture was the only one drawn from the hand-made fixture: the answer and the action that takes it back
     * are on the screen, so it is drawn from the export's picture like the rest.
     */
    @Test
    fun theIgnoredUnitDrawnFromTheExportersOwnPicture() = runBlocking<Unit> {
        draw(ignored = true, name = "seam-review-rendered-ignored-ar")
    }

    private suspend fun draw(ignored: Boolean, name: String) {
        val abovePng = pageImage(940, 1733)
        val belowPng = pageImage(800, 1700)
        val (aboveRel, aboveDir) = repo.files.newPageDir()
        File(aboveDir, "original.png").writeBytes(abovePng)
        val (belowRel, belowDir) = repo.files.newPageDir()
        File(belowDir, "original.png").writeBytes(belowPng)
        val mangaId = repo.createManga(Manga(title = "M", srcLang = Lang.JA, tgtLang = Lang.AR))
        val chapterId = repo.import(
            ImportTarget.NewChapter(mangaId, Chapter(mangaId = 0, number = 1f)),
            listOf(
                StudioPage(chapterId = 0, index = 0, file = "$aboveRel/original.png", width = 940, height = 1733),
                StudioPage(chapterId = 0, index = 1, file = "$belowRel/original.png", width = 800, height = 1700),
            ),
        )
        val (above, below) = repo.pageList(chapterId)

        // The unit's two halves, where the composer looks for them: named for the unit's own id.
        val unitId = "seam-test"
        val (aboveHalf, belowHalf) = bandHalves()
        for ((role, file, half) in listOf(
            Triple(SeamLayerRole.ABOVE, above, aboveHalf),
            Triple(SeamLayerRole.BELOW, below, belowHalf),
        )) {
            val target = repo.files.file(SeamLayers.cleanPathOf(file.file, unitId, role))
            target.parentFile?.mkdirs()
            target.outputStream().use { out -> half.compress(Bitmap.CompressFormat.PNG, 100, out) }
            half.recycle()
        }
        repo.saveSeam(
            above, below,
            SeamLayer(
                id = unitId,
                // The box is the bubble's own rectangle: rows 20..220 of the band, so the crop shows the whole bubble and
                // the line is split by the join itself.
                box = listOf(150, 20, 650, 220),
                bandWidth = bandWidth, bandRows = bandRows, seamRow = seamRow, abovePageHeight = 1733,
                // A Latin original: the test renderer carries no CJK font, and what this capture is about is where the
                // line lands, not which script it came from. The app on a phone falls back to the system's own font.
                source = "What are you doing here?", target = "ماذا تفعل هنا؟", role = SeamLayerRole.ABOVE,
                fillColor = 0xFFFFFFFF.toInt(), tgt = Lang.AR.code,
                cleanFile = SeamLayers.cleanPathOf(above.file, unitId, SeamLayerRole.ABOVE),
            ),
        )

        // The ignored state is stored the way the screen's own Ignore stores it: the capture draws the row the database
        // hands back, not one made up in the test.
        val stored = repo.seamRow(above.id, unitId)
        assertNotNull("the unit is stored", stored)
        if (ignored) repo.ignoreSeam(stored!!.id)
        val unit = repo.seamRow(above.id, unitId)
        assertNotNull("the unit is still the chapter's", unit)
        val unitRow = unit ?: error("the unit is still the chapter's")
        if (ignored) assertTrue("and it is stored as not wanted", unitRow.ignored)
        val abovePage = repo.getPage(above.id)
        val belowPage = repo.getPage(below.id)
        val composer = RenderedPageComposer(repo, translator(), BitmapPageLoader(), StudioRenderer())
        // The whole-page path, on purpose: under this runtime the region decoder answers a pair of pages of different
        // widths with transparent pixels - the counters say it answered, and everything it answered with was nothing -
        // and this capture is about the picture the composer wrote, not about which decode cut it. The region path is
        // checked where it belongs, on the pages it can answer.
        val (after, before) = try {
            SeamThumbs.openRegion = { null }
            SeamPreviews.load(
                unitRow, abovePage, belowPage, Lang.AR, 1080, composer, File(root, "preview"), "above", "below",
            ) to SeamThumbs.load(unitRow, repo.files.file(above.file), repo.files.file(below.file), 1080)
        } finally {
            SeamThumbs.openRegion = { file ->
                @Suppress("DEPRECATION")
                android.graphics.BitmapRegionDecoder.newInstance(file.absolutePath, false)
            }
        }
        assertNotNull("the export's picture is drawn", after)
        assertNotNull("and the pages as they are", before)
        if (ignored) {
            // A unit he said he does not want is not built: the export draws nothing across that join - no line and not
            // the cleaned half either - so the picture is the two pages as they are, and the screen still has the row,
            // the answer and the way back.
            assertEquals("an ignored unit has no line on it", 0, after?.let { lineInk(it) } ?: -1)
            assertEquals("and nothing is drawn over the join at all", 0, after?.let { drawn(it) } ?: -1)
        } else {
            // The crop is the picture the screen shows him: it has to carry the line itself, not just a bubble.
            assertTrue("the export's picture has its line drawn on it", after != null && lineInk(after) > 0)
        }

        val state = SeamReview(
            unit = unitRow, above = abovePage, below = belowPage,
            source = "What are you doing here?", target = "ماذا تفعل هنا؟",
            before = before, after = after, composing = false, loaded = true,
        )
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(ComposeColor.White)) {
                        SeamReviewContent(state, onBack = {})
                    }
                }
            }
        }
        compose.waitForIdle()
        SeamReviewFixture.save(name, compose.activity.window.decorView)
    }

    /**
     * How many pixels of the line itself the crop holds.
     *
     * The renderer letters a unit in black, and the fixture's own bubble is drawn in a dark blue with a white fill, so a
     * black pixel is a pixel of the line and nothing else: no border is stroked (a seam unit is given a fill and no
     * width), and neither the paper nor the bubble's outline is black.
     */
    private fun lineInk(bitmap: Bitmap): Int {
        var n = 0
        for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) if (bitmap.getPixel(x, y) == Color.BLACK) n++
        return n
    }

    /** How many pixels of the crop are not the paper and not transparent: whether anything at all was drawn on it. */
    private fun drawn(bitmap: Bitmap): Int {
        var n = 0
        for (y in 0 until bitmap.height) {
            for (x in 0 until bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                if (pixel != 0 && pixel != PAPER) n++
            }
        }
        return n
    }

    private companion object {
        /** The paper the fixture's pages and halves are: what is not ink. */
        const val PAPER = 0xFFF2EDE3.toInt()

    }

    private fun translator() = StudioTranslator(repo, NoStages, BitmapPageLoader(), NoResolver, settings)

    private object NoStages : StudioStages {
        override suspend fun detect(bitmap: Bitmap, cfg: TranslateConfig): List<TextRegion> = error("not run")
        override suspend fun translate(
            bitmap: Bitmap, regions: List<TextRegion>, cfg: TranslateConfig, prior: List<com.smnexstudio.panelglass.core.model.ContextPair>, chapterId: Long?,
        ): TranslationPipeline.StudioTranslation = error("not run")
        override suspend fun read(bitmap: Bitmap, rect: IntRect, cfg: TranslateConfig, kind: RegionKind): TextRegion = error("not run")
        override fun clean(bitmap: Bitmap, bubbles: List<Bubble>, strokes: List<BrushStroke>): Bitmap = error("not run")
        override fun clean(bitmap: Bitmap, bubbles: List<Bubble>, strokes: List<BrushStroke>, timing: CleanTiming): Bitmap = error("not run")
    }

    private object NoLoader : PageLoader {
        override fun load(file: File, budgetPixels: Int): LoadedPage? = error("not run")
    }

    private object NoResolver : EngineResolver {
        override suspend fun resolveSelected(): EngineResolution = error("not run")
        override suspend fun resolve(id: EngineId): EngineResolution = error("not run")
    }
}
