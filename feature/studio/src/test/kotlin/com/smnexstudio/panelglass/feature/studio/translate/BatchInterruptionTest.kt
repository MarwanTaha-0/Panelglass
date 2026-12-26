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
import com.smnexstudio.panelglass.core.model.BatchItem
import com.smnexstudio.panelglass.core.model.BatchQueue
import com.smnexstudio.panelglass.core.model.BatchSource
import com.smnexstudio.panelglass.core.model.BatchStatus
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.ContextPair
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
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
import com.smnexstudio.panelglass.feature.studio.source.ChapterSave
import com.smnexstudio.panelglass.feature.studio.source.ChapterWriter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * A batch interrupted at every point it can be: stopped by the user, killed with the app, or with the library changing
 * under it.
 *
 * The owner's gate before this app goes on his phone is that every new path survives the ugly case, not the happy one.
 * Each test here is one of those cases: the cancel lands while a chapter is being written, the process dies while it is
 * being written, the phone stops the app while a chapter is being copied back in, the series is deleted under a running
 * batch, a second batch is asked for while the first is paused, and the engine is changed mid-batch.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BatchInterruptionTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb
    private lateinit var repo: StudioRepository
    private lateinit var root: File
    private val stages = InterruptionStages()
    private val resolver = RecordingResolver()
    private val settings = SettingsRepository(MemoryDataStore())
    private val runners = mutableListOf<StudioBatchRunner>()

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        root = File(context.filesDir, "batch-interruption").apply { deleteRecursively(); mkdirs() }
        repo = StudioRepository(db, StudioFiles(File(root, "studio")))
    }

    @After fun tearDown() {
        // Every runner is stopped and waited for before the database it reads closes: a drive that outlives its test
        // writes into a closed database on its own thread, and that failure lands on whichever test runs next.
        runBlocking { withTimeout(10_000) { runners.forEach { it.shutdown() } } }
        db.close()
        root.deleteRecursively()
    }

    private fun runnerFor(
        translator: StudioTranslator,
        saver: ChapterWriter = ChapterWriter.None,
        copier: ChapterCopier = ChapterCopier.None,
    ) = StudioBatchRunner(translator, repo, settings, saver, copier).also { runners += it }

    private fun translator() = StudioTranslator(repo, stages, Loader, resolver, settings)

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

    /**
     * Chapters of one series, each of the given page counts: what a batch of a series actually holds.
     *
     * [chapter] puts every chapter in a series of its own, which is right for a test about one chapter and wrong for a
     * test that deletes the series under a running batch: only the chapters of that one series go with it.
     */
    private suspend fun series(vararg pages: Int): List<Long> {
        val mangaId = repo.createManga(Manga(title = "M", srcLang = Lang.JA, tgtLang = Lang.EN))
        return pages.mapIndexed { index, n ->
            val list = (1..n).map { i ->
                val (rel, dir) = repo.files.newPageDir()
                File(dir, "original.png").writeText("p$i")
                StudioPage(chapterId = 0, index = 0, file = "$rel/original.png", width = 100, height = 150)
            }
            repo.import(
                ImportTarget.NewChapter(mangaId, Chapter(mangaId = 0, number = (index + 1).toFloat(), title = "Ch ${index + 1}")),
                list,
            )
        }
    }

    /**
     * A save that is still going when the cancel lands: the first one says so and waits to be let through or
     * cancelled, and every save after it writes at once, so a batch started after the cancel can finish.
     */
    private class SuspendingSaver : ChapterWriter {
        val entered = MutableStateFlow(false)
        val release = CompletableDeferred<Unit>()
        var calls = 0

        override suspend fun save(
            chapterId: Long, folder: String?, sourceSeries: String?, beside: Boolean, replace: Boolean, sourceChapter: String?,
        ): ChapterSave {
            calls++
            if (calls == 1) {
                entered.value = true
                release.await()
            }
            return ChapterSave.Saved("local/M/Ch $chapterId", 1, wrote = "local/M/Ch $chapterId")
        }
    }

    /** A save that counts how often it is asked, and writes the chapter into a folder this batch made. */
    private class CountingSaver : ChapterWriter {
        var calls = 0
        override suspend fun save(
            chapterId: Long, folder: String?, sourceSeries: String?, beside: Boolean, replace: Boolean, sourceChapter: String?,
        ): ChapterSave {
            calls++
            return ChapterSave.Saved("local/M/Ch $chapterId", 1, wrote = "local/M/Ch $chapterId")
        }
    }

    /** A copier that answers with a real chapter, so the batch that asks for one has something to run. */
    private class CopyingCopier(private val repo: StudioRepository) : ChapterCopier {
        override suspend fun copy(source: BatchSource, mangaId: Long?): Long? {
            val open = mangaId ?: repo.createManga(Manga(title = source.series, srcLang = Lang.JA, tgtLang = Lang.EN))
            val pages = (1..2).map { i ->
                val (rel, dir) = repo.files.newPageDir()
                File(dir, "original.png").writeText("p$i")
                StudioPage(chapterId = 0, index = 0, file = "$rel/original.png", width = 100, height = 150)
            }
            return repo.import(
                ImportTarget.NewChapter(open, Chapter(mangaId = 0, number = source.number, title = source.title)),
                pages,
            )
        }
    }

    /**
     * A cancel that lands while the chapter is being written stops the batch and leaves the chapter unfinished.
     *
     * The chapter is translated by then, so nothing says it is done but the write: a queue that marked it done because
     * its pages were finished would tell him the library holds a chapter it does not.
     */
    @Test fun aCancelWhileTheChapterIsBeingWrittenLeavesTheBatchStoppedAndTheChapterUnwritten() = runBlocking<Unit> {
        val only = chapter(1)
        val saver = SuspendingSaver()
        val runner = runnerFor(translator(), saver)
        runner.start(listOf(only))
        withTimeout(20_000) { saver.entered.first { it } }

        runner.cancelNow()
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }
        saver.release.complete(Unit)

        val item = runner.queue.value!!.items.single()
        assertEquals("the chapter is not done: nothing was written", BatchStatus.CANCELLED, item.status)
        assertFalse("and the record does not claim it was written", item.written)
        assertTrue("the pages it did are still his, so carrying on costs nothing already paid for", translated(only))
        assertEquals("nothing was saved after the cancel", 1, saver.calls)
    }

    /**
     * A cancel while the chapter is being written does not leave the next batch waiting behind a dead drive.
     *
     * The cancel removes the job while its coroutine is still unwinding inside the write. If the batch stayed "busy"
     * for that moment, a batch started right after it would go on the waiting list and stay there, because nothing
     * that ends a drive is left to start it.
     */
    @Test fun aBatchStartedAfterACancelWhileWritingIsNotLeftWaiting() = runBlocking<Unit> {
        val first = chapter(1)
        val second = chapter(1)
        val saver = SuspendingSaver()
        val runner = runnerFor(translator(), saver)
        runner.start(listOf(first))
        withTimeout(20_000) { saver.entered.first { it } }
        runner.cancelNow()
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }

        runner.start(listOf(second))
        withTimeout(20_000) { runner.queue.first { q -> q?.items?.single()?.chapterId == second && !q.active } }
        saver.release.complete(Unit)

        assertTrue("the batch started after the cancel ran its chapter", translated(second))
        assertEquals(BatchStatus.DONE, runner.queue.value!!.items.single().status)
    }

    /**
     * A process killed while a chapter was being written comes back and writes it once.
     *
     * What a kill leaves is the record saying the chapter is running and the chapter's pages translated: the next
     * launch offers the batch, and the chapter is written rather than translated again.
     */
    @Test fun aBatchKilledWhileWritingComesBackAndWritesTheChapterOnce() = runBlocking<Unit> {
        val only = chapter(2)
        // The run a kill before the write would have left behind: every page translated, nothing written.
        val first = translator()
        first.start(only)
        withTimeout(20_000) { first.runs.first { it[only]?.phase == RunPhase.DONE } }
        settings.setStudioBatch(BatchQueue(items = listOf(BatchItem(only, BatchStatus.RUNNING)), current = 0, startedAt = 1L))

        // A new process: a new runner and a new translator over the same record, the repository and the settings.
        val saver = CountingSaver()
        val runner = runnerFor(translator(), saver)
        assertNotNull("the killed batch is offered on the next launch", runner.pendingResume())
        stages.log.clear()
        runner.resumePending()
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }

        assertEquals("the chapter was written once", 1, saver.calls)
        assertEquals(BatchStatus.DONE, runner.queue.value!!.items.single().status)
        assertTrue("and it was not translated a second time", stages.log.none { it.startsWith("translate ") })
    }

    /**
     * A process killed while a chapter was being copied back in comes back and runs the chapter it was copying.
     *
     * The record names the chapter it could not find in the Studio, and the source it came from: the next launch copies
     * it in again rather than skipping it or running an empty one.
     */
    @Test fun aBatchKilledWhileCopyingComesBackAndRunsTheChapterItWasCopying() = runBlocking<Unit> {
        val source = BatchSource(
            uri = "content://tree/M/Ch 001", name = "Ch 001", series = "M", format = "FOLDER",
            number = 1f, title = "", pages = 2,
        )
        settings.setStudioBatch(
            BatchQueue(
                items = listOf(BatchItem(404L, BatchStatus.QUEUED, source = source)),
                current = 0, startedAt = 1L,
            ),
        )
        val runner = runnerFor(translator(), copier = CopyingCopier(repo))
        assertNotNull(runner.pendingResume())
        runner.resumePending()
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }

        val item = runner.queue.value!!.items.single()
        assertTrue("the chapter was copied in and given a real id", item.chapterId != 404L)
        assertEquals(BatchStatus.DONE, item.status)
        assertTrue(translated(item.chapterId))
    }

    /**
     * A cancel given while the batch is paused stops it: nothing is left holding the run service up, and the record
     * does not come back reading as a paused batch that is still going.
     */
    /**
     * A batch stopped in the middle of a chapter carries on at the page it stopped at.
     *
     * The chapter's first page is already translated, which is what a stop mid-chapter leaves behind, and the resumed
     * run must start at the first page missing its stage: the finished page is not translated again, and the ones after
     * it are.
     */
    @Test fun aBatchStoppedMidChapterCarriesOnAtItsPage() = runBlocking<Unit> {
        val only = chapter(3)
        // Page one done, pages two and three not: the record a stop leaves. A translated page carries the stages the
        // passes before it wrote, because translating is the last of the three and a page marked TRANSLATED without
        // DETECTED is a page whose reading never happened - the run reads it again by design, and reading clears the
        // translation mark. Setting TRANSLATED alone would describe a state no run can leave behind.
        val first = repo.pageList(only).first()
        repo.updatePage(
            first.copy(stages = first.stages + StudioStage.DETECTED + StudioStage.READ + StudioStage.TRANSLATED),
        )
        settings.setStudioBatch(BatchQueue(items = listOf(BatchItem(only, BatchStatus.RUNNING)), current = 0, startedAt = 1L))

        val saver = CountingSaver()
        val runner = runnerFor(translator(), saver)
        assertNotNull("the stopped batch is offered on the next launch", runner.pendingResume())
        stages.log.clear()
        runner.resumePending()
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }

        assertEquals(BatchStatus.DONE, runner.queue.value!!.items.single().status)
        assertTrue(
            "the finished page was translated again: ${stages.log}",
            stages.log.none { it.startsWith("translate p1") || it.startsWith("detect p1") },
        )
        assertTrue(
            "the pages after it were not translated: ${stages.log}",
            stages.log.any { it.startsWith("detect p2") } && stages.log.any { it.startsWith("detect p3") },
        )
        assertTrue("the chapter was not written", saver.calls == 1)
    }

    /**
     * A chapter the library already has translated is not translated again.
     *
     * The stages a run leaves are the record of what has been done, so a batch that reaches a chapter whose pages all
     * carry a translation must count it as work already done: no detect, no translate, nothing paid for, and the
     * chapter behind it still runs. The count is what makes this a proof rather than a hope - three marked pages would
     * put six entries in the log if they were translated again, and the two live pages put four.
     */
    @Test fun aChapterAlreadyTranslatedIsNotTranslatedAgain() = runBlocking<Unit> {
        val marked = chapter(3)
        val behind = chapter(2)
        for (page in repo.pageList(marked)) {
            repo.updatePage(page.copy(stages = page.stages + StudioStage.DETECTED + StudioStage.READ + StudioStage.TRANSLATED))
        }
        val saver = CountingSaver()
        val runner = runnerFor(translator(), saver)
        stages.log.clear()
        runner.start(listOf(marked, behind))
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }

        assertEquals(
            BatchStatus.DONE,
            runner.queue.value!!.items.first { it.chapterId == marked }.status,
        )
        assertTrue("the chapter behind the marked one was not translated: ${stages.log}", translated(behind))
        assertEquals("the marked chapter was translated again: ${stages.log}", 4, stages.log.size)
    }

    @Test fun aCancelWhilePausedStopsTheBatchRatherThanLeavingItPaused() = runBlocking<Unit> {
        val only = chapter(2)
        val gate = HoldingGate()
        val translator = translator().also { it.gate = gate }
        val runner = runnerFor(translator)
        runner.start(listOf(only))
        withTimeout(10_000) { translator.runs.first { it[only]?.paused == PauseReason.USER } }
        runner.pause()
        withTimeout(5_000) { while (runner.queue.value?.paused != true) delay(10) }

        runner.cancelNow()
        withTimeout(10_000) { runner.queue.first { it != null && !it.active } }
        gate.open.complete(Unit)

        val queue = runner.queue.value!!
        assertFalse("a stopped batch is not a paused one", queue.paused)
        assertEquals(BatchStatus.CANCELLED, queue.items.single().status)
        assertFalse("so the run service has nothing to stay up for", keepsRunning(null, queue))
        withTimeout(5_000) { while (settings.studioBatch()?.active == true) delay(10) }
        assertFalse("and the record a killed process comes back to does not read as active", settings.studioBatch()!!.active)
    }

    /**
     * A second batch asked for while the first is paused waits its turn and runs when the first is stopped.
     *
     * Pausing does not end the first batch: its drive is still there, waiting at a page. A second batch that replaced
     * it would take the first one's remaining chapters with it, and one that ran beside it would hand the translator
     * two chapters at once.
     */
    @Test fun aSecondBatchAskedForWhileTheFirstIsPausedWaitsAndRunsAfterItIsStopped() = runBlocking<Unit> {
        val first = chapter(1)
        val second = chapter(1)
        val gate = HoldingGate()
        val runner = runnerFor(translator().also { it.gate = gate })
        runner.start(listOf(first))
        withTimeout(10_000) { runner.queue.first { it?.items?.getOrNull(0)?.status == BatchStatus.RUNNING } }
        runner.pause()
        withTimeout(5_000) { while (runner.queue.value?.paused != true) delay(10) }

        runner.start(listOf(second))
        withTimeout(5_000) { while (runner.waiting.value.isEmpty()) delay(10) }
        assertEquals("the paused batch is still the one on screen", listOf(first), runner.queue.value!!.items.map { it.chapterId })

        runner.cancelNow()
        withTimeout(10_000) { runner.queue.first { q -> q?.items?.any { it.chapterId == second } == true } }
        gate.open.complete(Unit)
        withTimeout(20_000) { while (!translated(second)) delay(10) }
        assertTrue("the batch that waited ran its chapter", translated(second))
    }

    /**
     * A press for a batch that has stopped leaves the one behind it alone.
     *
     * He presses Cancel as the last chapter finishes, the press stops that batch, and the batch behind it takes the room
     * and starts on its first page. A second press for the same batch - the sheet answered twice, the notification's
     * Cancel and the sheet's answer, a tap that arrived late - lands now, while the batch behind is going. It names the
     * batch it was drawn for, so it stops that one, which is already over, and not the one that has just begun.
     */
    @Test fun aPressForABatchThatHasStoppedDoesNotStopTheOneBehindIt() = runBlocking<Unit> {
        val first = chapter(1)
        val second = chapter(1)
        val gate = HoldingGate()
        val runner = runnerFor(translator().also { it.gate = gate })
        runner.start(listOf(first))
        withTimeout(10_000) { runner.queue.first { it?.items?.getOrNull(0)?.status == BatchStatus.RUNNING } }
        val ended = runner.queue.value!!.startedAt
        runner.start(listOf(second))
        withTimeout(5_000) { runner.waiting.first { it.isNotEmpty() } }

        // The press he made, for the batch it was drawn for: that batch stops and the one behind it takes the room.
        runner.cancel(ended)
        withTimeout(10_000) {
            runner.queue.first { q ->
                q?.items?.getOrNull(0)?.status == BatchStatus.RUNNING && q.items.first().chapterId == second
            }
        }

        // The press again, for the batch that has stopped, while the one behind it is on a page.
        runner.cancel(ended)

        val queue = runner.queue.value!!
        assertEquals("the batch behind it is the one still there", second, queue.items.single().chapterId)
        assertTrue("and it was not stopped by a press about another batch", queue.active)
        gate.open.complete(Unit)
        withTimeout(20_000) { runner.queue.first { it?.items?.single()?.status == BatchStatus.DONE } }
        assertTrue("and it ran its chapter to the end", translated(second))
    }

    /**
     * A series deleted from the Studio while its batch is running stops the batch with a word about it.
     *
     * The batch holds chapters of a series that is no longer there: every page behind the deletion would fail the same
     * way, so it stops instead of walking the rest of the series into it, and what it left is on the problem list.
     */
    @Test fun deletingTheSeriesUnderARunningBatchStopsItWithAWordAboutIt() = runBlocking<Unit> {
        val chapters = series(2, 2)
        val first = chapters[0]
        val gate = HoldingGate()
        val runner = runnerFor(translator().also { it.gate = gate })
        runner.start(chapters)
        withTimeout(10_000) { runner.queue.first { it?.items?.getOrNull(0)?.status == BatchStatus.RUNNING } }

        val manga = repo.getManga(repo.getChapter(first)!!.mangaId)!!
        repo.deleteManga(manga)
        gate.open.complete(Unit)
        withTimeout(30_000) { runner.queue.first { it != null && !it.active } }

        val queue = runner.queue.value!!
        assertFalse("nothing is left marked as running with no drive behind it", queue.active)
        withTimeout(5_000) { while (settings.studioProblems().isEmpty()) delay(10) }
        assertTrue(
            "the batch says what it left rather than stopping in silence",
            settings.studioProblems().isNotEmpty(),
        )
    }

    /**
     * An engine changed while the batch is running applies from the next chapter, not from the next launch.
     *
     * The batch runs for an hour on a phone that changes under it, and the engine is the one setting whose change he
     * makes precisely because the run is going badly. A batch that kept the engine it started with would keep paying
     * for the one he moved away from.
     */
    @Test fun anEngineChangedMidBatchIsUsedByTheNextChapter() = runBlocking<Unit> {
        val first = chapter(1)
        val second = chapter(1)
        val saver = object : ChapterWriter {
            override suspend fun save(
                chapterId: Long, folder: String?, sourceSeries: String?, beside: Boolean, replace: Boolean, sourceChapter: String?,
            ): ChapterSave {
                // The moment the first chapter is written is the moment he opens Settings and picks another engine.
                settings.setBatchEngine(EngineId.GEMINI)
                return ChapterSave.Saved("local/M/Ch $chapterId", 1)
            }
        }
        val runner = runnerFor(translator(), saver)
        runner.start(listOf(first, second))
        withTimeout(20_000) { runner.queue.first { it != null && !it.active } }

        assertEquals(
            "the chapter after the change was resolved with the engine he picked",
            listOf(EngineId.GOOGLE, EngineId.GEMINI),
            resolver.resolved.distinct(),
        )
        assertTrue(translated(first) && translated(second))
    }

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

    private object Loader : PageLoader {
        // A page whose file is gone answers null, as the real decoder does, rather than throwing: a series deleted under
        // a running batch is exactly the case a page can be read from a row that no longer has a file.
        override fun load(file: File, budgetPixels: Int): LoadedPage? {
            if (!file.isFile) return null
            return LoadedPage(
                Bitmap.createBitmap(100, 150, Bitmap.Config.ARGB_8888).also { it.density = file.readText().drop(1).toInt() }, 1f,
            )
        }
    }

    /** Two bubbles a page, translated with an "EN:" prefix; pages are told apart by the number the loader writes. */
    private class InterruptionStages : StudioStages {
        val log = mutableListOf<String>()
        private fun name(b: Bitmap) = "p${b.density}"

        override suspend fun detect(bitmap: Bitmap, cfg: TranslateConfig): List<TextRegion> {
            val n = name(bitmap)
            log += "detect $n"
            return listOf("a", "b").mapIndexed { i, s ->
                val box = IntRect(10, 10 + i * 60, 90, 60 + i * 60)
                TextRegion(bbox = box, kind = RegionKind.ENCLOSED, text = "$n-$s", lines = listOf(TextLine(box, "$n-$s")))
            }
        }

        override fun clean(
            bitmap: Bitmap, bubbles: List<com.smnexstudio.panelglass.core.model.Bubble>,
            strokes: List<com.smnexstudio.panelglass.core.model.BrushStroke>,
        ): Bitmap = bitmap.copy(Bitmap.Config.ARGB_8888, false)

        override suspend fun read(bitmap: Bitmap, rect: IntRect, cfg: TranslateConfig, kind: RegionKind): TextRegion {
            log += "read ${name(bitmap)}"
            return TextRegion(bbox = rect, kind = kind, text = "boxed", lines = listOf(TextLine(rect, "boxed")), container = rect)
        }

        override suspend fun translate(
            bitmap: Bitmap, regions: List<TextRegion>, cfg: TranslateConfig, prior: List<ContextPair>, chapterId: Long?,
        ): TranslationPipeline.StudioTranslation {
            val n = name(bitmap)
            log += "translate $n"
            val out = regions.map { "EN:" + it.text }
            return TranslationPipeline.StudioTranslation(regions, out, regions.zip(out) { r, t -> ContextPair(r.text, t) }.takeLast(2))
        }
    }

    /** Resolves any engine, and remembers which ones the runs asked for, in order. */
    private class RecordingResolver : EngineResolver {
        val resolved = mutableListOf<EngineId>()
        override suspend fun resolveSelected() = error("the Studio resolves the engine it was given")
        override suspend fun resolve(id: EngineId): EngineResolution {
            resolved += id
            return EngineResolution.Ready(object : TranslationEngine {
                override val id = id
                override val acceptsImages = false
                override suspend fun translate(req: TranslateRequest): List<TranslatedItem> = error("not called")
            })
        }
    }
}
