package com.smnexstudio.panelglass.core.data.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.repo.ImportTarget
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.data.studio.StudioFiles
import com.smnexstudio.panelglass.core.model.Bubble
import com.smnexstudio.panelglass.core.model.BubbleStyle
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.GlossaryEntry
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.Pt
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.core.model.StudioStage
import com.smnexstudio.panelglass.core.model.TextRegion
import kotlinx.coroutines.flow.first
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StudioDaoTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb
    private lateinit var files: StudioFiles
    private lateinit var repo: StudioRepository

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        files = StudioFiles(File(context.filesDir, "studio-test").apply { deleteRecursively() })
        repo = StudioRepository(db, files)
    }

    @After fun tearDown() {
        db.close()
        files.root.deleteRecursively()
    }

    /** A page whose file exists, as an import leaves it before the rows are saved. */
    private fun newPage(name: String = "p"): StudioPage {
        val (rel, dir) = files.newPageDir()
        File(dir, "original.png").writeText(name)
        return StudioPage(chapterId = 0, index = 0, file = "$rel/original.png", width = 10, height = 20)
    }

    private suspend fun importManga(pages: Int): Long =
        repo.import(ImportTarget.NewManga(Manga(title = "M", srcLang = Lang.JA, tgtLang = Lang.EN), Chapter(mangaId = 0, number = 1f)), List(pages) { newPage("p$it") })

    /** The Studio's "Continue" strip: which chapters are half done, counted for every chapter in one pass. */
    @Test fun chapterProgressCountsPagesAndStagesForEveryChapterAtOnce() = runBlocking {
        val ch = importManga(3)
        var progress = db.studio().chapterProgress().single()
        assertEquals(ch, progress.chapterId)
        assertEquals(3, progress.pageCount)
        assertEquals(0, progress.reviewedCount)
        assertEquals(0, progress.translatedCount)
        val pages = db.studio().pages(ch)
        db.studio().updatePage(pages[0].copy(stages = setOf(StudioStage.TRANSLATED)))
        db.studio().updatePage(pages[1].copy(stages = setOf(StudioStage.TRANSLATED, StudioStage.REVIEWED)))
        progress = db.studio().chapterProgress().single()
        assertEquals(3, progress.pageCount)
        assertEquals(1, progress.reviewedCount)
        assertEquals(2, progress.translatedCount)
        // A second chapter is counted beside the first, in the same pass.
        val second = db.studio().insertChapterWithPages(
            Chapter(mangaId = progress.mangaId, number = 2f, sortOrder = 1),
            listOf("q0", "q1").mapIndexed { i, name -> newPage(name).copy(index = i) },
        )
        val both = db.studio().chapterProgress().associateBy { it.chapterId }
        assertEquals(2, both.size)
        assertEquals(2, both.getValue(second).pageCount)
        assertEquals(3, both.getValue(ch).pageCount)
    }

    @Test fun importNumbersPagesAndCountsThem() = runBlocking {
        val ch = importManga(3)
        val pages = db.studio().pages(ch)
        assertEquals(listOf(0, 1, 2), pages.map { it.index })
        val summary = repo.mangas.first().single()
        assertEquals(1, summary.chapterCount)
        assertEquals(3, summary.pageCount)
        assertEquals(0, summary.reviewedCount)
        assertEquals(pages[0].file, summary.coverFile)
    }

    @Test fun appendGoesAfterTheLastPage() = runBlocking {
        val ch = importManga(2)
        repo.import(ImportTarget.AppendTo(ch), listOf(newPage("a"), newPage("b")))
        val pages = db.studio().pages(ch)
        assertEquals(listOf(0, 1, 2, 3), pages.map { it.index })
        assertEquals("b", files.file(pages[3].file).readText())
    }

    @Test fun newChapterGoesLast() = runBlocking {
        val ch1 = importManga(1)
        val mangaId = db.studio().chapter(ch1)!!.mangaId
        val ch2 = repo.import(ImportTarget.NewChapter(mangaId, Chapter(mangaId = 0, number = 2f)), listOf(newPage()))
        assertEquals(listOf(ch1, ch2), db.studio().chapters(mangaId).map { it.id })
        assertEquals(listOf(0, 1), db.studio().chapters(mangaId).map { it.sortOrder })
    }

    @Test fun reviewedProgressIsCounted() = runBlocking {
        val ch = importManga(3)
        val p = db.studio().pages(ch)[1]
        db.studio().updatePage(p.copy(stages = setOf(StudioStage.TRANSLATED, StudioStage.REVIEWED)))
        val summary = repo.chapters(db.studio().chapter(ch)!!.mangaId).first().single()
        assertEquals(3, summary.pageCount)
        assertEquals(1, summary.reviewedCount)
        assertTrue(db.studio().page(p.id)!!.reviewed)
    }

    @Test fun reorderPagesSticks() = runBlocking {
        val ch = importManga(3)
        val ids = db.studio().pages(ch).map { it.id }
        repo.reorderPages(ch, listOf(ids[2], ids[0], ids[1]))
        assertEquals(listOf(ids[2], ids[0], ids[1]), db.studio().pages(ch).map { it.id })
        assertEquals(listOf(0, 1, 2), db.studio().pages(ch).map { it.index })
    }

    @Test fun movingPagesRenumbersBothChapters() = runBlocking {
        val ch1 = importManga(4)
        val mangaId = db.studio().chapter(ch1)!!.mangaId
        val ch2 = repo.import(ImportTarget.NewChapter(mangaId, Chapter(mangaId = 0)), listOf(newPage()))
        val src = db.studio().pages(ch1)
        repo.movePages(listOf(src[1].id, src[3].id), ch2)
        assertEquals(listOf(src[0].id, src[2].id), db.studio().pages(ch1).map { it.id })
        assertEquals(listOf(0, 1), db.studio().pages(ch1).map { it.index })
        assertEquals(listOf(0, 1, 2), db.studio().pages(ch2).map { it.index })
        assertEquals(src[3].id, db.studio().pages(ch2).last().id)
        // The files do not move.
        assertEquals(src[1].file, db.studio().page(src[1].id)!!.file)
    }

    @Test fun deletingPagesRemovesFilesAndGaps() = runBlocking {
        val ch = importManga(3)
        val pages = db.studio().pages(ch)
        repo.deletePages(listOf(pages[1].id))
        assertEquals(listOf(pages[0].id, pages[2].id), db.studio().pages(ch).map { it.id })
        assertEquals(listOf(0, 1), db.studio().pages(ch).map { it.index })
        assertFalse(File(files.root, pages[1].dir).exists())
        assertTrue(File(files.root, pages[0].dir).exists())
    }

    @Test fun deletingAMangaCascadesToEverything() = runBlocking {
        val ch = importManga(2)
        val page = db.studio().pages(ch)[0]
        db.studio().insertBubbles(listOf(Bubble(pageId = page.id, order = 0, kind = RegionKind.ENCLOSED, polygon = listOf(Pt(0f, 0f), Pt(1f, 0f), Pt(1f, 1f)))))
        val manga = db.studio().manga(db.studio().chapter(ch)!!.mangaId)!!
        repo.deleteManga(manga)
        assertNull(db.studio().chapter(ch))
        assertTrue(db.studio().pages(ch).isEmpty())
        assertTrue(db.studio().bubbles(page.id).isEmpty())
        assertFalse(File(files.root, page.dir).exists())
    }

    @Test fun deletingASeriesWithNothingLeftInItLeavesNoTrashEntry() = runBlocking {
        // A finished batch deletes the chapter for good and then the series it was the last chapter of: there are no rows
        // and no folders left to restore, so the trash must not list a series with nothing in it.
        val id = repo.createManga(Manga(title = "M", srcLang = Lang.JA, tgtLang = Lang.EN))
        val manga = db.studio().manga(id)!!

        repo.deleteManga(manga)

        assertTrue("nothing is left to restore, so nothing is listed", repo.trashEntries.value.isEmpty())
        assertTrue("and the series itself is gone", db.studio().manga(id) == null)
    }

    @Test fun deletingAMangaTakesItsRememberedEffects() = runBlocking {
        val ch = importManga(1)
        val manga = db.studio().manga(db.studio().chapter(ch)!!.mangaId)!!
        db.glossary().upsert(GlossaryEntry(seriesKey = GlossaryEntry.studioKey(manga.id), source = "ドン", target = "بوم"))
        db.glossary().upsert(GlossaryEntry(seriesKey = "one.example/series", source = "ドン", target = "بوم"))

        repo.deleteManga(manga)

        // The series' own scope goes with it; another series' identical term is not touched.
        assertTrue(db.glossary().forSeries(GlossaryEntry.studioKey(manga.id)).isEmpty())
        assertEquals(1, db.glossary().forSeries("one.example/series").size)
    }

    @Test fun deletingAChapterRenumbersTheRest() = runBlocking {
        val ch1 = importManga(1)
        val mangaId = db.studio().chapter(ch1)!!.mangaId
        val ch2 = repo.import(ImportTarget.NewChapter(mangaId, Chapter(mangaId = 0)), listOf(newPage()))
        repo.deleteChapter(db.studio().chapter(ch1)!!)
        assertEquals(listOf(ch2), db.studio().chapters(mangaId).map { it.id })
        assertEquals(0, db.studio().chapter(ch2)!!.sortOrder)
    }

    @Test fun chapterMovesToAnotherManga() = runBlocking {
        val ch1 = importManga(1)
        val ch2 = importManga(1)
        val m2 = db.studio().chapter(ch2)!!.mangaId
        repo.moveChapter(ch1, m2)
        assertEquals(listOf(ch2, ch1), db.studio().chapters(m2).map { it.id })
    }

    @Test fun reorderChaptersSticks() = runBlocking {
        val ch1 = importManga(1)
        val mangaId = db.studio().chapter(ch1)!!.mangaId
        val ch2 = repo.import(ImportTarget.NewChapter(mangaId, Chapter(mangaId = 0)), listOf(newPage()))
        val ch3 = repo.import(ImportTarget.NewChapter(mangaId, Chapter(mangaId = 0)), listOf(newPage()))
        repo.reorderChapters(mangaId, listOf(ch3, ch1, ch2))
        assertEquals(listOf(ch3, ch1, ch2), db.studio().chapters(mangaId).map { it.id })
    }

    @Test fun orphanSweepSparesSavedAndPendingPages() = runBlocking {
        importManga(1)
        val orphan = newPage() // written, never saved: the import was killed
        files.settle(listOf(orphan.dir))
        val inFlight = newPage() // an import still running
        assertEquals(1, repo.sweepOrphanFiles())
        assertFalse(File(files.root, orphan.dir).exists())
        assertTrue(File(files.root, inFlight.dir).exists())
        assertEquals(1, db.studio().allPageFiles().size)
    }

    @Test fun jsonColumnsRoundTrip() = runBlocking {
        val ch = importManga(1)
        val page = db.studio().pages(ch)[0]
        val bubble = Bubble(
            pageId = page.id, order = 0, kind = RegionKind.SFX,
            polygon = listOf(Pt(1f, 2f), Pt(3.5f, 4f), Pt(5f, 6f)),
            sourceText = "ドン", translatedText = "BOOM",
            style = BubbleStyle(fontId = "cat:bangers", bold = true, sizePx = 30f, fillColor = 0x80FFFFFF.toInt()),
            region = TextRegion(bbox = IntRect(1, 2, 3, 4), kind = RegionKind.SFX, text = "ドン"),
        )
        val id = db.studio().insertBubbles(listOf(bubble)).single()
        assertEquals(bubble.copy(id = id), db.studio().bubbles(page.id).single())
    }

    /**
     * A JSON column damaged by a kill in the middle of a write does not make the page unopenable.
     *
     * The styles, the polygon, the detector's region and a page's stage list are JSON on disk. A row whose column was
     * cut in half used to make the query that loads the page throw, every time: the page could not be opened at all, not
     * even to delete the bubble that was broken. Each of them reads as its empty value instead, so the page opens and
     * the one damaged bubble is the only thing wrong with it.
     */
    @Test fun aDamagedJsonColumnReadsAsItsEmptyValueAndThePageStillOpens() = runBlocking {
        val ch = importManga(1)
        val page = db.studio().pages(ch)[0]
        val bubble = Bubble(
            pageId = page.id, order = 0, kind = RegionKind.SFX,
            polygon = listOf(Pt(1f, 2f), Pt(3f, 4f), Pt(5f, 6f)),
            sourceText = "ドン", translatedText = "BOOM",
            style = BubbleStyle(fontId = "cat:bangers", bold = true),
            region = TextRegion(bbox = IntRect(1, 2, 3, 4), kind = RegionKind.SFX, text = "ドン"),
        )
        db.studio().insertBubbles(listOf(bubble))

        // Every JSON column of the page and of its bubble, cut where a half-written file would cut it.
        val raw = db.openHelper.writableDatabase
        raw.execSQL("UPDATE studio_page SET stages = 'DETECTED,TRANSL', failed = '{\"type\":' WHERE id = ${page.id}")
        raw.execSQL("UPDATE studio_bubble SET polygon = '{\"x\":', style = 'nope', region = '[1,2' WHERE pageId = ${page.id}")

        val reopened = db.studio().pages(ch).single()
        assertEquals("an unknown stage name is dropped, the one that is a stage stays", setOf(StudioStage.DETECTED), reopened.stages)
        assertEquals("the damaged failure text is still readable as text", "{\"type\":", reopened.failed)
        val damaged = db.studio().bubbles(page.id).single()
        assertTrue("a polygon that cannot be read is an empty shape", damaged.polygon.isEmpty())
        assertEquals("and a style that cannot be read is the default one", BubbleStyle(), damaged.style)
        assertNull("a region that cannot be read is no region", damaged.region)
    }

    /**
     * A save that outlives the page it was typed on still finds its row. The review screen saves a keystroke a moment
     * after it is typed, and by then the page on screen may be another one; the bubble's own id is what it looks up.
     */
    @Test fun bubbleIsFoundByIdWhateverPageIsOnScreen() = runBlocking {
        val ch = importManga(2)
        val first = db.studio().pages(ch)[0]
        val second = db.studio().pages(ch)[1]
        val bubble = Bubble(
            pageId = first.id, order = 0, kind = RegionKind.ENCLOSED,
            polygon = listOf(Pt(0f, 0f), Pt(1f, 0f), Pt(1f, 1f)),
        )
        val id = db.studio().insertBubbles(listOf(bubble)).single()
        db.studio().insertBubbles(listOf(bubble.copy(pageId = second.id, order = 0)))
        assertEquals(bubble.copy(id = id), repo.bubble(id))
        assertNull(repo.bubble(id + 5000))
    }

    @Test fun pathsOutsideTheRootAreRefused() {
        val refused = runCatching { files.file("../../databases/panelglass.db") }.isFailure
        assertTrue(refused)
    }
}
