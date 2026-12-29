package com.smnexstudio.panelglass.feature.studio.translate

import android.content.Context
import android.graphics.Bitmap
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
import com.smnexstudio.panelglass.core.model.ContextPair
import com.smnexstudio.panelglass.core.model.EngineException
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.NetworkKind
import com.smnexstudio.panelglass.core.model.ProblemKind
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.core.model.StudioStage
import com.smnexstudio.panelglass.core.model.TextLine
import com.smnexstudio.panelglass.core.model.TextRegion
import com.smnexstudio.panelglass.core.model.TranslateConfig
import com.smnexstudio.panelglass.core.model.TranslateRequest
import com.smnexstudio.panelglass.core.model.TranslatedItem
import com.smnexstudio.panelglass.core.pipeline.TranslationPipeline
import com.smnexstudio.panelglass.feature.studio.MemoryDataStore
import com.smnexstudio.panelglass.feature.studio.source.ChapterCopier
import com.smnexstudio.panelglass.feature.studio.source.ChapterWriter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * The ugly cases a batch meets that are not a page's own content: a connection that stalls, a key revoked under a run
 * that is already going, a series in a language this app cannot read, and chapters with nothing in them.
 *
 * Each test states what a person would have hit, so a later change that brings the old behaviour back fails here rather
 * than on the phone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AdversarialBatchTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb
    private lateinit var repo: StudioRepository
    private lateinit var root: File
    private val stages = ScriptedStages()
    private val resolver = ScriptedResolver()
    private val settings = SettingsRepository(MemoryDataStore())
    private val runners = mutableListOf<StudioBatchRunner>()

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        root = File(context.filesDir, "adversarial-test").apply { deleteRecursively(); mkdirs() }
        repo = StudioRepository(db, StudioFiles(File(root, "studio")))
    }

    @After fun tearDown() {
        runBlocking { withTimeout(10_000) { runners.forEach { it.shutdown() } } }
        db.close()
        root.deleteRecursively()
    }

    private fun translator() = StudioTranslator(repo, stages, FakeLoader, resolver, settings)

    private fun runner() = StudioBatchRunner(translator(), repo, settings, ChapterWriter.None, ChapterCopier.None)
        .also { runners += it }

    /** A chapter of [n] pages named p1..pn, each with two bubbles, in a series read as [src] and written as [tgt]. */
    private suspend fun chapter(n: Int, src: Lang = Lang.JA, tgt: Lang = Lang.EN, title: String = "M"): Long {
        val pages = (1..n).map { i ->
            val (rel, dir) = repo.files.newPageDir()
            File(dir, "original.png").writeText("p$i")
            StudioPage(chapterId = 0, index = 0, file = "$rel/original.png", width = 100, height = 150)
        }
        val chapter = Chapter(mangaId = 0, title = title)
        return repo.import(ImportTarget.NewManga(Manga(title = title, srcLang = src, tgtLang = tgt), chapter), pages)
    }

    private suspend fun pageAt(ch: Long, index: Int) = repo.pageList(ch)[index]
    private suspend fun translated(ch: Long) = repo.pageList(ch).map { StudioStage.TRANSLATED in it.stages }

    // ---- a connection that stalls ----------------------------------------------------------------------------------

    /**
     * One page that runs into a read timeout is that page's own trouble.
     *
     * A slow reply is the normal shape of a flaky mobile connection, and it used to end the whole run: the chapters
     * behind it were held for the user as a shared failure, though nothing about the engine was wrong. Three pages in a
     * row still stop the run ([StudioTranslator.PAGES_IN_A_ROW_BEFORE_STOP]), which is what tells a dead engine apart
     * from one slow page.
     */
    @Test fun aPageThatTimesOutDoesNotStopTheRestOfTheChapter() = runBlocking {
        val ch = chapter(3)
        stages.failOn["p2"] = EngineFailure.Network(EngineId.GOOGLE, NetworkKind.TIMEOUT)
        val t = translator()
        t.run(ch)

        assertEquals("the page after the timeout is still translated", listOf(true, false, true), translated(ch))
        // Three pages and one more ask for the one that failed: a page that fails is asked again inside the same
        // pass, and never a third time.
        assertEquals("and it was paid for twice, not more", 4, stages.log.count { it.startsWith("translate ") })
        val run = t.runs.value.getValue(ch)
        assertEquals(1, run.failedPages)
        assertFalse("a timeout is not a reason to hold the rest of the series", StudioTranslator.stopsTheRun(run.failure!!))
    }

    /** The page that timed out keeps its failure, so a second run picks it up instead of the chapter reading as done. */
    @Test fun thePageThatTimedOutIsLeftToBeTriedAgain() = runBlocking {
        val ch = chapter(2)
        stages.failOn["p1"] = EngineFailure.Network(EngineId.GOOGLE, NetworkKind.TIMEOUT)
        val t = translator()
        t.run(ch)
        assertTrue(StudioTranslator.decode(pageAt(ch, 0).failed) is EngineFailure.Network)
        assertNull("the page that worked carries no failure", pageAt(ch, 1).failed)

        stages.failOn.clear()
        stages.log.clear()
        t.run(ch)
        assertEquals("only the page that failed is asked for again", listOf("translate p1"), stages.log)
        assertEquals(listOf(true, true), translated(ch))
    }

    /** No connection at all is the batch's failure: every page behind it fails the same way. */
    @Test fun noConnectionStillStopsTheRun() = runBlocking {
        val ch = chapter(3)
        stages.failOn["p2"] = EngineFailure.Network(EngineId.GOOGLE, NetworkKind.UNREACHABLE)
        val t = translator()
        t.run(ch)
        val run = t.runs.value.getValue(ch)
        assertTrue(run.failure is EngineFailure.Network)
        assertTrue(StudioTranslator.stopsTheRun(run.failure!!))
        assertEquals(listOf(true, false, false), translated(ch))
    }

    /**
     * A key revoked while the batch is already going stops the series at once.
     *
     * The engine is resolved before a chapter starts, but the key is read on every call: the provider refusing it on
     * page two must end the run there rather than fail the rest of the series page by page, each one paid for.
     */
    @Test fun aKeyRevokedMidRunStopsTheSeriesAtOnce() = runBlocking {
        val ch = chapter(3)
        stages.failOn["p2"] = EngineFailure.MissingKey(EngineId.GOOGLE)
        val t = translator()
        t.run(ch)

        val run = t.runs.value.getValue(ch)
        assertEquals(EngineFailure.MissingKey(EngineId.GOOGLE), run.failure)
        assertEquals("the page after the revoked key was never paid for", 2, stages.log.count { it.startsWith("translate ") })
        assertEquals(listOf(true, false, false), translated(ch))
    }

    // ---- languages the app cannot work with ------------------------------------------------------------------------

    /**
     * A series whose language this app cannot read from is refused before a page is touched.
     *
     * The source language comes from the series' own ComicInfo, and a language outside the ones the app reads from used
     * to be replaced with the default: the detector and the recognizer then read a script they were not built for, the
     * engine was told the page was Japanese, and the result was lettered onto every page and written out as a
     * translation - paid for, page after page. Saying so is the honest answer.
     */
    @Test fun aSeriesInALanguageThisAppCannotReadIsRefusedBeforeAnythingIsRead() = runBlocking {
        val ch = chapter(2, src = Lang.AR, tgt = Lang.EN)
        val t = translator()
        t.run(ch)

        val run = t.runs.value.getValue(ch)
        assertTrue("the run failed instead of translating into garbage", run.failure is EngineFailure.Unavailable)
        assertTrue("nothing was read", stages.log.isEmpty())
        assertEquals("no page carries a stage", listOf(false, false), translated(ch))
    }

    /** Every language the app offers as a source still runs. */
    @Test fun everyOfferedSourceLanguageStillRuns() = runBlocking {
        for (src in Lang.sourceChoices) {
            val ch = chapter(1, src = src, tgt = if (src == Lang.EN) Lang.AR else Lang.EN, title = "M-${src.name}")
            val t = translator()
            t.run(ch)
            assertEquals("$src was refused", RunPhase.DONE, t.runs.value.getValue(ch).phase)
        }
    }

    /** A pair with one language on both sides is not a translation, and nothing is read for it. */
    @Test fun aPairWithOneLanguageOnBothSidesIsRefused() = runBlocking {
        val ch = chapter(2, src = Lang.EN, tgt = Lang.EN)
        val t = translator()
        t.run(ch)
        assertEquals(StudioTranslator.SAME_LANGUAGE, (t.runs.value.getValue(ch).failure as EngineFailure.Unavailable).reason)
        assertTrue(stages.log.isEmpty())
    }

    // ---- chapters with nothing in them -----------------------------------------------------------------------------

    /**
     * A chapter that holds no page is reported as empty and the batch carries on with the rest.
     *
     * It used to run: the run finished with nothing done, the save refused it ("no pages"), and the row said the chapter
     * could not be *saved* - which names the wrong thing and hides that there was nothing to translate at all. The
     * kind the copy-in already uses for such a chapter says it plainly, and the chapters behind it still run.
     */
    @Test fun aChapterWithNoPagesIsReportedAsEmptyAndTheBatchCarriesOn() = runBlocking {
        val empty = chapter(1, title = "Empty")
        db.studio().deletePages(repo.pageList(empty))
        val full = chapter(2, title = "Full")

        val r = runner()
        r.start(listOf(empty, full))
        withTimeout(20_000) { r.queue.first { it != null && !it.active } }

        val problem = settings.studioProblems().firstOrNull { it.chapterId == empty }
        assertNotNull("the empty chapter is on the list", problem)
        assertEquals(ProblemKind.CHAPTER_EMPTY, problem!!.kind)
        assertEquals("Empty", problem.chapter)
        assertEquals("the chapter behind it still ran", listOf(true, true), translated(full))
        assertTrue("and it was written as done", r.queue.value!!.items.last().status == com.smnexstudio.panelglass.core.model.BatchStatus.DONE)
    }

    /** A run on a chapter with no page spends nothing: no detector, no engine call, no page written. */
    @Test fun anEmptyChapterCostsNothing() = runBlocking {
        val ch = chapter(1)
        db.studio().deletePages(repo.pageList(ch))
        val t = translator()
        t.run(ch)
        assertTrue(stages.log.isEmpty())
        assertEquals(0, t.runs.value.getValue(ch).done)
    }

    /** A batch with nothing in it starts nothing and says nothing. */
    @Test fun anEmptyBatchStartsNothing() = runBlocking {
        val r = runner()
        r.start(emptyList())
        assertNull(r.queue.value)
        assertTrue(settings.studioProblems().isEmpty())
    }

    /** One page is a chapter like any other: read, translated, cleaned, and nothing off the end of the list. */
    @Test fun aOnePageChapterIsTranslatedWhole() = runBlocking {
        val ch = chapter(1)
        val t = translator()
        t.run(ch)
        val run = t.runs.value.getValue(ch)
        assertEquals(RunPhase.DONE, run.phase)
        assertEquals(1, run.done)
        assertEquals(listOf("detect p1", "translate p1"), stages.log)
        assertTrue(repo.pageList(ch).single().stages.containsAll(
            listOf(StudioStage.DETECTED, StudioStage.READ, StudioStage.TRANSLATED, StudioStage.CLEANED),
        ))
    }

    // ---- fakes -----------------------------------------------------------------------------------------------------

    private object FakeLoader : PageLoader {
        override fun load(file: File, budgetPixels: Int) =
            LoadedPage(Bitmap.createBitmap(100, 150, Bitmap.Config.ARGB_8888).also { it.density = file.readText().drop(1).toInt() }, 1f)
    }

    /** Pages are told apart by the number the loader writes into the bitmap's density. */
    private class ScriptedStages : StudioStages {
        val log = mutableListOf<String>()
        val failOn = mutableMapOf<String, EngineFailure>()

        private fun name(b: Bitmap) = "p${b.density}"

        override suspend fun detect(bitmap: Bitmap, cfg: TranslateConfig): List<TextRegion> {
            val n = name(bitmap)
            log += "detect $n"
            return listOf("a", "b").mapIndexed { i, s ->
                val box = IntRect(10, 10 + i * 60, 90, 60 + i * 60)
                TextRegion(bbox = box, kind = RegionKind.ENCLOSED, text = "$n-$s", lines = listOf(TextLine(box, "$n-$s")))
            }
        }

        override suspend fun translate(
            bitmap: Bitmap, regions: List<TextRegion>, cfg: TranslateConfig, prior: List<ContextPair>, chapterId: Long?,
        ): TranslationPipeline.StudioTranslation {
            val n = name(bitmap)
            log += "translate $n"
            failOn[n]?.let { throw EngineException(it) }
            val out = regions.map { "EN:" + it.text }
            return TranslationPipeline.StudioTranslation(regions, out, regions.zip(out) { r, t -> ContextPair(r.text, t) }.takeLast(2))
        }

        override suspend fun read(bitmap: Bitmap, rect: IntRect, cfg: TranslateConfig, kind: RegionKind): TextRegion {
            log += "read ${name(bitmap)}"
            return TextRegion(bbox = rect, kind = kind, text = "boxed", lines = listOf(TextLine(rect, "boxed")), container = rect)
        }

        override fun clean(bitmap: Bitmap, bubbles: List<Bubble>, strokes: List<BrushStroke>): Bitmap =
            bitmap.copy(Bitmap.Config.ARGB_8888, false)
    }

    private class ScriptedResolver : EngineResolver {
        var failure: EngineFailure? = null
        override suspend fun resolveSelected() = error("the Studio resolves the engine it was given")
        override suspend fun resolve(id: EngineId): EngineResolution = failure?.let { EngineResolution.Failed(it) }
            ?: EngineResolution.Ready(object : TranslationEngine {
                override val id = id
                override val acceptsImages = false
                override suspend fun translate(req: TranslateRequest): List<TranslatedItem> = error("not called")
            })
    }
}
