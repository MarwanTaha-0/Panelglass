package com.smnexstudio.panelglass.core.data.studio

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.repo.ImportTarget
import com.smnexstudio.panelglass.core.data.repo.StudioDeleteRefused
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.StudioPage
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * A delete whose page folders cannot be moved into the trash.
 *
 * The rule this holds the repository to: nothing of the library is deleted until every folder the trash says it holds
 * is really in it. A row that is gone is a series the user cannot get back, and a folder left behind in `pages/` is one
 * the next sweep of orphans destroys for good - so a delete that cannot move the art must not touch the rows at all.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StudioDeleteRefusedTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb
    private lateinit var root: File

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        root = File(context.filesDir, "studio-refused-test").apply { deleteRecursively() }
    }

    @After fun tearDown() {
        db.close()
        root.deleteRecursively()
    }

    /** A series of [pages] pages whose folders really exist, built with a move that behaves as [move] says. */
    private suspend fun series(move: (File, File) -> Boolean, pages: Int = 2): Pair<StudioRepository, Long> {
        val files = StudioFiles(root, move)
        val repo = StudioRepository(db, files)
        val mangaId = repo.createManga(Manga(title = "M", srcLang = Lang.JA, tgtLang = Lang.EN))
        val pageDirs = List(pages) {
            val (rel, dir) = files.newPageDir()
            File(dir, "original.png").writeText("art")
            StudioPage(chapterId = 0, index = 0, file = "$rel/original.png", width = 10, height = 20)
        }
        repo.import(ImportTarget.NewChapter(mangaId, Chapter(mangaId = 0, number = 1f)), pageDirs)
        return repo to mangaId
    }

    @Test fun aFolderThatWillNotMoveStopsTheDeleteAndKeepsTheSeries() = runBlocking {
        val (repo, mangaId) = series(move = { _, _ -> false })
        val dao = db.studio()
        val manga = dao.manga(mangaId)!!
        val pages = dao.pagesOfManga(mangaId)

        try {
            repo.deleteManga(manga)
            fail("a delete whose folders could not move must not go through")
        } catch (e: StudioDeleteRefused) {
            assertEquals(pages.map { it.dir }.toSet(), e.dirs.toSet())
        }

        // The library is exactly what it was, and the art is still where the pages point at it.
        assertNotNull("the series left the library", dao.manga(mangaId))
        assertEquals(pages.size, dao.pagesOfManga(mangaId).size)
        assertTrue(File(root, pages[0].dir).exists())
        // And nothing was left looking like a restorable entry.
        assertEquals(emptyList<TrashEntry>(), repo.refreshTrash())
    }

    @Test fun aChapterDeleteIsRefusedTheSameWay() = runBlocking {
        val (repo, mangaId) = series(move = { _, _ -> false })
        val dao = db.studio()
        val chapter = dao.chapters(mangaId).single()

        try {
            repo.deleteChapter(chapter)
            fail("a chapter delete whose folders could not move must not go through")
        } catch (e: StudioDeleteRefused) {
            assertTrue(e.dirs.isNotEmpty())
        }

        assertNotNull(dao.chapter(chapter.id))
        assertEquals(2, dao.pages(chapter.id).size)
    }

    @Test fun aPageDeleteIsRefusedTheSameWay() = runBlocking {
        val (repo, mangaId) = series(move = { _, _ -> false })
        val dao = db.studio()
        val page = dao.pages(dao.chapters(mangaId).single().id).first()

        try {
            repo.deletePages(listOf(page.id))
            fail("a page delete whose folder could not move must not go through")
        } catch (e: StudioDeleteRefused) {
            assertEquals(listOf(page.dir), e.dirs)
        }

        assertNotNull(dao.page(page.id))
        assertTrue(File(root, page.dir).exists())
    }

    /**
     * The first folder moves and the second refuses: the one that moved is put back, because a page whose folder stayed
     * in the trash while its row stayed in the library is a page that opens to nothing.
     */
    @Test fun theFoldersThatMovedArePutBack() = runBlocking {
        val calls = AtomicInteger()
        // Call 0 (the first page) moves; call 1 (the second) fails; every call after that is the undo and works.
        val (repo, mangaId) = series(move = { _, _ -> calls.getAndIncrement() != 1 })
        val dao = db.studio()
        val pages = dao.pagesOfManga(mangaId)

        try {
            repo.deleteManga(dao.manga(mangaId)!!)
            fail("a delete whose folders could not all move must not go through")
        } catch (_: StudioDeleteRefused) {
        }

        assertEquals(pages.size, dao.pagesOfManga(mangaId).size)
        pages.forEach { assertTrue("${it.dir} did not come back", File(root, it.dir).exists()) }
        assertEquals(emptyList<TrashEntry>(), repo.refreshTrash())
    }

    @Test fun aDeleteWhoseFoldersAllMoveStillTrashesTheSeries() = runBlocking {
        val (repo, mangaId) = series(move = { from, to -> from.renameTo(to) })
        val dao = db.studio()
        val pages = dao.pagesOfManga(mangaId)

        repo.deleteManga(dao.manga(mangaId)!!)

        assertEquals(emptyList<Any>(), dao.allMangas())
        val entry = repo.trashEntries.value.single()
        assertEquals(pages.map { it.dir }.toSet(), entry.dirs.toSet())
        pages.forEach {
            assertFalse(File(root, it.dir).exists())
            assertTrue(File(StudioFiles(root).trashDir(entry.id), it.dir).exists())
        }
    }
}
