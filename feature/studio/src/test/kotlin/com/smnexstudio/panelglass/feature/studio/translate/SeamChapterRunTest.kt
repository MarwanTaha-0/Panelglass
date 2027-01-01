package com.smnexstudio.panelglass.feature.studio.translate

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.ImportTarget
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.data.studio.SeamLayers
import com.smnexstudio.panelglass.core.data.studio.StudioFiles
import com.smnexstudio.panelglass.core.engine.EngineResolution
import com.smnexstudio.panelglass.core.engine.EngineResolver
import com.smnexstudio.panelglass.core.engine.Reading
import com.smnexstudio.panelglass.core.engine.SeamJob
import com.smnexstudio.panelglass.core.engine.TranslationEngine
import com.smnexstudio.panelglass.core.model.BrushStroke
import com.smnexstudio.panelglass.core.model.Bubble
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.ContextPair
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.RunLog
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.core.model.TextRegion
import com.smnexstudio.panelglass.core.model.TranslateConfig
import com.smnexstudio.panelglass.core.model.TranslateRequest
import com.smnexstudio.panelglass.core.model.TranslatedItem
import com.smnexstudio.panelglass.core.ocr.seam.EdgeImage
import com.smnexstudio.panelglass.core.ocr.seam.SeamTextLine
import com.smnexstudio.panelglass.core.ocr.seam.SeamTextSource
import com.smnexstudio.panelglass.feature.studio.export.RenderedPageComposer
import com.smnexstudio.panelglass.feature.studio.export.PageQuality
import com.smnexstudio.panelglass.feature.studio.export.ExportContent
import com.smnexstudio.panelglass.core.render.StudioRenderer
import java.io.ByteArrayOutputStream
import com.smnexstudio.panelglass.core.pipeline.TranslationPipeline
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The chapter pass end to end, on a page pair that really carries a line across the join.
 *
 * The other seam tests give the pass a plan it built itself; this one gives it two pages cut from a real chapter - the
 * bottom strip of page 035 and the top of 036, where a bubble's line is cut in two - and lets the scan find the boundary
 * on its own. What is pinned is the case that cost a morning: a chapter that was read before the switch was turned on has
 * no pages needing a reading, so the scan's boundaries were none of the run's and the chapter built nothing. With the
 * pages a unit joins read again, the same chapter builds its unit.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class SeamChapterRunTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb
    private lateinit var repo: StudioRepository
    private lateinit var settings: SettingsRepository
    private lateinit var root: File

    @Before fun setUp() {
        root = File(context.filesDir, "seam-run").apply { deleteRecursively(); mkdirs() }
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        repo = StudioRepository(db, StudioFiles(File(root, "studio")))
        settings = SettingsRepository(PreferenceDataStoreFactory.create { File(root, "settings.preferences_pb") })
    }

    @After fun tearDown() {
        db.close()
        root.deleteRecursively()
    }

    /** A chapter of two pages, each one a strip cut from a real chapter: the join between them is a cut line. */
    private suspend fun cutChapter(): List<StudioPage> {
        val pages = listOf("035-bottom", "036-top").mapIndexed { i, name ->
            val (rel, dir) = repo.files.newPageDir()
            val bytes = requireNotNull(javaClass.getResourceAsStream("/seam/$name.jpg")) { "missing fixture /seam/$name.jpg" }
            val file = File(dir, "original.jpg")
            bytes.use { input -> file.outputStream().use { input.copyTo(it) } }
            StudioPage(chapterId = 0, index = i, file = "$rel/original.jpg", width = 940, height = 64)
        }
        val id = repo.import(
            ImportTarget.NewManga(Manga(title = "M", srcLang = Lang.JA, tgtLang = Lang.EN), Chapter(mangaId = 0)),
            pages,
        )
        return repo.pageList(id)
    }

    /**
     * A chapter read before the switch was turned on still builds its unit when it is run again with the switch on.
     *
     * The first run is the old app: no seams, so both pages are detected, read and translated and neither gives a box up.
     * The second run is the one Marwan made this morning, and the pages it needs are read again for it - otherwise the
     * scan would find the boundary and refuse it, because a unit exists only where both of its pages give their box up.
     */
    @Test fun anAlreadyReadChapterBuildsItsUnitWhenTheSwitchIsOn() = runBlocking<Unit> {
        val pages = cutChapter()
        val host = pages[0]
        val below = pages[1]
        val stages = CutStages()
        val translator = StudioTranslator(repo, stages, Loader, WorkingResolver, settings)

        // The chapter as it was before the switch: translated, with no unit anywhere.
        translator.run(host.chapterId)
        assertTrue("the first run translated the chapter", repo.pageList(host.chapterId).all { it.stages.isNotEmpty() })
        assertTrue("and built no unit", repo.seamRows(host.id).isEmpty())

        // The same chapter again, with the batch sheet's answer on: the scan finds the boundary and the unit is built.
        RunLog.clear()
        translator.run(host.chapterId, sheetSeams = true)

        val log = RunLog.snapshot()
        assertTrue(
            "the scan ran and found the boundary: $log",
            log.any { it.contains("seam: scan on=this batch pages=2 boundaries=1 carried=1") },
        )
        assertTrue(
            "and the pages it needs were read again: $log",
            stages.detects >= 4,
        )
        assertTrue(
            "the unit is the run's: $log",
            log.any { it.contains("seam: 1 unit(s) on 2 page(s)") },
        )
        assertTrue("its row is on the page that hosts it", repo.seamRows(host.id).isNotEmpty())
        assertTrue("and its half is on the page below", repo.seamRows(below.id).isNotEmpty())
    }

    /**
     * A balloon that does not sit in the middle of a wide page is still one unit, cut at its own columns.
     *
     * The pages here are 940 wide and the balloon is 360 of those, off to the left - the shape of the chapter whose unit
     * came out as a strip. What is pinned: the canvas is cut at all, its width is the balloon's columns plus the cleaner's
     * margin either side, and each half written for the export is the crop's width and not the page's.
     */
    @Test fun anOffCentreBalloonOnAWidePageIsCutAtItsOwnColumns() = runBlocking<Unit> {
        val pages = cutChapter()
        val host = pages[0]
        val below = pages[1]
        // A 360-wide balloon at columns 100 to 460 on a 940 page: the margin is 3% of its width, 11 either side.
        // A unit with a line of its own: a unit with none is not cleaned and has no half written for the export, and the
        // crop this test measures is made by the pass that cleans it.
        val stages = CutStages(
            balloonBox = IntRect(100, 0, 460, 0), columns = 100..460,
            unitAnswer = Reading(text = "EN:これはテストの", source = "これはテストの"),
        )
        val translator = StudioTranslator(repo, stages, Loader, WorkingResolver, settings)

        // The chapter as the app reads it without the switch - the pages and their boxes stored - and then the run this
        // test is about: the boundary's verdict is asked of pages the reader has already answered for, and a fresh read
        // is a band it calls ambiguous.
        translator.run(host.chapterId)
        RunLog.clear()
        translator.run(host.chapterId, sheetSeams = true)

        val log = RunLog.snapshot()
        assertTrue(
            "the unit's crop was cut from a canvas of its own columns: $log",
            log.any { it.contains("crop from canvas") },
        )
        val layer = SeamLayers(repo.files).read(host.file).single { it.target.isNotBlank() }
        assertNotNull("the unit's half is written", layer.cleanFile)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(repo.files.file(layer.cleanFile!!).path, bounds)
        // 360 columns of balloon and 11 either side, 89..471 inclusive: the canvas is 383 wide, not the page's 940.
        assertEquals("the half is the crop's width: the balloon's 360 and a margin either side", 383, bounds.outWidth)
    }

    /**
     * One chapter, one order: the pages are read, the units are planned, their lettering is read, they are translated,
     * cleaned, and only then is the page exported.
     *
     * Every stage of a unit is a different pass with a different failure to lose, and the order is what keeps each one
     * from paying for the next: a unit cleaned before its line came back is a clean on a unit nobody asked for, and a
     * line lettered before the clean is lettered over pixels the cleaner then erases. The run's own log is the record,
     * and this is the one test that reads all six stages out of it in order.
     */
    @Test fun aChapterRunsItsUnitStagesInOneOrder() = runBlocking<Unit> {
        val pages = cutChapter()
        val host = pages[0]
        // A unit the engine answered: a unit with no line is not cleaned and not drawn, and this test is about the order
        // of the stages that run for one that has one.
        val translator = StudioTranslator(
            repo, CutStages(unitAnswer = Reading(text = "EN:これはテストの", source = "これはテストの")),
            Loader, WorkingResolver, settings,
        )
        // Read as the app reads without the switch first: a fresh read leaves the boundary ambiguous and builds no unit,
        // and this test is about the order of the stages a unit that exists goes through.
        translator.run(host.chapterId)
        RunLog.clear()

        translator.run(host.chapterId, sheetSeams = true)
        val out = ByteArrayOutputStream()
        RenderedPageComposer(repo, translator, Loader, StudioRenderer())
            .write(repo.getPage(host.id)!!, Lang.EN, out, PageQuality.PNG, ExportContent.TRANSLATED)

        val log = RunLog.snapshot()
        fun at(what: String) = log.indexOfFirst { it.contains(what) }
        val read = at("seam: scan")
        val planned = at("unit(s) on")
        val lettering = at("read before translating")
        val translated = at("unit sent as")
        val cleaned = at("canvas cleaned inside")
        val exported = at("lettered with")
        val stages = listOf("read" to read, "planned" to planned, "lettering" to lettering,
            "translated" to translated, "cleaned" to cleaned, "exported" to exported)
        val missing = stages.filter { it.second < 0 }.map { it.first }
        assertTrue("every stage ran, missing $missing: $log", missing.isEmpty())
        assertTrue("the order is read, planned, lettering, translated, cleaned, exported: $stages", stages.map { it.second }.zipWithNext().all { it.first < it.second })
    }

    /** The engine, the detector and the reader, all answering as the app's own do around a real page pair. */
    private class CutStages(
        /** The box the detector reports for the balloon, at the page's own width when it is 0. */
        private val balloonBox: IntRect = IntRect(10, 0, 90, 0),
        /** The columns the line detector finds the cut line in, on both pages. */
        private val columns: IntRange = 200..700,
        /** What the engine answers for the unit: null leaves it without a line, which is a unit with nothing to draw. */
        private val unitAnswer: Reading? = null,
        /**
         * How much of each page the balloon takes, as a share of that page's own height.
         *
         * A balloon the join cut is a balloon and not the page. An element that is most of the page - over
         * the seam rule's MOST_OF_THE_PAGE, end to end - is carried on the strip band it was planned with instead of a
         * canvas of its own, so a box that was the whole page here would test that fallback on every run and never the
         * canvas these tests are about.
         */
        private val balloonShare: Float = 0.2f,
    ) : StudioStages {
        /** How many pages were detected: two runs of two pages is four, and a run that skipped the re-read is fewer. */
        var detects = 0

        /** The bitmap the last detection was on, and how many of the chapter's pages have been read so far. */
        private var lastPage: Bitmap? = null
        private var pageAt = -1

        override suspend fun detect(bitmap: Bitmap, cfg: TranslateConfig): List<TextRegion> {
            detects++
            // The balloon reaches the join on both pages and is a balloon, not the page. The chapter here is two pages
            // read in order, so the first of every pair is the one above the join: its balloon ends on its own last row,
            // and the one below starts on row 0. A box of the whole page on both sides would be an element most of the
            // page - carried on the strip band it was planned with, never on a canvas of its own - and these tests are
            // about the canvas.
            if (bitmap !== lastPage) {
                lastPage = bitmap
                pageAt++
            }
            val rows = (bitmap.height * balloonShare).toInt().coerceAtLeast(1)
            val box = if (pageAt % 2 == 0) IntRect(balloonBox.left, bitmap.height - rows, balloonBox.right, bitmap.height)
            else IntRect(balloonBox.left, 0, balloonBox.right, rows)
            // Four letters: lettering on the art is held to his ladder's four, and this region carries no balloon.
            return listOf(TextRegion(bbox = box, kind = RegionKind.ENCLOSED, text = "ごめんね"))
        }

        override suspend fun detectWithSeam(
            bitmap: Bitmap, cfg: TranslateConfig, ignore: List<IntRect>, seamBailedOut: MutableList<IntRect>?,
            seamAll: MutableList<TextRegion>?,
        ): List<TextRegion> = detect(bitmap, cfg)

        override suspend fun translate(
            bitmap: Bitmap, regions: List<TextRegion>, cfg: TranslateConfig, prior: List<ContextPair>, chapterId: Long?,
        ): TranslationPipeline.StudioTranslation =
            TranslationPipeline.StudioTranslation(regions, regions.map { "EN:" + it.text }, prior)

        override suspend fun translateWithSeam(
            bitmap: Bitmap, regions: List<TextRegion>, cfg: TranslateConfig, prior: List<ContextPair>,
            chapterId: Long?, seam: SeamJob?,
        ): TranslationPipeline.StudioTranslation {
            seam?.result?.complete(unitAnswer)
            return translate(bitmap, regions, cfg, prior, chapterId)
        }

        override suspend fun read(bitmap: Bitmap, rect: IntRect, cfg: TranslateConfig, kind: RegionKind): TextRegion =
            TextRegion(bbox = rect, kind = kind, text = "ごめんね")

        override fun clean(bitmap: Bitmap, bubbles: List<Bubble>, strokes: List<BrushStroke>) = bitmap

        /**
         * The app's own line detector, answering as it does on this pair: one line whose halves are on the two pages.
         *
         * Two boxes, one ending on the join and one starting on it, in the same columns - which is what a line cut in two
         * looks like to the reader, and what the ownership pass turns into one unit.
         */
        override fun seamTextSource(lang: Lang): SeamTextSource? = object : SeamTextSource {
            override fun lines(above: EdgeImage, below: EdgeImage): List<SeamTextLine> = listOf(
                SeamTextLine(IntRect(columns.first, 0, columns.last, above.height), "これはテストの"),
                SeamTextLine(
                    IntRect(columns.first, above.height, columns.last, above.height + below.height), "行です",
                ),
            )

            override fun missedLettering(above: EdgeImage, below: EdgeImage): List<SeamTextLine> = emptyList()
        }
    }

    /** A page decoded from its own file: the scan reads the same strips the pass does. */
    private object Loader : PageLoader {
        override fun load(file: File, budgetPixels: Int): LoadedPage? {
            val bitmap = BitmapFactory.decodeFile(file.absolutePath) ?: return null
            return LoadedPage(bitmap, 1f)
        }
    }

    /** A resolver that answers with an engine: what a chapter with a usable engine looks like to the translator. */
    private object WorkingResolver : EngineResolver {
        override suspend fun resolveSelected(): EngineResolution = error("the Studio resolves the engine it was given")
        override suspend fun resolve(id: EngineId): EngineResolution = EngineResolution.Ready(object : TranslationEngine {
            override val id = id
            override val acceptsImages = false
            override suspend fun translate(req: TranslateRequest): List<TranslatedItem> = error("not called")
        })
    }
}
