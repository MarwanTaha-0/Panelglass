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
import com.smnexstudio.panelglass.core.engine.EngineResolution
import com.smnexstudio.panelglass.core.engine.EngineResolver
import com.smnexstudio.panelglass.core.engine.TranslationEngine
import com.smnexstudio.panelglass.core.model.BrushMode
import com.smnexstudio.panelglass.core.model.BrushStroke
import com.smnexstudio.panelglass.core.model.Bubble
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.Pt
import com.smnexstudio.panelglass.core.model.RunLog
import com.smnexstudio.panelglass.core.model.StageRules
import com.smnexstudio.panelglass.core.data.studio.StudioFiles
import com.smnexstudio.panelglass.core.model.ContextPair
import com.smnexstudio.panelglass.core.model.EngineException
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.PAGE_REQUEST_CAP
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.ReadState
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.SfxEditMode
import com.smnexstudio.panelglass.core.model.SfxMode
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.core.model.StudioStage
import com.smnexstudio.panelglass.core.model.LegacyTranslations
import com.smnexstudio.panelglass.core.model.TranslationOwner
import com.smnexstudio.panelglass.core.model.TextLine
import com.smnexstudio.panelglass.core.model.TextRegion
import com.smnexstudio.panelglass.core.model.TranslateConfig
import com.smnexstudio.panelglass.core.model.TranslateRequest
import com.smnexstudio.panelglass.core.model.TranslatedItem
import com.smnexstudio.panelglass.core.pipeline.TranslationPipeline
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import com.smnexstudio.panelglass.feature.studio.MemoryDataStore
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Chapter runs with a scripted detector and engine: order of stages, persistence, resume and failures. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StudioTranslatorTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb
    private lateinit var repo: StudioRepository
    private lateinit var settings: SettingsRepository
    private lateinit var root: File
    private val stages = ScriptedStages()
    private val resolver = FakeResolver()

    /**
     * The phone's own room is not the engine's failure.
     *
     * A full disk, a clean layer that could not be written and a page too big to hold are one page's write: stopping the
     * whole run on them said "the engine failed", which names nothing he can do, and left the rest of the series in a row
     * about a shared failure. They are the page's own now, and a batch stops on [StudioTranslator.outOfRoom] instead,
     * with the reason that has a fix.
     */
    @Test fun thePhonesOwnRoomIsNotASharedEngineFailure() {
        val full = EngineFailure.Unavailable(EngineId.GOOGLE, StudioTranslator.STORAGE_FULL)
        val layer = EngineFailure.Unavailable(EngineId.GOOGLE, StudioTranslator.CLEAN_WRITE_FAILED)
        val big = EngineFailure.Unavailable(EngineId.GOOGLE, StudioTranslator.OUT_OF_MEMORY)

        assertFalse("a full disk is this page's write", StudioTranslator.stopsTheRun(full))
        assertFalse("and so is a clean layer that could not be written", StudioTranslator.stopsTheRun(layer))
        assertFalse("and a page too big to hold", StudioTranslator.stopsTheRun(big))

        assertTrue("a full disk does stop the batch", StudioTranslator.outOfRoom(full))
        assertFalse("a layer that would not write does not", StudioTranslator.outOfRoom(layer))
        assertTrue(
            "a missing key still stops every chapter the same way",
            StudioTranslator.stopsTheRun(EngineFailure.MissingKey(EngineId.GEMINI)),
        )
        // A page that spent its request ceiling is that page's failure: the next page may answer on the first call, so
        // the run carries on to it instead of stopping the batch on one page's spending.
        assertFalse(
            "a page's spent request ceiling is that page's own",
            StudioTranslator.stopsTheRun(EngineFailure.Unavailable(EngineId.CUSTOM, PAGE_REQUEST_CAP)),
        )
        assertFalse(StudioTranslator.outOfRoom(EngineFailure.MissingKey(EngineId.GEMINI)))
    }

    @Before fun setUp() {
        // The run's own log is one buffer for the whole app, so it is emptied here: a line a test wrote would
        // otherwise be read by the next test in this class, which is how a test that moved a batch between models
        // failed the test that says a chapter he started by hand never moves.
        RunLog.clear()
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        root = File(context.filesDir, "translator-test").apply { deleteRecursively(); mkdirs() }
        repo = StudioRepository(db, StudioFiles(File(root, "studio")))
        settings = SettingsRepository(PreferenceDataStoreFactory.create { File(root, "settings.preferences_pb") })
    }

    @After fun tearDown() {
        db.close()
        root.deleteRecursively()
    }

    private fun translator() = StudioTranslator(repo, stages, FakeLoader, resolver, settings)

    /** A chapter of [n] pages named p1..pn; each page has two bubbles "<page>-a", "<page>-b". */
    private suspend fun chapter(n: Int): Long {
        val pages = (1..n).map { i ->
            val (rel, dir) = repo.files.newPageDir()
            File(dir, "original.png").writeText("p$i")
            StudioPage(chapterId = 0, index = 0, file = "$rel/original.png", width = 100, height = 150)
        }
        return repo.import(ImportTarget.NewManga(Manga(title = "M", srcLang = Lang.JA, tgtLang = Lang.EN), Chapter(mangaId = 0)), pages)
    }

    private suspend fun pages(ch: Long) = repo.pageList(ch)
    private suspend fun bubbles(p: StudioPage) = repo.bubbleList(p.id)

    /**
     * A page set inside a batch translates those pages and nothing else.
     *
     * This is the series' failed-pages path: the batch runner hands the pages it is retrying to `startPages`, which
     * queues them as a batch, and the guard refused a page set with a batch outright - so a retry of failed pages fell
     * over before a page was translated.
     */
    @Test fun aPageSetInsideABatchTranslatesOnlyTheNamedPages() = runBlocking {
        val ch = chapter(3)
        val ps = pages(ch)
        val t = translator()
        t.run(ch, batch = true, requestedPageIds = setOf(ps[1].id))

        assertEquals(RunPhase.DONE, t.runs.value.getValue(ch).phase)
        val after = pages(ch)
        assertTrue("the page that was named was not translated", after[1].stages.contains(StudioStage.TRANSLATED))
        assertFalse("a page outside the set was translated", after[0].stages.contains(StudioStage.TRANSLATED))
        assertFalse("a page outside the set was translated", after[2].stages.contains(StudioStage.TRANSLATED))
    }

    /**
     * An ignore that lands while the chapter is going is honoured by that same run, and no page is written twice.
     *
     * He accepts a page that failed while the chapter is still translating and cleaning. Read once at the start of the
     * run, the ignore belonged to the next run: the chapter ended FAILED, and the app ran the whole chapter again to
     * write it - the chapter starting over that he reported. Read again before the pass that writes pages and before the
     * ending is decided, the run finishes DONE, leaves the page he accepted exactly as it is, and cleans nothing twice.
     */
    @Test fun anIgnoreThatLandsDuringTheRunFinishesTheChapterAndCleansNoPageTwice() = runBlocking {
        val ch = chapter(3)
        val ps = pages(ch)
        // The page's own failure, not the run's: the chapter carries on to the next page, which is where he answers it.
        stages.failOn["p1"] = EngineFailure.Unavailable(EngineId.CUSTOM, PAGE_REQUEST_CAP)
        var accepted = false
        stages.beforeReply = {
            // The first reply that comes back is the page after the one that failed.
            if (!accepted) {
                accepted = true
                settings.ignoreStudioPages(ch, setOf(ps[0].id))
            }
        }

        val t = translator()
        t.run(ch)

        assertEquals("a chapter whose only bad page he accepted is finished", RunPhase.DONE, t.runs.value.getValue(ch).phase)
        assertEquals("the page he accepted was cleaned", 0, stages.cleaned.count { it.first == "p1" })
        assertEquals("a page was cleaned twice", 1, stages.cleaned.count { it.first == "p2" })
        assertEquals("a page was cleaned twice", 1, stages.cleaned.count { it.first == "p3" })
        assertFalse(
            "the page he accepted was written into",
            pages(ch)[0].stages.contains(StudioStage.CLEANED),
        )
    }

    /**
     * An ignore that lands after the chapter's run has ended is one more run, and it cleans nothing a second time.
     *
     * That run is what writes a finished chapter, and the pages it does not have to touch are the ones the failed run
     * already translated and cleaned.
     */
    @Test fun anIgnoreAfterTheRunHasEndedIsOneMoreRunThatCleansNothingAgain() = runBlocking {
        val ch = chapter(2)
        val ps = pages(ch)
        stages.failOn["p1"] = EngineFailure.Unavailable(EngineId.CUSTOM, PAGE_REQUEST_CAP)
        val failed = translator()
        failed.run(ch)
        assertEquals(RunPhase.FAILED, failed.runs.value.getValue(ch).phase)
        val cleaned = stages.cleaned.size

        settings.ignoreStudioPages(ch, setOf(ps[0].id))
        val t = translator()
        t.run(ch)

        assertEquals("the chapter he answered for was not written", RunPhase.DONE, t.runs.value.getValue(ch).phase)
        assertEquals("a page already cleaned was cleaned again", cleaned, stages.cleaned.size)
    }

    /** A redo with a page set is still refused: a redo clears the chapter, so the set could not be honoured. */
    @Test fun aRedoWithAPageSetIsStillRefused() = runBlocking {
        val ch = chapter(1)
        val page = pages(ch).single()

        val thrown = runCatching { translator().run(ch, redo = true, requestedPageIds = setOf(page.id)) }
            .exceptionOrNull()

        assertTrue("a redo with a page set was accepted", thrown is IllegalArgumentException)
    }

    /** A set whose pages are translated already finishes done, and the engine is not asked again. */
    @Test fun aSetOfAlreadyTranslatedPagesFinishesDone() = runBlocking {
        val ch = chapter(2)
        translator().run(ch)
        val ps = pages(ch)
        assertTrue("the fixture did not translate the page", ps[0].stages.contains(StudioStage.TRANSLATED))
        val calls = stages.log.size

        val t = translator()
        t.run(ch, batch = true, requestedPageIds = setOf(ps[0].id))

        assertEquals(RunPhase.DONE, t.runs.value.getValue(ch).phase)
        assertEquals("an already translated page was translated again", calls, stages.log.size)
    }

    /**
     * A chapter deleted before its run takes the run slot ends that run instead of leaving it queued for ever.
     *
     * The run publishes QUEUED before it waits for the one run slot, and setup answers null once the chapter is gone.
     * That null used to return without publishing anything, so the row stayed QUEUED, which is an active phase: the
     * batch runner waits for a chapter to settle (`.first { it != null && !it.active }`), so one deleted chapter left the
     * whole queue waiting on a row nothing would ever finish.
     */
    @Test fun aChapterDeletedBeforeItsRunStartsEndsTheRun() = runBlocking {
        val ch = chapter(2)
        repo.deleteChapter(repo.getChapter(ch)!!, forGood = true)
        val t = translator()
        t.start(ch)
        val end = withTimeout(10_000) { t.runs.first { it[ch]?.active == false } }.getValue(ch)
        assertEquals("the run ends rather than staying queued", RunPhase.CANCELLED, end.phase)
    }

    @Test fun everyPageIsReadBeforeAnyIsTranslatedAndContextCarries() = runBlocking {
        val ch = chapter(3)
        val t = translator()
        t.run(ch)
        assertEquals(listOf("detect p1", "detect p2", "detect p3", "translate p1", "translate p2", "translate p3"), stages.log)
        val ps = pages(ch)
        ps.forEach { p ->
            assertTrue(p.stages.containsAll(listOf(StudioStage.DETECTED, StudioStage.READ, StudioStage.TRANSLATED)))
            assertNull(p.failed)
        }
        assertEquals(listOf("p2-a" to "EN:p2-a", "p2-b" to "EN:p2-b"), bubbles(ps[1]).map { it.sourceText to it.translatedText })
        // Page 2 was translated knowing how page 1 ended.
        assertEquals(listOf("p1-a", "p1-b"), stages.priors[1].map { it.source })
        assertEquals(RunPhase.DONE, t.runs.value.getValue(ch).phase)
        assertEquals(3, t.runs.value.getValue(ch).done)
    }

    /**
     * A batch waits between its pages when the setting says so, and a chapter started by hand never does: the pause is
     * the batch's own, it comes after a page rather than before the first, and the clock is swapped here so the test
     * counts the pauses instead of sitting through them.
     */
    @Test fun aBatchWaitsBetweenPagesAndAManualRunDoesNot() = runBlocking {
        settings.setStudioPageGapSeconds(2)
        val gaps = mutableListOf<Int>()
        val t = translator().apply { pageGap = { gaps += it } }
        // Three pages: two gaps in the read pass, two while translating, two while cleaning, none before a first page.
        t.run(chapter(3), batch = true)
        assertEquals(List(6) { 2 }, gaps)

        val manual = mutableListOf<Int>()
        t.pageGap = { manual += it }
        t.run(chapter(2))
        assertTrue("a chapter he started himself is not held", manual.isEmpty())
    }

    /**
     * The breather can be spaced over several pages - five pages and a second is one pause instead of five - and the
     * count is the page's place in the chapter, so a chapter whose last page lands on the count is never left waiting
     * after it: a pause comes before the page that follows, and there is none.
     */
    @Test fun thePauseComesEveryFewPagesAndNeverAfterAChaptersLast() = runBlocking {
        settings.setStudioPageGapSeconds(1)
        settings.setStudioPageGapPages(2)
        val gaps = mutableListOf<Int>()
        val t = translator().apply { pageGap = { gaps += it } }
        // Four pages and a pause every two: one in the read pass, one translating, one cleaning. The fourth page of a
        // pass lands on the count and is not waited for.
        t.run(chapter(4), batch = true)
        assertEquals(List(3) { 1 }, gaps)

        // Every page is the pacing the app had before the spacing existed: three pauses in each of the three passes.
        gaps.clear()
        settings.setStudioPageGapPages(1)
        t.run(chapter(4), batch = true)
        assertEquals(List(9) { 1 }, gaps)
    }

    /**
     * A chapter picked up after a stop carries on the count it had instead of starting a new one: the pages the run
     * before it left translated are already behind the count, so the next pause falls where it would have fallen.
     */
    @Test fun aResumedChapterCarriesOnTheCountBetweenPauses() = runBlocking {
        val ch = chapter(7)
        settings.setStudioPageGapSeconds(1)
        settings.setStudioPageGapPages(3)
        val gaps = mutableListOf<Int>()
        val t = translator().apply { pageGap = { gaps += it } }
        stages.failOn["p5"] = EngineFailure.Network(EngineId.GOOGLE)
        t.run(ch, batch = true)
        // Reading: a pause before the fourth page and another before the seventh. Translating: one before the fourth,
        // and the fifth page stops the run there.
        assertEquals(3, gaps.size)

        stages.failOn.clear()
        gaps.clear()
        t.run(ch, batch = true)
        // Pages 5 to 7 are left, at places 4, 5 and 6, and six pages of the chapter are translated by the time the
        // seventh is reached: the count the earlier run left makes a pause due before it. A run that started counting
        // from zero would have three pages in hand and never reach one. The clean pass then walks the whole chapter,
        // which owes the two pauses its own count has.
        assertEquals(3, gaps.size)
    }

    /**
     * The run times the page's own work, not the wall clock around it: the pause between two pages, and a wait for the
     * phone, are outside the number the batch's estimate is built from.
     */
    @Test fun thePauseBetweenPagesIsNotCountedAsWork() = runBlocking {
        val ch = chapter(2)
        settings.setStudioPageGapSeconds(2)
        var clock = 0L
        val t = translator().apply {
            now = { clock += 100; clock }
            pageGap = { clock += 5_000 } // the breather, which the work timing must never see
        }
        t.run(ch, batch = true)
        val run = t.runs.value.getValue(ch)
        // Two pages read, then translated, then cleaned: six pages of work, a tenth of a second each.
        assertEquals(6, run.workPages)
        assertEquals(600L, run.workMs)
        assertTrue("the pauses moved the clock, not the work: $clock", clock > 5_000L)
    }

    /**
     * A page he has accepted as it is is not a page that failed: the run finishes, so the chapter can be written, and
     * the page is not paid for a second time. Before this, one bad page held the whole chapter out of the save folder,
     * because a run with any failed page ends failed and only a finished run is written.
     */
    @Test fun anIgnoredPageLetsTheChapterFinishAndIsNotPaidForAgain() = runBlocking {
        val ch = chapter(3)
        stages.failOn["p2"] = EngineFailure.Network(EngineId.GOOGLE)
        // By its own file, not by position: the import decides the indices, and a test that picked the wrong page would
        // prove nothing about the one that fails.
        val p2 = pages(ch).first { repo.files.file(it.file).readText() == "p2" }
        settings.ignoreStudioPages(ch, listOf(p2.id))
        assertTrue("the ignore is stored for this chapter", settings.studioIgnoredPages().of(ch).contains(p2.id))
        val t = translator()
        t.run(ch)
        val run = t.runs.value.getValue(ch)
        assertEquals("failure=${run.failure} log=${stages.log} pages=${pages(ch).map { it.file }}", RunPhase.DONE, run.phase)
        assertEquals(0, run.failedPages)
        // Not attempted at all: accepting a page costs nothing, it does not pay for the page again.
        assertEquals(listOf("translate p1", "translate p3"), stages.log.filter { it.startsWith("translate") })
    }

    /** The same chapter without the ignore: the page fails, and the run is the one that keeps the chapter out of the save. */
    @Test fun theSameChapterWithoutTheIgnoreStillFails() = runBlocking {
        val ch = chapter(3)
        stages.failOn["p2"] = EngineFailure.Network(EngineId.GOOGLE)
        val t = translator()
        t.run(ch)
        val run = t.runs.value.getValue(ch)
        assertEquals(RunPhase.FAILED, run.phase)
        assertEquals(1, run.failedPages)
        assertTrue("the page that fails was attempted", stages.log.any { it == "translate p2" })
    }

    @Test fun aStoppedRunResumesFromThePageMissingAStage() = runBlocking {
        val ch = chapter(3)
        stages.failOn["p2"] = EngineFailure.Network(EngineId.GOOGLE)
        val t = translator()
        t.run(ch)
        assertEquals(RunPhase.FAILED, t.runs.value.getValue(ch).phase)
        assertTrue(t.runs.value.getValue(ch).failure is EngineFailure.Network)
        val after = pages(ch)
        assertTrue(StudioStage.TRANSLATED in after[0].stages)
        assertFalse(StudioStage.TRANSLATED in after[1].stages)
        assertTrue(StudioTranslator.decode(after[1].failed) is EngineFailure.Network)
        assertFalse("the run stopped at the failure", StudioStage.TRANSLATED in after[2].stages)

        stages.failOn.clear()
        stages.log.clear()
        stages.priors.clear()
        t.run(ch)
        // Nothing is read again, and page 1 is not translated again; page 2 still gets page 1's ending.
        assertEquals(listOf("translate p2", "translate p3"), stages.log)
        assertEquals(listOf("p1-a", "p1-b"), stages.priors[0].map { it.source })
        assertTrue(pages(ch).all { StudioStage.TRANSLATED in it.stages && it.failed == null })
    }

    @Test fun aMissingKeyStopsBeforeAnythingAndNeverSwitchesEngine() = runBlocking {
        val ch = chapter(2)
        settings.setBatchEngine(EngineId.GEMINI)
        resolver.failure = EngineFailure.MissingKey(EngineId.GEMINI)
        val t = translator()
        t.run(ch)
        assertEquals(EngineFailure.MissingKey(EngineId.GEMINI), t.runs.value.getValue(ch).failure)
        assertTrue(stages.log.isEmpty())
        assertEquals(EngineId.GEMINI, settings.current().batchEngineId)
        assertEquals(listOf(EngineId.GEMINI), resolver.asked)
    }

    /**
     * A run that stops partway still writes its denominator: the exposure line is the chapter's own count, and a stop
     * is the case a reader most needs it in. The stop is the engine's key on the first page, inside the pass, so the
     * pass leaves through its stopping branch rather than its end.
     */
    @Test fun aRunThatStopsStillWritesItsSummary() = runBlocking {
        val ch = chapter(2)
        settings.setBatchEngine(EngineId.GEMINI)
        stages.failOn["p1"] = EngineFailure.MissingKey(EngineId.GEMINI)
        RunLog.clear()
        val t = translator()
        t.run(ch)
        assertEquals("the run stopped on the engine's key", RunPhase.FAILED, t.runs.value.getValue(ch).phase)
        assertTrue(
            "the chapter's count is written on the way out: ${RunLog.snapshot().takeLast(3)}",
            RunLog.snapshot().any { it.contains("seam: exposure units") },
        )
    }

    /**
     * The other way a run stops: three pages failing in a row with nowhere to move the batch. That branch publishes and
     * leaves before the pass' end, so the chapter's count has to be written there too - a stop is the case a reader most
     * needs the denominator in.
     */
    @Test fun aRunThatStopsOnARunOfFailuresStillWritesItsSummary() = runBlocking {
        val ch = chapter(4)
        for (i in 1..4) stages.failOn["p$i"] = EngineFailure.Malformed(EngineId.GOOGLE)
        RunLog.clear()
        val t = translator()
        t.run(ch)
        assertEquals(
            "the run stopped on a run of failures",
            RunPhase.FAILED, t.runs.value.getValue(ch).phase,
        )
        assertTrue(
            "the chapter's count is written on the way out: ${RunLog.snapshot().takeLast(3)}",
            RunLog.snapshot().any { it.contains("seam: exposure units") },
        )
    }

    /**
     * The sheet's answer reaches the run, and the stored setting does not override it.
     *
     * The sheet is where he turns the seams on for one batch; the setting is what a chapter started by hand reads. A
     * batch that said yes has to scan with the setting off, and one that said no has to leave the setting out of it -
     * otherwise the switch he touched is a control that does nothing, which is what it was.
     */
    @Test fun theSheetsSeamAnswerReachesTheRunBothWays() = runBlocking {
        val ch = chapter(3)
        settings.setSeamsEnabled(false)
        RunLog.clear()
        translator().run(ch, sheetSeams = true)
        assertTrue(
            "the batch said yes with the setting off, so the scan was reached: ${RunLog.snapshot()}",
            RunLog.snapshot().any { it.contains("seam: scan not run: the engine has no text source") },
        )
        assertFalse(
            "and nothing said the switch was off: ${RunLog.snapshot()}",
            RunLog.snapshot().any { it.contains("the switch is off") },
        )

        settings.setSeamsEnabled(true)
        RunLog.clear()
        translator().run(ch, sheetSeams = false)
        assertTrue(
            "the batch said no with the setting on, so nothing was scanned: ${RunLog.snapshot()}",
            RunLog.snapshot().any { it.contains("seam: scan not run: the switch is off (this batch)") },
        )
    }

    /**
     * Every chapter says what its scan did, in one line, whatever the answer was.
     *
     * A zero in the exposure and a scan that never happened used to read the same, and that is what made a switch that
     * went nowhere look like a chapter with no seam in it. The line names the thing that turned it off, so the next
     * morning's log answers the question instead of raising it.
     */
    @Test fun everyChapterSaysWhatItsScanDid() = runBlocking {
        settings.setSeamsEnabled(false)
        val byHand = chapter(2)
        RunLog.clear()
        translator().run(byHand)
        assertTrue(
            "the setting is named when it is what turned the scan off: ${RunLog.snapshot()}",
            RunLog.snapshot().any { it.contains("seam: scan not run: the switch is off (the setting)") },
        )

        settings.setSeamsEnabled(true)
        val single = chapter(1)
        RunLog.clear()
        translator().run(single)
        assertTrue(
            "a chapter with one page says how many pages it had: ${RunLog.snapshot()}",
            RunLog.snapshot().any { it.contains("seam: scan not run: 1 page(s) of 1 with a file") },
        )
        assertEquals(
            "and it is one line, not none and not three: ${RunLog.snapshot()}",
            1,
            RunLog.snapshot().count { it.contains("seam: scan") },
        )
    }

    /**
     * A page a unit joins is read even when it was read before: the unit's box has to be given up by both of its pages.
     *
     * Without this a chapter translated before the switch was turned on scanned its boundaries and found none of them
     * its own, because the reading set was empty and every boundary was outside it.
     */
    @Test fun aPageAUnitJoinsIsReadEvenWhenItWasReadBefore() {
        fun page(id: Long) = StudioPage(
            id = id, chapterId = 1, index = id.toInt(), file = "pages/$id/original.png", width = 100, height = 150,
            stages = setOf(StudioStage.DETECTED, StudioStage.READ, StudioStage.TRANSLATED),
        )
        val pages = listOf(page(1), page(2), page(3))
        val toRead = translator().pagesToRead(pages, { true }, { false }, setOf(2L))
        assertEquals(
            "the page the unit joins is read again, and the two that no unit joins are left alone",
            listOf(2L), toRead.map { it.id },
        )
        // And a page the run already has to read is not duplicated by being a unit's page too.
        val both = translator().pagesToRead(pages, { true }, { it.id == 2L }, setOf(2L))
        assertEquals(listOf(2L), both.map { it.id })
    }

    /**
     * A page the custom engine could not shape is that page's failure. The batch carried on to the next page, and only
     * three pages failing one after another stop it - one odd page must not cost a series.
     */
    @Test fun aContractRefusalFailsOnlyItsPage() = runBlocking {
        val ch = chapter(3)
        stages.failOn["p2"] = EngineFailure.Unavailable(EngineId.CUSTOM, "contract:no-shape-worked")
        val t = translator()
        t.run(ch)
        val run = t.runs.value.getValue(ch)
        assertEquals(RunPhase.FAILED, run.phase)
        assertEquals(1, run.failedPages)
        assertTrue("the page after it was translated", "translate p3" in stages.log)
    }

    @Test fun aTimeoutFailsOnlyItsPage() = runBlocking {
        val ch = chapter(3)
        stages.failOn["p2"] = EngineFailure.Unavailable(EngineId.GOOGLE, "Watchdog: translate 50s")
        val t = translator()
        t.run(ch)
        val run = t.runs.value.getValue(ch)
        assertEquals(RunPhase.FAILED, run.phase)
        assertEquals(1, run.failedPages)
        val ps = pages(ch)
        assertTrue(StudioStage.TRANSLATED in ps[0].stages)
        assertFalse(StudioStage.TRANSLATED in ps[1].stages)
        assertTrue(StudioStage.TRANSLATED in ps[2].stages)
    }

    /**
     * A spent quota at one of his own models moves the batch to the next one, and the chapter finishes there.
     *
     * A spent key or a spent quota is that model's answer, not the chapter's: the batch steps down his own order
     * instead of stopping the chapter over it, and the page it happened on is asked again at the model it moved to.
     */
    @Test fun aSpentQuotaMovesTheBatchToTheNextModel() = runBlocking {
        val ch = chapter(4)
        settings.setBatchEngine(EngineId.CUSTOM)
        settings.setCustomKeys(
            listOf(
                CustomAiEntry("c1", "https://one.example/v1", "m-one"),
                CustomAiEntry("c2", "https://two.example/v1", "m-two"),
            ),
        )
        settings.setCustomSelectedKey("c1")
        stages.failOnEntry += "c1"
        val t = translator()

        t.run(ch, batch = true)

        val run = t.runs.value.getValue(ch)
        assertEquals("the chapter finished on the model it moved to", RunPhase.DONE, run.phase)
        assertTrue(
            "the run's own log says it moved: ${RunLog.snapshot().takeLast(3)}",
            RunLog.snapshot().any { it.contains("model moved: c1 -> c2") },
        )
        // The tick follows the key the run is on, so he can see which one is answering. His own pick is kept for the
        // end of the batch, which is where it comes back (aBatchThatEndsPutsHisOwnKeyBack).
        assertEquals("the tick did not follow the model the batch moved to", "c2", settings.current().customSelectedId)
        assertEquals(
            "the model that spent its quota was asked about one page, and the batch moved off it",
            listOf("p1"),
            stages.askedAt.filter { it.second == "c1" }.map { it.first },
        )
        assertEquals(
            "the model it moved to translated the chapter from the page it stopped on",
            listOf("p1", "p2", "p3", "p4"),
            stages.askedAt.filter { it.second == "c2" }.map { it.first },
        )
        assertEquals("every page of the chapter is translated", 4, run.done)
    }

    /**
     * A rate limit that keeps coming back moves the batch after three pages, not on the first one.
     *
     * A model that asks to be waited for is not a model that has stopped working: the engine has already waited the
     * provider's own number out, and one page that hit the limit is that page's failure - recorded, and the run carries
     * on. Three in a row is the provider that means it, and that is what moves the batch to the model before the one
     * that failed first, where the three are asked again and the chapter finishes.
     */
    @Test fun aRateLimitThatKeepsComingBackMovesTheBatchAfterThreePages() = runBlocking {
        val ch = chapter(4)
        settings.setBatchEngine(EngineId.CUSTOM)
        settings.setCustomKeys(
            listOf(
                CustomAiEntry("c1", "https://one.example/v1", "m-one"),
                CustomAiEntry("c2", "https://two.example/v1", "m-two"),
            ),
        )
        settings.setCustomSelectedKey("c1")
        stages.failOnEntry += "c1"
        stages.failOnEntryWith = EngineFailure.RateLimited(EngineId.CUSTOM)
        val t = translator()

        t.run(ch, batch = true)

        val run = t.runs.value.getValue(ch)
        assertEquals("the chapter did not finish on the model it moved to", RunPhase.DONE, run.phase)
        assertEquals(
            "the rate limit moved the batch before three pages in a row had hit it",
            // Two entries a page: the request itself and the one the run makes again behind it before the page is
            // recorded as failed. Three pages in a row, six asks, and then the batch moves.
            listOf("p1", "p1", "p2", "p2", "p3", "p3"),
            stages.askedAt.filter { it.second == "c1" }.map { it.first },
        )
        assertEquals(
            "the three pages that hit the limit were not asked again at the model the batch moved to",
            listOf("p1", "p2", "p3", "p4"),
            stages.askedAt.filter { it.second == "c2" }.map { it.first },
        )
        assertEquals("every page of the chapter is translated", 4, run.done)
    }

    /**
     * Three pages in a row at one of his own models moves the batch on, and all three are asked again there.
     *
     * His rule: three pages in a row is the model, not the page - so the pages that failed at it are not left behind
     * and are not skipped. The batch moves down his order and asks every one of the three again, in their order,
     * before it carries on past them.
     */
    @Test fun threePagesInARowMoveTheBatchToTheNextModelAndAskThemAgain() = runBlocking {
        val ch = chapter(4)
        settings.setBatchEngine(EngineId.CUSTOM)
        settings.setCustomKeys(
            listOf(
                CustomAiEntry("c1", "https://one.example/v1", "m-one"),
                CustomAiEntry("c2", "https://two.example/v1", "m-two"),
            ),
        )
        settings.setCustomSelectedKey("c1")
        stages.failOnEntry += "c1"
        // A model that has stopped answering without saying so: each page's own failure, three in a row.
        stages.failOnEntryWith = EngineFailure.Unavailable(EngineId.CUSTOM, "Watchdog: translate 45s")
        val t = translator()

        t.run(ch, batch = true)

        val run = t.runs.value.getValue(ch)
        assertEquals("the chapter finished on the model it moved to", RunPhase.DONE, run.phase)
        assertTrue(
            "the run's own log says it moved: ${RunLog.snapshot().takeLast(3)}",
            RunLog.snapshot().any { it.contains("model moved: c1 -> c2") },
        )
        assertEquals(
            "the batch moved on the third page that failed in a row, not before it",
            listOf("p1", "p2", "p3"),
            stages.askedAt.filter { it.second == "c1" }.map { it.first }.distinct(),
        )
        assertEquals(
            "all three that failed were asked again at the model it moved to, in their order, before the page after them",
            listOf("p1", "p2", "p3", "p4"),
            stages.askedAt.filter { it.second == "c2" }.map { it.first },
        )
        assertEquals("no page of the chapter is left as a page that failed", 0, run.failedPages)
        assertEquals("every page of the chapter is translated", 4, run.done)
        assertTrue(
            "every page is translated in the library too",
            pages(ch).all { StudioStage.TRANSLATED in it.stages },
        )
    }

    /**
     * A chapter he started by hand follows the same rule as a batch: three pages in a row move it on, and the three are
     * asked again at the key it moved to.
     *
     * His call (Dec 30): a hand-started chapter used to keep one model and stop on the third page, so the same chapter
     * behaved one way inside a batch and another way on its own. The assertions below are deliberately the batch test's,
     * one for one, because the two paths are meant to be the same path now. One thing is not shared: a hand run has no
     * end-of-run restore behind it, so it moves without writing the selection - the key he chose stays his.
     */
    @Test fun aChapterStartedByHandMovesAndAsksTheThreeAgainJustLikeABatch() = runBlocking {
        val ch = chapter(4)
        settings.setBatchEngine(EngineId.CUSTOM)
        settings.setCustomKeys(
            listOf(
                CustomAiEntry("c1", "https://one.example/v1", "m-one"),
                CustomAiEntry("c2", "https://two.example/v1", "m-two"),
            ),
        )
        settings.setCustomSelectedKey("c1")
        stages.failOnEntry += "c1"
        // A model that has stopped answering without saying so: each page's own failure, three in a row.
        stages.failOnEntryWith = EngineFailure.Unavailable(EngineId.CUSTOM, "Watchdog: translate 45s")
        val t = translator()

        t.run(ch)

        val run = t.runs.value.getValue(ch)
        assertEquals("the chapter finished on the model it moved to", RunPhase.DONE, run.phase)
        assertTrue(
            "the run's own log says it moved: ${RunLog.snapshot().takeLast(3)}",
            RunLog.snapshot().any { it.contains("model moved: c1 -> c2") },
        )
        assertEquals(
            "it moved on the third page that failed in a row, not before it",
            listOf("p1", "p2", "p3"),
            stages.askedAt.filter { it.second == "c1" }.map { it.first }.distinct(),
        )
        assertEquals(
            "all three that failed were asked again at the key it moved to, in their order, before the page after them",
            listOf("p1", "p2", "p3", "p4"),
            stages.askedAt.filter { it.second == "c2" }.map { it.first },
        )
        assertEquals("no page of the chapter is left as a page that failed", 0, run.failedPages)
        assertEquals("every page of the chapter is translated", 4, run.done)
        assertTrue("every page is translated in the library too", pages(ch).all { StudioStage.TRANSLATED in it.stages })
        assertEquals("the key he chose was replaced by the one that answered", "c1", settings.current().customSelectedId)
    }

    @Test fun continuingSelectedPagesCannotRedoOrCleanAnyOtherPage() = runBlocking<Unit> {
        val ch = chapter(4)
        settings.setBatchEngine(EngineId.QWEN15_LOCAL)
        val timeout = EngineFailure.Unavailable(EngineId.QWEN15_LOCAL, "Watchdog: translate 240s")
        stages.failOn["p2"] = timeout
        stages.failOn["p4"] = timeout
        val t = translator()
        t.run(ch)
        val before = pages(ch)
        assertEquals(listOf(true, false, true, false), before.map { StudioStage.TRANSLATED in it.stages })
        val alreadyTranslated = before[0]
        val selected = before[1]
        val untouched = before.filterNot { it.id == selected.id }.associateWith { bubbles(it) }
        val oldUnrelatedLayer = repo.files.file(StudioFiles.layer(alreadyTranslated.file, StudioFiles.CLEAN))
        val selectedLayer = repo.files.file(StudioFiles.layer(selected.file, StudioFiles.CLEAN))
        assertTrue(oldUnrelatedLayer.delete())
        assertTrue(selectedLayer.delete())
        stages.failOn.clear()
        stages.log.clear()
        stages.cleaned.clear()
        var resumeMarker: Long? = -1L
        stages.beforeReply = { resumeMarker = settings.studioRunChapter() }

        // The stale first ID must be discarded, and the unselected fourth page must stay failed.
        t.startRemainingPages(ch, setOf(alreadyTranslated.id, selected.id))
        val finished = withTimeout(10_000) { t.runs.first { it[ch]?.phase == RunPhase.DONE }.getValue(ch) }
        assertEquals(setOf(selected.id), finished.targetPageIds)
        assertEquals(1, finished.total)
        assertEquals(listOf("translate p2"), stages.log)
        assertEquals(listOf("p2"), stages.cleaned.map { it.first })
        assertNull("no chapter resume marker even while working", resumeMarker)
        val updated = repo.getPage(selected.id)!!
        assertTrue(StudioStage.TRANSLATED in updated.stages)
        assertNull(updated.failed)
        assertFalse(oldUnrelatedLayer.exists())
        for ((page, originalBubbles) in untouched) {
            assertEquals(page, repo.getPage(page.id))
            assertEquals(originalBubbles, bubbles(page))
        }
    }

    /**
     * An engine that has stopped answering properly used to fail every page of the chapter and pay for each of them,
     * with a repair call behind every one. [StudioTranslator.PAGES_IN_A_ROW_BEFORE_STOP] failures in a row end the run
     * on a failure the batch stops on, so the chapters behind this one wait for the user instead.
     */
    @Test fun pageAfterPageFailingTheSameWayStopsTheRun() = runBlocking {
        val ch = chapter(6)
        for (i in 1..6) stages.failOn["p$i"] = EngineFailure.Malformed(EngineId.GOOGLE)
        val t = translator()
        t.run(ch)
        val run = t.runs.value.getValue(ch)
        assertEquals(RunPhase.FAILED, run.phase)
        assertEquals(StudioTranslator.PAGES_IN_A_ROW_BEFORE_STOP, run.failedPages)
        val failure = run.failure!!
        assertTrue("the batch has to hold the rest of the series", StudioTranslator.stopsTheRun(failure))
        assertFalse("and not as the phone's own room", StudioTranslator.outOfRoom(failure))
        // The pages after the third were never paid for.
        // Each of the three is asked twice: once, and once more inside the same pass before it counts as failed.
        assertEquals(StudioTranslator.PAGES_IN_A_ROW_BEFORE_STOP * 2, stages.log.count { it.startsWith("translate ") })
    }

    /** Failures with a translated page between them are each page's own: the run carries on to the end. */
    @Test fun failuresThatAreNotInARowDoNotStopTheRun() = runBlocking {
        val ch = chapter(5)
        stages.failOn["p2"] = EngineFailure.Malformed(EngineId.GOOGLE)
        stages.failOn["p4"] = EngineFailure.Malformed(EngineId.GOOGLE)
        val t = translator()
        t.run(ch)
        val run = t.runs.value.getValue(ch)
        assertEquals(2, run.failedPages)
        // Five pages, and the two that failed were asked once more each.
        assertEquals(7, stages.log.count { it.startsWith("translate ") })
        assertTrue("the page after the last failure is still translated", StudioStage.TRANSLATED in pages(ch)[4].stages)
    }

    @Test fun anEngineThatReadsCropsFillsTheSourceTextAndATextEngineReadsAgain() = runBlocking {
        val ch = chapter(1)
        settings.setBatchEngine(EngineId.GEMINI)
        // The image mode is a choice now, and off by default: this test is about the engine reading the crops.
        settings.setSendImagesToEngine(true)
        translator().run(ch)
        var p = pages(ch).single()
        assertTrue(StudioStage.DETECTED in p.stages && StudioStage.READ in p.stages)
        assertEquals(listOf("read p1-0", "read p1-1"), bubbles(p).map { it.sourceText })
        assertTrue(stages.readFlags.single() == false)

        // A page detected without OCR text only: switching to a text engine reads it again.
        p = p.copy(stages = setOf(StudioStage.DETECTED))
        assertTrue(StudioTranslator.needsReading(p, read = true))
        assertFalse(StudioTranslator.needsReading(p, read = false))
    }

    @Test fun translateAgainKeepsDismissedBubblesAndDoesNotRedetectOrClean() = runBlocking {
        val ch = chapter(2)
        val t = translator()
        t.run(ch)
        val p1 = pages(ch)[0]
        val dismissed = bubbles(p1).first().copy(ignored = true)
        db.studio().updateBubble(dismissed)
        repo.updatePage(repo.getPage(p1.id)!!.let { it.copy(stages = it.stages + StudioStage.REVIEWED) })
        stages.log.clear()
        stages.cleaned.clear()
        t.run(ch, redo = true)
        assertEquals(listOf("translate p1", "translate p2"), stages.log)
        assertTrue("the existing clean layer is still usable", stages.cleaned.isEmpty())
        val after = bubbles(pages(ch)[0])
        assertEquals(dismissed, after.single { it.ignored })
        assertEquals(2, after.size)
        assertTrue(StudioStage.REVIEWED in pages(ch)[0].stages)
    }

    @Test fun chapterRetranslationPreservesHandEditsAndReviewButRefreshesMachineText() = runBlocking<Unit> {
        val ch = chapter(1)
        val t = translator()
        t.run(ch)
        val page = pages(ch).single()
        val (hand, machine) = bubbles(page)
        assertTrue("a first machine translation is in place", hand.translatedText.isNotBlank() && machine.translatedText.isNotBlank())
        repo.updateBubble(hand.copy(translatedText = "sentence typed by the editor", translationOwner = TranslationOwner.EDITED))
        repo.updatePage(page.copy(stages = page.stages + StudioStage.REVIEWED))
        stages.translationPrefix = "NEW:"

        t.run(ch, redo = true)
        val saved = bubbles(pages(ch).single())
        assertEquals("re-translate must not replace the editor's words", "sentence typed by the editor",
            saved.single { it.order == hand.order }.translatedText)
        assertEquals("the bubble is still marked as edited", TranslationOwner.EDITED, saved.single { it.id == hand.id }.translationOwner)
        assertTrue("unmodified machine text was refreshed", saved.single { it.order == machine.order }.translatedText.startsWith("NEW:"))
        assertTrue("a reviewed page stays reviewed", pages(ch).single().reviewed)
    }

    /** The default: Gemini is sent text, so the Studio's own OCR reads the page and no crop leaves the phone. */
    @Test fun geminiReadsTextByDefault() = runBlocking<Unit> {
        val ch = chapter(1)
        settings.setBatchEngine(EngineId.GEMINI)
        translator().run(ch)
        val p = pages(ch).single()
        assertTrue("the read pass ran", StudioStage.READ in p.stages)
        assertTrue("the OCR read the bubbles", stages.readFlags.all { it })
        assertTrue("nothing came from a crop", bubbles(p).none { it.sourceFromCrop })
    }

    @Test fun textEngineUsesOcrInPlaceAfterCropEngine() = runBlocking<Unit> {
        val ch = chapter(1)
        settings.setBatchEngine(EngineId.GEMINI)
        settings.setSendImagesToEngine(true)
        val t = translator()
        t.run(ch)
        val page = pages(ch).single()
        val before = bubbles(page)
        assertEquals(listOf("read p1-0", "read p1-1"), before.map { it.sourceText })
        assertTrue(before.all { it.sourceFromCrop })
        stages.log.clear()
        settings.setBatchEngine(EngineId.GOOGLE)
        t.run(ch, redo = true)
        val after = bubbles(page)
        assertEquals(listOf("read p1", "read p1", "translate p1"), stages.log)
        assertEquals(before.map { it.id to it.polygon }, after.map { it.id to it.polygon })
        assertEquals(listOf("boxed", "boxed"), after.map { it.sourceText })
        assertEquals(listOf("EN:boxed", "EN:boxed"), after.map { it.translatedText })
        assertTrue(after.none { it.sourceFromCrop })
    }

    private suspend fun legacyChapter(): Pair<Long, StudioPage> {
        val ch = chapter(1)
        translator().run(ch)
        val page = pages(ch).single()
        val (old, edited) = bubbles(page)
        db.studio().updateChapter(requireNotNull(repo.getChapter(ch)).copy(legacyTranslations = LegacyTranslations.ASK))
        repo.updateBubble(old.copy(translatedText = "old translation", translationOwner = TranslationOwner.LEGACY))
        repo.updateBubble(edited.copy(translatedText = "new hand edit", translationOwner = TranslationOwner.EDITED))
        repo.addBubble(old.copy(order = 2, translatedText = "", translationOwner = TranslationOwner.AUTO))
        stages.translationPrefix = "NEW:"
        return ch to page
    }

    @Test fun keepLegacyTextIsRememberedAndOnlyBlanksAreFilled() = runBlocking<Unit> {
        val (ch, page) = legacyChapter()
        translator().run(ch, redo = true, legacyChoice = LegacyTranslations.KEEP)
        assertEquals(LegacyTranslations.KEEP, repo.getChapter(ch)?.legacyTranslations)
        assertEquals(listOf("old translation", "new hand edit", "NEW:p1-a"), bubbles(page).map { it.translatedText })
        assertEquals(TranslationOwner.KEPT, bubbles(page).first().translationOwner)
        stages.translationPrefix = "NEXT:"
        translator().run(ch, redo = true)
        assertEquals(listOf("old translation", "new hand edit", "NEXT:p1-a"), bubbles(page).map { it.translatedText })
    }

    @Test fun noLegacyChoiceDoesNotStartAndReplaceOnlyUpdatesLegacyText() = runBlocking<Unit> {
        val (ch, page) = legacyChapter()
        stages.log.clear()
        translator().run(ch, redo = true)
        assertTrue(stages.log.isEmpty())
        assertEquals(LegacyTranslations.ASK, repo.getChapter(ch)?.legacyTranslations)
        assertTrue(StudioStage.TRANSLATED in pages(ch).single().stages)
        translator().run(ch, redo = true, legacyChoice = LegacyTranslations.REPLACE)
        assertEquals(LegacyTranslations.REPLACE, repo.getChapter(ch)?.legacyTranslations)
        assertEquals(listOf("NEW:p1-a", "new hand edit", "NEW:p1-a"), bubbles(page).map { it.translatedText })
    }

    /** Lets [passes] pages through, then holds every later page until the run is cancelled (the app killed). */
    private class CuttingGate(private val passes: Int) : RunGate {
        @Volatile var waits = 0
        override val userPaused = MutableStateFlow(false)
        override val ownPaused = MutableStateFlow(false)
        override fun setUserPaused(paused: Boolean) = Unit
        override fun setOwnPaused(paused: Boolean) = Unit
        override suspend fun await(engine: EngineId, batch: Boolean, paused: suspend (PauseReason?) -> Unit) {
            if (++waits > passes) awaitCancellation()
        }
    }

    /**
     * A Translate again cut short (killed or cancelled) is finished by the next ordinary run: the pages it had not
     * redone yet are waiting to be done, and nothing it already redid is done twice.
     */
    @Test fun aTranslateAgainCutShortIsFinishedByTheNextRun() = runBlocking<Unit> {
        val ch = chapter(3)
        translator().run(ch)
        stages.log.clear()
        // The redo translates the first; then the app dies before page 2.
        val gate = CuttingGate(passes = 1)
        val cut = translator().also { it.gate = gate }
        val job = launch(Dispatchers.Default) { cut.run(ch, redo = true) }
        // At the gate before page 2's translation: page 1's is saved.
        withTimeout(5_000) { while (gate.waits <= 1) delay(10) }
        job.cancelAndJoin()
        assertEquals(listOf("translate p1"), stages.log)
        assertEquals("pages 2 and 3 are marked to be done again", listOf(true, false, false), pages(ch).map { StudioStage.TRANSLATED in it.stages })
        stages.log.clear()
        // The next start resumes as an ordinary run (no redo flag): it finishes the redo.
        val next = translator()
        next.run(ch)
        assertEquals(listOf("translate p2", "translate p3"), stages.log)
        assertTrue(pages(ch).all { StudioStage.TRANSLATED in it.stages && StudioStage.CLEANED in it.stages })
        assertEquals(RunPhase.DONE, next.runs.value.getValue(ch).phase)
    }

    /** An engine that cannot be used stops a Translate again before it clears anything. */
    @Test fun aTranslateAgainThatCannotStartClearsNothing() = runBlocking<Unit> {
        val ch = chapter(2)
        translator().run(ch)
        resolver.failure = EngineFailure.MissingKey(EngineId.GEMINI)
        translator().run(ch, redo = true)
        assertTrue(pages(ch).all { StudioStage.TRANSLATED in it.stages })
    }

    @Test fun anEditedSourceTextIsWhatGetsTranslated() = runBlocking {
        val ch = chapter(1)
        val t = translator()
        t.run(ch)
        val p = pages(ch).single()
        val b = bubbles(p).first()
        db.studio().updateBubble(b.copy(sourceText = "fixed"))
        repo.updatePage(p.copy(stages = p.stages - StudioStage.TRANSLATED))
        t.run(ch)
        assertEquals("EN:fixed", bubbles(p).first().translatedText)
    }

    @Test fun oneBubbleIsTranslatedAgainWithTheBubblesBeforeItAsContext() = runBlocking {
        val ch = chapter(1)
        val t = translator()
        t.run(ch)
        val p = pages(ch).single()
        val second = bubbles(p)[1]
        db.studio().updateBubble(second.copy(sourceText = "corrected"))
        stages.log.clear(); stages.priors.clear()
        assertNull(t.retranslateBubble(second.id, p.id))
        assertEquals(listOf("translate p1"), stages.log)
        assertEquals(listOf("p1-a"), stages.priors.single().map { it.source })
        assertEquals("EN:corrected", bubbles(p)[1].translatedText)
        assertEquals("EN:p1-a", bubbles(p)[0].translatedText)
    }

    @Test fun aRetranslationReplyCannotOverwriteAnEditCommittedWhileItWasPending() = runBlocking<Unit> {
        val ch = chapter(1)
        val t = translator()
        t.run(ch)
        val p = pages(ch).single()
        val b = bubbles(p).single { it.order == 0 }
        val changed = b.copy(sourceText = "new source", translatedText = "new target")
        stages.beforeReply = { repo.updateBubble(changed) }

        val result = t.retranslateBubble(b.id, p.id)

        assertEquals(StudioTranslator.BUBBLE_EDIT_CHANGED, (result as? EngineFailure.Unavailable)?.reason)
        assertEquals(changed, repo.bubble(b.id))
    }

    @Test fun anInterveningPolygonChangeDoesNotBlockOrGetOverwrittenByRetranslation() = runBlocking<Unit> {
        val ch = chapter(1)
        val t = translator()
        t.run(ch)
        val p = pages(ch).single()
        val b = bubbles(p).single { it.order == 0 }
        val polygon = b.polygon.map { it.copy(x = it.x + 4f) }
        stages.translationPrefix = "NEW:"
        stages.beforeReply = { repo.updateBubble(b.copy(polygon = polygon)) }

        assertNull(t.retranslateBubble(b.id, p.id))
        val saved = repo.bubble(b.id)!!
        assertEquals(polygon, saved.polygon)
        assertEquals("NEW:${b.sourceText}", saved.translatedText)
    }

    @Test fun aPendingDraftCanVetoTheReplyBeforeItWritesTheRow() = runBlocking<Unit> {
        val ch = chapter(1)
        val t = translator()
        t.run(ch)
        val p = pages(ch).single()
        val b = bubbles(p).single { it.order == 0 }
        var draftChanged = false
        stages.beforeReply = { draftChanged = true }
        val result = t.retranslateBubble(b.id, p.id, stillWanted = { !draftChanged })
        assertEquals(StudioTranslator.BUBBLE_EDIT_CHANGED, (result as? EngineFailure.Unavailable)?.reason)
        assertEquals(b, repo.bubble(b.id))
    }

    @Test fun anEmptyRetranslationDoesNotOverwriteAUsableBubble() = runBlocking<Unit> {
        val ch = chapter(1)
        val t = translator()
        t.run(ch)
        val p = pages(ch).single()
        val old = bubbles(p).single { it.order == 0 }
        assertTrue(old.translatedText.isNotBlank())
        stages.blankTranslation = true

        val result = t.retranslateBubble(old.id, p.id)

        assertEquals(StudioTranslator.NO_BUBBLE_TRANSLATION, (result as? EngineFailure.Unavailable)?.reason)
        assertEquals(old, repo.bubble(old.id))
    }

    @Test fun retranslationDoesNotEraseHandCorrectedSourceOnAnOriginallyUnreadRegion() = runBlocking<Unit> {
        val ch = chapter(1)
        val t = translator()
        t.run(ch)
        val p = pages(ch).single()
        val original = bubbles(p).single { it.order == 0 }
        val corrected = original.copy(sourceText = "fixed by hand", region = original.region!!.copy(state = ReadState.UNREAD))
        db.studio().updateBubble(corrected)

        assertNull(t.retranslateBubble(corrected.id, p.id))

        val result = repo.bubble(corrected.id)!!
        assertEquals("fixed by hand", result.sourceText)
        assertEquals("EN:fixed by hand", result.translatedText)
        assertEquals(corrected.sourceFromCrop, result.sourceFromCrop)
    }

    @Test fun aBoxedBubbleIsReadTranslatedAndAddedLast() = runBlocking {
        val ch = chapter(1)
        val t = translator()
        t.run(ch)
        val p = pages(ch).single()
        val (id, failure) = t.addBubble(p.id, IntRect(5, 100, 95, 140), RegionKind.SFX)
        assertNull(failure)
        val added = bubbles(p).last()
        assertEquals(id, added.id)
        assertEquals(RegionKind.SFX, added.kind)
        assertEquals("boxed", added.sourceText)
        assertEquals("EN:boxed", added.translatedText)
        assertEquals(StudioTranslator.rect(IntRect(5, 100, 95, 140)), added.polygon)
    }

    @Test fun explicitlyBoxingAnEffectTranslatesItEvenWithGlobalSkip() = runBlocking<Unit> {
        settings.setSfxMode(SfxMode.SKIP)
        val ch = chapter(1)
        val t = translator()
        t.run(ch)
        val p = pages(ch).single()
        assertEquals(SfxMode.SKIP, stages.translationModes.last())

        val (id, failure) = t.addBubble(p.id, IntRect(5, 100, 95, 140), RegionKind.SFX)
        assertNull(failure)
        val added = bubbles(p).last()
        assertEquals(id, added.id)
        assertEquals(SfxMode.REPLACE, stages.translationModes.last())
        assertEquals("EN:boxed", added.translatedText)
        assertEquals("global Skip still keeps the original art", SfxEditMode.KEEP, added.sfx?.mode)
        assertEquals("the setting is untouched", SfxMode.SKIP, settings.current().sfxMode)
    }

    @Test fun aBoxedBubbleIsKeptWhenTheEngineCannotBeUsed() = runBlocking {
        val ch = chapter(1)
        translator().run(ch)
        val p = pages(ch).single()
        resolver.failure = EngineFailure.MissingKey(EngineId.GEMINI)
        val (id, failure) = translator().addBubble(p.id, IntRect(5, 100, 95, 140), RegionKind.ENCLOSED)
        assertEquals(EngineFailure.MissingKey(EngineId.GEMINI), failure)
        assertEquals(id, bubbles(p).last().id)
        assertEquals("", bubbles(p).last().translatedText)
    }

    @Test fun everyPageIsCleanedAfterEveryPageIsTranslated() = runBlocking {
        val ch = chapter(2)
        val t = translator()
        t.run(ch)
        assertEquals(listOf("p1", "p2"), stages.cleaned.map { it.first })
        pages(ch).forEach { p ->
            assertTrue(StudioStage.CLEANED in p.stages)
            assertTrue(repo.files.file(StudioFiles.layer(p.file, StudioFiles.CLEAN)).isFile)
        }
        // A second run has nothing left to clean.
        stages.cleaned.clear()
        t.run(ch)
        assertTrue(stages.cleaned.isEmpty())
    }

    @Test fun oldCleanFilesAreNotReusedAndReplacementTextInvalidatesTheNewLayer() = runBlocking<Unit> {
        val ch = chapter(1)
        val t = translator()
        t.run(ch)
        val p = pages(ch).single()
        val newClean = repo.files.file(StudioFiles.layer(p.file, StudioFiles.CLEAN))
        val oldClean = repo.files.file(StudioFiles.layer(p.file, "clean.png"))
        assertTrue(newClean.renameTo(oldClean))
        assertTrue(t.needsCurrentClean(p))
        assertTrue(t.cleanPage(p.id))
        assertTrue(newClean.isFile)
        assertTrue(oldClean.isFile)
        val effect = bubbles(p).first().copy(
            kind = RegionKind.SFX, translatedText = "", sfx = com.smnexstudio.panelglass.core.model.SfxEdit(
                mode = SfxEditMode.REPLACE,
                transform = com.smnexstudio.panelglass.core.model.SfxTransform(cx = 50f, cy = 30f),
            ),
        )
        repo.updateBubble(effect)
        assertFalse(t.needsCurrentClean(repo.getPage(p.id)!!))
        repo.updateBubble(effect.copy(translatedText = "Boom"))
        assertTrue(t.needsCurrentClean(repo.getPage(p.id)!!))
        assertTrue(t.cleanPage(p.id))
        repo.updateBubble(effect.copy(translatedText = " "))
        assertTrue(t.needsCurrentClean(repo.getPage(p.id)!!))
        assertFalse("a build based on the previous nonblank effect must not mark the page clean",
            repo.markCleanIfSfxUnchanged(p.id, setOf(effect.id)))
    }

    @Test fun aManualRectangleStaysProtectedAfterRoomRoundTripAndCleanup() = runBlocking<Unit> {
        val ch = chapter(1)
        val t = translator()
        t.run(ch)
        val p = pages(ch).single()
        val automatic = bubbles(p).first()
        val polygon = StudioTranslator.rect(IntRect(10, 10, 90, 60))
        // The run's own clean pass has already traced this page's balloons, so the bubble comes back marked. This test
        // is about an untagged rectangle, so the marker is cleared: that is the state it means to start from.
        val rect = automatic.copy(polygon = polygon, region = automatic.region!!.copy(preserveStudioPolygon = false))
        assertTrue("an untagged detected rectangle is still eligible", mayTraceBalloon(rect))
        db.studio().updateBubble(rect.copy(region = rect.region!!.copy(preserveStudioPolygon = true)))

        val loaded = repo.bubble(rect.id)!!
        assertFalse("the saved marker protects the same rectangle", mayTraceBalloon(loaded))
        repo.applyTracedBalloon(rect.id, polygon, polygon.dropLast(1))
        assertEquals("an outline that was already running also respects the marker", polygon, repo.bubble(rect.id)?.polygon)
        assertTrue(t.cleanPage(p.id))
        assertEquals(polygon, repo.bubble(rect.id)?.polygon)
        assertEquals(true, repo.bubble(rect.id)?.region?.preserveStudioPolygon)
    }

    /**
     * A page with nothing to clean is not cleaned: bubbles the cleaner leaves alone (dismissed here) and no cleaning
     * stroke mean the pass would hand back the original, so the original's own bytes become the layer.
     */
    @Test fun aPageWithNothingToCleanCopiesTheOriginal() = runBlocking<Unit> {
        val ch = chapter(1)
        val t = translator()
        t.run(ch)
        val p = pages(ch).single()
        bubbles(p).forEach { repo.updateBubble(it.copy(ignored = true)) }
        repo.updatePage(repo.getPage(p.id)!!.let { it.copy(stages = StageRules.afterCleanInputChange(it.stages)) })
        stages.cleaned.clear()

        assertTrue(t.cleanPage(p.id))
        assertTrue("the cleaner never runs over a page with nothing to remove", stages.cleaned.isEmpty())
        assertEquals(
            "the layer is the original, byte for byte",
            repo.files.file(p.file).readBytes().toList(), repo.files.file(StudioFiles.layer(p.file, StudioFiles.CLEAN)).readBytes().toList(),
        )
        assertTrue(StudioStage.CLEANED in repo.getPage(p.id)!!.stages)
    }

    /**
     * A balloon whose paper never turns up keeps its box, and says so. Without the marker the page read as still to
     * trace on every open, and was cleaned from scratch again for a balloon that will never trace.
     */
    @Test fun aBubbleTooSmallToTraceIsMarkedSoThePageIsNotCleanedAgain() = runBlocking<Unit> {
        val ch = chapter(1)
        val t = translator()
        t.run(ch)
        val p = pages(ch).single()
        // The run's clean pass has already marked this page's balloons; the test starts from an untagged rectangle.
        val tiny = bubbles(p).first().let {
            it.copy(polygon = StudioTranslator.rect(IntRect(10, 10, 14, 14)), region = it.region!!.copy(preserveStudioPolygon = false))
        }
        repo.updateBubble(tiny)
        repo.updatePage(repo.getPage(p.id)!!.let { it.copy(stages = StageRules.afterCleanInputChange(it.stages)) })
        assertTrue("a detected rectangle starts out eligible", mayTraceBalloon(repo.bubble(tiny.id)!!))

        assertTrue(t.cleanPage(p.id))
        assertFalse("the page is not cleaned again for this bubble", mayTraceBalloon(repo.bubble(tiny.id)!!))
        assertEquals(StudioTranslator.rect(IntRect(10, 10, 14, 14)), repo.bubble(tiny.id)?.polygon)
    }

    /** The marker goes on the shape that was traced, never on a shape someone changed while the trace ran. */
    @Test fun theTracedMarkerDoesNotOverwriteALaterEdit() = runBlocking<Unit> {
        val ch = chapter(1)
        translator().run(ch)
        val p = pages(ch).single()
        // The run's clean pass has already marked this bubble; the test starts from an untagged one.
        val first = bubbles(p).first()
        repo.updateBubble(first.copy(region = first.region!!.copy(preserveStudioPolygon = false)))
        val b = repo.bubble(first.id)!!
        val box = StudioTranslator.rect(IntRect(10, 10, 90, 60))
        val drawn = StudioTranslator.rect(IntRect(5, 5, 40, 40))
        repo.updateBubble(b.copy(polygon = drawn))
        repo.markBalloonTraced(b.id, box)
        assertFalse("the drawn shape is not tagged by a trace of the box it replaced", repo.bubble(b.id)!!.region?.preserveStudioPolygon == true)
        repo.markBalloonTraced(b.id, drawn)
        assertTrue(repo.bubble(b.id)!!.region?.preserveStudioPolygon == true)
    }

    @Test fun cleaningAPageUsesItsBubblesAndStrokes() = runBlocking {
        val ch = chapter(1)
        val t = translator()
        t.run(ch)
        val p = pages(ch).single()
        val stroke = BrushStroke(BrushMode.CLEAN, 6f, listOf(Pt(10f, 10f), Pt(20f, 20f)))
        StrokeStore.write(repo.files.file(StudioFiles.layer(p.file, StudioFiles.STROKES)), listOf(stroke))
        repo.updatePage(p.copy(stages = StageRules.afterCleanInputChange(p.stages)))
        stages.cleaned.clear()
        assertTrue(t.cleanPage(p.id))
        val (_, bubbles, strokes) = stages.cleaned.single()
        assertEquals(2, bubbles.size)
        assertEquals(listOf(stroke), strokes)
        assertTrue(StudioStage.CLEANED in repo.getPage(p.id)!!.stages)
    }

    // ---- fakes ---------------------------------------------------------------------------------

    // ---- runs in the background: the gate, pause, and a run cut short --------------------------------------------

    /** A gate that holds the run at its first page with [reason] until [open] is completed, and counts every wait. */
    private class HoldingGate(val reason: PauseReason) : RunGate {
        val open = CompletableDeferred<Unit>()
        @Volatile var waits = 0
        override val userPaused = MutableStateFlow(false)
        override val ownPaused = MutableStateFlow(false)
        override fun setUserPaused(paused: Boolean) { userPaused.value = paused }
        override fun setOwnPaused(paused: Boolean) { ownPaused.value = paused }
        override suspend fun await(engine: EngineId, batch: Boolean, paused: suspend (PauseReason?) -> Unit) {
            waits++
            if (open.isCompleted) return
            paused(reason)
            open.await()
            paused(null)
        }
    }

    /** Settings in memory for started runs: they write them more than once (a file-backed DataStore fails on Windows). */
    private val memorySettings = SettingsRepository(MemoryDataStore())
    private fun backgroundTranslator() = StudioTranslator(repo, stages, FakeLoader, resolver, memorySettings)

    /** Before every page of every phase the run asks the gate; while held it says why and does nothing. */
    @Test fun aHeldRunWaitsBeforeItsNextPageAndSaysWhy() = runBlocking<Unit> {
        val ch = chapter(2)
        val gate = HoldingGate(PauseReason.HOT)
        val t = translator().also { it.gate = gate }
        val job = launch(Dispatchers.Default) { t.run(ch) }
        withTimeout(5_000) { t.runs.first { it[ch]?.paused == PauseReason.HOT } }
        assertTrue("nothing is read while held", stages.log.isEmpty())
        assertEquals(RunPhase.READING, t.runs.value.getValue(ch).phase)
        gate.open.complete(Unit)
        job.join()
        assertEquals(RunPhase.DONE, t.runs.value.getValue(ch).phase)
        assertNull(t.runs.value.getValue(ch).paused)
        assertEquals("2 reads, 2 translations, 2 cleans", 6, gate.waits)
    }

    /** A run cut short (the app killed) is offered when the app opens, and starts only when the user says yes. */
    @Test fun aRunCutShortIsOfferedAtTheNextOpenAndStartsWhenHeSaysYes() = runBlocking<Unit> {
        val ch = chapter(2)
        val t = backgroundTranslator()
        val s = memorySettings
        s.setStudioRunChapter(ch) // as a killed process leaves it
        assertEquals(ch, t.pendingResume())
        // Nothing has started: the question is the whole of what opening the app did.
        assertNull(t.runs.value[ch])
        assertTrue("nothing is read before he answers", stages.log.isEmpty())
        t.resumePending()
        withTimeout(10_000) { t.runs.first { it[ch]?.phase == RunPhase.DONE } }
        assertTrue(pages(ch).all { StudioStage.TRANSLATED in it.stages })
        withTimeout(5_000) { while (s.studioRunChapter() != null) delay(10) }
        // The message goes when it is read.
        t.dismiss(ch)
        assertNull(t.runs.value[ch])
    }

    /** "Not now" leaves the run exactly where it stopped, and the next open offers it again. */
    @Test fun aRunCutShortHeLeftForLaterIsOfferedAgain() = runBlocking<Unit> {
        val ch = chapter(2)
        val t = backgroundTranslator()
        val s = memorySettings
        s.setStudioRunChapter(ch)
        assertEquals(ch, t.pendingResume())
        t.dismissPending()
        assertNull(t.runs.value[ch])
        assertTrue("nothing is translated after Not now", stages.log.isEmpty())
        assertEquals("the record stays, so the next open asks again", ch, s.studioRunChapter())
        // A restart is a new translator: it asks again.
        assertEquals(ch, backgroundTranslator().pendingResume())
    }

    @Test fun nothingIsOfferedWhenNoRunWasCutShort() = runBlocking<Unit> {
        val ch = chapter(1)
        val t = backgroundTranslator()
        assertNull(t.pendingResume())
        assertNull(t.runs.value[ch])
    }

    /** Cancel ends a run held at the gate, forgets it, and clears the user's pause for the next run. */
    @Test fun cancellingAHeldRunEndsItAndForgetsIt() = runBlocking<Unit> {
        val ch = chapter(2)
        val gate = HoldingGate(PauseReason.USER)
        val t = backgroundTranslator().also { it.gate = gate }
        val s = memorySettings
        t.pause()
        t.start(ch)
        withTimeout(5_000) { t.runs.first { it[ch]?.paused == PauseReason.USER } }
        assertEquals(ch, s.studioRunChapter())
        t.cancel(ch)
        assertEquals(RunPhase.CANCELLED, t.runs.value.getValue(ch).phase)
        assertFalse(t.userPaused.value)
        withTimeout(5_000) { while (s.studioRunChapter() != null) delay(10) }
        assertTrue(stages.log.isEmpty())
    }

    private object FakeLoader : PageLoader {
        override fun load(file: File, budgetPixels: Int) = LoadedPage(Bitmap.createBitmap(100, 150, Bitmap.Config.ARGB_8888).also { it.density = file.readText().drop(1).toInt() }, 1f)
    }

    /** Pages are told apart by the number the loader writes into the bitmap's density. */
    private class ScriptedStages : StudioStages {
        /** Custom AI entries that have stopped answering: every page fails while the run is on one of them. */
        val failOnEntry = mutableSetOf<String>()
        /** What such an entry answers with, when a test needs a failure that is the page's and not the run's. */
        var failOnEntryWith: EngineFailure? = null
        val log = mutableListOf<String>()

        /** Every stage call in the order it happened, so a test can say which pass came first. */
        val order = mutableListOf<String>()
        val priors = mutableListOf<List<ContextPair>>()
        val readFlags = mutableListOf<Boolean>()
        val translationModes = mutableListOf<SfxMode>()
        val failOn = mutableMapOf<String, EngineFailure>()
        var translationPrefix = "EN:"
        var blankTranslation = false
        var beforeReply: suspend () -> Unit = {}

        /** Every config a stage was called with, so a test can pin what a run actually used. */
        val configs = mutableListOf<TranslateConfig>()
        /** Each page's name with the Custom entry it was asked at, in the order the pass asked them. */
        val askedAt = mutableListOf<Pair<String, String?>>()

        /** The cache entry each translate was keyed by, page by page: what the run's key is pinned to. */
        val cacheAt = mutableListOf<Pair<String, String?>>()

        private fun name(b: Bitmap) = "p${b.density}"

        override suspend fun detect(bitmap: Bitmap, cfg: TranslateConfig): List<TextRegion> {
            val n = name(bitmap)
            configs += cfg
            log += "detect $n"
            val read = !cfg.readsCrops
            readFlags += read
            return listOf("a", "b").mapIndexed { i, s ->
                val box = IntRect(10, 10 + i * 60, 90, 60 + i * 60)
                if (!read) TextRegion.unread(box, RegionKind.ENCLOSED).copy(container = null)
                else TextRegion(bbox = box, kind = RegionKind.ENCLOSED, text = "$n-$s", lines = listOf(TextLine(box, "$n-$s")))
            }
        }

        /** Pages cleaned, in order, with the bubbles and strokes each was given (kept apart from [log]). */
        val cleaned = mutableListOf<Triple<String, List<Bubble>, List<BrushStroke>>>()

        override fun clean(bitmap: Bitmap, bubbles: List<Bubble>, strokes: List<BrushStroke>): Bitmap {
            cleaned += Triple(name(bitmap), bubbles, strokes)
            order += "clean ${name(bitmap)}"
            return bitmap.copy(Bitmap.Config.ARGB_8888, false)
        }

        override suspend fun read(bitmap: Bitmap, rect: IntRect, cfg: TranslateConfig, kind: RegionKind): TextRegion {
            log += "read ${name(bitmap)}"
            if (cfg.readsCrops) return TextRegion.unread(rect, kind)
            return TextRegion(bbox = rect, kind = kind, text = "boxed", lines = listOf(TextLine(rect, "boxed")), container = rect)
        }

        override suspend fun translate(
            bitmap: Bitmap, regions: List<TextRegion>, cfg: TranslateConfig, prior: List<ContextPair>, chapterId: Long?,
        ): TranslationPipeline.StudioTranslation {
            val n = name(bitmap)
            log += "translate $n"
            order += "translate $n"
            askedAt += n to cfg.customEntryId
            cacheAt += n to cfg.cacheEntryId
            priors += prior
            translationModes += cfg.sfxMode
            failOn[n]?.let { throw EngineException(it) }
            // A model that has stopped answering: every page fails while the run is on this entry.
            if (cfg.customEntryId != null && cfg.customEntryId in failOnEntry) {
                throw EngineException(failOnEntryWith ?: EngineFailure.QuotaExceeded(EngineId.CUSTOM))
            }
            val read = regions.mapIndexed { i, r -> if (r.unread) r.copy(text = "read $n-$i", state = ReadState.READ) else r }
            val out = read.map { if (blankTranslation) " " else translationPrefix + it.text }
            beforeReply()
            return TranslationPipeline.StudioTranslation(read, out, read.zip(out) { r, t -> ContextPair(r.text, t) }.takeLast(2))
        }
    }

    private class FakeResolver : EngineResolver {
        var failure: EngineFailure? = null
        val asked = mutableListOf<EngineId>()
        override suspend fun resolveSelected() = error("the Studio resolves the engine it was given")
        override suspend fun resolve(id: EngineId): EngineResolution {
            asked += id
            return failure?.let { EngineResolution.Failed(it) } ?: EngineResolution.Ready(object : TranslationEngine {
                override val id = id
                override val acceptsImages = false
                override suspend fun translate(req: TranslateRequest): List<TranslatedItem> = error("not called")
            })
        }
    }

    /**
     * A rate limit is the page's own: it is not a reason to move the batch off a model that is working.
     *
     * The engine waits the provider's own number out before it says this, so a 429 that reaches the run has already
     * been retried. One page that hit it is recorded and the chapter carries on at the same model; three pages in a row
     * still move the ladder, which is the case a provider that really has stopped answering looks like.
     */
    @Test fun aRateLimitOnOnePageDoesNotMoveTheBatch() = runBlocking {
        val ch = chapter(4)
        settings.setBatchEngine(EngineId.CUSTOM)
        settings.setCustomKeys(
            listOf(
                CustomAiEntry("c1", "https://one.example/v1", "m-one"),
                CustomAiEntry("c2", "https://two.example/v1", "m-two"),
            ),
        )
        settings.setCustomSelectedKey("c1")
        stages.failOn["p1"] = EngineFailure.RateLimited(EngineId.CUSTOM, retryAfterMs = 2_000)
        val t = translator()

        t.run(ch, batch = true)

        assertFalse(
            "the batch moved off a model that only asked it to wait: ${RunLog.snapshot().takeLast(3)}",
            RunLog.snapshot().any { it.contains("model moved: c1 -> c2") },
        )
        assertEquals("the tick moved off his own model", "c1", settings.current().customSelectedId)
        // The page that hit the limit is that page's failure, recorded where the tile shows it - not the chapter's, and
        // not a reason to move the batch.
        assertTrue(
            "the page that hit the limit was not recorded as a page failure",
            t.runs.value.getValue(ch).phase == RunPhase.FAILED || t.runs.value.getValue(ch).failedPages > 0,
        )
    }

    /**
     * A move off a model does not move the cache key with it.
     *
     * The ladder is the app's own doing, so the pages it answers after a move are keyed by the entry the run started on:
     * keyed by the one answering, every entry written before the move is lost to the pages after it, and a fallback
     * burns the chapter's cache. A change he makes himself starts a new run on the new entry, which is what draws the
     * pages again.
     */
    @Test fun aMoveOffAModelLeavesTheCacheKeyOnTheOneTheRunStartedWith() = runBlocking {
        val ch = chapter(4)
        settings.setBatchEngine(EngineId.CUSTOM)
        settings.setCustomKeys(
            listOf(
                CustomAiEntry("c1", "https://one.example/v1", "m-one"),
                CustomAiEntry("c2", "https://two.example/v1", "m-two"),
            ),
        )
        settings.setCustomSelectedKey("c1")
        stages.failOnEntry += "c1"
        val t = translator()

        t.run(ch, batch = true)

        assertTrue(
            "the run moved: ${RunLog.snapshot().takeLast(3)}",
            RunLog.snapshot().any { it.contains("model moved: c1 -> c2") },
        )
        // The line says what moved it, so a log with no failure beside it can still be read.
        assertTrue(
            "the line does not say why it moved: ${RunLog.snapshot().takeLast(3)}",
            RunLog.snapshot().any { it.contains("at page 0: QuotaExceeded") },
        )
        val after = stages.cacheAt.filter { (page, _) -> stages.askedAt.any { it.first == page && it.second == "c2" } }
        assertTrue("no page was asked at the model the batch moved to", after.isNotEmpty())
        assertEquals(
            "the cache key moved off the entry the run started on",
            setOf("c1"), after.map { (_, entry) -> entry }.toSet(),
        )
    }

    /**
     * The clean pass runs after every page of the chapter has been translated.
     *
     * A page is translated and then the chapter's pages are cleaned, in the same order: cleaning a page while the pages
     * after it are still being translated is work done on an answer that has not arrived, and the unit at a join is
     * cleaned as the page between its two pages, in that same pass.
     */
    @Test fun everyPageIsTranslatedBeforeTheCleanPassStarts() = runBlocking {
        val ch = chapter(4)
        val t = translator()

        t.run(ch)

        val firstClean = stages.order.indexOfFirst { it.startsWith("clean ") }
        val lastTranslate = stages.order.indexOfLast { it.startsWith("translate ") }
        assertTrue("the clean pass never ran: ${stages.order}", firstClean > 0)
        assertTrue("nothing was translated: ${stages.order}", lastTranslate >= 0)
        assertTrue(
            "a page was cleaned before the last page was translated: ${stages.order}",
            firstClean > lastTranslate,
        )
    }

    @Test fun theStudiosTranslationUsesTheStoredPatchQuality() = runBlocking {
        settings.setPatchQuality(60)
        val ch = chapter(2)
        translator().run(ch)
        assertTrue(stages.configs.isNotEmpty())
        assertEquals(setOf(60), stages.configs.map { it.patchQuality }.toSet())
    }

    /**
     * A chapter run, and a summary beside it, translate with the batch choice in Settings - never with the engine the
     * reader is set to, which is the other of the two choices and has its own call sites.
     */
    @Test fun theBatchChoiceIsTheStudiosEngineNotTheReaders() = runBlocking {
        settings.setReaderEngine(EngineId.GEMINI)
        settings.setBatchEngine(EngineId.QWEN15_LOCAL)
        val ch = chapter(2)
        translator().run(ch)
        assertEquals(setOf(EngineId.QWEN15_LOCAL), stages.configs.map { it.engineId }.toSet())
        assertEquals(listOf(EngineId.QWEN15_LOCAL), resolver.asked)
    }

}
