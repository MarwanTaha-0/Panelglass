package com.smnexstudio.panelglass.feature.studio.translate

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.ImportTarget
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.data.repo.TrashRestore
import com.smnexstudio.panelglass.core.data.source.SystemSourceFolders
import com.smnexstudio.panelglass.core.data.studio.OnlineCovers
import com.smnexstudio.panelglass.core.data.studio.StudioFiles
import com.smnexstudio.panelglass.core.data.studio.TrashKind
import com.smnexstudio.panelglass.core.engine.EngineResolution
import com.smnexstudio.panelglass.core.engine.KeyBlocks
import com.smnexstudio.panelglass.core.engine.EngineResolver
import com.smnexstudio.panelglass.core.engine.TranslationEngine
import com.smnexstudio.panelglass.core.engine.mt.LanguagePackStore
import com.smnexstudio.panelglass.core.model.BatchItem
import com.smnexstudio.panelglass.core.model.BatchProblem
import com.smnexstudio.panelglass.core.model.BatchQueue
import com.smnexstudio.panelglass.core.model.BatchSource
import com.smnexstudio.panelglass.core.model.BatchStatus
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.ContextPair
import com.smnexstudio.panelglass.core.model.EngineException
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.ProblemKind
import com.smnexstudio.panelglass.core.model.Pt
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.SaveFailure
import com.smnexstudio.panelglass.core.model.RunLog
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.core.model.StudioStage
import com.smnexstudio.panelglass.core.model.TextLine
import com.smnexstudio.panelglass.core.model.TextRegion
import com.smnexstudio.panelglass.core.model.TranslateConfig
import com.smnexstudio.panelglass.core.model.TranslateRequest
import com.smnexstudio.panelglass.core.model.TranslatedItem
import com.smnexstudio.panelglass.core.pipeline.TranslationPipeline
import com.smnexstudio.panelglass.feature.studio.ChapterViewModel
import com.smnexstudio.panelglass.feature.studio.MemoryDataStore
import com.smnexstudio.panelglass.feature.studio.TestViewModels
import com.smnexstudio.panelglass.feature.studio.batch.BatchHold
import com.smnexstudio.panelglass.feature.studio.export.DirTargets
import com.smnexstudio.panelglass.feature.studio.export.ExportError
import com.smnexstudio.panelglass.feature.studio.export.ExportFormat
import com.smnexstudio.panelglass.feature.studio.export.ExportPhase
import com.smnexstudio.panelglass.feature.studio.export.FakeComposer
import com.smnexstudio.panelglass.feature.studio.export.PageQuality
import com.smnexstudio.panelglass.feature.studio.export.StudioExporter
import com.smnexstudio.panelglass.feature.studio.importer.StudioImporter
import com.smnexstudio.panelglass.feature.studio.importer.StudioImporterTest.PickedFiles
import com.smnexstudio.panelglass.feature.studio.source.BackgroundGuard
import com.smnexstudio.panelglass.feature.studio.source.BatchCopy
import com.smnexstudio.panelglass.feature.studio.source.ChapterCopier
import com.smnexstudio.panelglass.feature.studio.source.ChapterFormat
import com.smnexstudio.panelglass.feature.studio.source.ChapterImport
import com.smnexstudio.panelglass.feature.studio.source.ChapterSave
import com.smnexstudio.panelglass.feature.studio.source.ChapterWriter
import com.smnexstudio.panelglass.feature.studio.source.CoverChoices
import com.smnexstudio.panelglass.feature.studio.source.CoverPick
import com.smnexstudio.panelglass.feature.studio.source.MihonScan
import com.smnexstudio.panelglass.feature.studio.source.MihonUi
import com.smnexstudio.panelglass.feature.studio.source.MihonViewModel
import com.smnexstudio.panelglass.feature.studio.source.MihonViewModel.GateChoice
import com.smnexstudio.panelglass.feature.studio.source.SaveDestination
import com.smnexstudio.panelglass.feature.studio.source.SourceArchive
import com.smnexstudio.panelglass.feature.studio.source.SourceChapter
import com.smnexstudio.panelglass.feature.studio.source.SourceEntry
import com.smnexstudio.panelglass.feature.studio.source.SourceGone
import com.smnexstudio.panelglass.feature.studio.source.SourceSeries
import com.smnexstudio.panelglass.feature.studio.source.SourceTree
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowStatFs

