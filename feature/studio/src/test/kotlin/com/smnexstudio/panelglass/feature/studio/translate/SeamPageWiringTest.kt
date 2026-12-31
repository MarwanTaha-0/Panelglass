package com.smnexstudio.panelglass.feature.studio.translate

import android.content.Context
import android.graphics.Bitmap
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
import com.smnexstudio.panelglass.core.model.Pt
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.core.model.StudioStage
import com.smnexstudio.panelglass.core.model.TextRegion
import com.smnexstudio.panelglass.core.model.TranslateConfig
import com.smnexstudio.panelglass.core.ocr.seam.SeamBandGeometry
import com.smnexstudio.panelglass.core.ocr.seam.SeamChapterPlan
import com.smnexstudio.panelglass.core.ocr.seam.SeamPage
import com.smnexstudio.panelglass.core.ocr.seam.SeamPageWork
import com.smnexstudio.panelglass.core.ocr.seam.SeamUnit
import com.smnexstudio.panelglass.core.ocr.seam.SeamUnitSource
import com.smnexstudio.panelglass.core.pipeline.TranslationPipeline
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * What a page carrying a seam unit asks the engine for, and what it does when the answer never comes.
 *
 * The unit rides inside the page's own call, so a page costs nothing extra for carrying one. Two cases are the wiring
 * this pins: a unit already stored beside the page is not asked for again (a retry of a page is a retry of the page's
 * own work), and a page the cache answered sends no item at all - the unit is then sent alone rather than left out of
 * the chapter. A page whose unit still has no line is read again without the box it gave up, so the line is translated
 * as an ordinary page line instead of staying in the source language.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SeamPageWiringTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb
    private lateinit var repo: StudioRepository
    private lateinit var settings: SettingsRepository
    private lateinit var root: File

    @Before fun setUp() {
        root = File(context.filesDir, "seam-wiring").apply { deleteRecursively(); mkdirs() }
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        repo = StudioRepository(db, StudioFiles(File(root, "studio")))
        settings = SettingsRepository(PreferenceDataStoreFactory.create { File(root, "settings.preferences_pb") })
    }

    @After fun tearDown() {
        db.close()
        root.deleteRecursively()
    }

    private suspend fun chapter(): List<StudioPage> {
        val pages = (1..2).map { n ->
            val (rel, dir) = repo.files.newPageDir()
            File(dir, "original.png").writeText("p$n")
            StudioPage(chapterId = 0, index = n - 1, file = "$rel/original.png", width = 200, height = 300)
        }
        val id = repo.import(ImportTarget.NewManga(Manga(title = "M", srcLang = Lang.JA, tgtLang = Lang.EN), Chapter(mangaId = 0)), pages)
        return repo.pageList(id)
    }

    private fun config() = TranslateConfig(src = Lang.JA, tgt = Lang.EN, engineId = EngineId.GEMINI, imageInput = true)

    /** The same engine without pictures: the unit has to reach it as text, read by the app's own OCR. */
    private fun textConfig() = TranslateConfig(src = Lang.JA, tgt = Lang.EN, engineId = EngineId.GEMINI, imageInput = false)

    /** The unit's id as the translator builds it: the page it is hosted on, and the box of the crop it sends. */
    private fun unitId(page: StudioPage, tight: IntRect) = "seam:${page.id}:${tight.left},${tight.top},${tight.width}x${tight.height}"

    private fun seams(page: StudioPage, below: StudioPage, tight: IntRect): StudioTranslator.ChapterSeams {
        val band = SeamBandGeometry(width = 200, rows = 40, seamRowInBand = 20, abovePageHeight = 300)
        val unit = SeamUnit(
            above = SeamPage(repo.files.file(page.file), 200, 300, page.file),
            below = SeamPage(repo.files.file(below.file), 200, 300, below.file),
            line = tight,
            source = SeamUnitSource.LINE_BOX,
        )
        val plan = SeamChapterPlan(
            work = mapOf(0 to SeamPageWork(band = band, tight = tight, unit = unit)),
            ignores = mapOf(0 to listOf(tight), 1 to listOf(tight)),
        )
        return StudioTranslator.ChapterSeams(plan, mapOf(0 to IntArray(200 * 40)), mapOf(0 to setOf(0), 1 to setOf(0)))
    }

    private fun layer(page: StudioPage, tight: IntRect, source: String, target: String, tgt: Lang) = SeamLayer(
        id = unitId(page, tight), box = listOf(tight.left, tight.top, tight.right, tight.bottom), bandWidth = 200,
        bandRows = 40, seamRow = 20, abovePageHeight = 300, source = source, target = target,
        role = SeamLayerRole.ABOVE, tgt = tgt.code,
    )

    private fun translator(stages: StudioStages) =
        StudioTranslator(repo, stages, Loader, NoResolver, settings)

    /** A page whose unit is already stored in this language is not asked for it again. */
    @Test fun aStoredUnitIsNotAskedAgain() = runBlocking<Unit> {
        val (first, second) = chapter()
        val tight = IntRect(10, 10, 60, 40)
        SeamLayers(repo.files).write(first.file, layer(first, tight, "ごめん", "sorry", Lang.EN))
        val stages = SeamStages()

        val answer = translator(stages).translatePage(first, config(), emptyList(), seams(first, second, tight), 0, second.file)

        assertEquals("no call carried the unit", 0, stages.seamCalls)
        assertEquals("the stored line is the page's last line", "sorry", answer.context.last().translation)
        assertFalse("and the page is not left unfinished over it", answer.unitMissing)
    }

    /** A page the cache answered sends no item, so the unit is sent alone rather than left out of the chapter. */
    @Test fun aPageTheCacheAnsweredSendsTheUnitAlone() = runBlocking<Unit> {
        val (first, second) = chapter()
        val tight = IntRect(10, 10, 60, 40)
        val stages = SeamStages(cached = true, answer = Reading(text = "sorry", source = "ごめん"))

        translator(stages).translatePage(first, config(), emptyList(), seams(first, second, tight), 0, second.file)

        // The page's own call carried the unit and came from the cache, so it answered nothing: the unit went once
        // on its own, with no region of the page's.
        assertEquals("the unit went on its own after the page's call answered nothing", 2, stages.seamCalls)
        assertEquals("and with no region of the page's own", listOf(0, 0), stages.seamRegions)
        assertEquals("the line is stored beside the page", "sorry", SeamLayers(repo.files).read(first.file).single().target)
        assertEquals("and beside the page below, for its half", 1, SeamLayers(repo.files).read(second.file).size)
    }

    /**
     * A unit that never comes back is one item of the page that did not complete.
     *
     * The page's own call dropped it and the call that carried it alone did not bring it back either, so the line is not
     * translated. Nothing is read a second time and nothing is asked a third: the page keeps the lines it has, stops
     * claiming to be finished, and goes into the run's unfinished pages - where retrying it asks for the unit again and
     * accepting it leaves the page as it is.
     */
    @Test fun aUnitThatNeverCameBackLeavesThePageUnfinished() = runBlocking<Unit> {
        val (first, second) = chapter()
        val tight = IntRect(10, 10, 60, 40)
        val stages = SeamStages(answer = null)

        val answer = translator(stages).translatePage(first, config(), emptyList(), seams(first, second, tight), 0, second.file)

        assertTrue("the page says the unit did not complete", answer.unitMissing)
        assertEquals("the page and one call for the unit alone: nothing more", 2, stages.seamCalls)
        assertEquals("and nothing was read again", 0, stages.detects)
        val row = repo.getPage(first.id)!!
        assertTrue("the page is in the unfinished pages", row.failed != null)
        assertFalse("and it does not claim to be finished", StudioStage.TRANSLATED in row.stages)
        assertTrue("no half of a line is left behind", SeamLayers(repo.files).read(first.file).isEmpty())
    }

    /**
     * An engine that does not read pictures is sent the unit's line as text.
     *
     * The crop the scan cut across the join is read by the app's own OCR - the reader every bubble goes through - and
     * the line rides the page's own call as one more region, so a text engine costs the chapter no extra call and the
     * unit is still drawn across the join. What the OCR read is the line's source.
     */
    @Test fun aTextEngineIsSentTheUnitAsText() = runBlocking<Unit> {
        val (first, second) = chapter()
        val tight = IntRect(10, 10, 60, 40)
        val stages = SeamStages()

        val answer = translator(stages).translatePage(first, textConfig(), emptyList(), seams(first, second, tight), 0, second.file)

        assertEquals("one call for the page, nothing of its own", 0, stages.seamCalls)
        assertTrue("the OCR read the crop", stages.reads > 0)
        val layer = SeamLayers(repo.files).read(first.file).single()
        assertEquals("the source is what the OCR read", "ごめん", layer.source)
        assertEquals("and the translation is the engine's", "EN:ごめん", layer.target)
        assertFalse("the unit is not an unfinished item", answer.unitMissing)
    }

    /** A crop the OCR finds nothing in is an unfinished unit, never an empty one sent to the engine. */
    @Test fun aCropWithNoLegibleTextLeavesTheUnitUnfinished() = runBlocking<Unit> {
        val (first, second) = chapter()
        val tight = IntRect(10, 10, 60, 40)
        val stages = SeamStages(ocrText = "")

        val answer = translator(stages).translatePage(first, textConfig(), emptyList(), seams(first, second, tight), 0, second.file)

        assertTrue("the unit did not complete", answer.unitMissing)
        assertTrue("nothing was stored for it", SeamLayers(repo.files).read(first.file).isEmpty())
    }

    /** The page's own call, with a seam riding on it when it carries one. */
    private class SeamStages(
        private val cached: Boolean = false,
        private val answer: Reading? = null,
        /** What the local OCR answers for the unit's crop; empty is a crop it can read nothing in. */
        private val ocrText: String = "ごめん",
    ) : StudioStages {
        var seamCalls = 0
        var reads = 0
        val seamRegions = mutableListOf<Int>()
        var detects = 0
        val translatedTexts = mutableListOf<String>()

        override suspend fun detect(bitmap: Bitmap, cfg: TranslateConfig): List<TextRegion> {
            detects++
            val box = IntRect(10, 10, 90, 60)
            return listOf(TextRegion(bbox = box, kind = RegionKind.ENCLOSED, text = "ごめん"))
        }

        override suspend fun translate(
            bitmap: Bitmap, regions: List<TextRegion>, cfg: TranslateConfig, prior: List<ContextPair>, chapterId: Long?,
        ): TranslationPipeline.StudioTranslation {
            regions.forEach { translatedTexts += it.text }
            return TranslationPipeline.StudioTranslation(regions, regions.map { "EN:" + it.text }, prior, fromCache = cached)
        }

        override suspend fun translateWithSeam(
            bitmap: Bitmap, regions: List<TextRegion>, cfg: TranslateConfig, prior: List<ContextPair>,
            chapterId: Long?, seam: SeamJob?,
        ): TranslationPipeline.StudioTranslation {
            seamCalls++
            seamRegions += regions.size
            if (seam != null) {
                // The pipeline answers the unit's own deferred when the call returns. A page the cache answered sends no
                // item at all - that is the first call - and the call that carries the unit alone is a call like any
                // other: it answers what the engine answered.
                seam.result.complete(if (cached && seamCalls == 1) null else answer)
            }
            regions.forEach { translatedTexts += it.text }
            return TranslationPipeline.StudioTranslation(regions, regions.map { "EN:" + it.text }, prior, fromCache = cached)
        }

        override suspend fun read(bitmap: Bitmap, rect: IntRect, cfg: TranslateConfig, kind: RegionKind): TextRegion {
            reads++
            return TextRegion(bbox = rect, kind = kind, text = ocrText)
        }

        override fun clean(bitmap: Bitmap, bubbles: List<Bubble>, strokes: List<BrushStroke>) = bitmap
    }

    /** A page decoded from its file's text, at the size the row says. */
    private object Loader : PageLoader {
        override fun load(file: File, budgetPixels: Int) =
            LoadedPage(Bitmap.createBitmap(200, 300, Bitmap.Config.ARGB_8888), 1f)
    }

    private object NoResolver : EngineResolver {
        override suspend fun resolveSelected(): EngineResolution = error("no engine in this test")
        override suspend fun resolve(id: EngineId): EngineResolution = error("no engine in this test")
    }
}
