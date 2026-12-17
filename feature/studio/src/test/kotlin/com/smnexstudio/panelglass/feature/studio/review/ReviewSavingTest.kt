package com.smnexstudio.panelglass.feature.studio.review

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import com.smnexstudio.panelglass.feature.studio.MemoryDataStore
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.download.SystemDownloads
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.GlossaryRepository
import com.smnexstudio.panelglass.core.data.repo.ImportTarget
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.data.repo.UserFontRepository
import com.smnexstudio.panelglass.core.data.studio.StudioFiles
import com.smnexstudio.panelglass.core.engine.EngineResolution
import com.smnexstudio.panelglass.core.engine.EngineResolver
import com.smnexstudio.panelglass.core.model.BrushMode
import com.smnexstudio.panelglass.core.model.BrushStroke
import com.smnexstudio.panelglass.core.model.Bubble
import com.smnexstudio.panelglass.core.model.BubbleStyle
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.ContextPair
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.Pt
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.core.model.TranslationOwner
import com.smnexstudio.panelglass.core.model.TextRegion
import com.smnexstudio.panelglass.core.model.TranslateConfig
import com.smnexstudio.panelglass.core.ocr.LamaInpainter
import com.smnexstudio.panelglass.core.ocr.LamaStore
import com.smnexstudio.panelglass.core.pipeline.TranslationPipeline
import com.smnexstudio.panelglass.core.render.StudioRenderer
import com.smnexstudio.panelglass.feature.studio.fonts.UserFontStore
import com.smnexstudio.panelglass.feature.studio.translate.LoadedPage
import com.smnexstudio.panelglass.feature.studio.translate.PageLoader
import com.smnexstudio.panelglass.feature.studio.translate.StrokeStore
import com.smnexstudio.panelglass.feature.studio.translate.StudioStages
import com.smnexstudio.panelglass.feature.studio.translate.StudioTranslator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The review editor never loses typing: a translation is saved once typing pauses ([ReviewViewModel.SAVE_DELAY_MS]),
 * at once on a page turn, and when the screen is left (its own scope outlives the view model). Each pause is one undo
 * step. The main dispatcher runs on virtual time, so the pause is exact; the database is real (Room in memory).
 * Robolectric with native graphics (JUnit 4 via vintage): the editor opens the page's pixels.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReviewSavingTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val scheduler = TestCoroutineScheduler()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var db: PanelglassDb
    private lateinit var root: File
    private lateinit var repo: StudioRepository
    private lateinit var settings: SettingsRepository
    private val store = ViewModelStore()
    /** Every view model this class made, so teardown can wait for the saves each one hands off as it is cleared. */
    private val made = mutableListOf<ReviewViewModel>()

    private val main = UnconfinedTestDispatcher(scheduler)
    @Before fun setUp() {
        Dispatchers.setMain(main)
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).build()
        root = File(context.filesDir, "review-test").apply { deleteRecursively(); mkdirs() }
        repo = StudioRepository(db, StudioFiles(File(root, "studio")))
        settings = SettingsRepository(MemoryDataStore())
    }

    @After fun tearDown() {
        // Clearing the store hands the view model's last work to the scope that outlives it on purpose: a save made
        // while the screen is leaving still has to land. The database stays open until that work is done, because
        // closing it first made a save fail on a closed connection pool - an IllegalStateException on a
        // DefaultDispatcher worker that reached the next test's runTest as UncaughtExceptionsBeforeTest
        // (StatusBarScreenshotTest, full runs 642 and 643).
        store.clear()
        runBlocking { withTimeoutOrNull(5_000) { while (made.any { !it.flushFinished }) delay(5) } }
        scope.cancel()
        db.close()
        root.deleteRecursively()
        // A continuation already queued on the test dispatcher has to run before Main is swapped back: otherwise it
        // dispatches into a dispatcher that is being replaced and fails with "Dispatchers.Main is used concurrently
        // with setting it", which is the race that made these tests fail now and then on the runner.
        scheduler.runCurrent()
        scheduler.advanceUntilIdle()
        Dispatchers.resetMain()
    }

    /** A chapter of [pages] pages, each a real PNG with one bubble whose translation is "old <n>". */
    private suspend fun chapter(pages: Int): Long {
        val list = (1..pages).map {
            val (rel, dir) = repo.files.newPageDir()
            File(dir, "original.png").outputStream().use { o ->
                Bitmap.createBitmap(120, 180, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }.compress(Bitmap.CompressFormat.PNG, 100, o)
            }
            StudioPage(chapterId = 0, index = 0, file = "$rel/original.png", width = 120, height = 180)
        }
        val ch = repo.import(ImportTarget.NewManga(Manga(title = "Invented", srcLang = Lang.JA, tgtLang = Lang.EN), Chapter(mangaId = 0)), list)
        repo.pageList(ch).forEachIndexed { i, p ->
            repo.addBubble(Bubble(pageId = p.id, order = 0, kind = RegionKind.ENCLOSED,
                polygon = listOf(Pt(10f, 10f), Pt(100f, 10f), Pt(100f, 60f), Pt(10f, 60f)), sourceText = "src ${i + 1}", translatedText = "old ${i + 1}"))
        }
        return ch
    }

    private fun vm(chapterId: Long): ReviewViewModel {
        val downloads = SystemDownloads(context)
        val translator = StudioTranslator(repo, NoStages, NoLoader, NoEngines, settings)
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = ReviewViewModel(
                context, repo, translator, StudioRenderer(), ReviewMemory(), settings, GlossaryRepository(db),
                LamaInpainter(LamaStore(context, downloads)), UserFontStore(context, UserFontRepository(db, settings, context)),
                SavedStateHandle(mapOf("chapterId" to chapterId.toString())),
            ) as T
        }
        return ViewModelProvider(store, factory)[ReviewViewModel::class.java].also { made += it }
    }

    private suspend fun bubbleOf(vm: ReviewViewModel): Bubble = withTimeout(10_000) { vm.bubbles.first { it.isNotEmpty() } }.single()

    /** Bubble [b]'s translation as stored. */
    private suspend fun stored(b: Bubble): Bubble = repo.bubbleList(b.pageId).single { it.id == b.id }

    /** Waits for the write to land (it runs on Room's thread): a condition, not a sleep. */
    private suspend fun storedBecomes(b: Bubble, text: String) = withTimeout(10_000) {
        while (stored(b).translatedText != text) delay(10)
    }

    @Test fun rememberEffectUsesBothVisibleDraftsBeforeTheAutosave() = runBlocking<Unit> {
        val chapterId = chapter(1)
        val vm = vm(chapterId)
        val b = bubbleOf(vm)
        val manga = withTimeout(10_000) { vm.manga.first { it != null } }!!
        vm.editSource(b.id, "  new sound  ")
        vm.editTranslation(b.id, "  Boom  ")
        assertEquals("src 1", stored(b).sourceText)
        assertEquals("old 1", stored(b).translatedText)

        vm.rememberEffect(b).join()

        val pair = GlossaryRepository(db).entries(StudioTranslator.seriesKey(manga.id)).single()
        assertEquals("new sound", pair.source)
        assertEquals("Boom", pair.target)
        assertEquals(b.id, vm.remembered.value)
    }

    @Test fun rememberEffectKeepsVisibleDraftsWhenAnotherWriteHasCommitted() = runBlocking<Unit> {
        val vm = vm(chapter(1))
        val b = bubbleOf(vm)
        val manga = withTimeout(10_000) { vm.manga.first { it != null } }!!
        vm.editSource(b.id, "visible source")
        vm.editTranslation(b.id, "visible target")
        repo.updateBubble(b.copy(sourceText = "committed source", translatedText = "committed target"))
        assertEquals("committed source", stored(b).sourceText)
        assertEquals("committed target", stored(b).translatedText)
        assertEquals("visible source", vm.draftSource.value[b.id])
        assertEquals("visible target", vm.draftTranslation.value[b.id])

        vm.rememberEffect(b).join()

        val pair = GlossaryRepository(db).entries(StudioTranslator.seriesKey(manga.id)).single()
        assertEquals("visible source", pair.source)
        assertEquals("visible target", pair.target)
    }

    @Test fun brushUndoRemovesLastSavedStrokeWithoutUndoingSeparateText() = runBlocking<Unit> {
        val chapterId = chapter(1)
        val page = repo.pageList(chapterId).single()
        val path = repo.files.file(StudioFiles.layer(page.file, StudioFiles.STROKES))
        val first = BrushStroke(BrushMode.CLEAN, 10f, listOf(Pt(10f, 10f)))
        val last = BrushStroke(BrushMode.CLEAN, 10f, listOf(Pt(20f, 20f)))
        assertTrue(StrokeStore.write(path, listOf(first, last)))
        val vm = vm(chapterId)
        val b = bubbleOf(vm)
        withTimeout(10_000) { vm.strokes.first { it.size == 2 } }
        vm.editTranslation(b.id, "keep this edit")
        scheduler.advanceTimeBy(ReviewViewModel.SAVE_DELAY_MS + 1); scheduler.runCurrent()
        storedBecomes(b, "keep this edit")

        vm.undoLastStroke().join()

        assertEquals(listOf(first), vm.strokes.value)
        assertEquals(listOf(first), StrokeStore.read(path))
        assertEquals("keep this edit", stored(b).translatedText)
        vm.undo().join()
        assertEquals(listOf(first, last), StrokeStore.read(path))
        assertEquals("keep this edit", stored(b).translatedText)
    }

    @Test fun aRefusedBrushWriteDoesNotLeaveFakeInkOrAnUndoItem() = runBlocking<Unit> {
        val chapterId = chapter(1)
        val vm = vm(chapterId)
        val page = withTimeout(10_000) { vm.page.first { it != null } }!!
        withTimeout(10_000) { vm.tiles.first { it != null } }
        val path = repo.files.file(StudioFiles.layer(page.file, StudioFiles.STROKES))
        assertTrue(path.mkdir())
        File(path, "blocker").writeText("cannot replace the directory")
        // The precondition that makes the failure observable: the store really refuses a write right now. Without this
        // the setup only proves the path is a non-empty directory, and a store that gained a fallback would fail the
        // assertion below for the wrong reason.
        val probe = BrushStroke(BrushMode.CLEAN, 10f, listOf(Pt(10f, 10f), Pt(15f, 10f)))
        assertTrue("the stroke store refuses the write", !StrokeStore.write(path, listOf(probe)))

        vm.addStroke(BrushStroke(BrushMode.CLEAN, 10f, listOf(Pt(10f, 10f), Pt(15f, 10f)))).join()

        assertTrue(vm.brushWriteFailed.value)
        assertTrue(vm.brushInk.value.pending.isEmpty())
        assertEquals(emptyList<BrushStroke>(), vm.strokes.value)
        assertTrue(!vm.canUndo.value)
        assertTrue(File(path, "blocker").isFile)
    }

    @Test fun typingIsSavedWhenItPausesNotBefore() = runBlocking<Unit> {
        val vm = vm(chapter(1))
        val b = bubbleOf(vm)
        vm.editTranslation(b.id, "new 1")
        assertEquals("the field shows the draft at once", "new 1", vm.draftTranslation.value[b.id])
        scheduler.advanceTimeBy(ReviewViewModel.SAVE_DELAY_MS - 1); scheduler.runCurrent()
        assertEquals("not saved while typing", "old 1", stored(b).translatedText)
        scheduler.advanceTimeBy(2); scheduler.runCurrent()
        storedBecomes(b, "new 1")
    }

    /** Fast typing is one write and one undo step, with the last text. */
    @Test fun fastTypingIsOneSaveAndOneUndoStep() = runBlocking<Unit> {
        val vm = vm(chapter(1))
        val b = bubbleOf(vm)
        for (t in listOf("n", "ne", "new")) { vm.editTranslation(b.id, t); scheduler.advanceTimeBy(100); scheduler.runCurrent() }
        scheduler.advanceTimeBy(ReviewViewModel.SAVE_DELAY_MS); scheduler.runCurrent()
        storedBecomes(b, "new")
        withTimeout(5_000) { vm.canUndo.first { it } }
        vm.undo().join()
        storedBecomes(b, "old 1")
        withTimeout(5_000) { vm.canRedo.first { it } }
        vm.redo().join()
        storedBecomes(b, "new")
    }

    @Test fun undoAfterRestoringADeletedBubbleStillFindsItsEarlierEdit() = runBlocking<Unit> {
        val chapter = chapter(1)
        val page = repo.pageList(chapter).single()
        val first = repo.bubbleList(page.id).single()
        val untouched = repo.addBubble(first.copy(order = 1, sourceText = "neighbour", translatedText = "unchanged"))
        val vm = vm(chapter)
        withTimeout(10_000) { vm.bubbles.first { it.size == 2 } }
        vm.editTranslation(first.id, "hand edit")
        scheduler.advanceTimeBy(ReviewViewModel.SAVE_DELAY_MS); scheduler.runCurrent()
        withTimeout(10_000) { vm.canUndo.first { it } }
        storedBecomes(first, "hand edit")
        assertEquals(TranslationOwner.EDITED, stored(first).translationOwner)

        vm.deleteBubble(first.id).join()
        withTimeout(10_000) { vm.bubbles.first { it.map { b -> b.id } == listOf(untouched) } }
        vm.undo().join()
        withTimeout(10_000) { vm.bubbles.first { it.size == 2 } }
        assertEquals("hand edit", repo.bubbleList(page.id).single { it.order == first.order }.translatedText)

        vm.undo().join()
        assertEquals("the earlier edit still targets the restored bubble", "old 1",
            repo.bubbleList(page.id).single { it.order == first.order }.translatedText)
        assertEquals("undo restores the previous edit mark too", TranslationOwner.AUTO, stored(first).translationOwner)
        assertEquals("no edit went to the other bubble", "unchanged", repo.bubble(untouched)?.translatedText)
    }

    @Test fun undoingAnImmediateDeleteRestoresTheTextThatWasStillBeingTyped() = runBlocking<Unit> {
        val vm = vm(chapter(1))
        val before = bubbleOf(vm)
        vm.editSource(before.id, "new source")
        vm.editTranslation(before.id, "new words")
        assertEquals("the debounce has not committed the typing yet", before, stored(before))
        vm.deleteBubble(before.id).join()
        assertTrue("the row really was deleted", repo.bubble(before.id) == null)
        vm.undo().join()
        val restored = stored(before)
        assertEquals("the new source must be in the undo snapshot", "new source", restored.sourceText)
        assertEquals("the new translation must be in the undo snapshot", "new words", restored.translatedText)
        assertEquals(TranslationOwner.EDITED, restored.translationOwner)
    }

    @Test fun styleAndPolygonEditsPreserveImmediatelyPrecedingTyping() = runBlocking<Unit> {
        val vm = vm(chapter(1))
        val original = bubbleOf(vm)
        vm.editTranslation(original.id, "typed right before style")
        scheduler.advanceTimeBy(ReviewViewModel.SAVE_DELAY_MS); scheduler.runCurrent()
        storedBecomes(original, "typed right before style")
        vm.setStyle(original.id, original.style.copy(bold = true))
        scheduler.advanceTimeBy(ReviewViewModel.SAVE_DELAY_MS); scheduler.runCurrent()
        withTimeout(10_000) { while (!stored(original).style.bold) delay(10) }
        assertEquals("style must not roll back typing", "typed right before style", stored(original).translatedText)

        vm.editTranslation(original.id, "typed right before shape")
        scheduler.advanceTimeBy(ReviewViewModel.SAVE_DELAY_MS); scheduler.runCurrent()
        storedBecomes(original, "typed right before shape")
        val polygon = original.polygon.map { it.copy(x = it.x + 3f) }
        vm.setPolygon(original.id, polygon).join()
        val saved = stored(original)
        assertEquals(polygon, saved.polygon)
        assertTrue(saved.style.bold)
        assertEquals("geometry must not roll back typing", "typed right before shape", saved.translatedText)
        assertEquals(TranslationOwner.EDITED, saved.translationOwner)
    }

    @Test fun applyingAStyleToEveryBubblePreservesImmediatelyPrecedingTyping() = runBlocking<Unit> {
        val ch = chapter(1)
        val page = repo.pageList(ch).single()
        val edited = repo.bubbleList(page.id).single()
        val other = repo.addBubble(edited.copy(order = 1, translatedText = "another bubble"))
        val vm = vm(ch)
        withTimeout(10_000) { vm.bubbles.first { it.size == 2 } }
        vm.editTranslation(edited.id, "typing before Apply to Every")
        scheduler.advanceTimeBy(ReviewViewModel.SAVE_DELAY_MS); scheduler.runCurrent()
        storedBecomes(edited, "typing before Apply to Every")
        vm.setStyleForAll { it.copy(bold = true) }.join()
        val rows = repo.bubbleList(page.id).associateBy { it.id }
        assertTrue("the style change reached both bubbles", rows.values.all { it.style.bold })
        assertEquals("typing before Apply to Every", rows.getValue(edited.id).translatedText)
        assertEquals(TranslationOwner.EDITED, rows.getValue(edited.id).translationOwner)
        assertEquals("another bubble", rows.getValue(other).translatedText)
    }

    @Test fun redoingAnAddedBubbleStillFindsItForTheFollowingTextEdit() = runBlocking<Unit> {
        val chapter = chapter(1)
        val vm = vm(chapter)
        val first = bubbleOf(vm)
        // The refused test engine still lets the editor add a real boxed bubble without calling an engine.
        vm.addBubble(Box(12f, 80f, 60f, 140f)).join()
        val added = withTimeout(10_000) { vm.bubbles.first { it.size == 2 } }.single { it.id != first.id }
        vm.editTranslation(added.id, "hand edit on the added bubble")
        scheduler.advanceTimeBy(ReviewViewModel.SAVE_DELAY_MS); scheduler.runCurrent()
        // Wait for the editor's own row, not only the Room write. Undo first flushes typing; a stale flow row
        // could otherwise snapshot the same typing twice and the second undo would remove the duplicate step.
        withTimeout(10_000) { vm.bubbles.first { rows -> rows.any { it.id == added.id && it.translatedText == "hand edit on the added bubble" } } }

        vm.undo().join()
        assertEquals("undo first removed the text edit", "", stored(added).translatedText)
        vm.undo().join()
        assertEquals("undo then removed the added bubble", listOf(first.id), repo.bubbleList(first.pageId).map { it.id })
        vm.redo().join()
        assertEquals("redo first restored the added bubble", 2, repo.bubbleList(first.pageId).size)
        vm.redo().join()
        assertEquals("redo of the edit finds the re-added bubble", "hand edit on the added bubble",
            repo.bubbleList(first.pageId).single { it.id != first.id }.translatedText)
    }

    /** Turning the page does not wait for the pause: the edit is written at once. */
    @Test fun undoFlushesPendingTextAndStyleInGestureOrder() = runBlocking<Unit> {
        val vm = vm(chapter(1))
        val b = bubbleOf(vm)
        vm.setStyle(b.id, b.style.copy(bold = true))
        vm.editTranslation(b.id, "last gesture")
        assertEquals("old 1", stored(b).translatedText)
        assertTrue(!stored(b).style.bold)

        vm.undo().join()

        assertEquals("old 1", stored(b).translatedText)
        assertTrue("the earlier style stays", stored(b).style.bold)
        vm.undo().join()
        assertTrue(!stored(b).style.bold)
    }

    @Test fun aPageTurnKeepsUndoWithThePageThatOwnsTheEdit() = runBlocking<Unit> {
        val vm = vm(chapter(2))
        val first = bubbleOf(vm)
        vm.editTranslation(first.id, "kept on first page")
        vm.goToPage(1)
        storedBecomes(first, "kept on first page")
        withTimeout(10_000) { while (vm.page.value?.id == first.pageId || vm.bubbles.value.firstOrNull()?.id == first.id) delay(10) }
        val second = bubbleOf(vm)
        assertTrue(!vm.canUndo.value)
        vm.undo().join()
        assertEquals("old 2", stored(second).translatedText)
        assertEquals("kept on first page", stored(first).translatedText)

        vm.goToPage(0)
        withTimeout(10_000) { while (vm.page.value?.id != first.pageId || !vm.canUndo.value) delay(10) }
        vm.undo().join()
        assertEquals("old 1", stored(first).translatedText)
        assertEquals("old 2", stored(second).translatedText)
        assertTrue(vm.canRedo.value)
    }

    @Test fun aPageTurnSavesPendingTypingAtOnce() = runBlocking<Unit> {
        val vm = vm(chapter(2))
        val b = bubbleOf(vm)
        vm.editTranslation(b.id, "typed then turned")
        vm.goToPage(1)
        storedBecomes(b, "typed then turned")
    }

    /**
     * A page turn writes the page it was made on. The flush is held back here until the new page and its bubbles are the
     * ones on screen, which is the moment the write used to look for the bubble on the wrong page, find nothing and drop
     * the text without a word.
     */
    /**
     * Makes every write to a bubble fail the way a full disk does, while reads still answer: a save reaches the write
     * and the database refuses it. The trigger is dropped with the database in teardown, and no test here closes it
     * early: the point is that the screen stays up while the write fails.
     */
    private fun refuseWrites() {
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER no_space_left BEFORE UPDATE ON studio_bubble BEGIN SELECT RAISE(ABORT, 'disk I/O error'); END",
        )
    }

    /**
     * A write that fails must stay inside the coroutine that asked for it, keep the draft, and say so.
     *
     * In the app an exception escaping a save reaches the thread's default handler, which ends the process mid-edit:
     * a full disk, a locked or corrupt database and an I/O error all fail a write that way. What this test proves is
     * that the failure is caught, the draft is untouched, and the editor reports it; it cannot prove what a phone does
     * with an exception that is never thrown.
     */
    @Test fun aSaveThatFailsKeepsTheDraftAndSaysSo() = runBlocking<Unit> {
        val vm = vm(chapter(1))
        val b = bubbleOf(vm)
        refuseWrites()
        // The precondition that makes the failure observable: a write really is refused now. Without it the test would
        // also pass if the save simply never ran, which is how it failed in the full run 646 while passing in a quick
        // run that only ran this class.
        assertTrue(
            "the database refuses a write, so the save below cannot land",
            runCatching { repo.updateBubble(b.copy(translatedText = "probe")) }.isFailure,
        )
        vm.editTranslation(b.id, "kept 1")
        // The save is dispatched to the main dispatcher and its failure lands on that same dispatcher, so wait for the
        // notice itself rather than assuming one advance of the scheduler is enough.
        withTimeout(10_000) {
            while (!vm.saveFailure.value) {
                scheduler.advanceUntilIdle()
                delay(10)
            }
        }
        assertEquals("the draft survives the failed save", "kept 1", vm.draftTranslation.value[b.id])
        assertEquals("nothing was written", "old 1", stored(b).translatedText)
        vm.editTranslation(b.id, "kept 2")
        scheduler.advanceTimeBy(ReviewViewModel.SAVE_DELAY_MS + 1); scheduler.runCurrent()
        assertEquals("a later edit is kept and tried again", "kept 2", vm.draftTranslation.value[b.id])
        vm.clearFailure()
        assertFalse("the notice goes when it is dismissed", vm.saveFailure.value)
    }

    /** The same failure on the save that outlives the screen: a page turn hands the write to the flush scope. */
    @Test fun aFlushThatFailsKeepsTheDraftAndSaysSo() = runBlocking<Unit> {
        val vm = vm(chapter(2))
        vm.flushDispatcher = main
        val b = bubbleOf(vm)
        refuseWrites()
        // The precondition that makes the failure observable: a write really is refused now.
        assertTrue(
            "the database refuses a write, so the flush below cannot land",
            runCatching { repo.updateBubble(b.copy(translatedText = "probe")) }.isFailure,
        )
        vm.editTranslation(b.id, "kept across the turn")
        vm.goToPage(1)
        // The flush writes on Room's own thread and hands the result back to the main dispatcher, so wait for the
        // notice itself instead of assuming one advance of the scheduler is enough. That assumption is exactly how
        // this test failed in quick #33 while passing in quick #14.
        withTimeout(10_000) {
            while (!vm.saveFailure.value) {
                scheduler.advanceUntilIdle()
                delay(10)
            }
        }
        assertEquals("the draft survives the failed flush", "kept across the turn", vm.draftTranslation.value[b.id])
    }

    @Test fun aPageTurnWritesThePageItWasMadeOn() = runBlocking<Unit> {
        val vm = vm(chapter(2))
        val held = StandardTestDispatcher(scheduler)
        vm.flushDispatcher = held
        val b = bubbleOf(vm)
        vm.editTranslation(b.id, "typed then turned")
        vm.goToPage(1)
        // The turn has landed: the editor holds the other page now, and that page's bubbles with it.
        withTimeout(10_000) { while (vm.page.value?.id == b.pageId || vm.bubbles.value.firstOrNull()?.id == b.id) delay(10) }
        scheduler.advanceUntilIdle()
        // The flush runs now, and again after every step of it that the database answers on its own thread.
        withTimeout(10_000) {
            while (stored(b).translatedText != "typed then turned") {
                scheduler.advanceUntilIdle()
                delay(20)
            }
        }
    }

    /** Leaving the screen (the view model cleared) still writes what was typed in the last 400 ms. */
    @Test fun leavingTheScreenSavesPendingTyping() = runBlocking<Unit> {
        val vm = vm(chapter(1))
        val b = bubbleOf(vm)
        vm.editSource(b.id, "edited source")
        vm.editTranslation(b.id, "typed then left")
        store.clear()
        storedBecomes(b, "typed then left")
        assertEquals("edited source", stored(b).sourceText)
    }

    /**
     * The scope that saves after the screen is left is closed once it has nothing left to do. It is not closed before:
     * the save it was kept for has to land first. A scope left open outlived the test that made the view model, and its
     * work then resumed into whatever test the runner started next.
     */
    @Test fun theScopeThatSavesAfterTheScreenIsLeftClosesOnceThatSaveHasLanded() = runBlocking<Unit> {
        val vm = vm(chapter(1))
        val b = bubbleOf(vm)
        vm.editTranslation(b.id, "typed then left")
        assertTrue("the scope is open while the screen is up", !vm.flushFinished)
        store.clear()
        storedBecomes(b, "typed then left")
        withTimeout(5_000) { while (!vm.flushFinished) delay(10) }
        assertTrue("and it is closed once that save has landed", vm.flushFinished)
    }

    @Test fun anEditThatChangesNothingIsNoUndoStep() = runBlocking<Unit> {
        val vm = vm(chapter(1))
        val b = bubbleOf(vm)
        vm.editTranslation(b.id, "old 1")
        scheduler.advanceTimeBy(ReviewViewModel.SAVE_DELAY_MS + 1); scheduler.runCurrent()
        assertTrue(!vm.canUndo.value)
        assertEquals("old 1", stored(b).translatedText)
    }

    /**
     * A slider dragged with "every bubble" on writes the page on every tick. That is one gesture, so it is one step of
     * the history: undo takes the whole drag back, and the hundred ticks it was made of do not fill the stack.
     */
    @Test fun sharedTextStyleReachesTheVisibleSfxAndUndoesWithOtherBubbles() = runBlocking<Unit> {
        val ch = chapter(1)
        val page = repo.pageList(ch).single()
        val speech = repo.bubbleList(page.id).single()
        val effect = speech.copy(id = 0, order = 1, kind = RegionKind.SFX, translatedText = "",
            sfx = com.smnexstudio.panelglass.core.model.SfxEdit(
                mode = com.smnexstudio.panelglass.core.model.SfxEditMode.REPLACE,
                transform = com.smnexstudio.panelglass.core.model.SfxTransform(cx = 50f, cy = 30f),
                style = BubbleStyle(fontId = "cat:bangers"),
            ),
        )
        val id = repo.addBubble(effect)
        val vm = vm(ch)
        withTimeout(10_000) { vm.bubbles.first { it.size == 2 } }
        vm.editTranslation(id, "effect draft")
        vm.setStyleForAll(includeEffects = true) { it.copy(bold = true, fontId = "cat:comic_neue") }.join()
        assertTrue(stored(speech).style.bold)
        assertEquals("cat:comic_neue", stored(speech).style.fontId)
        assertEquals("cat:bangers", repo.bubble(id)?.sfx?.style?.fontId)
        assertTrue(repo.bubble(id)?.sfx?.style?.bold == true)
        assertEquals(effect.sfx?.transform, repo.bubble(id)?.sfx?.transform)
        // The existing draft flush is its own step, so Undo first takes back the text, then the shared style.
        vm.undo().join()
        assertTrue(stored(speech).style.bold)
        vm.undo().join()
        assertTrue(!stored(speech).style.bold)
        assertTrue(repo.bubble(id)?.sfx?.style?.bold == false)
        assertTrue(!vm.canUndo.value)
    }

    @Test fun twoDiscreteBulkActionsUndoOneAtATime() = runBlocking<Unit> {
        val vm = vm(chapter(1))
        val b = bubbleOf(vm)
        vm.setStyleForAll(mergeKey = null) { it.copy(bold = true) }.join()
        vm.setStyleForAll(mergeKey = null) { it.copy(italic = true) }.join()
        vm.undo().join()
        assertTrue(stored(b).style.bold)
        assertTrue(!stored(b).style.italic)
        vm.undo().join()
        assertTrue(!stored(b).style.bold)
    }

    @Test fun aDragOverEveryBubbleUndoesAsOneStep() = runBlocking<Unit> {
        val vm = vm(chapter(1))
        val b = bubbleOf(vm)
        suspend fun settled(bold: Boolean) = withTimeout(10_000) { while (stored(b).style.bold != bold) delay(10) }
        /**
         * One tick of the drag: the view model's own job, then the row it was meant to write.
         *
         * Each tick used to be fire-and-poll, which held for months and then stopped holding once the module got
         * busier: the same test failed in runs 479, 480, 481 and again in 489, on four different trees. The wait is
         * for the work the tick asked for and for the row it wrote, not for the clock. And `join()` answers "finished"
         * for a job that died without writing anything, which is why the failure says which of the two happened.
         */
        suspend fun tick(bold: Boolean) {
            val job = vm.setStyleForAll { it.copy(bold = bold) }
            withTimeout(10_000) { job.join() }
            scheduler.runCurrent()
            val landed = withTimeoutOrNull(10_000) { while (stored(b).style.bold != bold) delay(10); true } ?: false
            // The job's own state is what tells "the write is slow" from "the write died without one": join() answers
            // finished either way, and the bare timeout said neither.
            assertTrue(
                "tick bold=$bold never reached the page; the view model's job is ${if (job.isCancelled) "cancelled" else "completed"}",
                landed,
            )
        }
        tick(true)
        tick(false)
        tick(true)
        assertTrue("the three ticks are on the page", stored(b).style.bold)
        vm.undo().join(); scheduler.runCurrent(); settled(false)
        assertTrue("one undo takes the whole drag back", !stored(b).style.bold)
        assertTrue("and it was the only step", !vm.canUndo.value)
    }

    // ---- fakes: nothing here translates or cleans ------------------------------------------------------------

    private object NoStages : StudioStages {
        override suspend fun detect(bitmap: Bitmap, cfg: TranslateConfig): List<TextRegion> = error("not used")
        override suspend fun translate(
            bitmap: Bitmap, regions: List<TextRegion>, cfg: TranslateConfig, prior: List<ContextPair>, chapterId: Long?,
        ): TranslationPipeline.StudioTranslation = error("not used")
        override suspend fun read(bitmap: Bitmap, rect: IntRect, cfg: TranslateConfig, kind: RegionKind): TextRegion = error("not used")
        override fun clean(bitmap: Bitmap, bubbles: List<Bubble>, strokes: List<BrushStroke>): Bitmap = bitmap.copy(Bitmap.Config.ARGB_8888, false)
    }

    private object NoLoader : PageLoader {
        override fun load(file: File, budgetPixels: Int) = LoadedPage(Bitmap.createBitmap(120, 180, Bitmap.Config.ARGB_8888), 1f)
    }

    private object NoEngines : EngineResolver {
        override suspend fun resolveSelected() = EngineResolution.Failed(EngineFailure.Unavailable(EngineId.GOOGLE))
        override suspend fun resolve(id: EngineId) = EngineResolution.Failed(EngineFailure.Unavailable(id))
    }
}