/** A batch of chapters: the order it works in, where it comes back after a kill, and its pause and cancel. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StudioBatchRunnerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb
    private lateinit var repo: StudioRepository
    private lateinit var root: File
    private val stages = BatchStages()
    private val resolver = BatchResolver()
    private val settings = SettingsRepository(MemoryDataStore())

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        root = File(context.filesDir, "batch-test").apply { deleteRecursively(); mkdirs() }
        repo = StudioRepository(db, StudioFiles(File(root, "studio")))
    }

    @After fun tearDown() {
        // Every runner this test built is stopped, and waited for, before the database it was reading closes. A drive
        // that outlives its test writes into a closed database on its own thread, and that exception is reported
        // against whichever test happens to be running by then - the leak that kept landing on a screenshot class.
        mihonModels.clear()
        runBlocking { withTimeout(10_000) { runners.forEach { it.shutdown() } } }
        db.close()
        root.deleteRecursively()
    }

    /** The runners this test built, so [tearDown] can stop them. */
    private val mihonModels = TestViewModels()
    private val runners = mutableListOf<StudioBatchRunner>()

    /** A runner over this test's repository and settings, built through here so it is always stopped afterwards. */
    private fun runnerFor(
        translator: StudioTranslator,
        saver: ChapterWriter = ChapterWriter.None,
        copier: ChapterCopier = ChapterCopier.None,
        blocks: KeyBlocks = KeyBlocks(),
    ) = StudioBatchRunner(translator, repo, settings, saver, copier, blocks = blocks).also { runners += it }

    /**
     * The cancel a row or a sheet gives: the batch that was on screen when the press was made, by its stamp.
     *
     * A press names the batch it was drawn for and stops that one and nothing else, so a test pressing cancel on the
     * batch in front of it passes the stamp of that batch.
     */
    private fun StudioBatchRunner.cancelNow(removeSaved: Boolean = false) {
        val stamp = queue.value?.startedAt ?: return
        cancel(stamp, removeSaved)
    }

    private fun translator() = StudioTranslator(repo, stages, BatchLoader, resolver, settings)

    /** A chapter of [n] pages named p1..pn, each with two bubbles. */
    private suspend fun chapter(n: Int): Long {
        val pages = (1..n).map { i ->
            val (rel, dir) = repo.files.newPageDir()
            File(dir, "original.png").writeText("p$i")
            StudioPage(chapterId = 0, index = 0, file = "$rel/original.png", width = 100, height = 150)
        }
        return repo.import(ImportTarget.NewManga(Manga(title = "M", srcLang = Lang.JA, tgtLang = Lang.EN), Chapter(mangaId = 0)), pages)
    }

    private suspend fun translated(ch: Long) = repo.pageList(ch).all { StudioStage.TRANSLATED in it.stages }

    /** A gate that holds every page until it is opened, and reports the reason while it does. */
    private class HoldingGate : RunGate {
        val open = CompletableDeferred<Unit>()
        override val userPaused = MutableStateFlow(false)
        override val ownPaused = MutableStateFlow(false)
        override fun setUserPaused(paused: Boolean) { userPaused.value = paused }
        override fun setOwnPaused(paused: Boolean) { ownPaused.value = paused }
        override suspend fun await(engine: EngineId, batch: Boolean, paused: suspend (PauseReason?) -> Unit) {
            if (open.isCompleted) return
            paused(PauseReason.USER)
            open.await()
            paused(null)
        }
    }

    /** A gate that lets the first page through and holds from the second on, so a page can be in flight when it is read. */
    private class HoldFromSecondPage : RunGate {
        val open = CompletableDeferred<Unit>()
        private var pages = 0
        override val userPaused = MutableStateFlow(false)
        override val ownPaused = MutableStateFlow(false)
        override fun setUserPaused(paused: Boolean) { userPaused.value = paused }
        override fun setOwnPaused(paused: Boolean) { ownPaused.value = paused }
        override suspend fun await(engine: EngineId, batch: Boolean, paused: suspend (PauseReason?) -> Unit) {
            if (++pages == 1) return
            paused(PauseReason.USER)
            open.await()
            paused(null)
        }
    }

    /**
     * A batch that ends puts his own key back.
     *
     * While a batch exists the tick follows the key that is answering, so he can see which one is working; the key he
     * picked is his, and it comes back when the batch finishes or is cancelled. A batch a killed process left resumable
     * keeps the working key instead - the restore waits for the batch, not for the next open.
     */
    @Test fun aBatchThatEndsPutsHisOwnKeyBack() = runBlocking<Unit> {
        val ch = chapter(2)
        settings.setCustomKeys(
            listOf(
                CustomAiEntry("c1", "https://one.example/v1", "m-one"),
                CustomAiEntry("c2", "https://two.example/v1", "m-two"),
            ),
        )
        settings.setCustomSelectedKey("c1")
        val gate = HoldingGate()
        val translator = translator().also { it.gate = gate }
        val runner = runnerFor(translator)
        runner.start(listOf(ch))
        withTimeout(10_000) { translator.runs.first { it[ch]?.paused == PauseReason.USER } }
        // What the run's own ladder does when it moves off a model: the tick follows the key that is answering.
        settings.setCustomSelectedKey("c2")

        gate.open.complete(Unit)
        // Waited for the key itself, not for the queue: the queue reads all-done a step before the drive's own end
        // writes his key back, and a test that asserts on that read is a test that fails on the machine's load.
        withTimeout(20_000) { while (settings.current().customSelectedId != "c1") delay(10) }

        assertEquals("his own key did not come back when the batch ended", "c1", settings.current().customSelectedId)
    }

    /**
     * A new run gives every key its chance again.
     *
     * A key that refused is blocked for the run it refused in, and that must not outlive the run: the next batch asks
     * it again rather than leaving it banned until the app restarts.
     */
    @Test fun aNewRunGivesEveryKeyItsChanceAgain() = runBlocking<Unit> {
        val ch = chapter(1)
        val blocks = KeyBlocks()
        blocks.refusedForRun("c2")
        assertTrue("the key was not blocked to begin with", blocks.isBlocked("c2"))
        val gate = HoldingGate()
        val translator = translator().also { it.gate = gate }
        val runner = runnerFor(translator, blocks = blocks)
        runner.start(listOf(ch))
        withTimeout(10_000) { translator.runs.first { it[ch]?.paused == PauseReason.USER } }

        assertFalse("the run kept the key blocked from the run before it", blocks.isBlocked("c2"))

        gate.open.complete(Unit)
        withTimeout(20_000) { translated(ch) }
    }

    /**
     * A batch that fails puts his own key back, once, through the same end the other endings use.
     *
     * The three endings are one path - the drive's own end - so a failure has to restore exactly as a finish does. Once
     * is the restore's own doing: it takes the held key out of the store, so nothing is left to write a second time and
     * a pick he makes afterwards is not overwritten by a stale one.
     */
    @Test fun aBatchThatFailsPutsHisOwnKeyBackOnce() = runBlocking<Unit> {
        val ch = chapter(1)
        settings.setCustomKeys(
            listOf(
                CustomAiEntry("c1", "https://one.example/v1", "m-one"),
                CustomAiEntry("c2", "https://two.example/v1", "m-two"),
            ),
        )
        settings.setCustomSelectedKey("c1")
        // A page that throws: the chapter fails on its own content, which is how a batch ends other than by finishing.
        stages.failChapter = ch
        val gate = HoldingGate()
        val translator = translator().also { it.gate = gate }
        val runner = runnerFor(translator)
        runner.start(listOf(ch))
        withTimeout(10_000) { translator.runs.first { it[ch]?.paused == PauseReason.USER } }
        // What the run's own ladder does when it moves off a model.
        settings.setCustomSelectedKey("c2")
        gate.open.complete(Unit)
        withTimeout(20_000) { while (settings.current().customSelectedId != "c1") delay(10) }

        assertEquals("his own key did not come back when the batch failed", "c1", settings.current().customSelectedId)

        // Once: a pick he makes after the failure is not overwritten by a restore that still held something.
        settings.setCustomSelectedKey("c2")
        settings.restoreCustomSelection()
        assertEquals("a second restore wrote his key back again", "c2", settings.current().customSelectedId)
    }

    /**
     * A cancel that hands the room to a waiting batch leaves the restore to the batch that is still going.
     *
     * The cancelled drive puts his key back on its way out, and the batch behind it keeps its own until its own end. With
     * that restore outside the lock a start takes, the two could cross: the new run remembered its starting point, then
     * the old drive wrote his key back in the middle of it, and the new run's end found nothing left to restore - so the
     * key the second batch had moved to stayed as though it were his.
     */
    @Test fun aCancelThatHandsTheRoomOnLeavesTheRestoreToTheRunStillGoing() = runBlocking<Unit> {
        val first = chapter(1)
        val second = chapter(1)
        settings.setCustomKeys(
            listOf(
                CustomAiEntry("c1", "https://one.example/v1", "m-one"),
                CustomAiEntry("c2", "https://two.example/v1", "m-two"),
            ),
        )
        settings.setCustomSelectedKey("c1")
        val gate = HoldingGate()
        val translator = translator().also { it.gate = gate }
        val runner = runnerFor(translator)
        runner.start(listOf(first))
        withTimeout(10_000) { runner.queue.first { it?.items?.getOrNull(0)?.status == BatchStatus.RUNNING } }
        runner.start(listOf(second))
        runner.cancelNow()
        // The batch behind it is the one on screen and its own run has begun, which is after it has remembered his key
        // for itself - the step the old drive's restore has to come before.
        withTimeout(20_000) { translator.runs.first { it[second]?.paused == PauseReason.USER } }
        // What that run's own ladder does when it moves off a model.
        settings.setCustomSelectedKey("c2")
        gate.open.complete(Unit)
        withTimeout(20_000) { translated(second) }
        // The key itself, for the same reason: the queue reads all-done before the drive's end writes his key back.
        withTimeout(20_000) { while (settings.current().customSelectedId != "c1") delay(10) }

        assertEquals(
            "his own key did not come back when the last batch ended",
            "c1",
            settings.current().customSelectedId,
        )
    }

    @Test fun chaptersAreTranslatedInTheOrderTheyWerePicked() = runBlocking<Unit> {
        val first = chapter(2)
        val second = chapter(2)
        val runner = runnerFor(translator())
        runner.start(listOf(first, second))
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }
        assertTrue(translated(first))
        assertTrue(translated(second))
        // The first chapter's pages are all done before the second chapter's first page is even read.
        val order = stages.log.filter { it.startsWith("detect") }.map { it.substringAfterLast(' ') }
        assertEquals("the first chapter's pages, then the second's", listOf("p1", "p2", "p1", "p2"), order)
        assertEquals(listOf(BatchStatus.DONE, BatchStatus.DONE), runner.queue.value!!.items.map { it.status })
    }

    /**
     * The rule, read without a clock: a refused batch is waited out twice - a minute, then four - and the third refusal
     * stops for good. This is where the numbers live, so the test that runs a batch does not have to catch a countdown
     * in flight to prove them.
     */
    @Test fun aRefusedBatchIsWaitedOutTwiceAndThenStops() {
        val runner = runnerFor(translator())
        assertEquals(60, runner.waitFor(1))
        assertEquals(240, runner.waitFor(2))
        assertNull("the third refusal is his to press", runner.waitFor(3))
        // And the waits a test may shorten are the same list, so the two cannot drift apart.
        runner.autoRetrySeconds = listOf(2, 3)
        assertEquals(2, runner.waitFor(1))
        assertEquals(3, runner.waitFor(2))
        assertNull(runner.waitFor(3))
    }

    /**
     * A refused batch ends where the user can act on it: the problem row is there, nothing is left waiting, and a wait
     * that died with the process is dropped rather than resumed at the next start.
     */
    @Test fun aRefusedBatchLeavesTheRowAndNoWaitBehind() = runBlocking<Unit> {
        val ch = chapter(1)
        val translator = translator()
        val runner = runnerFor(translator)
        runner.autoRetrySeconds = emptyList()   // no wait at all: this is about what is left when the batch stops
        stages.throwInstead = EngineFailure.RateLimited(EngineId.GOOGLE, 0)

        runner.start(listOf(ch))
        withTimeout(30_000) { runner.queue.first { it != null && !it.active } }

        assertNull("nothing is left counting down", runner.autoRetry.value)
        // The problem row is written by the batch's own coroutine a moment after the queue goes quiet, so this waits for
        // the state it is about instead of reading it once: the same assertion, minus the race that failed it once on a
        // slower machine and would have passed for a reason nobody could point at.
        val rows = withTimeout(10_000) { settings.studioProblemsFlow.first { it.isNotEmpty() } }
        assertTrue("the row names what happened", rows.isNotEmpty())
        // A rate limit is the page's own now: the run is not stopped, the page that hit it is recorded as failed and the
        // batch leaves the row for the user to act on. What this test is about - a row and no wait left behind - is the
        // same either way.
        assertEquals(ProblemKind.PAGES_FAILED, rows.first().kind)

        // A wait that died with the process is not resumed: the record's due time is dropped at the next start.
        runner.dropStaleAutoRetry()
        assertNull(runner.queue.value?.retryAt)
    }

    @Test fun theNextChapterIsNotStartedWhileTheOneBeforeItIsStillRunning() = runBlocking<Unit> {
        val first = chapter(1)
        val second = chapter(2)
        val gate = HoldingGate()
        val translator = translator().also { it.gate = gate }
        val runner = runnerFor(translator)
        runner.start(listOf(first, second))
        withTimeout(10_000) { translator.runs.first { it[first]?.paused == PauseReason.USER } }
        assertEquals("nothing of the second chapter is touched yet", emptyList<StudioStage>(), repo.pageList(second)[0].stages.toList())
        gate.open.complete(Unit)
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }
        assertTrue(translated(first))
        assertTrue(translated(second))
    }

    /**
     * A batch started while another is going waits its turn.
     *
     * It used to replace the running one: launchDrive cancels the drive in flight and writes the new queue over the
     * record, so the first batch's remaining chapters were lost with nothing left to resume them from.
     */
    @Test fun aSecondBatchWaitsItsTurnInsteadOfReplacingTheOneThatIsGoing() = runBlocking<Unit> {
        val first = chapter(1)
        val second = chapter(1)
        val gate = HoldingGate()
        val runner = runnerFor(translator().also { it.gate = gate })
        runner.start(listOf(first))
        withTimeout(10_000) { runner.queue.first { it?.items?.getOrNull(0)?.status == BatchStatus.RUNNING } }

        // Recorded rather than sampled. The first drive's exit clears the waiting list, so a single read can land
        // after that clear on a loaded machine - which is what CI kept catching and this box never did. Watching the
        // flow records every state it passed through, and a batch that was dropped (the old behaviour) never appears
        // in any of them, so the test still fails when the fix is taken away.
        val seen = mutableListOf<List<List<Long>>>()
        val watcher = launch { runner.waiting.collect { list -> seen += list.map { batch -> batch.items.map { it.chapterId } } } }
        yield()

        runner.start(listOf(second))

        assertEquals("the running batch is still the one published", listOf(first), runner.queue.value!!.items.map { it.chapterId })
        val started = System.currentTimeMillis()
        while (seen.none { it.contains(listOf(second)) } && System.currentTimeMillis() - started < 5_000) delay(5)
        // The state goes in the failure message itself: Gradle does not carry a test's stdout into the CI log, so a
        // println is invisible there, while the assertion message is what the report shows.
        val queue = runner.queue.value
        assertEquals(
            "the second batch never reached the waiting list; queue=" + queue?.items?.map { it.chapterId } +
                " active=" + queue?.active + " waiting=" + runner.waiting.value.map { b -> b.items.map { it.chapterId } } +
                " seen=" + seen,
            true,
            seen.any { it.contains(listOf(second)) },
        )
        watcher.cancel()
        gate.open.complete(Unit)
        // Wait for both chapters, not for the queue to go quiet: the queue is marked finished when the first batch ends,
        // and the batch behind it starts from that same exit, so "not active" can be true before the second has run.
        withTimeout(20_000) { while (!(translated(first) && translated(second))) delay(10) }
        val ended = runner.queue.value
        val detail = "queue=" + ended?.items?.map { it.chapterId to it.status } + " active=" + ended?.active +
            " waiting=" + runner.waiting.value.map { b -> b.items.map { it.chapterId } } + " stages=" + stages.log.size
        assertTrue("the first batch's chapter was not translated; $detail", translated(first))
        assertTrue("the second batch's chapter was not translated; $detail", translated(second))
    }

    /** The batch that was waiting starts by itself when the one before it ends, so nothing sits in the list forever. */
    @Test fun theWaitingBatchStartsWhenTheRunningOneEnds() = runBlocking<Unit> {
        val first = chapter(1)
        val second = chapter(2)
        val gate = HoldingGate()
        val runner = runnerFor(translator().also { it.gate = gate })
        runner.start(listOf(first))
        withTimeout(10_000) { runner.queue.first { it?.items?.getOrNull(0)?.status == BatchStatus.RUNNING } }
        runner.start(listOf(second))
        gate.open.complete(Unit)
        withTimeout(20_000) { runner.waiting.first { it.isEmpty() } }
        // Wait for the second chapter itself, not for the queue: the queue reads all-done the moment the first batch
        // ends, and the batch behind it starts from that same exit, so that wait can be satisfied before the second has
        // run a page. That is what made this test fail now and then.
        withTimeout(20_000) { while (!(translated(first) && translated(second))) delay(10) }
        assertTrue("the first batch's chapter was not translated", translated(first))
        assertTrue("the batch that was waiting did not run its chapter", translated(second))
    }

    /**
     * A cancel that lands between reading the waiting list and claiming the room starts the batch behind it, not the
     * one he cancelled.
     *
     * The head used to be dropped by its place in the list, so a cancel in that window made the drop take the batch
     * behind it and the start take the cancelled one: the wrong batch on both sides of the same race. The window is
     * landed here rather than hoped for - [StudioBatchRunner.beforeClaim] is the seam between the read and the claim.
     */
    @Test fun aCancelInTheClaimWindowStartsTheBatchBehindItInstead() = runBlocking<Unit> {
        val running = chapter(1)
        val cancelled = chapter(1)
        val behind = chapter(1)
        val gate = HoldingGate()
        val runner = runnerFor(translator().also { it.gate = gate })
        runner.start(listOf(running))
        withTimeout(10_000) { runner.queue.first { it?.items?.getOrNull(0)?.status == BatchStatus.RUNNING } }
        runner.start(listOf(cancelled))
        withTimeout(10_000) { runner.waiting.first { it.size == 1 } }
        // The cancel below is by the stamp the batch was created with, and two batches made inside one millisecond
        // share it: a finger cannot start two batches in the same millisecond, and the gap is the test's way of
        // saying so rather than a claim about the app.
        delay(5)
        runner.start(listOf(behind))
        withTimeout(10_000) { runner.waiting.first { it.size == 2 } }
        assertEquals("two batches, two stamps", 2, runner.waiting.value.map { it.startedAt }.toSet().size)
        val cancelledStamp = runner.waiting.value.first().startedAt
        runner.beforeClaim = {
            runner.beforeClaim = null
            // The row he pressed, as the screen cancels it: by the stamp the batch was created with.
            runner.cancelWaiting(cancelledStamp)
        }
        gate.open.complete(Unit)

        withTimeout(20_000) { while (!translated(behind)) delay(10) }
        assertFalse("the batch he cancelled was started anyway", translated(cancelled))
        assertEquals("and nothing is left waiting", emptyList<Any>(), runner.waiting.value)
    }

    /**
     * A stamp handed out is taken before the batch carrying it is queued.
     *
     * The seam runs after the stamp lock is released and before the batch is in a list, which is the window two starts
     * share. This test puts the second start inside that window: it is made from the seam itself, on the same thread, so
     * no second thread exists to wedge anything. The second start must not take the number the first already reserved -
     * on the code before the reservation it read a list that did not contain the first yet and took the same one.
     */
    @Test fun aStampIsTakenBeforeItsBatchIsQueued() = runBlocking<Unit> {
        val gate = HoldingGate()
        val runner = runnerFor(translator().also { it.gate = gate })
        // A still clock, so the millisecond cannot tell the two starts apart and the stamp has to come from the ones in
        // use.
        runner.now = { 1_000L }
        val first = chapter(1)
        val second = chapter(1)
        runner.start(listOf(first))
        withTimeout(10_000) { runner.queue.first { it?.items?.getOrNull(0)?.status == BatchStatus.RUNNING } }

        runner.beforeUniqueStamp = {
            runner.beforeUniqueStamp = null
            // The second start, made while the first has its stamp and is not yet in any list.
            runner.start(listOf(second))
        }
        runner.start(listOf(chapter(1)))
        withTimeout(10_000) { runner.waiting.first { it.size == 2 } }

        val stamps = runner.waiting.value.map { it.startedAt }
        assertEquals("two batches are waiting", 2, stamps.size)
        assertEquals("and the one started in the window did not take the other's stamp", stamps.size, stamps.toSet().size)
        gate.open.complete(Unit)
    }

    /**
     * A batch that ends on its own hands the room to the one behind it.
     *
     * The test beside this one sends a cancel first, so the batch behind is started by the cancel's path either way.
     * Here nothing is pressed and nothing is cancelled: the gate opening is the first batch running on to its last page,
     * so the hand-over can only come from the drive's own finally. Sequential, with no second thread.
     *
     * A lock, not a red: the finally is in the code today.
     */
    @Test fun aBatchThatEndsOnItsOwnStartsTheOneWaiting() = runBlocking<Unit> {
        val first = chapter(1)
        val second = chapter(1)
        val gate = HoldingGate()
        val runner = runnerFor(translator().also { it.gate = gate })
        runner.start(listOf(first))
        withTimeout(10_000) { runner.queue.first { it?.items?.getOrNull(0)?.status == BatchStatus.RUNNING } }
        runner.start(listOf(second))
        withTimeout(10_000) { runner.waiting.first { it.size == 1 } }

        gate.open.complete(Unit)
        withTimeout(30_000) { while (!translated(second)) delay(10) }
        assertTrue("the batch behind was driven to its end", translated(second))
        assertEquals("and nothing is left waiting", emptyList<Any>(), runner.waiting.value)
    }

    /** A cancel ends the running batch, and the one behind it still gets its turn rather than waiting on a dead drive. */
    @Test fun cancellingTheRunningBatchStartsTheOneWaiting() = runBlocking<Unit> {
        val first = chapter(1)
        val second = chapter(1)
        val gate = HoldingGate()
        val runner = runnerFor(translator().also { it.gate = gate })
        runner.start(listOf(first))
        withTimeout(10_000) { runner.queue.first { it?.items?.getOrNull(0)?.status == BatchStatus.RUNNING } }
        runner.start(listOf(second))
        // The cancel lands while the first batch is still on a page, which is the case this test is about. Opening the
        // gate first let the batch finish under the cancel instead, and then the test proved nothing either way: the
        // batch behind was on screen because it had been started when the first one ended, not because a cancel had
        // given it the room. Which of the two happened was decided by whichever thread got there first, so the test
        // passed or failed on the machine's load rather than on the runner's behaviour.
        runner.cancelNow()
        withTimeout(20_000) { runner.queue.first { it?.items?.any { item -> item.chapterId == second } == true } }
        // The gate is opened once the batch behind it is the one on screen, so its page can be read and translated.
        gate.open.complete(Unit)
        withTimeout(20_000) { translated(second) }
    }

    /** Waiting batches can be dropped without touching the one that is running. */
    @Test fun theWaitingListCanBeCleared() = runBlocking<Unit> {
        val first = chapter(1)
        val second = chapter(1)
        val gate = HoldingGate()
        val runner = runnerFor(translator().also { it.gate = gate })
        runner.start(listOf(first))
        withTimeout(10_000) { runner.queue.first { it?.items?.getOrNull(0)?.status == BatchStatus.RUNNING } }
        runner.start(listOf(second))
        runner.clearWaiting()
        assertEquals(emptyList<Any>(), runner.waiting.value)
        assertEquals("the running batch is untouched", listOf(first), runner.queue.value!!.items.map { it.chapterId })
        gate.open.complete(Unit)
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }
    }

    /** A save that refuses one chapter and writes nothing: the case the problem record exists for. */
    private class FailingSaver(private val on: Long) : ChapterWriter {
        override suspend fun save(
            chapterId: Long, folder: String?, sourceSeries: String?, beside: Boolean, replace: Boolean, sourceChapter: String?,
        ): ChapterSave =
            if (chapterId == on) {
                ChapterSave.Failed(
                    "the page could not be read", "Ch 002", "M",
                    failure = SaveFailure.PAGE_FAILED, path = "local/M/Ch 002",
                )
            } else {
                ChapterSave.Saved("Ch 002", 1)
            }
    }

    /**
     * A save that keeps what it wrote, so what a cancel leaves in the library can be checked against the library itself.
     *
     * Only the chapters in [own] are this batch's own writing; the others are written into a folder that was already
     * there, which is what the saver reports by recording no entry for them.
     */
    private class KeepingSaver(private val own: Set<Long>) : ChapterWriter {
        /** The entries in the library right now, as the user would find them in a files app. */
        val library = linkedSetOf<String>()

        /** The folder each chapter was asked to be written into, in order. */
        val folders = mutableListOf<String?>()

        override suspend fun save(
            chapterId: Long, folder: String?, sourceSeries: String?, beside: Boolean, replace: Boolean, sourceChapter: String?,
        ): ChapterSave {
            folders += folder
            val entry = "local/M/Ch $chapterId"
            library += entry
            return ChapterSave.Saved(entry, 1, wrote = if (chapterId in own) entry else null)
        }

        override suspend fun remove(wrote: String): Boolean = library.remove(wrote)
    }

    /** A save folder that refuses to delete a chapter, or one that deletes it: what the gate's last answer rests on. */
    private class DeletingSaver(private val goes: Boolean) : ChapterWriter {
        override suspend fun save(
            chapterId: Long, folder: String?, sourceSeries: String?, beside: Boolean, replace: Boolean, sourceChapter: String?,
        ): ChapterSave =
            ChapterSave.NotChosen

        override suspend fun deleteForever(series: String, name: String): Boolean = goes
    }

    /** A save whose folder cannot be reached any more: the grant was revoked, or the card it sits on is gone. */
    private class GoneSaver : ChapterWriter {
        override suspend fun save(
            chapterId: Long, folder: String?, sourceSeries: String?, beside: Boolean, replace: Boolean, sourceChapter: String?,
        ): ChapterSave = ChapterSave.FolderGone
    }

    /** A save folder with no room left: the disk filled between one chapter and the next. */
    private class FullDiskSaver : ChapterWriter {
        override suspend fun save(
            chapterId: Long, folder: String?, sourceSeries: String?, beside: Boolean, replace: Boolean, sourceChapter: String?,
        ): ChapterSave =
            ChapterSave.Failed(
                "ENOSPC", "Ch $chapterId", "M",
                failure = SaveFailure.NO_SPACE, path = "local/M/Ch $chapterId",
            )
    }

    /**
     * A writer that breaks in a way no [ChapterSave] describes: the driver's own throw, not a chapter's failure.
     *
     * The batch's drive ends on it, and what it leaves behind is the thing this test is about - a record that says the
     * batch stopped must not stand beside a chapter still working or still queued.
     */
    private class BrokenSaver : ChapterWriter {
        override suspend fun save(
            chapterId: Long, folder: String?, sourceSeries: String?, beside: Boolean, replace: Boolean, sourceChapter: String?,
        ): ChapterSave = throw IllegalStateException("the save folder broke")
    }

    /**
     * A writer that remembers exactly what it was asked to do, so a write can be checked against the batch's own answers.
     *
     * [answer] is what it reports, so a chapter the writer refused is a case a test can ask for without a save folder.
     */
    private class GateWriter(private val answer: ChapterSave = ChapterSave.Saved("M", 1)) : ChapterWriter {
        /** One call: the chapter, and the five answers a save carries. */
        class Call(
            val chapterId: Long,
            val folder: String?,
            val sourceSeries: String?,
            val beside: Boolean,
            val replace: Boolean,
            val sourceChapter: String?,
        )

        val calls = mutableListOf<Call>()

        override suspend fun save(
            chapterId: Long, folder: String?, sourceSeries: String?, beside: Boolean, replace: Boolean, sourceChapter: String?,
        ): ChapterSave {
            calls += Call(chapterId, folder, sourceSeries, beside, replace, sourceChapter)
            return answer
        }
    }

    /** A tree that is no longer readable when the batch reaches for the next chapter. */
    private class GoneCopier : ChapterCopier {
        override suspend fun copy(source: BatchSource, mangaId: Long?): Long? = throw SourceGone("the folder is gone")
    }

    @Test fun aChapterThatReachesTheLibraryLeavesNoWorkingCopyBehind() = runBlocking<Unit> {
        val only = chapter(1)
        val mangaId = repo.getChapter(only)!!.mangaId
        val saver = KeepingSaver(own = setOf(only))
        val runner = runnerFor(translator(), saver)
        runner.start(listOf(only))
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }
        assertNull("the save folder holds the chapter now, so the app does not", repo.getChapter(only))
        assertTrue("its pages went with it", repo.pageList(only).isEmpty())
        assertNull("and the series it was alone in goes too", repo.getManga(mangaId))
    }

    /**
     * A chapter the batch wrote into the save folder is gone for good, not parked in the trash.
     *
     * The copy the Studio drops once the library holds the chapter is a second copy of it, not something he deleted:
     * kept in the trash it held every page and its lettering for fifteen days, counted against the same cap that then
     * removed the entries he did delete.
     */
    @Test fun aChapterWrittenIntoTheLibraryLeavesNothingOfItselfInTheTrash() = runBlocking<Unit> {
        val only = chapter(2)
        val dirs = repo.pageList(only).map { it.dir }
        val saver = KeepingSaver(own = setOf(only))
        val runner = runnerFor(translator(), saver)
        runner.start(listOf(only))
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }

        assertNull("the save folder holds the chapter now, so the Studio does not", repo.getChapter(only))
        dirs.forEach { assertFalse("its art is deleted, not moved into the trash", File(repo.files.root, it).exists()) }
        assertTrue("and no trash entry holds any of it", repo.trashEntries.value.none { e -> e.dirs.any { it in dirs } })
        assertEquals("no page of it is counted in the trash", 0, repo.trashEntries.value.sumOf { it.pages })
    }

    @Test fun aChapterFinishedWithNoSaveFolderKeepsItsPages() = runBlocking<Unit> {
        // Nothing was written out, so the pages are the only copy of the work rather than a duplicate of the library.
        val only = chapter(1)
        val runner = runnerFor(translator())
        runner.start(listOf(only))
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }
        assertEquals(BatchStatus.DONE, runner.queue.value!!.items.single().status)
        assertNotNull("the chapter is still his to save later", repo.getChapter(only))
        assertEquals(1, repo.pageList(only).size)
    }

    /**
     * A chapter written without a run takes the answers the batch's gate took, and the writer the batch writes with.
     *
     * A unit's retry answers the only thing its chapter was waiting for: the press read the line, stored it and cleaned
     * the unit's canvas itself, so a run would re-read the pages the units join and clear their later stages. The chapter
     * is written instead - and the file has to be the one a full run writes, which is the same writer with the same gate
     * answers: the folder it offered, the series it was copied from, and the two answers about names. Nothing is queued.
     */
    @Test fun aChapterWrittenWithoutARunTakesTheGateAnswersTheBatchTook() = runBlocking<Unit> {
        val ch = chapter(1)
        val source = BatchSource(uri = "content://mihon/M/Ch 1", name = "Ch 1", series = "M", format = "FOLDER")
        settings.setStudioBatch(
            BatchQueue.of(listOf(ch), 1L, mapOf(ch to source))
                .copy(folder = "M trans", sourceSeries = "M", beside = listOf("Ch 1")),
        )
        val writer = GateWriter()
        val runner = runnerFor(translator(), writer)

        assertTrue("the chapter is written", runner.writeOnly(ch))

        val call = writer.calls.single()
        assertEquals("into the folder the gate offered", "M trans", call.folder)
        assertEquals("of the series it was copied from", "M", call.sourceSeries)
        assertTrue("beside the name the gate said was taken", call.beside)
        assertFalse("and not over a folder nobody answered about", call.replace)
        assertEquals("from the chapter's own source", source.uri, call.sourceChapter)
        assertNull("and nothing was queued to run it", runner.queue.value)
        assertTrue(
            "the log says it wrote without running: ${RunLog.snapshot()}",
            RunLog.snapshot().any { it.contains("batch: chapter $ch written without a run: saved") },
        )
    }

    /**
     * The gate's other answer travels too: a chapter he said to run anyway is written over the folder it names.
     *
     * The writer refuses to replace a folder it did not make unless it is told to, so an answer that did not reach it is
     * a chapter that finishes and is not written - or one written over a folder nobody answered about.
     */
    @Test fun aChapterTheGateSaidToRunAnywayIsWrittenOverItsFolder() = runBlocking<Unit> {
        val ch = chapter(1)
        val source = BatchSource(uri = "content://mihon/M/Ch 1", name = "Ch 1", series = "M", format = "FOLDER")
        settings.setStudioBatch(
            BatchQueue.of(listOf(ch), 1L, mapOf(ch to source)).copy(replace = listOf("Ch 1")),
        )
        val writer = GateWriter()
        val runner = runnerFor(translator(), writer)

        assertTrue("the chapter is written", runner.writeOnly(ch))

        val call = writer.calls.single()
        assertTrue("over the folder he said to run anyway", call.replace)
        assertFalse("and not beside it", call.beside)
        assertNull("with the series' own folder, which is the gate's default", call.folder)
    }

    /** A chapter no batch holds has nothing to write it from: no record, no source, and no folder to write into. */
    @Test fun aChapterNoBatchHoldsIsNotWritten() = runBlocking<Unit> {
        val ch = chapter(1)
        val writer = GateWriter()
        val runner = runnerFor(translator(), writer)

        assertFalse("a chapter no batch holds is not written", runner.writeOnly(ch))
        assertTrue("and the writer was never asked", writer.calls.isEmpty())
    }

    /** A writer that did not save says so: a chapter counted as written when the folder refused it is a lost chapter. */
    @Test fun aChapterTheWriterDidNotSaveSaysWhatItAnswered() = runBlocking<Unit> {
        val ch = chapter(1)
        settings.setStudioBatch(BatchQueue.of(listOf(ch), 1L))
        val writer = GateWriter(answer = ChapterSave.NotChosen)
        val runner = runnerFor(translator(), writer)

        assertFalse("the writer did not save, so the chapter is not written", runner.writeOnly(ch))
        assertTrue(
            "and the log says what it answered: ${RunLog.snapshot()}",
            RunLog.snapshot().any { it.contains("the writer answered NotChosen") },
        )
    }

    @Test fun theStudioKeepsTheCopiesItsBatchStillNeeds() = runBlocking<Unit> {
        val saved = chapter(1)
        val onIt = chapter(1)
        val later = chapter(1)
        settings.setStudioBatch(
            BatchQueue.of(listOf(saved, onIt, later), 1L).copy(current = 1)
                .withStatus(0, BatchStatus.DONE)
                .withStatus(1, BatchStatus.RUNNING)
                .withStatus(2, BatchStatus.QUEUED),
        )
        val runner = runnerFor(translator())
        assertEquals("only the chapter that is in the library loses its copy", 1, runner.sweepWorkingCopies())
        assertNull("the saved chapter's copy is gone", repo.getChapter(saved))
        assertNotNull("the chapter the batch is on keeps its pages, page by page", repo.getChapter(onIt))
        assertNotNull("a chapter with work left keeps its pages: the copy is what another attempt carries on from", repo.getChapter(later))
        assertEquals("and nothing is left marked as needing a copy", BatchStatus.QUEUED, settings.studioBatch()!!.items[2].status)
        assertEquals("and the saved chapter stays done: it is in the library", BatchStatus.DONE, settings.studioBatch()!!.items[0].status)
    }

    @Test fun aPausedBatchLeavesItsWaitingChaptersWaiting() = runBlocking<Unit> {
        // A pause is not a kill: the chapters behind it were never copied, so the sweep must not report them as broken
        // work. What it still does is drop the copy of the chapter the pause came after, which is in the library now.
        val saved = chapter(1)
        val onIt = chapter(1)
        val later = chapter(1)
        settings.setStudioBatch(
            BatchQueue.of(listOf(saved, onIt, later), 1L).copy(current = 1, paused = true)
                .withStatus(0, BatchStatus.DONE)
                .withStatus(1, BatchStatus.RUNNING)
                .withStatus(2, BatchStatus.QUEUED),
        )
        val runner = runnerFor(translator())
        assertEquals("the copy of the chapter already in the library goes", 1, runner.sweepWorkingCopies())
        assertNotNull("the paused chapter keeps the pages it is resumed from", repo.getChapter(onIt))
        assertNotNull("and so does one still waiting its turn", repo.getChapter(later))
        assertEquals("and the one behind it is still only waiting", BatchStatus.QUEUED, settings.studioBatch()!!.items[2].status)
        assertTrue("the record is still the paused one", settings.studioBatch()!!.paused)
    }

    /**
     * The sweep that runs on the Studio's first open drops a written chapter for good, and keeps the copy of one the
     * record cannot say was written.
     *
     * The record names the entry a save created only when the save itself created it, so a chapter it names nothing for
     * may be one that finished with no save folder picked - and then its pages are the only copy of it, which is why
     * that one still goes through the trash, where he can put it back.
     */
    @Test fun theSweepDropsAWrittenChaptersCopyForGoodAndTrashesTheOneItCannotVouchFor() = runBlocking<Unit> {
        val written = chapter(1)
        val unknown = chapter(1)
        val writtenDirs = repo.pageList(written).map { it.dir }
        settings.setStudioBatch(
            BatchQueue.of(listOf(written, unknown), 1L)
                .withStatus(0, BatchStatus.DONE)
                .withWrote(0, "local/M/Ch $written")
                .withStatus(1, BatchStatus.DONE),
        )
        val runner = runnerFor(translator())

        assertEquals("both copies go", 2, runner.sweepWorkingCopies())

        assertNull(repo.getChapter(written))
        writtenDirs.forEach { assertFalse("the written chapter's art is deleted, not kept", File(repo.files.root, it).exists()) }
        assertTrue(
            "and nothing of it waits in the trash",
            repo.trashEntries.value.none { e -> e.dirs.any { it in writtenDirs } },
        )
        assertNull(repo.getChapter(unknown))
        // It waits under its series' entry, not an entry of its own: the sweep deletes the chapter and then the series
        // it was the last chapter of, and a chapter entry whose series is gone is folded into the series' own, so the
        // trash never lists one that could not be put back. What the test is owed is that it can be put back at all.
        val held = repo.trashEntries.value.single { it.kind == TrashKind.MANGA && it.pages > 0 }
        assertEquals("the trash still holds it", TrashRestore.DONE, repo.restoreTrashEntry(held.id))
        // A restored series comes back as a new series, so its old id is gone by design: what the test is owed is that
        // the chapter and its page are in the library again, not that they kept an id.
        val back = repo.chapterList(repo.allMangas().single().id).single()
        assertEquals("the chapter the record cannot vouch for comes back with its pages", 1, repo.pageList(back.id).size)
    }

    /** A copier that answers with a real chapter, so the batch that asks for one has something to run. */
    private class CopyingCopier(private val repo: StudioRepository) : ChapterCopier {
        val asked = mutableListOf<BatchSource>()

        override suspend fun copy(source: BatchSource, mangaId: Long?): Long? {
            asked += source
            val open = mangaId ?: repo.createManga(Manga(title = source.series, srcLang = Lang.JA, tgtLang = Lang.EN))
            val pages = (1..2).map { i ->
                val (rel, dir) = repo.files.newPageDir()
                File(dir, "original.png").writeText("p$i")
                StudioPage(chapterId = 0, index = 0, file = "$rel/original.png", width = 100, height = 150)
            }
            return repo.import(ImportTarget.NewChapter(open, Chapter(mangaId = 0, number = source.number, title = source.title)), pages)
        }
    }

    @Test fun aChapterTheBatchDoesNotHoldIsCopiedInFromTheTreeWhenItGetsThere() = runBlocking<Unit> {
        // What a batch looks like after the Studio dropped a chapter it had not reached: the record names the chapter,
        // and the chapter itself is nowhere in the app. Reaching it means copying it in, not running an empty one.
        val source = BatchSource(
            uri = "content://tree/M/Ch 001", name = "Ch 001", series = "M", format = "FOLDER",
            number = 1f, title = "", pages = 2,
        )
        val copier = CopyingCopier(repo)
        val runner = runnerFor(translator(), copier = copier)
        runner.start(listOf(404L), sources = mapOf(404L to source))
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }
        assertEquals("the chapter was copied in from where it came from", listOf(source), copier.asked)
        val id = runner.queue.value!!.items.single().chapterId
        assertTrue("the id in the record is the chapter that was copied in, not the one that was gone", id != 404L)
        assertEquals(BatchStatus.DONE, runner.queue.value!!.items.single().status)
        assertTrue("and it was translated", translated(id))
    }

    @Test fun aBatchStopsAndSaysSoWhenAChapterCannotBeCopiedIn() = runBlocking<Unit> {
        // The tree cannot be read any more: every chapter behind this one would fail the same way, so the batch stops
        // and puts the remainder on the problem list instead of walking the rest of the series into it.
        val runner = runnerFor(translator(), copier = ChapterCopier.None)
        runner.start(listOf(404L, 405L))
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }
        assertTrue("nothing was run", stages.log.isEmpty())
        assertTrue("the batch says what it left", settings.studioProblems().any { it.kind == ProblemKind.RUN_STOPPED })
    }

    @Test fun aSaveFolderThatCannotBeReachedStopsTheBatchAndNamesTheChaptersItLeft() = runBlocking<Unit> {
        val first = chapter(1)
        val second = chapter(1)
        val runner = runnerFor(translator(), GoneSaver())
        runner.start(listOf(first, second))
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }
        assertEquals(
            "the batch stopped at the chapter it could not write, and left the rest for him",
            listOf(BatchStatus.FAILED, BatchStatus.CANCELLED),
            runner.queue.value!!.items.map { it.status },
        )
        assertFalse("the second chapter was not walked into the same wall", translated(second))
        // A stop with no word about it is the failure this record exists to prevent: the chapters behind it, and the
        // one that could not be written, are on one entry that names the cause and can be started again.
        val stopped = settings.studioProblems().single()
        assertEquals(ProblemKind.SAVE_STOPPED, stopped.kind)
        assertEquals(listOf(first, second), stopped.chapterIds)
        assertEquals(2, stopped.pages)
        assertTrue("the entry reads without the database", stopped.chapter.isNotEmpty() || stopped.series.isNotEmpty())
    }

    @Test fun aMissingKeyStopsTheBatchInsteadOfFailingEveryChapterInTurn() = runBlocking<Unit> {
        val first = chapter(1)
        val second = chapter(1)
        resolver.failure = EngineFailure.MissingKey(EngineId.GEMINI)
        val runner = runnerFor(translator())
        runner.start(listOf(first, second))
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }
        assertEquals(
            "the first chapter failed and the second was never walked into the same wall",
            listOf(BatchStatus.FAILED, BatchStatus.CANCELLED),
            runner.queue.value!!.items.map { it.status },
        )
        assertTrue("no page was read at all", stages.log.isEmpty())
        // The chapters behind it are not lost: they are on the problem list as one entry that can be started again.
        val stopped = settings.studioProblems().single()
        assertEquals(ProblemKind.RUN_STOPPED, stopped.kind)
        assertEquals(listOf(first, second), stopped.chapterIds)
        assertEquals(2, stopped.pages)
    }

    /**
     * A cancel, then carrying on: the chapter behind the cancel runs, and both end up translated.
     *
     * The cancel is given while the batch is held at a page, so the test no longer races the runner for the moment it
     * is on the second chapter: that race is what timed out on shared runners (runs 222, 232 and 239) while the same
     * code passed locally and in the runs beside them. The waits that remain are bounded on purpose: a real hang still
     * fails, and the message carries the queue's own state, so a failure says whether the batch was still running,
     * paused, or stuck on a chapter instead of only saying that the clock ran out.
     */
    /**
     * A batch that is cancelled leaves no chapter of it saying it is waiting its turn.
     *
     * The row on the chapter's card is the translator's, written when a run is enqueued and settled when the run ends. A
     * chapter whose run never got the one run slot - the batch was stopped first - has a job that is gone and a row that
     * still reads as a queue: the card then offers to pause a batch that is not there, and the chapter is never started
     * by hand either, because it reads as one a batch is about to run.
     */
    @Test fun aCancelledBatchLeavesNoChapterSayingItIsWaitingItsTurn() = runBlocking<Unit> {
        val first = chapter(1)
        val second = chapter(1)
        val translator = translator()
        val runner = runnerFor(translator)
        // The batch is stopped at a page it cannot pass until this test lets it: the cancel is given from a state the
        // test put it in, not from one it hopes to catch between two emissions of the queue.
        val gate = CompletableDeferred<Unit>()
        stages.hold = gate
        stages.holdChapters = setOf(first)
        runner.start(listOf(first, second))
        withTimeout(20_000) { stages.held.first { it } }

        runner.cancelNow()
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }
        gate.complete(Unit)
        stages.hold = null

        val left = translator.runs.value.filterKeys { it == first || it == second }
            .filterValues { it.phase == RunPhase.QUEUED }
        assertTrue("no chapter of a stopped batch reads as waiting its turn: $left", left.isEmpty())
        assertEquals(
            "and the chapter it was on says it was stopped, not that it is waiting",
            RunPhase.CANCELLED, translator.runs.value[first]?.phase,
        )
    }

    /**
     * A cancel he pressed on the batch does not cancel a run of his own for one of its chapters.
     *
     * The stop walks the batch's chapters and cancels their runs. A chapter id is not a run: his own press writes a row
     * of its own with `batchOwned` false, and stopping the batch is not stopping that.
     */
    @Test fun aBatchsCancelLeavesHisOwnRunOfTheSameChapterAlone() = runBlocking<Unit> {
        val first = chapter(1)
        val second = chapter(1)
        val translator = translator()
        val gate = CompletableDeferred<Unit>()
        stages.hold = gate
        stages.holdChapters = setOf(first)
        val runner = runnerFor(translator)
        runner.start(listOf(first, second))
        withTimeout(20_000) { stages.held.first { it } }
        // His own press for the chapter behind the one the batch is on: it waits for the one run slot.
        translator.start(second)
        assertEquals(RunPhase.QUEUED, translator.runs.value[second]?.phase)
        assertEquals("his press, not the batch's", false, translator.runs.value[second]?.batchOwned)

        runner.cancelNow()
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }
        assertNotEquals(
            "his own run is not the batch's to cancel",
            RunPhase.CANCELLED, translator.runs.value[second]?.phase,
        )
        gate.complete(Unit)
        stages.hold = null
        withTimeout(30_000) { translator.runs.first { it[second]?.phase == RunPhase.DONE } }
    }

    /**
     * A batch whose driver died on something no chapter describes leaves no chapter of it working or waiting.
     *
     * The record is written as stopped, and the chapter the driver was on may still have a run of its own: a row left
     * QUEUED or RUNNING there is a card that says a batch is about to run a chapter that nothing is running, and - when
     * the one run slot frees - a run that writes over the record that says the batch is over.
     */
    @Test fun aBatchWhoseDriverDiedLeavesNoChapterOfItWorkingOrWaiting() = runBlocking<Unit> {
        val first = chapter(1)
        val second = chapter(1)
        val translator = translator()
        val runner = runnerFor(translator, BrokenSaver())
        runner.start(listOf(first, second))
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }

        // [ChapterRun.active] is the whole of it: queued, reading, translating or cleaning. There is no phase called
        // RUNNING in this app, which is why this asks the row rather than listing the phases by hand.
        val left = translator.runs.value.filterKeys { it == first || it == second }.filterValues { it.active }
        assertTrue("no chapter of a batch whose driver died is left working or waiting: $left", left.isEmpty())
        assertEquals(
            "the chapter it translated keeps what it did, and the batch says it stopped rather than that it is running",
            listOf(BatchStatus.CANCELLED, BatchStatus.CANCELLED),
            runner.queue.value!!.items.map { it.status },
        )
    }

    /**
     * A chapter of the batch that he started by hand, still waiting for the one run slot when the drive ends, is not
     * settled by that drive's end.
     *
     * The settle looks for rows reading "waiting its turn" among the batch's chapters, and a chapter id is not a run:
     * his own press writes a row of its own, with `batchOwned` false. Killing that row would kill a run he asked for,
     * because the batch happened to be finishing at the same moment.
     */
    @Test fun aBatchsEndLeavesHisOwnQueuedRunOfTheSameChapterAlone() = runBlocking<Unit> {
        val first = chapter(1)
        val second = chapter(1)
        val translator = translator()
        val gate = CompletableDeferred<Unit>()
        stages.hold = gate
        stages.holdChapters = setOf(first)
        val runner = runnerFor(translator, BrokenSaver())
        runner.start(listOf(first, second))
        withTimeout(20_000) { stages.held.first { it } }
        // His own press, for the chapter behind the one the batch holds: it waits for the one run slot.
        translator.start(second)
        assertEquals(RunPhase.QUEUED, translator.runs.value[second]?.phase)
        assertEquals("his press, not the batch's", false, translator.runs.value[second]?.batchOwned)

        gate.complete(Unit)
        stages.hold = null
        // The batch's driver dies on its writer at the end of the first chapter, and its own end settles what it left.
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }
        // The slot frees with the drive over, so his run takes it and runs to the end of its chapter.
        withTimeout(30_000) { translator.runs.first { it[second]?.phase == RunPhase.DONE } }
        assertEquals(
            "his own run is not the batch's to cancel", false, translator.runs.value[second]?.batchOwned,
        )
    }

    @Test fun aBatchHeCancelledCanBeCarriedOnFromWhereItStopped() = runBlocking<Unit> {
        val first = chapter(1)
        val second = chapter(1)
        val runner = runnerFor(translator())
        // The batch is stopped at a page it cannot pass until this test lets it: the cancel is given from a state the
        // test put it in, not from one it hopes to catch between two emissions of the queue.
        val gate = CompletableDeferred<Unit>()
        stages.hold = gate
        runner.start(listOf(first, second))
        withTimeout(20_000) { stages.held.first { it } }
        runner.cancelNow()
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }
        stages.hold = null
        gate.complete(Unit)
        assertTrue("the chapter it did not reach is left for him", runner.queue.value!!.items.any { it.status == BatchStatus.CANCELLED })
        runner.carryOn()
        try {
            withTimeout(60_000) { runner.queue.first { it != null && !it.active && it.items.all { item -> item.status == BatchStatus.DONE } } }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            val stuck = runner.queue.value
            throw AssertionError(
                "the carried-on batch did not finish in sixty seconds; it was " +
                    "current=${stuck?.current} active=${stuck?.active} paused=${stuck?.paused} " +
                    "items=${stuck?.items?.map { it.status }}",
                e,
            )
        }
        assertTrue(translated(first))
        assertTrue("the chapter behind the cancel was run after all", translated(second))
    }

    /**
     * A batch that stopped on a shared failure is carried on as the same batch, with the folder it was given.
     *
     * The problem row for a stop starts the remainder again. It used to start a bare batch of chapter ids, so the folder
     * the gate chose, the sources and the beside/replace answers were all gone, and the record of the batch those
     * chapters belonged to was overwritten by a queue that knew nothing about them.
     */
    @Test fun carryingOnAStoppedBatchKeepsItsFolderAndRunsTheChapterItStoppedOn() = runBlocking<Unit> {
        val first = chapter(1)
        val second = chapter(1)
        val saver = KeepingSaver(own = setOf(first, second))
        val runner = runnerFor(translator(), saver)
        resolver.failure = EngineFailure.MissingKey(EngineId.GEMINI)
        runner.start(listOf(first, second), folder = "M trans")
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }
        assertEquals(
            "the chapter it stopped on failed and the one behind it was never started",
            listOf(BatchStatus.FAILED, BatchStatus.CANCELLED),
            runner.queue.value!!.items.map { it.status },
        )
        val stopped = settings.studioProblems().single()
        assertEquals(ProblemKind.RUN_STOPPED, stopped.kind)
        assertEquals(listOf(first, second), stopped.chapterIds)

        resolver.failure = null
        runner.carryOn(stopped.chapterIds)

        withTimeout(60_000) {
            runner.queue.first { q -> q != null && !q.active && q.items.all { item -> item.status == BatchStatus.DONE } }
        }
        assertTrue(translated(first))
        assertTrue(translated(second))
        assertEquals(
            "both chapters are written into the folder the batch was started with",
            listOf<String?>("M trans", "M trans"),
            saver.folders.toList(),
        )
    }

    /**
     * A chapter that ended over a page it could not translate is not written, and the batch's own sheet can still
     * write it: accepting that page leaves the run finished, and a carry-on that names the chapter runs it again and
     * writes it. This is chapter 377 as he reported it - 77 of 77 pages and "done" on the sheet, nothing in the
     * folder - and the loop the sheet was in, where the same tap carried nothing on at all.
     */
    @Test fun aChapterStoppedOverOneBadPageIsWrittenOnceThatPageIsAccepted() = runBlocking<Unit> {
        val ch = chapter(3)
        val saver = KeepingSaver(own = setOf(ch))
        val runner = runnerFor(translator(), saver)
        // That page's own failure, not the engine's: the chapter carries on to its last page and ends failed with one
        // page left untranslated, which is the state the sheet drew as 100% and "done".
        stages.failOn += "p2"
        runner.start(listOf(ch), folder = "M trans")
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }
        assertEquals(
            "the chapter stopped over the page and was not written",
            BatchStatus.FAILED,
            runner.queue.value!!.items.single().status,
        )
        assertTrue("nothing was written for it", saver.folders.isEmpty())

        // The sheet's own answer: the page is accepted as it is, and the chapter is named in the carry-on.
        val p2 = repo.pageList(ch).first { repo.files.file(it.file).readText() == "p2" }
        settings.ignoreStudioPages(ch, listOf(p2.id))
        stages.failOn.clear()
        val attempts = stages.log.count { it == "translate p2" }
        runner.carryOn(retry = listOf(ch))

        withTimeout(60_000) {
            runner.queue.first { q -> q != null && !q.active && q.items.all { item -> item.status == BatchStatus.DONE } }
        }
        assertEquals("the chapter was written with the page left as it was", listOf("M trans"), saver.folders.toList())
        // The write takes the working copy with it, so the pages are not there to count afterwards: what is counted is
        // the page he accepted, which is not asked for a second time.
        assertEquals("the page he accepted was not paid for again", attempts, stages.log.count { it == "translate p2" })
    }

    /**
     * A page he retried, and the chapter it belongs to: the retry is the batch's, so the chapter is written out.
     *
     * The chapter screen ran a retry as a page run of its own, which the batch never sees, so the chapter that
     * finished was never written into the folder - it stayed in the Studio while the same chapter accepted with
     * Ignore was written. One bad page must not make the two answers end differently.
     */
    @Test fun aPageRetriedSuccessfullyEndsWithTheChapterInTheSaveFolder() = runBlocking<Unit> {
        val ch = chapter(3)
        val saver = KeepingSaver(own = setOf(ch))
        val runner = runnerFor(translator(), saver)
        stages.failOn += "p2"
        runner.start(listOf(ch), folder = "M trans")
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }
        assertTrue("nothing was written while the page was failing", saver.folders.isEmpty())

        // What Retry on the page now does: the engine answers, and the chapter is run through the batch that owns it.
        stages.failOn.clear()
        assertTrue("the stopped batch is the thing that writes this chapter", runner.writesFor(ch))
        runner.retry(listOf(ch))

        withTimeout(60_000) {
            runner.queue.first { q -> q != null && !q.active && q.items.all { item -> item.status == BatchStatus.DONE } }
        }
        assertEquals("the chapter was written into the batch's own folder", listOf("M trans"), saver.folders.toList())
    }

    /** The same chapter accepted instead of retried: Ignore writes it out too, which is what he saw working. */
    @Test fun aPageIgnoredEndsWithTheChapterInTheSaveFolder() = runBlocking<Unit> {        val ch = chapter(3)
        val saver = KeepingSaver(own = setOf(ch))
        val runner = runnerFor(translator(), saver)
        stages.failOn += "p2"
        runner.start(listOf(ch), folder = "M trans")
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }
        assertTrue("nothing was written while the page was failing", saver.folders.isEmpty())

        val p2 = repo.pageList(ch).first { repo.files.file(it.file).readText() == "p2" }
        settings.ignoreStudioPages(ch, listOf(p2.id))
        runner.retry(listOf(ch))

        withTimeout(60_000) {
            runner.queue.first { q -> q != null && !q.active && q.items.all { item -> item.status == BatchStatus.DONE } }
        }
        assertEquals("the chapter was written into the batch's own folder", listOf("M trans"), saver.folders.toList())
    }

    /**
     * A page that answers on the second ask leaves the chapter whole in one pass.
     *
     * His own log: chapters 73 and 74 each ended a pass with two pages failed, were not written, and were run again
     * behind a counter that started at the top - the chapter starting over that he reported. A bad answer that is the
     * moment's, and not the page's, is asked once more inside the same pass now, and the chapter finishes there.
     */
    @Test fun aPageThatAnswersOnTheSecondAskDoesNotCostTheChapterItsPass() = runBlocking<Unit> {
        val ch = chapter(3)
        val saver = KeepingSaver(own = setOf(ch))
        val runner = runnerFor(translator(), saver)
        stages.failOnceOn += "p2"
        runner.start(listOf(ch), folder = "M trans")

        withTimeout(60_000) { runner.queue.first { q -> q != null && !q.active } }

        assertEquals("the chapter was written in its own pass", listOf("M trans"), saver.folders.toList())
        assertEquals("and the page was asked twice", 2, stages.log.count { it == "translate p2" })
        assertEquals(
            "the chapter ends done, not failed over the page",
            BatchStatus.DONE,
            runner.queue.value!!.items.single().status,
        )
    }

    /**
     * A chapter picked up again shows the pages it already holds, not page one of the pass.
     *
     * The sheet's counter is the chapter's own progress. It used to be the run's, so a chapter of three pages with two
     * of them translated read as "page 1 of 3" when it was picked up - a chapter that looked like it was starting over.
     */
    @Test fun aChapterPickedUpAgainCountsThePagesItAlreadyHolds() = runBlocking<Unit> {
        val ch = chapter(3)
        val runner = runnerFor(translator())
        // The last page fails, so the chapter ends with two of its three pages translated and nothing written.
        stages.failOn += "p3"
        val ends = runner.driveEnds.value
        runner.start(listOf(ch), folder = "M trans")
        withTimeout(30_000) { runner.queue.first { q -> q != null && !q.active } }
        // The queue reads stopped before the drive that wrote it is gone, and a carry-on that lands in that window is
        // given to a runner still settling the run before it: the driver itself is what this test waits for, not the
        // record it left behind.
        withTimeout(30_000) { runner.driveEnds.first { it > ends } }
        assertEquals("two of the three pages are in the chapter", 2, repo.pageList(ch).count { StudioStage.TRANSLATED in it.stages })

        // Picked up again, held on the page that is left: what the sheet shows is the two pages the chapter holds.
        stages.failOn.clear()
        val hold = CompletableDeferred<Unit>()
        stages.hold = hold
        stages.holdChapters = setOf(ch)
        runner.carryOn(retry = listOf(ch))
        withTimeout(30_000) { stages.held.first { it } }
        val shown = runner.queue.value!!.pagesInCurrent
        hold.complete(Unit)
        withTimeout(60_000) { runner.queue.first { q -> q != null && !q.active } }

        assertEquals("the counter starts where the chapter is, not at zero", 2, shown)
    }

    /**
     * A chapter that keeps failing on a page waits for that page, and is not run again by itself.
     *
     * The chapter is not done and not written - a chapter of 77 pages is not finished over one it could not translate -
     * and the row names the page by its number. What it does not do is come back on its own: a failed chapter is not
     * where a resumed batch starts, so the batch goes on to the chapter behind it and this one waits for the fix.
     */
    @Test fun aChapterWithAPageThatKeepsFailingWaitsAndIsNotRunAgainByItself() = runBlocking<Unit> {
        val ch = chapter(3)
        val saver = KeepingSaver(own = setOf(ch))
        val runner = runnerFor(translator(), saver)
        stages.failOn += "p2"
        runner.start(listOf(ch), folder = "M trans")

        withTimeout(60_000) { runner.queue.first { q -> q != null && !q.active } }

        assertEquals("the chapter is not done", BatchStatus.FAILED, runner.queue.value!!.items.single().status)
        assertTrue("and nothing was written for it", saver.folders.isEmpty())
        // The status is published before the row is written, so the test waits for the row rather than reading the
        // list the moment the queue goes quiet.
        withTimeout(5_000) { while (settings.studioProblems().isEmpty()) delay(10) }
        val row = settings.studioProblems().first { it.kind == ProblemKind.PAGES_FAILED }
        assertEquals("one page is named", 1, row.pages)
        assertTrue("and the row says which page it is: ${row.detail}", row.detail.startsWith("page 2"))

        // Nothing starts it again by itself: the batch is not going, and no page was asked for a second time.
        delay(500)
        assertFalse("the batch is not going", runner.queue.value!!.active)
        assertEquals("and no page was asked for again", 2, stages.log.count { it == "translate p2" })

        // His retry, once the page can be read: only the page that is missing is asked for, and the chapter is written.
        val firstPageAsks = stages.log.count { it == "translate p1" }
        stages.failOn.clear()
        runner.retry(listOf(ch))
        withTimeout(60_000) {
            runner.queue.first { q -> q != null && !q.active && q.items.all { item -> item.status == BatchStatus.DONE } }
        }

        assertEquals("the chapter was written", listOf("M trans"), saver.folders.toList())
        assertEquals("the pages it already held were not paid for again", firstPageAsks, stages.log.count { it == "translate p1" })
    }

    /**
     * A chapter the batch was stopped on that already holds translated pages keeps its copy.
     *
     * The sweep runs on the Studio's first open, and it only ever kept the one chapter the record was on. A stop that
     * landed between two chapters left the others marked stopped with pages already paid for, and the next open deleted
     * them: the attempt that followed translated the whole chapter again.
     */
    @Test fun aStoppedChapterThatHoldsTranslatedPagesKeepsItsCopy() = runBlocking<Unit> {
        val worked = chapter(2)
        val waiting = chapter(1)
        // One page of it is translated: the run stops over the other.
        stages.failOn += "p2"
        translator().run(worked)
        stages.failOn.clear()
        assertEquals(
            "one page of it is translated",
            1,
            repo.pageList(worked).count { StudioStage.TRANSLATED in it.stages },
        )

        settings.setStudioBatch(
            BatchQueue.of(listOf(worked, waiting), 1L).copy(current = 1)
                .withStatus(0, BatchStatus.CANCELLED)
                .withStatus(1, BatchStatus.CANCELLED),
        )
        val runner = runnerFor(translator())

        runner.sweepWorkingCopies()

        assertNotNull("the pages it paid for are still there to carry on from", repo.getChapter(worked))
    }

    /** The record a drive leaves behind closes every chapter it never finished, and keeps the answers it got. */
    @Test fun theRecordADriveLeavesBehindClosesEveryChapterItNeverFinished() = runBlocking<Unit> {
        val first = chapter(1)
        val second = chapter(1)
        val third = chapter(1)
        val fourth = chapter(1)
        val runner = runnerFor(translator())
        val queue = BatchQueue.of(listOf(first, second, third, fourth), 1L)
            .withStatus(0, BatchStatus.DONE)
            .withStatus(1, BatchStatus.RUNNING)
            .withStatus(2, BatchStatus.FAILED)
            .withStatus(3, BatchStatus.QUEUED)

        val closed = runner.closedAtEnd(queue)

        assertEquals(
            listOf(BatchStatus.DONE, BatchStatus.CANCELLED, BatchStatus.FAILED, BatchStatus.CANCELLED),
            closed.items.map { it.status },
        )
        assertFalse("a batch with nothing left to run does not read as one still going", closed.active)
    }

    /** A saved chapter's copy goes unless the batch was stopped while it was being saved. */
    @Test fun aSavedChaptersCopyGoesUnlessTheBatchWasStoppedMeanwhile() = runBlocking<Unit> {
        val runner = runnerFor(translator())
        assertTrue("done: the save folder holds it", runner.stillWanted(BatchStatus.DONE))
        assertTrue("the queue still reads running until the copy is gone", runner.stillWanted(BatchStatus.RUNNING))
        assertFalse("a stop pressed during the save: its copy is all there is", runner.stillWanted(BatchStatus.CANCELLED))
        assertTrue("no queue to ask", runner.stillWanted(null))
    }

    /** A chapter no batch holds is not the batch's to write: there is no folder for it to be written into. */
    @Test fun aChapterNoBatchHoldsIsNotTheBatchesToWrite() = runBlocking<Unit> {
        val runner = runnerFor(translator())
        assertFalse("a chapter outside every batch", runner.writesFor(chapter(1)))
    }

    /** A batch that is still going finishes its chapter itself; the chapter screen must not start it again behind it. */
    @Test fun aRunningBatchIsLeftToFinishTheChapterItself() = runBlocking<Unit> {
        val ch = chapter(1)
        val runner = runnerFor(translator())
        val gate = CompletableDeferred<Unit>()
        stages.hold = gate
        runner.start(listOf(ch), folder = "M trans")
        withTimeout(20_000) { stages.held.first { it } }
        assertFalse("a running batch owns its chapter", runner.writesFor(ch))
        stages.hold = null
        gate.complete(Unit)
        withTimeout(60_000) { runner.queue.first { it != null && !it.active } }
    }

    @Test fun aCancelThatRemovesTakesBackOnlyWhatThisBatchWrote() = runBlocking<Unit> {
        val first = chapter(1)
        val alreadyThere = chapter(1)
        val third = chapter(1)
        val saver = KeepingSaver(own = setOf(first, third))
        val runner = runnerFor(translator(), saver)
        runner.start(listOf(first, alreadyThere, third))
        withTimeout(20_000) { runner.queue.first { it != null && it.items.all { item -> item.status == BatchStatus.DONE } } }
        // DONE can be published before the driver's final queue write. This test removes a finished batch's writes.
        withTimeout(20_000) { checkNotNull(runner.driverForTest).join() }
        assertEquals("every chapter of the batch reached the library", 3, saver.library.size)
        assertEquals(
            "the batch recorded which entries it wrote, and only its own",
            listOf("local/M/Ch $first", null, "local/M/Ch $third"),
            runner.queue.value!!.items.map { it.wrote },
        )
        runner.cancelNow(removeSaved = true)
        val expected = listOf(BatchStatus.CANCELLED, BatchStatus.DONE, BatchStatus.CANCELLED)
        // Removal publishes this after both writes have been taken back. The timeout is only a hang watchdog.
        val afterRemoval = withTimeout(10_000) {
            runner.queue.first { it?.items?.map { item -> item.status } == expected }
        }
        assertEquals(
            "only the chapter that was already in the library is left",
            setOf("local/M/Ch $alreadyThere"),
            saver.library,
        )
        assertEquals(
            // The two taken back were saved, and a saved chapter's working copy goes with the save, so they come back as
            // chapters the batch would copy in again rather than chapters it could run; the one that was already in the
            // library is untouched and still done. They are left cancelled, which is what the rest of a stopped batch
            // says, so the queue does not read as active with nothing driving it.
            "the chapters taken back are his to run again, the one that was already there is still done",
            expected,
            checkNotNull(afterRemoval).items.map { it.status },
        )
    }

    @Test fun aFinishingDriverDoesNotRestoreEntriesTakenBackByCancel() = runBlocking<Unit> {
        val first = chapter(1)
        val alreadyThere = chapter(1)
        val third = chapter(1)
        val saver = KeepingSaver(own = setOf(first, third))
        val runner = runnerFor(translator(), saver)
        val finishing = CompletableDeferred<Unit>()
        val allowFinish = CountDownLatch(1)
        runner.beforeFinishPublish = {
            finishing.complete(Unit)
            // Non-suspending by design: the old final write can run after a cancellation request.
            check(allowFinish.await(20, TimeUnit.SECONDS)) { "the test never released the finishing driver" }
        }
        val expected = listOf(BatchStatus.CANCELLED, BatchStatus.DONE, BatchStatus.CANCELLED)
        try {
            runner.start(listOf(first, alreadyThere, third))
            withTimeout(20_000) { finishing.await() }
            val driver = checkNotNull(runner.driverForTest)
            assertEquals(List(3) { BatchStatus.DONE }, runner.queue.value?.items?.map { it.status })
            runner.cancelNow(removeSaved = true)
            val removed = withTimeout(10_000) {
                checkNotNull(runner.queue.first { it?.items?.map { item -> item.status } == expected })
            }
            assertEquals(List<String?>(3) { null }, removed.items.map { it.wrote })
            assertEquals(setOf("local/M/Ch $alreadyThere"), saver.library)

            allowFinish.countDown()
            withTimeout(10_000) { driver.join() }
            val final = checkNotNull(runner.queue.value)
            assertEquals("the late finish must not put removed chapters back in DONE", expected, final.items.map { it.status })
            assertEquals("the late finish must not restore removed write markers", removed.items.map { it.wrote }, final.items.map { it.wrote })
        } finally {
            allowFinish.countDown()
        }
    }

    private data class MihonFixture(val vm: MihonViewModel, val runner: StudioBatchRunner, val save: File)

    private fun mihonFixture(vararg series: SourceSeries): MihonFixture {
        Robolectric.setupContentProvider(PickedFiles::class.java, PickedFiles.AUTHORITY)
        PickedFiles.files.clear()
        val image = File(root, "picked-page.png")
        val bitmap = Bitmap.createBitmap(40, 60, Bitmap.Config.ARGB_8888)
        try { image.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } } finally { bitmap.recycle() }
        PickedFiles.files["page.png"] = image
        val page = Uri.parse("content://${PickedFiles.AUTHORITY}/page.png")
        val sourceChapters = series.flatMap { it.chapters }.map { it.uri }.toSet()
        val scan = MihonScan(object : SourceTree {
            override suspend fun name(uri: Uri) = uri.lastPathSegment.orEmpty()
            override suspend fun children(uri: Uri) =
                if (uri in sourceChapters) listOf(SourceEntry("page.png", page, false, image.length())) else emptyList()
            override suspend fun read(uri: Uri, maxBytes: Int): String? = null
            override suspend fun archive(uri: Uri): SourceArchive? = null
            override suspend fun writeCover(directory: Uri, bytes: ByteArray) = false
        })
        val studio = StudioFiles(File(root, "studio"))
        ShadowStatFs.registerStats(studio.root, 1_000_000, 1_000_000, 1_000_000)
        val importer = StudioImporter(context, studio)
        val chapters = ChapterImport(repo)
        val covers = CoverChoices(scan, context)
        val online = OnlineCovers()
        val save = File(root, "destination").apply { mkdirs() }
        val targets = DirTargets().apply { dirs["test-save"] = save }
        val destination = SaveDestination(targets)
        // The runner records the hand-off but the fake engine refuses before translating the imported bitmap.
        resolver.failure = EngineFailure.MissingKey(EngineId.GEMINI)
        val translator = translator()
        val runner = runnerFor(translator)
        val vm = MihonViewModel(scan, SystemSourceFolders(context), settings, repo, importer,
            runner, translator, destination, chapters, covers, online,
            BatchCopy(scan, importer, repo, chapters, covers, online, destination, settings),
            // A test phone always allows background work: the permission screen is not what these tests are about.
            object : BackgroundGuard(context) { override fun mayRunInBackground() = true })
        return MihonFixture(mihonModels.keep(vm), runner, save)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun forgettingSourceClearsTheLabelWithoutTouchingTheSaveLabel() = runBlocking<Unit> {
        val main = UnconfinedTestDispatcher()
        Dispatchers.setMain(main)
        try {
            val (vm) = mihonFixture()
            settings.setMihonTreeUri("content://fictional-source/tree/source")
            withTimeout(10_000) { vm.ui.first { it != MihonUi.Loading } }
            vm.sourceName.value = "Source library"
            vm.saveName.value = "Save library"
            // Start from a shown folder state even though this test has no real SAF grant.
            vm.ui.value = MihonUi.Empty
            vm.forget()
            withTimeout(10_000) { vm.ui.first { it == MihonUi.NeedsFolder(lost = false) } }
            assertNull("the folder bar must not keep the forgotten source name", vm.sourceName.value)
            assertEquals("forgetting the source does not forget the destination", "Save library", vm.saveName.value)
            assertNull(settings.current().mihonTreeUri)
        } finally {
            // A continuation already queued on the test dispatcher has to run before Main is swapped back:
            // otherwise it dispatches into a dispatcher being replaced and fails with "Dispatchers.Main is used
            // concurrently with setting it" (run 651). Repeated with a pause between, and without advancing
            // virtual time: advancing here would run work this test deliberately left pending.
            repeat(3) {
                main.scheduler.runCurrent()
                Thread.sleep(20)
            }
            Dispatchers.resetMain()
        }
    }

    private fun sourceSeries(name: String): SourceSeries {
        val uri = Uri.parse("content://fictional-mihon").buildUpon().appendPath(name).build()
        val chapter = SourceChapter("Chapter 1", Uri.withAppendedPath(uri, "chapter-1"), ChapterFormat.FOLDER,
            1f, "", 1, 0, null)
        return SourceSeries(name, uri, name, null, listOf(chapter))
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun cancellingOneSeriesGateDoesNotPassItsCoverOrSaveFolderToTheNextSeries() = runBlocking<Unit> {
        val main = UnconfinedTestDispatcher()
        Dispatchers.setMain(main)
        try {
            val a = sourceSeries("Series A")
            val b = sourceSeries("Series B")
            settings.setStudioSaveTreeUri("test-save")
            val (vm, runner, save) = mihonFixture(a, b)
            // B already has a cover, so it offers a folder choice without contacting online cover catalogues.
            File(save, "local/${b.name}/cover.jpg").apply { parentFile!!.mkdirs(); writeText("existing B cover") }
            val aCover = Uri.parse("content://${PickedFiles.AUTHORITY}/page.png")
            // Put the real gate in its already-open state; fetching the gate's cover choices is outside this test.
            MihonViewModel::class.java.getDeclaredField("held").apply { isAccessible = true }.set(vm, a to listOf(0))
            vm.chooseCover(CoverPick.FromFolder(aCover), 0.4f, -0.2f)
            vm.chooseFolder("${a.name} trans")
            vm.confirmGate(GateChoice.CANCEL)
            val selectionsAfterCancel = Triple(vm.chosenCover.value, vm.coverCrop.value, vm.chosenFolder.value)

            vm.startBatch(b, listOf(0))
            withTimeout(10_000) { vm.folderChoice.first { it != null } }
            withTimeout(10_000) { vm.starting.first { it == null } }
            vm.confirmGate(GateChoice.START)
            val forB = withTimeout(20_000) { checkNotNull(runner.queue.first { it != null }) }
            assertEquals("the test actually handed series B to the runner", b.uri.toString(), forB.sourceSeries)
            assertEquals("Cancel must discard A's cover, crop and alternate folder", Triple(null, 0f to 0f, null), selectionsAfterCancel)
            assertNull("B must not use the cancelled A folder", forB.folder)
            assertFalse("the cancelled A cover must not be written into B's run", File(save, "local/${a.name} trans/cover.jpg").exists())
        } finally {
            mihonModels.clear()
            // A continuation already queued on the test dispatcher has to run before Main is swapped back:
            // otherwise it dispatches into a dispatcher being replaced and fails with "Dispatchers.Main is used
            // concurrently with setting it" (run 651). Repeated with a pause between, and without advancing
            // virtual time: advancing here would run work this test deliberately left pending.
            repeat(3) {
                main.scheduler.runCurrent()
                Thread.sleep(20)
            }
            Dispatchers.resetMain()
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun retryingAFailedCopyDoesNotRunAnotherSeriesChapterWithTheSameName() = runBlocking<Unit> {
        val main = UnconfinedTestDispatcher()
        Dispatchers.setMain(main)
        try {
            val a = sourceSeries("Series A")
            val b = sourceSeries("Series B")
            val (vm, runner) = mihonFixture(a, b)
            val failed = BatchProblem(0, a.chapters.single().name, a.name, ProblemKind.CHAPTER_COPY_FAILED)
            settings.addProblem(failed)
            withTimeout(10_000) { vm.ui.first { it is MihonUi.NeedsFolder } }
            vm.ui.value = MihonUi.Chapters(b)
            vm.retryProblem(failed).join()
            withTimeout(20_000) { vm.starting.first { it == null } }
            assertNull("Retry on A must not submit the identically named chapter in B", runner.queue.value)
            assertTrue("Retry on A must not copy anything under B", repo.allMangas().none { it.title == b.name })
            assertTrue("the unresolved A problem stays in the list", settings.studioProblems().any { it.sameAs(failed) })
        } finally {
            mihonModels.clear()
            // A continuation already queued on the test dispatcher has to run before Main is swapped back:
            // otherwise it dispatches into a dispatcher being replaced and fails with "Dispatchers.Main is used
            // concurrently with setting it" (run 651). Repeated with a pause between, and without advancing
            // virtual time: advancing here would run work this test deliberately left pending.
            repeat(3) {
                main.scheduler.runCurrent()
                Thread.sleep(20)
            }
            Dispatchers.resetMain()
        }
    }

    @Test fun aCancelThatRemovesLeavesAChapterWhoseRecordIsMissing() = runBlocking<Unit> {
        // Nothing recorded for this chapter means the batch cannot say it wrote it, so it is not taken back: the record
        // being incomplete is the reason to leave it alone, not to guess.
        val only = chapter(1)
        val saver = KeepingSaver(own = emptySet())
        val runner = runnerFor(translator(), saver)
        runner.start(listOf(only))
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }
        runner.cancelNow(removeSaved = true)
        // The removal runs on the cancel's own coroutine; with nothing recorded it has nothing to do, so the check is
        // that the library is untouched after it has had the same moment the test above gives it.
        delay(500)
        assertEquals("the chapter stays in the library", setOf("local/M/Ch $only"), saver.library)
        assertEquals(BatchStatus.DONE, runner.queue.value!!.items.single().status)
    }

    @Test fun aBatchSentToTheTransFolderWritesThereAndNotIntoTheSeriesFolder() = runBlocking<Unit> {
        val only = chapter(1)
        val saver = KeepingSaver(own = setOf(only))
        val runner = runnerFor(translator(), saver)
        runner.start(listOf(only), folder = "Solo Leveling trans")
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }
        assertEquals("the batch writes where the gate sent it", listOf("Solo Leveling trans"), saver.folders)
        assertEquals("and the queue remembers it for a resume", "Solo Leveling trans", runner.queue.value!!.folder)
    }

    @Test fun aBatchThatWasCancelledIsOfferedAgainWhenTheAppOpens() = runBlocking<Unit> {
        val first = chapter(1)
        val second = chapter(1)
        settings.setStudioBatch(BatchQueue.of(listOf(first, second), 1L).withStatus(0, BatchStatus.CANCELLED))
        val runner = runnerFor(translator())
        assertNotNull("a cancel of his own is not a dead end", runner.pendingResume())
    }

    /**
     * A chapter whose pages keep failing the same way stops the batch, and the chapters behind it are held.
     *
     * A page the engine could not answer for is that page's own failure, so the run carried on to the next one: an
     * engine that has stopped working properly then failed every page of every chapter, one paid call and one repair
     * call at a time, and the batch walked the whole series into the same wall. [StudioTranslator.PAGES_IN_A_ROW_BEFORE_STOP]
     * in a row end the run on a failure the batch stops on, so the rest is on the problem list to start again once the
     * engine is back.
     */
    @Test fun aChapterWhosePagesKeepFailingStopsTheBatchAndHoldsTheRest() = runBlocking<Unit> {
        val broken = chapter(5)
        val good = chapter(2)
        for (i in 1..5) stages.failOn += "p$i"
        val runner = runnerFor(translator())
        runner.start(listOf(broken, good))
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }
        assertEquals(
            "the chapter stopped and the one behind it was never walked into the same wall",
            listOf(BatchStatus.FAILED, BatchStatus.CANCELLED),
            runner.queue.value!!.items.map { it.status },
        )
        val stopped = settings.studioProblems().single()
        assertEquals(ProblemKind.RUN_STOPPED, stopped.kind)
        assertEquals(listOf(broken, good), stopped.chapterIds)
        // Only the pages up to the third were paid for, each asked twice: once, and once more inside the pass.
        assertEquals(
            StudioTranslator.PAGES_IN_A_ROW_BEFORE_STOP * 2,
            stages.log.count { it.startsWith("translate ") },
        )
    }

    @Test fun aChapterWithAPageThatCannotBeTranslatedIsRecordedAndTheNextOneStillRuns() = runBlocking<Unit> {        // Three pages against one, and the third one fails: the second chapter's only page is named p1, so the failure
        // planted in the first chapter cannot reach it.
        val broken = chapter(3)
        val good = chapter(1)
        stages.failOn += "p3"
        val runner = runnerFor(translator())
        // A batch always carries where its chapters were copied from, which is where a row's name comes from now: a
        // chapter the Studio holds under no title of its own used to be named by the id it was filed under.
        val sources = mapOf(
            broken to BatchSource(uri = "content://tree/Ch 001", name = "Ch 001", series = "M", format = "FOLDER"),
            good to BatchSource(uri = "content://tree/Ch 002", name = "Ch 002", series = "M", format = "FOLDER"),
        )
        runner.start(listOf(broken, good), sources = sources)
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }
        assertEquals(listOf(BatchStatus.FAILED, BatchStatus.DONE), runner.queue.value!!.items.map { it.status })
        val problem = settings.studioProblems().single()
        assertEquals(broken, problem.chapterId)
        assertEquals(ProblemKind.PAGES_FAILED, problem.kind)
        assertEquals(1, problem.pages)
        assertEquals("the chapter is named for the sheet by its source, not by an id", "Ch 001", problem.chapter)
        assertTrue(translated(good))
    }

    /**
     * A phone with no room left stops the batch on the one row that has a fix.
     *
     * It used to be filed as a shared engine failure, whose row says the batch stopped on something every chapter would
     * hit and offers nothing: the answer is space, or a folder on a card that has some, and that is the picker's answer.
     */
    /**
     * The cancel question can be raised with no screen behind it, which is what the notification's Cancel needs.
     *
     * The notification used to stop the batch outright, and the question he asked to be asked every time was skipped on
     * the one surface that can be reached while the app is in the background.
     */
    @Test fun theCancelQuestionIsRaisedForABatchThatIsGoingAndNothingStops() = runBlocking<Unit> {
        val ch = chapter(1)
        val gate = HoldingGate()
        val runner = runnerFor(translator().also { it.gate = gate })
        runner.start(listOf(ch))
        withTimeout(10_000) { runner.queue.first { it?.items?.getOrNull(0)?.status == BatchStatus.RUNNING } }

        runner.askCancel()
        assertTrue("the question is up", runner.cancelAsked.value)
        assertTrue("and asking stops nothing", runner.queue.value!!.active)

        runner.keepRunning()
        assertFalse("answered with keep it running", runner.cancelAsked.value)
        assertTrue("the batch is still going", runner.queue.value!!.active)
        gate.open.complete(Unit)
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }
    }

    @Test fun answeringTheCancelQuestionTakesItDownWithTheBatch() = runBlocking<Unit> {
        val ch = chapter(1)
        val gate = HoldingGate()
        val runner = runnerFor(translator().also { it.gate = gate })
        runner.start(listOf(ch))
        withTimeout(10_000) { runner.queue.first { it?.items?.getOrNull(0)?.status == BatchStatus.RUNNING } }

        runner.askCancel()
        runner.cancelNow()

        assertFalse("the question goes with the answer", runner.cancelAsked.value)
        assertFalse("and the batch is stopped", runner.queue.value!!.active)
        gate.open.complete(Unit)
    }

    @Test fun aPhoneWithNoRoomStopsTheBatchOnSomethingHeCanFix() = runBlocking<Unit> {
        val first = chapter(1)
        val second = chapter(1)
        stages.throwInstead = EngineFailure.Unavailable(EngineId.GOOGLE, StudioTranslator.STORAGE_FULL)
        val runner = runnerFor(translator())
        runner.start(listOf(first, second))
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }

        val rows = settings.studioProblems()
        val failed = rows.first { it.kind == ProblemKind.SAVE_FAILED }
        assertEquals("the reason is the space", SaveFailure.NO_SPACE, failed.failure)
        assertEquals("and it is kept in the writer's own words", StudioTranslator.STORAGE_FULL, failed.detail)
        assertTrue(
            "the chapters behind it are on a row that can be started again",
            rows.any { it.kind == ProblemKind.SAVE_STOPPED },
        )
    }

    @Test fun theReasonAChapterFailedIsOnItsRow() = runBlocking<Unit> {
        // A page the engine could not answer for in time is that page's failure, not the batch's: the run stops the
        // chapter, and the reason it stopped is what the row has to carry.
        val only = chapter(2)
        stages.failOn += "p1"
        val runner = runnerFor(translator())
        runner.start(listOf(only))
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }

        // The status is published before the row is written - the screen shows the chapter's state first - so the test
        // waits for the row rather than reading the list the moment the queue goes quiet.
        withTimeout(5_000) { while (settings.studioProblems().isEmpty()) delay(10) }
        val problem = settings.studioProblems().single()
        assertEquals(ProblemKind.PAGES_FAILED, problem.kind)
        assertTrue("the row names the page it is: ${problem.detail}", problem.detail.startsWith("page 1: "))
        assertTrue("the engine's own reason is on it: ${problem.detail}", problem.detail.endsWith("Watchdog: translate 50s"))
    }

    @Test fun aRowNamesAChapterByItsSourceAndNeverByItsId() = runBlocking<Unit> {
        // The Studio holds these chapters under no title of their own, so the row has to take the name the source gave
        // them: the id the database filed them under is not a name he has ever seen.
        val first = chapter(1)
        val second = chapter(1)
        val sources = mapOf(
            first to BatchSource(uri = "content://tree/Ch 001", name = "Ch 001", series = "M", format = "FOLDER"),
            second to BatchSource(uri = "content://tree/Ch 002", name = "Ch 002", series = "M", format = "FOLDER"),
        )
        resolver.failure = EngineFailure.MissingKey(EngineId.GEMINI)
        val runner = runnerFor(translator())
        runner.start(listOf(first, second), sources = sources)
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }

        val stopped = settings.studioProblems().single()
        assertEquals(ProblemKind.RUN_STOPPED, stopped.kind)
        assertEquals("Ch 001", stopped.chapter)
        assertNotEquals("Chapter $first", stopped.chapter)
    }

    @Test fun aChapterThatCannotBeWrittenIsRecordedAndTheRestOfTheBatchCarriesOn() = runBlocking<Unit> {
        val first = chapter(1)
        val second = chapter(1)
        val runner = runnerFor(translator(), FailingSaver(first))
        runner.start(listOf(first, second))
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }
        assertEquals("the second chapter still ran", listOf(BatchStatus.FAILED, BatchStatus.DONE), runner.queue.value!!.items.map { it.status })
        val problems = settings.studioProblems()
        assertEquals(1, problems.size)
        assertEquals(first, problems.single().chapterId)
        assertEquals("Ch 002", problems.single().chapter)
        assertEquals(ProblemKind.SAVE_FAILED, problems.single().kind)
        // The reason is kept as a kind the screen can turn into a sentence, and the path as the detail under it: a
        // code on his screen is not a message.
        assertEquals(SaveFailure.PAGE_FAILED, problems.single().failure)
        assertEquals("local/M/Ch 002", problems.single().detail)
        // The batch finishing does not take the record with it: it is what he still has to deal with.
        assertEquals(1, settings.studioProblems().size)
    }

    /**
     * A cancel while the chapter screen is open turns its Continue into the batch's, with the screen never reopened.
     *
     * A cancel is a request, not a wait: the queue reads inactive while the driver is still finishing, and the record is
     * only readable once it is gone. A screen that asked on the queue alone kept offering the plain Continue for the
     * rest of its life, which is exactly the case the batch's button exists for.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun aCancelledBatchTurnsTheChaptersContinueIntoTheBatches() = runBlocking<Unit> {
        val main = UnconfinedTestDispatcher()
        Dispatchers.setMain(main)
        try {
            val first = chapter(1)
            val second = chapter(2)
            val gate = HoldingGate()
            val translator = translator().also { it.gate = gate }
            val runner = runnerFor(translator)
            val vm = ChapterViewModel(
                repo, translator, LanguagePackStore(), settings, runner,
                SavedStateHandle(mapOf("id" to first.toString())),
            )
            // The screen is open with no batch behind the chapter.
            withTimeout(10_000) { while (vm.stoppedBatch.value == null) delay(10) }
            assertTrue(
                "a chapter with no batch behind it was offered one: ${vm.stoppedBatch.value}",
                vm.stoppedBatch.value == false,
            )

            runner.start(listOf(first, second))
            withTimeout(10_000) { translator.runs.first { it[first]?.paused == PauseReason.USER } }
            runner.cancel(runner.queue.value!!.startedAt)
            // The record becomes readable as a waiting batch only once the driver is really gone, and the button follows
            // without the screen being opened again.
            withTimeout(20_000) { while (vm.stoppedBatch.value != true) delay(10) }
            assertTrue("the chapter's Continue never became the batch's", vm.stoppedBatch.value == true)
        } finally {
            // A continuation already queued on the test dispatcher has to run before Main is swapped back, or it
            // dispatches into a dispatcher being replaced and fails with "Dispatchers.Main is used concurrently".
            repeat(3) {
                main.scheduler.runCurrent()
                Thread.sleep(20)
            }
            Dispatchers.resetMain()
        }
    }

    /**
     * A chapter opened on its own carries the whole batch it belongs to.
     *
     * A stop leaves a batch part-done and he opens one of its chapters: the card's Continue is a press about the work
     * that was left, so every chapter the batch had not reached runs too, not only the pages of the one he opened. A
     * chapter no batch was behind keeps its own resume - the label only promises the batch when there is one.
     */
    @Test fun aChapterScreenCarriesOnTheWholeBatchItBelongsTo() = runBlocking<Unit> {
        val first = chapter(1)
        val second = chapter(2)
        val third = chapter(3)
        val outside = chapter(9)
        settings.setStudioBatch(
            BatchQueue(
                items = listOf(
                    BatchItem(first, BatchStatus.DONE),
                    BatchItem(second, BatchStatus.RUNNING),
                    BatchItem(third, BatchStatus.QUEUED),
                ),
                current = 1, pagesBefore = 1, pagesTotal = 3, startedAt = 1_000L,
            ),
        )
        stages.log.clear()
        val runner = runnerFor(translator())

        // A chapter the batch never held: no batch behind it, and nothing started.
        assertNull("a chapter outside the batch was offered the batch", runner.pendingResumeFor(outside))
        assertFalse("a chapter outside the batch started the batch", runner.resumeStoppedBatch(outside))
        assertTrue("a chapter outside the batch started work", stages.log.isEmpty())

        // The chapter he opened is one the batch had left: the press carries the batch on from there.
        assertEquals(
            "the batch was not offered to the chapter it stopped on",
            second,
            runner.pendingResumeFor(second)?.items?.first { it.status != BatchStatus.DONE }?.chapterId,
        )
        assertTrue("the press did not carry the batch on", runner.resumeStoppedBatch(second))
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }

        assertTrue("the chapter the batch stopped on was not run", translated(second))
        assertTrue("the chapter after it was not run", translated(third))
        assertTrue(
            "the batch left a chapter behind: ${runner.queue.value!!.items.map { it.status }}",
            runner.queue.value!!.items.none { it.status == BatchStatus.QUEUED },
        )
    }

    @Test fun aBatchComesBackAtItsChapterAfterTheProcessIsKilled() = runBlocking<Unit> {
        val first = chapter(1)
        val second = chapter(2)
        // A batch cut short: chapter 1 finished, chapter 2 recorded as the one in progress.
        val saved = BatchQueue(
            items = listOf(
                BatchItem(first, BatchStatus.DONE),
                BatchItem(second, BatchStatus.RUNNING),
            ),
            current = 1, pagesBefore = 1, pagesTotal = 3, startedAt = 1_000L,
            // An estimate built before the stop: the run that resumes starts it over rather than inheriting it.
            workPages = 50, workMs = 600_000L,
        )
        settings.setStudioBatch(saved)
        stages.log.clear()
        val runner = runnerFor(translator())
        assertNotNull("the cut-short batch is offered for a prompt", runner.pendingResume())
        assertTrue("and nothing starts until the user answers", stages.log.isEmpty())
        runner.resumePending()
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }
        assertTrue(translated(second))
        // The finished chapter is not read again: only the second chapter's two pages are logged.
        assertEquals(listOf("p1", "p2"), stages.log.map { it.substringAfterLast(' ') }.distinct())
        assertEquals(1, runner.queue.value!!.current)
        // The fifty pages the record remembered from before the stop are not the base of the new estimate: the resumed
        // run counts the pages it works, and there are only two in the chapter it came back to.
        assertTrue(
            "the estimate starts over: ${runner.queue.value!!.workPages} pages",
            runner.queue.value!!.workPages in 1..10,
        )
    }

    /**
     * The estimate is built from the pages the run really worked, timed inside the run: a batch that sat waiting does
     * not report the waiting as work, and a page that is read, translated and cleaned is one page of work.
     */
    @Test fun theBatchRecordsTheWorkItsPagesTook() = runBlocking<Unit> {
        val ch = chapter(3)
        val translator = translator()
        // Every reading of the clock is a tenth of a second later, so each page's work has a length the test can see.
        var clock = 0L
        translator.now = { clock += 100; clock }
        val runner = runnerFor(translator)
        runner.start(listOf(ch))
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }
        val q = runner.queue.value!!
        assertTrue("pages of work: ${q.workPages}", q.workPages >= 6)
        assertTrue("their work is timed: ${q.workMs}", q.workMs > 0L)
        assertTrue("and it is the work, not the wall clock", q.workMs < q.workPages * 1_000L)
    }

    @Test fun nothingIsResumedWhenNoBatchWasCutShort() = runBlocking<Unit> {
        val ch = chapter(1)
        val runner = runnerFor(translator())
        assertNull("nothing is offered when no batch was cut short", runner.pendingResume())
        assertNull(runner.queue.value)
        assertTrue(repo.pageList(ch)[0].stages.isEmpty())
    }

    @Test fun pausingTheBatchHoldsItBeforeTheNextPageAndResumingCarriesOn() = runBlocking<Unit> {
        val ch = chapter(2)
        val gate = HoldingGate()
        val translator = translator().also { it.gate = gate }
        val runner = runnerFor(translator)
        runner.start(listOf(ch))
        withTimeout(10_000) { translator.runs.first { it[ch]?.paused == PauseReason.USER } }
        runner.pause()
        withTimeout(5_000) { while (runner.queue.value?.paused != true) delay(10) }
        assertTrue("the batch says it is paused", runner.queue.value!!.paused)
        assertTrue("no page is read while it is held", stages.log.isEmpty())
        runner.resume()
        gate.open.complete(Unit)
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }
        assertTrue(translated(ch))
    }

    @Test fun pauseIsRememberedSoAKilledBatchComesBackPaused() = runBlocking<Unit> {
        val ch = chapter(1)
        val gate = HoldingGate()
        val translator = translator().also { it.gate = gate }
        val runner = runnerFor(translator)
        runner.start(listOf(ch))
        withTimeout(10_000) { translator.runs.first { it[ch]?.paused == PauseReason.USER } }
        runner.pause()
        withTimeout(5_000) { while (settings.studioBatch()?.paused != true) delay(10) }
        assertTrue(settings.studioBatch()!!.paused)
        runner.cancelNow()
        gate.open.complete(Unit)
    }

    /**
     * A pause pressed while a page is being read is not wiped by that page's own progress.
     *
     * The drive keeps its own copy of the queue from the chapter's start and published it whole on every page, so the
     * pause lived on the flow for one emission and the next page's progress replaced it with an unpaused batch - and the
     * record written after a kill said the same. Both existing pause tests pause before the first page, where there is no
     * progress emission left to overwrite them.
     */
    @Test fun aPausePressedMidPageSurvivesTheProgressThatPageReports() = runBlocking<Unit> {
        val ch = chapter(3)
        val gate = HoldFromSecondPage()
        val translator = translator().also { it.gate = gate }
        val runner = runnerFor(translator)
        runner.start(listOf(ch))
        // One page is through and the next is held: that is the page in flight when the pause is pressed.
        withTimeout(10_000) { while (runner.queue.value?.workPages != 1) delay(10) }
        runner.pause()
        withTimeout(5_000) { while (runner.queue.value?.paused != true) delay(10) }
        // Let that page finish. Its progress is the emission that used to publish the drive's own copy, unpaused.
        gate.open.complete(Unit)
        withTimeout(10_000) { runner.queue.first { it != null && it.workPages > 1 } }
        assertTrue(
            "a pause pressed on a page in flight is not wiped by that page's own progress",
            runner.queue.value!!.paused,
        )
        runner.cancelNow()
    }

    /**
     * Three batches started in a row all run: starting one never drops another that has already claimed the room.
     *
     * The batch that starts when a drive ends used to write itself over [_queue] rather than claiming it, so a batch
     * started while a cancelled drive was still unwinding vanished from the queue, the waiting list and the record at
     * once. The rig cannot make that interleaving happen on demand, so this holds the property that survives it: every
     * batch that was started is run.
     */
    @Test fun everyBatchThatWasStartedIsRun() = runBlocking<Unit> {
        val first = chapter(1)
        val second = chapter(1)
        val third = chapter(1)
        val runner = runnerFor(translator())
        runner.start(listOf(first))
        runner.start(listOf(second))
        runner.start(listOf(third))
        withTimeout(30_000) {
            while (!(translated(first) && translated(second) && translated(third))) delay(10)
        }
        assertTrue("the first batch ran", translated(first))
        assertTrue("the second batch ran", translated(second))
        assertTrue("the third batch ran", translated(third))
        assertTrue("nothing is left waiting", runner.waiting.value.isEmpty())
    }

    @Test fun cancellingStopsTheChapterInProgressAndTheRestOfTheBatch() = runBlocking<Unit> {
        val first = chapter(1)
        val second = chapter(1)
        val gate = HoldingGate()
        val translator = translator().also { it.gate = gate }
        val runner = runnerFor(translator)
        runner.start(listOf(first, second))
        withTimeout(10_000) { translator.runs.first { it[first]?.paused == PauseReason.USER } }
        runner.cancelNow()
        withTimeout(5_000) { runner.queue.first { it != null && !it.active } }
        assertEquals(listOf(BatchStatus.CANCELLED, BatchStatus.CANCELLED), runner.queue.value!!.items.map { it.status })
        assertFalse("nothing of the second chapter was started", repo.pageList(second).any { it.stages.isNotEmpty() })
    }

    @Test fun theRunServiceStaysUpBetweenTwoChaptersOfABatch() = runBlocking<Unit> {
        // The moment between two chapters: chapter 1 is done, chapter 2 is still to do, and no chapter run is active.
        val between = BatchQueue.of(listOf(1L, 2L), now = 1_000L).withStatus(0, BatchStatus.DONE).copy(current = 1)
        assertTrue("a batch still going keeps the service up", keepsRunning(null, between))
        assertFalse("no run and no batch: the service stops", keepsRunning(null, null))
        val finished = between.withStatus(1, BatchStatus.DONE)
        assertFalse("a finished batch stops it too", keepsRunning(null, finished))
        val run = ChapterRun(chapterId = 2L, phase = RunPhase.READING, done = 0, total = 3)
        assertTrue("a chapter run keeps it up on its own", keepsRunning(run, null))
    }

    @Test fun theBatchLineSaysWhichChapterHowManyPagesAndHowLongIsLeft() {
        // Ten timed pages in sixty seconds after the two the model loads during: six seconds a page, twenty left.
        val queue = BatchQueue(items = List(3) { BatchItem(1L + it) }, current = 1, pagesTotal = 30, pagesBefore = 10)
            .withWork(pages = BatchQueue.FREE_PAGES, ms = 12_000L)
            .withWork(pages = 10, ms = 60_000L)
        val line = RunNotifications.batchText(context, queue)
        assertTrue("which chapter of how many: $line", line.contains("2") && line.contains("3"))
        assertTrue("the batch's pages and percentage: $line", line.contains("10") && line.contains("30") && line.contains("33"))
        assertTrue("a rough time left: $line", line.contains("2:00"))
    }

    private object BatchLoader : PageLoader {
        override fun load(file: File, budgetPixels: Int) = LoadedPage(
            Bitmap.createBitmap(100, 150, Bitmap.Config.ARGB_8888).also { it.density = file.readText().drop(1).toInt() }, 1f,
        )
    }

    /** Two bubbles a page, translated with an "EN:" prefix; pages are told apart by the number the loader writes. */
    private class BatchStages : StudioStages {
        val log = mutableListOf<String>()

        /**
         * A page the run cannot get past until the test opens it.
         *
         * A cancel has to be given while the batch is working, and polling for "it is on chapter two" is a race: the
         * state can pass between two emissions, which is what made this test time out on busy runners while the code
         * was fine. Held here instead, the batch is provably mid-page when the cancel arrives.
         */
        var hold: CompletableDeferred<Unit>? = null

        /**
         * A page whose translation the test can act during: the bubbles are already read when this is reached, so a
         * retype made here is the one the run's own write-back has to keep.
         */
        var translateHold: CompletableDeferred<Unit>? = null

        /** Set once a page's translation is in flight, so a test can wait for that rather than for a clock. */
        val translating = MutableStateFlow(false)

        /**
         * Chapters whose translation is held on [hold]: the batch is provably mid-chapter when a press arrives, which is
         * the only moment a press that stops it can be about.
         */
        var holdChapters: Set<Long> = emptySet()

        /** A chapter whose pages throw: a press whose own batch fails, to see the batch behind it come back anyway. */
        var failChapter: Long? = null

        /** The most chapters translating at one moment. Two runs at once would show as 2. */
        var maxConcurrent = 0
        private var concurrent = 0

        /** Set once a page has reached the gate, so the test can wait for the batch rather than for a clock. */
        val held = MutableStateFlow(false)

        /** Pages whose translation throws, so a chapter can fail on its own content the way a bad page does. */
        val failOn = mutableSetOf<String>()

        /**
         * Pages that throw once and answer the next time: a bad answer that was the moment's, not the page's.
         *
         * The run asks such a page again inside the same chapter pass. Before that, one of these cost the chapter its
         * pass: it was not written, it went back to the batch, and the whole chapter was walked again behind a counter
         * that started at the top - chapter 73 and 74 in his own log, two pages each.
         */
        val failOnceOn = mutableSetOf<String>()

        /** A failure every page throws, for the ones that are the phone's own state rather than a page's content. */
        var throwInstead: EngineFailure? = null
        private fun name(b: Bitmap) = "p${b.density}"

        override suspend fun detect(bitmap: Bitmap, cfg: TranslateConfig): List<TextRegion> {
            val n = name(bitmap)
            log += "detect $n"
            hold?.let {
                held.value = true
                it.await()
            }
            return listOf("a", "b").mapIndexed { i, s ->
                val box = IntRect(10, 10 + i * 60, 90, 60 + i * 60)
                TextRegion(bbox = box, kind = RegionKind.ENCLOSED, text = "$n-$s", lines = listOf(TextLine(box, "$n-$s")))
            }
        }

        override fun clean(bitmap: Bitmap, bubbles: List<com.smnexstudio.panelglass.core.model.Bubble>, strokes: List<com.smnexstudio.panelglass.core.model.BrushStroke>): Bitmap =
            bitmap.copy(Bitmap.Config.ARGB_8888, false)

        override suspend fun read(bitmap: Bitmap, rect: IntRect, cfg: TranslateConfig, kind: RegionKind): TextRegion {
            log += "read ${name(bitmap)}"
            return TextRegion(bbox = rect, kind = kind, text = "boxed", lines = listOf(TextLine(rect, "boxed")), container = rect)
        }

        override suspend fun translate(
            bitmap: Bitmap, regions: List<TextRegion>, cfg: TranslateConfig, prior: List<ContextPair>, chapterId: Long?,
        ): TranslationPipeline.StudioTranslation {
            val n = name(bitmap)
            log += "translate $n"
            maxConcurrent = maxOf(maxConcurrent, ++concurrent)
            try {
                translateHold?.let {
                    translating.value = true
                    it.await()
                }
                if (chapterId != null && chapterId in holdChapters) {
                    held.value = true
                    hold?.await()
                }
                throwInstead?.let { throw EngineException(it) }
                if (chapterId != null && chapterId == failChapter) {
                    throw EngineException(EngineFailure.Unavailable(EngineId.GOOGLE, "Watchdog: translate 50s"))
                }
                if (n in failOn) throw EngineException(EngineFailure.Unavailable(EngineId.GOOGLE, "Watchdog: translate 50s"))
                if (failOnceOn.remove(n)) throw EngineException(EngineFailure.Unavailable(EngineId.GOOGLE, "Watchdog: translate 50s"))
                val out = regions.map { "EN:" + it.text }
                return TranslationPipeline.StudioTranslation(
                    regions, out, regions.zip(out) { r, t -> ContextPair(r.text, t) }.takeLast(2),
                )
            } finally {
                concurrent--
            }
        }
    }

    private class BatchResolver : EngineResolver {
        /** A failure the whole batch shares, such as a missing key, so the run stops before it reads a page. */
        var failure: EngineFailure? = null
        override suspend fun resolveSelected() = error("the Studio resolves the engine it was given")
        override suspend fun resolve(id: EngineId): EngineResolution = failure?.let { EngineResolution.Failed(it) }
            ?: EngineResolution.Ready(object : TranslationEngine {
            override val id = id
            override val acceptsImages = false
            override suspend fun translate(req: TranslateRequest): List<TranslatedItem> = error("not called")
            })
    }

    @Test fun aFolderThatWillNotGoStopsTheBatchAndIsNamed() = runBlocking<Unit> {
        // The gate was told "delete it for good" for this folder. It is still there, so nothing may be copied or written:
        // the batch says which folder it was, and the answer is his to change.
        val runner = runnerFor(translator(), DeletingSaver(goes = false))

        val still = runner.remove("M", listOf("Ch 002 - The Gate"))

        assertEquals("Ch 002 - The Gate", still)
        assertNull("no batch was started", runner.queue.value)
        val problem = settings.studioProblems().first { it.kind == ProblemKind.DELETE_FAILED }
        assertEquals("Ch 002 - The Gate", problem.detail)
    }

    @Test fun aFolderThatGoesLetsTheBatchRun() = runBlocking<Unit> {
        val runner = runnerFor(translator(), DeletingSaver(goes = true))

        assertNull(runner.remove("M", listOf("Ch 002 - The Gate", "Ch 003")))
        assertTrue("nothing to report when it went", settings.studioProblems().none { it.kind == ProblemKind.DELETE_FAILED })
    }

    /**
     * A page-level press while a batch is running: the batch stops at its next page, stands aside, the press runs as its
     * own batch with that batch's folder, and the batch comes back and finishes without him pressing anything.
     *
     * The two never translate at the same time - that is what [BatchStages.maxConcurrent] answers - and the press's
     * chapter is written into the folder the batch was given, not into the series' own.
     */
    @Test fun aPagePressRunsBeforeTheRestOfTheBatchAndTheBatchComesBack() = runBlocking<Unit> {
        val a = chapter(2)
        val b = chapter(2)
        val saver = KeepingSaver(own = setOf(a, b))
        val runner = runnerFor(translator(), saver)
        // Both chapters are held at their translation: the batch is provably mid-chapter when the press lands, and the
        // press's own chapter stays in flight while the test reads what the batch did.
        stages.holdChapters = setOf(a, b)
        stages.hold = CompletableDeferred()
        runner.yieldParkMs = 200
        runner.start(listOf(a), folder = "M trans")
        withTimeout(10_000) { stages.held.first { it } }

        runner.retry(listOf(b), now = true)

        // The batch stood aside, and the press is the batch that is running.
        withTimeout(20_000) { runner.waiting.first { list -> list.any { q -> q.items.any { it.chapterId == a } } } }
        withTimeout(20_000) { runner.queue.first { q -> q?.items?.singleOrNull()?.chapterId == b } }

        // Let both go: the press finishes and is written, then the batch comes back and finishes too. A chapter is saved
        // by its drive once the chapter's run has ended, so what is waited for is the writing, not the translation.
        stages.hold!!.complete(Unit)
        withTimeout(20_000) { while (saver.folders.size < 2) delay(10) }
        assertEquals(
            "both chapters were written into the batch's own folder",
            listOf("M trans", "M trans"),
            saver.folders,
        )
        assertTrue("both chapters translated", translated(a) && translated(b))
        assertEquals("the press and the batch translated at the same time", 1, stages.maxConcurrent)
    }

    /**
     * The batch he had paused stays paused: the pause the press sets to reach a page boundary is not the one it is
     * carried on with, and the waiting record keeps his own - which is what a process killed during the press comes back
     * to.
     */
    @Test fun aPressLeavesABatchHeHadPausedStillPaused() = runBlocking<Unit> {
        val a = chapter(2)
        val b = chapter(2)
        val runner = runnerFor(translator())
        stages.holdChapters = setOf(a, b)
        stages.hold = CompletableDeferred()
        runner.yieldParkMs = 200
        runner.start(listOf(a), folder = "M trans")
        withTimeout(10_000) { stages.held.first { it } }
        runner.pause()

        runner.retry(listOf(b), now = true)

        withTimeout(20_000) { runner.waiting.first { list -> list.any { it.paused } } }
        // The record is written off the caller's thread, so it is waited for rather than read once: it is what a
        // process killed during the press comes back to.
        withTimeout(20_000) { while (settings.studioBatchWaiting().isEmpty()) delay(10) }
        assertTrue(
            "the waiting record lost the pause a restart reads",
            settings.studioBatchWaiting().single().paused,
        )
        stages.hold!!.complete(Unit)
        withTimeout(20_000) { while (!translated(b)) delay(10) }
    }

    /** A press whose own batch fails still gives the batch behind it its turn: the resume is not the press's success. */
    @Test fun aPressThatFailsStillBringsTheBatchBack() = runBlocking<Unit> {
        val a = chapter(2)
        val b = chapter(2)
        val saver = KeepingSaver(own = setOf(a, b))
        val runner = runnerFor(translator(), saver)
        stages.holdChapters = setOf(a)
        stages.hold = CompletableDeferred()
        stages.failChapter = b
        runner.yieldParkMs = 200
        runner.start(listOf(a), folder = "M trans")
        withTimeout(10_000) { stages.held.first { it } }

        runner.retry(listOf(b), now = true)

        // The press fails, and the batch it interrupted comes back and finishes on its own: finished means written,
        // which is the drive's own last step for a chapter.
        stages.hold!!.complete(Unit)
        withTimeout(20_000) { while (saver.folders.isEmpty()) delay(10) }
        assertTrue("the batch that stood aside never translated its chapter", translated(a))
        assertEquals("the batch that stood aside was not written", listOf("M trans"), saver.folders)
    }

    /** With nothing running there is nothing to stop: the press is a plain batch and nothing is left waiting. */
    @Test fun aPagePressWithNoBatchRunningIsAPlainBatch() = runBlocking<Unit> {
        val b = chapter(2)
        val runner = runnerFor(translator())

        runner.retry(listOf(b), now = true)

        withTimeout(20_000) { while (!translated(b)) delay(10) }
        assertTrue("a batch was left waiting behind a press that had nothing to wait for", runner.waiting.value.isEmpty())
    }

    @Test fun aSecondFolderThatWillNotGoDoesNotEraseTheFirstOne() = runBlocking<Unit> {
        // Two answers from the gate, two folders that are still there. The list is what he starts the batch from, so the
        // second folder must not take the first one's entry with it: they are different work, both still waiting.
        val runner = runnerFor(translator(), DeletingSaver(goes = false))

        runner.remove("M", listOf("Ch 002 - The Gate"))
        runner.remove("N", listOf("Ch 004"))

        val named = settings.studioProblems()
            .filter { it.kind == ProblemKind.DELETE_FAILED }
            .map { it.series to it.detail }
        assertEquals(listOf("N" to "Ch 004", "M" to "Ch 002 - The Gate"), named)
    }

    @Test fun aSecondRunThatStopsDoesNotEraseTheChaptersTheFirstOneLeft() = runBlocking<Unit> {
        // The key is still missing, so both runs stop the same way on different chapters. Each stop names the chapters it
        // left; the second must not overwrite the first, or the first series has nothing left to start again from.
        resolver.failure = EngineFailure.MissingKey(EngineId.GEMINI)
        val runner = runnerFor(translator())
        val firstRun = listOf(chapter(1), chapter(1))
        runner.start(firstRun)
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }
        val secondRun = listOf(chapter(1), chapter(1))
        runner.start(secondRun)
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }

        val stopped = settings.studioProblems().filter { it.kind == ProblemKind.RUN_STOPPED }
        assertEquals("both stops are on the list", 2, stopped.size)
        assertTrue("the first run's chapters are still there", stopped.any { it.chapterIds == firstRun })
        assertTrue("and so are the second run's", stopped.any { it.chapterIds == secondRun })
    }

    /**
     * A chapter the copy-in could not read is on the problem list by name.
     *
     * It never reached the Studio, so it has no chapter id and no page to look at: the row carries the name the source
     * gave it, which is the only way he can find it again.
     */
    @Test fun aChapterWithNoPageIsOnTheProblemListByName() = runBlocking<Unit> {
        val runner = runnerFor(translator())

        runner.recordUnread("Solo Leveling", listOf("Chapter 2"))

        val problem = settings.studioProblems().single()
        assertEquals(ProblemKind.CHAPTER_EMPTY, problem.kind)
        assertEquals("Chapter 2", problem.chapter)
        assertEquals("Solo Leveling", problem.series)
    }

    @Test fun theSameUnreadChapterIsRecordedOnce() = runBlocking<Unit> {
        val runner = runnerFor(translator())

        runner.recordUnread("Solo Leveling", listOf("Chapter 2", "Chapter 3"))
        runner.recordUnread("Solo Leveling", listOf("Chapter 2"))

        assertEquals(listOf("Chapter 2", "Chapter 3"), settings.studioProblems().map { it.chapter })
    }

    @Test fun aBatchWithNoDeletionsAsksTheFolderForNothing() = runBlocking<Unit> {
        // The default answer on every row leaves his folder alone, so the runner must not touch it at all.
        val runner = runnerFor(translator(), DeletingSaver(goes = false))

        assertNull(runner.remove("M", emptyList()))
        assertTrue(settings.studioProblems().isEmpty())
    }

    /**
     * A batch that still holds chapters is not put away by one tap on "Done".
     *
     * The record is the only thing that knows which chapters were left, where they were copied from and where they were
     * to be written. Dropping it with the summary left the problem row naming chapters that nothing could start again.
     */
    @Test fun aStoppedBatchIsNotPutAwayUntilHeSaysSo() = runBlocking<Unit> {
        val first = chapter(1)
        val second = chapter(1)
        val gate = HoldingGate()
        val runner = runnerFor(translator().also { it.gate = gate })
        runner.start(listOf(first, second))
        withTimeout(10_000) { runner.queue.first { it?.items?.getOrNull(0)?.status == BatchStatus.RUNNING } }
        runner.cancelNow()
        gate.open.complete(Unit)
        withTimeout(10_000) { runner.queue.first { it != null && !it.active } }

        assertEquals("both chapters are still his to run", 2, runner.unfinished())
        assertFalse("one tap does not put it away", runner.dismiss())
        assertNotNull("the batch is still on screen", runner.queue.value)
        assertNotNull("and its record is still there", settings.studioBatch())

        runner.dismissForGood()
        assertNull(runner.queue.value)
        // The record is cleared on the runner's own coroutine, as every record write is: the test waits for the clear
        // rather than reading the store in the same breath as the answer.
        withTimeout(5_000) { while (settings.studioBatch() != null) delay(10) }
        assertNull(settings.studioBatch())
    }

    @Test fun aFinishedBatchIsPutAwayInOneAnswer() = runBlocking<Unit> {
        val only = chapter(1)
        val runner = runnerFor(translator())
        runner.start(listOf(only))
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }

        assertEquals("nothing was left behind", 0, runner.unfinished())
        assertTrue("so the summary closes in one answer", runner.dismiss())
        assertNull(runner.queue.value)
    }

    /**
     * A chapter translated with no save folder picked says so: it is done, and nothing of it is on disk.
     *
     * The batch used to end every such chapter as a plain "done", which read as though the series was in his library
     * when the only copy of it was the pages the Studio still held.
     */
    @Test fun aChapterFinishedWithNoSaveFolderIsNotCountedAsWritten() = runBlocking<Unit> {
        val only = chapter(1)
        val runner = runnerFor(translator())
        runner.start(listOf(only))
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }

        assertFalse("nothing was written anywhere", runner.queue.value!!.items.single().written)
    }

    @Test fun aChapterWrittenIntoTheLibraryIsCountedAsWritten() = runBlocking<Unit> {
        // The save created no entry of its own - the folder was already there - so the entry cannot be what says the
        // chapter was written; the record has to say it on its own.
        val only = chapter(1)
        val saver = KeepingSaver(own = emptySet())
        val runner = runnerFor(translator(), saver)
        runner.start(listOf(only))
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }

        val item = runner.queue.value!!.items.single()
        assertTrue("it was written", item.written)
        assertNull("into a folder this batch did not make, so it has no entry of its own", item.wrote)
    }
    /** A save folder with no room: the batch stops rather than walking every chapter behind it into the same wall. */
    @Test fun aFullSaveFolderStopsTheBatchAndNamesTheChaptersItLeft() = runBlocking<Unit> {
        val first = chapter(1)
        val second = chapter(1)
        val runner = runnerFor(translator(), FullDiskSaver())
        runner.start(listOf(first, second))
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }
        assertEquals(
            "the batch stopped at the chapter it could not write, and left the rest for him",
            listOf(BatchStatus.FAILED, BatchStatus.CANCELLED),
            runner.queue.value!!.items.map { it.status },
        )
        assertFalse("the second chapter was not translated into the same wall", translated(second))
        val problems = settings.studioProblems()
        assertTrue("the chapter that filled the disk keeps the reason with a fix", problems.any { it.kind == ProblemKind.SAVE_FAILED && it.failure == SaveFailure.NO_SPACE })
        assertTrue("and the remainder is one entry that names it", problems.any { it.kind == ProblemKind.SAVE_STOPPED && it.chapterIds == listOf(first, second) })
    }

    /** The Mihon folder taken away mid-batch: the batch stops, names the chapter, and never dies on the exception. */
    @Test fun aSourceFolderTakenAwayMidBatchStopsTheBatchInsteadOfKillingIt() = runBlocking<Unit> {
        val source = BatchSource(
            uri = "content://tree/M/Ch 001", name = "Ch 001", series = "M", format = "FOLDER",
            number = 1f, title = "", pages = 2,
        )
        val runner = runnerFor(translator(), copier = GoneCopier())
        runner.start(listOf(404L), sources = mapOf(404L to source))
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }
        assertFalse("the batch is not left saying it is still running", runner.queue.value!!.active)
        val problems = settings.studioProblems()
        assertTrue("the chapter it could not copy is named", problems.any { it.kind == ProblemKind.CHAPTER_COPY_FAILED })
        assertTrue("and the rest of the batch is one entry that names it", problems.any { it.kind == ProblemKind.RUN_STOPPED })
    }

    /**
     * A cancel pressed for the batch that just ended does not stop the batch behind it.
     *
     * The press names the batch it was drawn for, and cancel() checks that name - but it then stops "the driver", which
     * is read from the field a second time. The drive that ends hands the room to the batch behind it by installing a
     * new driver in that field, so a press that lands in the window between the check and the stop kills the batch he
     * did not press about, and it never runs.
     */
    @Test fun aPressDrawnForTheBatchThatJustEndedDoesNotStopTheOneBehindIt() = runBlocking<Unit> {
        val first = chapter(1)
        // Long enough that it cannot finish in the instant between the handover and the press: whether it ever runs is
        // the whole question, and a batch of one page could be done before a press that stopped it landed.
        val second = chapter(6)
        val gate = HoldingGate()
        val translator = translator().also { it.gate = gate }
        val runner = runnerFor(translator)
        runner.start(listOf(first))
        withTimeout(10_000) { runner.queue.first { it?.items?.getOrNull(0)?.status == BatchStatus.RUNNING } }
        val ended = runner.queue.value!!.startedAt
        // The row reads RUNNING before the page reaches the gate, so the batch has to be held there before the press is
        // set up: the gate hands its second door to every pause that arrives after the first door opens, and a pause
        // that arrived late would take that door and never let the batch end, which is the handover this test is about.
        withTimeout(10_000) { translator.runs.first { it[first]?.paused == PauseReason.USER } }

        runner.start(listOf(second))
        withTimeout(10_000) { runner.waiting.first { list -> list.any { q -> q.items.any { it.chapterId == second } } } }

        // The press lands in the window between the check and the stop. The first drive is let go there, so by the time
        // the press stops something the batch behind it holds the room and its own driver is in the field - and the
        // batch behind it is held by the second gate, so whether it runs afterwards is the whole question.
        // The drive in the field while the press is being made, so the test can wait for the handover itself rather than
        // for a side effect of it: the drive that ends installs its successor's driver there before the press goes on.
        val driverOfFirst = runner.driverForTest
        runner.beforeCancelStops = {
            gate.open.complete(Unit)
            val handedOver = System.currentTimeMillis() + 15_000
            while (runner.driverForTest === driverOfFirst && System.currentTimeMillis() < handedOver) Thread.sleep(5)
            assertNotEquals(
                "the drive that ended hands the room to the batch behind it, driver and all",
                driverOfFirst, runner.driverForTest,
            )
        }
        runner.cancel(ended, removeSaved = false)

        assertEquals("the batch behind it is still the one on screen", second, runner.queue.value?.items?.getOrNull(0)?.chapterId)
        val deadline = System.currentTimeMillis() + 20_000
        while (!translated(second) && System.currentTimeMillis() < deadline) delay(20)
        assertTrue("the batch he did not press about still runs to the end", translated(second))
    }

    /**
     * Two starts that overlap keep both batches waiting.
     *
     * Each start adds its batch by reading the waiting list and then writing it back, so a start held between the two
     * writes its list over the batch the other one just added: one of two batches he asked for is gone from the queue,
     * the waiting list and the record, with nothing to resume it from.
     */
    @Test fun twoStartsThatOverlapKeepBothBatchesWaiting() = runBlocking<Unit> {
        val running = chapter(1)
        val a = chapter(1)
        val b = chapter(1)
        val gate = HoldingGate()
        val runner = runnerFor(translator().also { it.gate = gate })
        runner.start(listOf(running))
        withTimeout(10_000) { runner.queue.first { it?.items?.getOrNull(0)?.status == BatchStatus.RUNNING } }

        val held = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val once = AtomicBoolean(false)
        runner.beforeWaitingAdd = {
            if (once.compareAndSet(false, true)) {
                held.complete(Unit)
                runBlocking { release.await() }
            }
        }
        val firstStart = Thread { runner.start(listOf(a)) }
        firstStart.start()
        withTimeout(10_000) { held.await() }

        // The second start runs its whole waiting write while the first is held between reading the list and writing it.
        runner.start(listOf(b))
        assertEquals("the batch the second start added is waiting", setOf(b), waitingChapters(runner))

        release.complete(Unit)
        firstStart.join(10_000)
        assertEquals("and the first start did not write over it", setOf(a, b), waitingChapters(runner))
        gate.open.complete(Unit)
    }

    /**
     * The cancel question ends with the batch it was asked about.
     *
     * The question is asked before anything is stopped and stays up while it is up, so when the batch he asked about
     * ends and the one behind it takes the room, the question is still on screen over a batch it was never about, and
     * the press he gives it stops that one. The question has to end with its batch.
     */
    @Test fun theCancelQuestionEndsWithTheBatchItWasAskedAbout() = runBlocking<Unit> {
        val first = chapter(1)
        val second = chapter(1)
        val gate = HoldingGate()
        val runner = runnerFor(translator().also { it.gate = gate })
        runner.start(listOf(first))
        withTimeout(10_000) { runner.queue.first { it?.items?.getOrNull(0)?.status == BatchStatus.RUNNING } }
        runner.start(listOf(second))
        withTimeout(10_000) { runner.waiting.first { list -> list.any { q -> q.items.any { it.chapterId == second } } } }

        runner.askCancel()
        assertTrue("the question is up for the batch on screen", runner.cancelAsked.value)
        gate.open.complete(Unit)
        withTimeout(20_000) { runner.queue.first { it?.items?.getOrNull(0)?.chapterId == second } }
        assertFalse("and it ends with it, instead of staying up over the batch behind it", runner.cancelAsked.value)
    }

    /**
     * A bubble he retypes while the engine is working on its page keeps his words.
     *
     * The page's bubbles are read before the engine call and written back after it, from the copies read at the start.
     * A retype made during the call is not in those copies, so the write-back puts the engine's text over his and the
     * sentence he typed is gone from disk, not only from the screen.
     */
    @Test fun aBubbleRetypedWhileItsPageIsBeingTranslatedKeepsHisWords() = runBlocking<Unit> {
        val chapter = chapter(1)
        val page = repo.pageList(chapter).first()
        val hold = CompletableDeferred<Unit>()
        stages.translateHold = hold
        val translator = translator()
        translator.start(chapter)
        withTimeout(10_000) { stages.translating.first { it } }

        // He retypes one bubble while that page's engine call is still open.
        val bubble = repo.bubbleList(page.id).first()
        repo.updateBubble(bubble.copy(translatedText = "his words"))

        hold.complete(Unit)
        withTimeout(20_000) { while (!translated(chapter)) delay(10) }
        val after = repo.bubbleList(page.id).first { it.id == bubble.id }
        assertEquals("the words he typed while the engine was working", "his words", after.translatedText)
    }

    /**
     * An export asked while the batch holds the chapter is refused, even before the record says the batch exists.
     *
     * The record is written after the batch has taken the room, so between those two moments it says the chapter is
     * free: an export started there reads the chapter the batch is about to save and drop, and ends on a page it cannot
     * read after writing part of the chapter into the destination.
     */
    @Test fun anExportAskedWhileTheBatchHoldsTheChapterIsRefusedBeforeTheRecordSaysSo() = runBlocking<Unit> {
        val chapter = chapter(1)
        val store = HoldingDataStore()
        val settings = SettingsRepository(store)
        val hold = BatchHold()
        val gate = HoldingGate()
        val translator = translator().also { it.gate = gate }
        val runner = StudioBatchRunner(translator, repo, settings, ChapterWriter.None, ChapterCopier.None, hold)
            .also { runners += it }
        store.holding = true
        runner.start(listOf(chapter))
        // The queue itself, not the chapter's row: the drive is held at the record write, which comes before the
        // chapter starts, and the point of the test is the moment when the batch holds the chapter and the record does
        // not say so yet.
        withTimeout(10_000) { runner.queue.first { it != null } }
        assertNull("the record has not caught up with the batch yet", settings.studioBatch())

        val targets = DirTargets().apply { dirs[null] = File(root, "downloads").apply { mkdirs() } }
        val exporter = StudioExporter(repo, targets, FakeComposer { "page" }, settings, SaveDestination(targets), hold)
        val mangaId = repo.getChapter(chapter)!!.mangaId
        exporter.start(mangaId, listOf(chapter), null, ExportFormat.IMAGES, PageQuality.PNG)
        // The export runs on its own coroutine, so the phase is read after it has settled rather than the moment start
        // returns: read immediately, the refusal and the read raced, and the test went red on a run where the export had
        // simply not answered yet.
        val settled = withTimeout(10_000) { exporter.run.first { it?.phase != ExportPhase.RUNNING } }

        assertEquals("the export is refused while the batch holds the chapter", ExportPhase.FAILED, settled?.phase)
        assertEquals(ExportError.BATCH_RUNNING, settled?.error)
        store.release()
        gate.open.complete(Unit)
    }

    /**
     * A batch started while the running one is being taken off the waiting list is not lost.
     *
     * The removal reads the list and then writes the filtered copy back. A start that lands between those two adds its
     * batch to the list and the write then puts the old list back over it: the batch is gone from the waiting list and
     * from the record, with nothing left to run it.
     */
    @Test fun aStartLandingWhileTheWaitingListIsBeingTrimmedKeepsItsBatch() = runBlocking<Unit> {
        val running = chapter(1)
        val a = chapter(1)
        val landed = chapter(1)
        val gate = HoldingGate()
        val runner = runnerFor(translator().also { it.gate = gate })
        runner.start(listOf(running))
        withTimeout(10_000) { runner.queue.first { it?.items?.getOrNull(0)?.status == BatchStatus.RUNNING } }
        runner.start(listOf(a))
        withTimeout(10_000) { runner.waiting.first { list -> list.any { q -> q.items.any { it.chapterId == a } } } }

        val inWindow = CompletableDeferred<Unit>()
        val landedDone = CompletableDeferred<Unit>()
        runner.beforeWaitingRemove = {
            inWindow.complete(Unit)
            val deadline = System.currentTimeMillis() + 10_000
            while (!landedDone.isCompleted && System.currentTimeMillis() < deadline) Thread.sleep(2)
        }
        val starter = Thread {
            runBlocking { withTimeout(10_000) { inWindow.await() } }
            runner.start(listOf(landed))
            landedDone.complete(Unit)
        }
        starter.start()

        // The running batch ends, so the waiting one is claimed and the list is trimmed under the start above.
        gate.open.complete(Unit)
        starter.join(15_000)
        withTimeout(20_000) { runner.waiting.first { list -> list.none { q -> q.items.any { it.chapterId == a } } } }
        val waiting = waitingChapters(runner)
        assertTrue("the batch that landed in the window is still waiting", landed in waiting)
    }

    /**
     * A batch started while the user's own cancel is trimming the waiting list is not lost either.
     *
     * Same window, other caller: cancelWaiting reads the list, works out which entry to drop, and writes the rest back.
     */
    @Test fun aStartLandingWhileAWaitingBatchIsCancelledKeepsItsBatch() = runBlocking<Unit> {
        val running = chapter(1)
        val a = chapter(1)
        val b = chapter(1)
        val landed = chapter(1)
        val gate = HoldingGate()
        val runner = runnerFor(translator().also { it.gate = gate })
        runner.start(listOf(running))
        withTimeout(10_000) { runner.queue.first { it?.items?.getOrNull(0)?.status == BatchStatus.RUNNING } }
        runner.start(listOf(a))
        runner.start(listOf(b))
        withTimeout(10_000) { runner.waiting.first { list -> list.size == 2 } }

        val inWindow = CompletableDeferred<Unit>()
        val landedDone = CompletableDeferred<Unit>()
        runner.beforeWaitingRemove = {
            inWindow.complete(Unit)
            val deadline = System.currentTimeMillis() + 10_000
            while (!landedDone.isCompleted && System.currentTimeMillis() < deadline) Thread.sleep(2)
        }
        val stampOfA = runner.waiting.value.first { q -> q.items.any { it.chapterId == a } }.startedAt
        val starter = Thread {
            runBlocking { withTimeout(10_000) { inWindow.await() } }
            runner.start(listOf(landed))
            landedDone.complete(Unit)
        }
        starter.start()
        runner.cancelWaiting(stampOfA)
        starter.join(15_000)

        val waiting = waitingChapters(runner)
        assertFalse("the cancelled batch is gone", a in waiting)
        assertTrue("the one behind it is still waiting", b in waiting)
        assertTrue("and the batch that landed in the window too", landed in waiting)
    }

    /**
     * A batch he stops keeps the pages of the chapter it stopped on.
     *
     * The sweep that runs when the Studio opens drops the working copy of every chapter a stopped batch holds, and the
     * chapter it was interrupted in is one of them: carrying on then starts it again from page one and pays the engine
     * for every page it had already translated.
     */
    @Test fun aCancelledBatchKeepsThePagesOfTheChapterItStoppedOn() = runBlocking<Unit> {
        val ch = chapter(2)
        val gate = HoldingGate()
        val runner = runnerFor(translator().also { it.gate = gate })
        runner.start(listOf(ch))
        withTimeout(10_000) { runner.queue.first { it?.items?.getOrNull(0)?.status == BatchStatus.RUNNING } }
        runner.cancelNow()
        withTimeout(10_000) { runner.queue.first { it == null || !it.active } }

        runner.sweepWorkingCopies()
        assertNotNull("the chapter he stopped in is still in the Studio, pages and all", repo.getChapter(ch))
        assertTrue("with the pages it had already done", repo.pageList(ch).isNotEmpty())
    }

    /**
     * A chapter he starts by hand does not clear the pause he set on the batch.
     *
     * The gate holds the pause for everything, and a run started from the chapter screen clears it so a chapter of his
     * own is never held by a pause left over from before. With a batch going, that pause is the batch's: clearing it
     * lets the batch carry on translating while the sheet still draws it as paused.
     */
    @Test fun aChapterStartedByHandDoesNotClearTheBatchesPause() = runBlocking<Unit> {
        val inBatch = chapter(1)
        val byHand = chapter(1)
        val gate = HoldingGate()
        val translator = translator().also { it.gate = gate }
        val runner = runnerFor(translator)
        runner.start(listOf(inBatch))
        withTimeout(10_000) { runner.queue.first { it?.items?.getOrNull(0)?.status == BatchStatus.RUNNING } }
        runner.pause()
        assertTrue("the batch is paused", gate.userPaused.value)

        translator.start(byHand)

        assertTrue("and one chapter started by hand does not carry it on", gate.userPaused.value)
        gate.open.complete(Unit)
    }

    /**
     * A bubble he moves and retypes while its page is being translated keeps the shape he gave it, as well as his words.
     *
     * The write-back is built from the copies read before the engine call, and the merge that keeps his text compares the
     * text alone: a polygon or a region he changed under the run is written back from the stale copy, so the bubble snaps
     * back to where it was before he dragged it.
     */
    @Test fun aBubbleMovedAndRetypedWhileItsPageIsBeingTranslatedKeepsBoth() = runBlocking<Unit> {
        val chapter = chapter(1)
        val page = repo.pageList(chapter).first()
        val hold = CompletableDeferred<Unit>()
        stages.translateHold = hold
        val translator = translator()
        translator.start(chapter)
        withTimeout(10_000) { stages.translating.first { it } }

        val bubbles = repo.bubbleList(page.id)
        // One bubble he drags, and nothing else about it: the merge that keeps his text compares the text, and a shape
        // moved on its own is written back from the copy read before the engine call.
        val dragged = bubbles.first().copy(polygon = bubbles.first().polygon.map { Pt(it.x + 7f, it.y + 9f) })
        // The other he retypes, to show the two are kept by the same rule.
        val retyped = bubbles.last().copy(translatedText = "his words")
        repo.updateBubble(dragged)
        repo.updateBubble(retyped)

        hold.complete(Unit)
        withTimeout(20_000) { while (!translated(chapter)) delay(10) }

        val after = repo.bubbleList(page.id).associateBy { it.id }
        assertEquals("the shape he dragged it into", dragged.polygon, after.getValue(dragged.id).polygon)
        assertEquals("the words he typed while the engine was working", "his words", after.getValue(retyped.id).translatedText)
    }

    private fun waitingChapters(runner: StudioBatchRunner): Set<Long> =
        runner.waiting.value.flatMap { batch -> batch.items.map { it.chapterId } }.toSet()
}

