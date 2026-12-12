package com.smnexstudio.panelglass.feature.studio.source

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.repo.ImportTarget
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.data.studio.StudioFiles
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.StudioPage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Cancelling the copy-in: the chapters already imported are taken back, and a series this pass created goes with them,
 * so a cancel leaves the Studio exactly as it was rather than half a series.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChapterImportTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb
    private lateinit var repo: StudioRepository
    private lateinit var root: File

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        root = File(context.filesDir, "import-test").apply { deleteRecursively(); mkdirs() }
        repo = StudioRepository(db, StudioFiles(File(root, "studio")))
    }

    @After fun tearDown() {
        db.close()
        root.deleteRecursively()
    }

    private fun source(name: String) = SourceChapter(name, Uri.EMPTY, ChapterFormat.FOLDER, null, name, 1, 10L, null)

    /**
     * Imports one real chapter the way the copy-in does: the first one makes the series, the rest join it, so the series
     * in the Studio is one series with several chapters rather than one per chapter.
     */
    private var series: Long? = null

    private suspend fun importOne(name: String): Long {
        val (rel, dir) = repo.files.newPageDir()
        File(dir, "original.png").writeText(name)
        val pages = listOf(StudioPage(chapterId = 0, index = 0, file = "$rel/original.png", width = 10, height = 10))
        val row = Chapter(mangaId = 0, title = name)
        val open = series
        return if (open == null) {
            repo.import(ImportTarget.NewManga(Manga(title = "M", srcLang = Lang.JA, tgtLang = Lang.EN), row), pages)
                .also { series = repo.getChapter(it)?.mangaId }
        } else {
            repo.import(ImportTarget.NewChapter(open, row), pages)
        }
    }

    @Test
    fun aCancelTakesBackTheChaptersAlreadyImported() = runBlocking<Unit> {
        val chosen = listOf(source("one"), source("two"), source("three"))
        val held = CompletableDeferred<Unit>()
        var imported = 0
        val job = launch(Dispatchers.IO) {
            ChapterImport(repo).copy(madeManga = true, chosen = chosen) { chapter ->
                if (++imported == 2) held.await()
                importOne(chapter.name)
            }
        }
        // Bounded: an import that never reaches the second chapter fails the test rather than hanging the run.
        withTimeout(10_000) { while (imported < 2) kotlinx.coroutines.delay(10) }
        var cause: Throwable? = null
        job.invokeOnCompletion { cause = it }
        job.cancelAndJoin()
        // The undo runs after the cancellation: if it threw, that is the answer and not the assertion below.
        assertNull("the undo threw: $cause", cause?.takeUnless { it is kotlinx.coroutines.CancellationException })
        val series = repo.allMangas().map { it.id }
        assertEquals("the first chapter is taken back too", emptyList<Long>(), series)
        assertEquals("and nothing is left in the series", emptyList<Long>(), series.flatMap { repo.chapterList(it) }.map { it.id })
    }

    /**
     * A copy-in that runs out of room takes back the chapters it had already staged.
     *
     * The copy-in stages every chapter of the series in app storage before the batch starts. A phone that fills up
     * half-way leaves those chapters on disk with no batch and nothing that will ever run them, and the only undo here
     * was written for a cancel. What a failed copy leaves behind is the same pile either way.
     */
    @Test
    fun aCopyThatRunsOutOfRoomTakesBackWhatItStaged() = runBlocking<Unit> {
        val chosen = listOf(source("one"), source("two"), source("three"), source("four"))
        var imported = 0
        val full = java.io.IOException("No space left on device")
        var thrown: Throwable? = null
        try {
            ChapterImport(repo).copy(madeManga = true, chosen = chosen) { chapter ->
                if (++imported == 3) throw full
                importOne(chapter.name)
            }
        } catch (t: Throwable) {
            thrown = t
        }
        assertTrue("the copy reports the failure it hit", thrown === full)
        assertEquals("the chapters it had already staged are taken back", emptyList<Long>(), repo.allMangas().map { it.id })
        assertEquals(
            "and nothing is left in a series it made",
            emptyList<Long>(),
            repo.allMangas().flatMap { repo.chapterList(it.id) }.map { it.id },
        )
    }

    @Test
    fun aCopyThatRunsToTheEndKeepsItsChapters() = runBlocking<Unit> {
        val chosen = listOf(source("one"), source("two"))
        val copied = ChapterImport(repo).copy(madeManga = true, chosen = chosen) { importOne(it.name) }
        assertEquals(2, copied.chapterIds.size)
        assertEquals(2, repo.chapterList(copied.mangaId!!).size)
        assertTrue("both chapters are in the series", repo.getChapter(copied.chapterIds.last()) != null)
    }
}