/**
 * One line of state for CI, where this test behaves differently from a laptop.
 *
 * It runs only under the trace flag or on CI, so an ordinary local run stays quiet, and it is what tells a real race
 * apart from a runner that is simply slower: whether the queue was still the first batch, whether it was still marked
 * active, and whether the waiting list ever held anything.
 */
private fun trace(runner: StudioBatchRunner, where: String) {
    if (System.getProperty("panelglass.batchTrace") != "true" && System.getenv("CI") != "true") return
    val queue = runner.queue.value
    println(
        "[batch-trace] $where: queue=" + queue?.items?.map { it.chapterId } + " active=" + queue?.active +
            " waiting=" + runner.waiting.value.map { batch -> batch.items.map { it.chapterId } },
    )
}

/**
 * A preferences store whose writes wait while [holding] is set, so a test can hold the batch's record write and ask
 * what the app does in the moment before the record catches up. Reads are never held.
 */
private class HoldingDataStore : androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences> {
    private val inner = MemoryDataStore()
    @Volatile var holding = false
    private val open = CompletableDeferred<Unit>()

    override val data: kotlinx.coroutines.flow.Flow<androidx.datastore.preferences.core.Preferences> get() = inner.data

    override suspend fun updateData(
        transform: suspend (androidx.datastore.preferences.core.Preferences) -> androidx.datastore.preferences.core.Preferences,
    ): androidx.datastore.preferences.core.Preferences {
        if (holding) open.await()
        return inner.updateData(transform)
    }

    /** Lets the held write through. */
    fun release() {
        holding = false
        open.complete(Unit)
    }
}
