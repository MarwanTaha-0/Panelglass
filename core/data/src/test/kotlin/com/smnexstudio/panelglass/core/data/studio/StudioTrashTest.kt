package com.smnexstudio.panelglass.core.data.studio

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.MemoryDataStore
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.ImportTarget
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.data.repo.TrashDelete
import com.smnexstudio.panelglass.core.data.repo.TrashRestore
import com.smnexstudio.panelglass.core.model.BatchProblem
import com.smnexstudio.panelglass.core.model.Bubble
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.ProblemKind
import com.smnexstudio.panelglass.core.model.Pt
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.StudioPage
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Deleting in the Studio puts things in the trash, and the trash is the only thing that ever destroys them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StudioTrashTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb
    private lateinit var files: StudioFiles
    private lateinit var settings: SettingsRepository
    private lateinit var repo: StudioRepository

    private var trashFileDelete: (File) -> Boolean = { it.deleteRecursively() }

    /** A day, for the trash's two limits: fifteen of them is what the app starts with. */
    private val day = 24L * 60L * 60L * 1000L

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        files = StudioFiles(File(context.filesDir, "studio-trash-test").apply { deleteRecursively() },
            removeTrashDir = { dir -> trashFileDelete(dir) })
        settings = SettingsRepository(MemoryDataStore())
        repo = StudioRepository(db, files, settings)
    }

    @After fun tearDown() {
        db.close()
        files.root.deleteRecursively()
    }

    private fun newPage(): StudioPage {
        val (rel, dir) = files.newPageDir()
        File(dir, "original.png").writeText("art")
        return StudioPage(chapterId = 0, index = 0, file = "$rel/original.png", width = 10, height = 20)
    }

    /** A series of [chapters] chapters with [pages] pages each, the first page of each carrying one bubble. */
    private suspend fun series(title: String = "M", chapters: Int = 1, pages: Int = 2): Long {
        val dao = db.studio()
        val mangaId = repo.createManga(Manga(title = title, srcLang = Lang.JA, tgtLang = Lang.EN))
        repeat(chapters) { i ->
            val chapterId = repo.import(
                ImportTarget.NewChapter(mangaId, Chapter(mangaId = 0, number = (i + 1).toFloat())),
                List(pages) { newPage() },
            )
            val first = dao.pages(chapterId).first()
            dao.insertBubbles(
                listOf(
                    Bubble(
                        pageId = first.id, order = 0, kind = RegionKind.ENCLOSED,
                        polygon = listOf(Pt(0f, 0f), Pt(1f, 0f), Pt(0f, 1f)), translatedText = "hello",
                    ),
                ),
            )
        }
        return mangaId
    }

    /**
     * The pages he accepted as they are go with the chapter he accepted them in.
     *
     * The record is keyed by chapter id and nothing ever removed a chapter's entry when the chapter was deleted: the
     * map grew with every chapter he ever ignored a page in and never shrank, so a preference file kept the ids of
     * chapters that no longer exist for as long as the app is installed.
     */
    @Test fun thePagesAcceptedAsTheyAreGoWithTheChapterTheyWereAcceptedIn() = runBlocking<Unit> {
        val dao = db.studio()
        val mangaId = series(chapters = 2)
        val chapters = dao.chapters(mangaId)
        val kept = dao.pages(chapters[1].id).map { it.id }
        settings.ignoreStudioPages(chapters[0].id, dao.pages(chapters[0].id).map { it.id })
        settings.ignoreStudioPages(chapters[1].id, kept)
        assertEquals("both chapters are in the record", setOf(chapters[0].id, chapters[1].id), settings.studioIgnoredPages().byChapter.keys)

        repo.deleteChapter(chapters[0])
        assertTrue("the deleted chapter's record goes", settings.studioIgnoredPages().of(chapters[0].id).isEmpty())
        assertEquals("and the chapter that is still there keeps its own", kept.toSet(), settings.studioIgnoredPages().of(chapters[1].id))

        repo.deleteManga(repo.getManga(mangaId)!!)
        assertTrue("the series' chapters take their records with them", settings.studioIgnoredPages().byChapter.isEmpty())
    }

    /**
     * A problem row is an offer to retry a chapter, and the only place a chapter that never reached the Studio is
     * named. Once the chapter is gone the offer is about nothing, so the row goes with it - and a row about another
     * chapter of the same series, or about one that never came in, stays.
     */
    @Test fun theProblemRowsThatNamedADeletedChapterGoWithIt() = runBlocking<Unit> {
        val dao = db.studio()
        val mangaId = series(chapters = 2)
        val chapters = dao.chapters(mangaId)
        settings.setStudioProblems(
            listOf(
                BatchProblem(chapters[0].id, "Ch 1", "M", ProblemKind.PAGES_FAILED),
                BatchProblem(chapters[1].id, "Ch 2", "M", ProblemKind.CHAPTER_FAILED),
                BatchProblem(0L, "Ch 9", "M", ProblemKind.CHAPTER_COPY_FAILED),
            ),
        )

        repo.deleteChapter(chapters[0])

        assertEquals(listOf(chapters[1].id, 0L), settings.studioProblems().map { it.chapterId })
    }

    /** Deleting the series takes every row that names it, including the ones about chapters that never came in. */
    @Test fun theProblemRowsThatNamedADeletedSeriesGoWithIt() = runBlocking<Unit> {
        val dao = db.studio()
        val mangaId = series(chapters = 2)
        val chapters = dao.chapters(mangaId)
        settings.setStudioProblems(
            listOf(
                BatchProblem(chapters[0].id, "Ch 1", "M", ProblemKind.PAGES_FAILED),
                BatchProblem(0L, "Ch 9", "M", ProblemKind.CHAPTER_COPY_FAILED),
                BatchProblem(999L, "Other", "Another series", ProblemKind.PAGES_FAILED),
            ),
        )

        repo.deleteManga(dao.manga(mangaId)!!)

        assertEquals(listOf(999L), settings.studioProblems().map { it.chapterId })
    }

    @Test fun aDeletedSeriesWaitsInTheTrashWithItsPagesAndItsLettering() = runBlocking {
        val dao = db.studio()
        val mangaId = series(pages = 2)
        val manga = dao.manga(mangaId)!!
        val pages = dao.pagesOfManga(mangaId)
        repo.deleteManga(manga)

        assertEquals(emptyList<Any>(), dao.allMangas())
        val entry = repo.trashEntries.value.single()
        assertEquals(TrashKind.MANGA, entry.kind)
        assertEquals("M", entry.title)
        assertEquals(2, entry.pages)
        assertEquals(1, entry.chapters)
        assertEquals(pages.map { it.dir }.toSet(), entry.dirs.toSet())
        // The files left the library and are in the entry's own directory, not destroyed.
        assertFalse(File(files.root, pages[0].dir).exists())
        assertTrue(File(files.trashDir(entry.id), pages[0].dir).exists())
        assertNotNull(StudioTrash(files).readSnapshot(entry.id)!!.chapters.single().pages.first().bubbles.single())
    }

    /**
     * An entry's size is what its own directory holds, the rows included.
     *
     * The bytes were the page files alone, so the cap measured a trash that was really bigger than its index said: a
     * snapshot holds every page row and every bubble row of what was deleted, in a rows.json beside the art.
     */
    @Test fun anEntrysBytesCountTheRowsBesideItsPages() = runBlocking {
        val dao = db.studio()
        val mangaId = series(chapters = 2, pages = 3)
        val pageBytes = dao.pagesOfManga(mangaId).sumOf { files.pageBytes(it.dir) }

        repo.deleteManga(dao.manga(mangaId)!!)

        val entry = repo.trashEntries.value.single()
        val rows = File(files.trashDir(entry.id), StudioTrash.ROWS)
        assertTrue("the entry keeps its rows", rows.isFile)
        assertTrue("and they are not nothing beside the art", rows.length() > 0)
        assertEquals("the entry's bytes are what its directory holds", files.trashBytes(entry.id), entry.bytes)
        assertTrue("which is more than the page files alone", entry.bytes > pageBytes)
    }

    @Test fun restoringASeriesBringsBackItsChaptersPagesLetteringAndCover() = runBlocking {
        val dao = db.studio()
        val mangaId = series(chapters = 2, pages = 2)
        files.cover(mangaId).parentFile?.mkdirs()
        files.cover(mangaId).writeText("cover")
        val bubbles = dao.pagesOfManga(mangaId).map { dao.bubbles(it.id).size }.sum()
        repo.deleteManga(dao.manga(mangaId)!!)
        val entry = repo.trashEntries.value.single()

        assertEquals(TrashRestore.DONE, repo.restoreTrashEntry(entry.id))

        val back = dao.allMangas().single()
        assertEquals("M", back.title)
        assertEquals(2, dao.chapters(back.id).size)
        val pages = dao.pagesOfManga(back.id)
        assertEquals(4, pages.size)
        assertEquals(bubbles, pages.map { dao.bubbles(it.id).size }.sum())
        assertEquals("hello", pages.flatMap { dao.bubbles(it.id) }.first().translatedText)
        assertTrue(pages.all { File(files.root, it.file).exists() })
        assertTrue(files.cover(back.id).exists())
        assertEquals(emptyList<Any>(), repo.trashEntries.value)
    }

    @Test fun aCoverThatWasHalfWrittenGoesWithTheCoverItNeverBecame() = runBlocking {
        val dao = db.studio()
        val mangaId = series(pages = 2)
        files.cover(mangaId).parentFile?.mkdirs()
        files.cover(mangaId).writeText("cover")
        // A save killed between the write and the rename leaves `covers/<id>.jpg.part`, which no screen can show.
        val half = File(files.cover(mangaId).path + StudioFiles.COVER_PART).apply { writeText("half") }

        repo.deleteManga(dao.manga(mangaId)!!)
        val entry = repo.trashEntries.value.single()

        assertTrue("the cover itself went", File(files.trashDir(entry.id), StudioFiles.COVER_IN_TRASH).isFile)
        assertFalse(
            "half a cover is not carried into the trash",
            File(files.trashDir(entry.id), StudioFiles.COVER_IN_TRASH + StudioFiles.COVER_PART).exists(),
        )
        assertFalse("and it is gone from the covers", half.exists())
    }

    @Test fun aRestoreThatCannotMoveItsFilesBackPutsNothingBackAndKeepsTheEntry() = runBlocking {
        val dao = db.studio()
        val mangaId = series(pages = 2)
        repo.deleteManga(dao.manga(mangaId)!!)
        val entry = repo.trashEntries.value.single()
        // A file where the pages have to go: the move back is refused. A restore that wrote its rows first would leave a
        // series whose pages are still in the trash, and the next orphan sweep would delete them.
        entry.dirs.forEach { File(files.root, it).writeText("in the way") }

        assertEquals(TrashRestore.FILES_STUCK, repo.restoreTrashEntry(entry.id))

        assertEquals("no rows were written", emptyList<Any>(), dao.allMangas())
        assertEquals("the entry is still listed", listOf(entry.id), repo.trashEntries.value.map { it.id })
        assertTrue("and its files are still in the trash", File(files.trashDir(entry.id), entry.dirs.first()).isDirectory)
    }

    @Test fun thePagesThatDidComeBackGoBackToTheTrashWhenTheRestCannot() = runBlocking {
        val dao = db.studio()
        val mangaId = series(pages = 2)
        repo.deleteManga(dao.manga(mangaId)!!)
        val entry = repo.trashEntries.value.single()
        // One page's way back is blocked and the other's is not. The one that moved must not be left in the library with
        // no row pointing at it: the orphan sweep deletes what no row names.
        File(files.root, entry.dirs.last()).writeText("in the way")

        assertEquals(TrashRestore.FILES_STUCK, repo.restoreTrashEntry(entry.id))

        entry.dirs.forEach { assertFalse("nothing stayed in the library", File(files.root, it).isDirectory) }
        entry.dirs.forEach { assertTrue("both are in the trash", File(files.trashDir(entry.id), it).isDirectory) }
    }

    @Test fun aChapterDeletedFromATrashedSeriesJoinsThatEntryInsteadOfStandingAlone() = runBlocking {
        val dao = db.studio()
        val mangaId = series(chapters = 2, pages = 2)
        val second = dao.chapters(mangaId).last()
        repo.deleteChapter(second)
        repo.deleteManga(dao.manga(mangaId)!!)

        val entry = repo.trashEntries.value.single()
        assertEquals(TrashKind.MANGA, entry.kind)
        assertEquals(2, entry.chapters)
        assertEquals(4, entry.pages)

        assertEquals(TrashRestore.DONE, repo.restoreTrashEntry(entry.id))
        val back = dao.allMangas().single()
        assertEquals(listOf(1f, 2f), dao.chapters(back.id).map { it.number })
        assertEquals(4, dao.pagesOfManga(back.id).size)
    }

    /**
     * A chapter deleted for good leaves no rows and nothing to restore.
     *
     * That is the removal a batch uses for the copy it drops once its save folder already holds the chapter: the copy is
     * a second copy of the library, and keeping it in the trash held a whole chapter - every page, its layers, its
     * lettering - for fifteen days and counted it against the cap that then removed what he really deleted.
     */
    @Test fun aChapterDeletedForGoodLeavesNoRowsAndNothingInTheTrash() = runBlocking {
        val dao = db.studio()
        val mangaId = series(chapters = 2, pages = 2)
        val chapter = dao.chapters(mangaId).first()
        val pages = dao.pages(chapter.id)
        val pageIds = pages.map { it.id }

        repo.deleteChapter(chapter, forGood = true)

        assertEquals("the chapter is gone", 1, dao.chapters(mangaId).size)
        assertTrue("its pages went with it", dao.pages(chapter.id).isEmpty())
        assertTrue("and its lettering", dao.bubblesOfPages(pageIds).isEmpty())
        pages.forEach { assertFalse("its art is deleted, not moved", File(files.root, it.dir).exists()) }
        assertEquals("and the trash holds nothing of it", emptyList<Any>(), repo.trashEntries.value)
        assertEquals("the chapter behind it closes the gap", listOf(0), dao.chapters(mangaId).map { it.sortOrder })
    }

    @Test fun pagesDeletedFromAChapterComeBackWhenThatChapterIsRestored() = runBlocking {
        val dao = db.studio()
        val mangaId = series(chapters = 1, pages = 3)
        val chapter = dao.chapters(mangaId).single()
        val middle = dao.pages(chapter.id)[1]
        repo.deletePages(listOf(middle.id))
        repo.deleteChapter(chapter)

        val entry = repo.trashEntries.value.single()
        assertEquals(TrashKind.CHAPTER, entry.kind)
        assertEquals(3, entry.pages)

        assertEquals(TrashRestore.DONE, repo.restoreTrashEntry(entry.id))
        val back = dao.chapters(mangaId).single()
        assertEquals(3, dao.pages(back.id).size)
    }

    @Test fun aRestoredPageKeepsTheOrderItHad() = runBlocking {
        val dao = db.studio()
        val mangaId = series(chapters = 1, pages = 3)
        val chapter = dao.chapters(mangaId).single()
        val pages = dao.pages(chapter.id)
        repo.deletePages(listOf(pages[1].id))
        val entry = repo.trashEntries.value.single()

        assertEquals(TrashRestore.DONE, repo.restoreTrashEntry(entry.id))
        val restored = dao.pages(chapter.id)
        assertEquals(3, restored.size)
        assertEquals(listOf(0, 1, 2), restored.map { it.index })
        assertEquals("art", File(files.root, restored[1].file).readText())
    }

    @Test fun anEntryOlderThanFifteenDaysIsRemovedAndTheSweepNamesIt() = runBlocking {
        val dao = db.studio()
        val mangaId = series()
        repo.deleteManga(dao.manga(mangaId)!!)
        val entry = repo.trashEntries.value.single()

        val sweep = repo.sweepTrash(now = entry.deletedAt + 16 * day)

        assertEquals(listOf(entry.id), sweep.byAge.map { it.id })
        assertEquals(emptyList<Any>(), repo.trashEntries.value)
        assertFalse(files.trashDir(entry.id).exists())
    }

    @Test fun aLongerLimitKeepsWhatTheOldOneWouldHaveRemoved() = runBlocking {
        settings.setStudioTrashDays(30)
        val dao = db.studio()
        repo.deleteManga(dao.manga(series())!!)
        val entry = repo.trashEntries.value.single()

        // The same sixteen days that removed the entry above leave this one alone: the number on Settings › Studio is
        // the one the sweep applies, not a constant in the code.
        assertTrue(repo.sweepTrash(now = entry.deletedAt + 16 * day).isEmpty)
        assertEquals(1, repo.trashEntries.value.size)
        assertEquals(listOf(entry.id), repo.sweepTrash(now = entry.deletedAt + 31 * day).byAge.map { it.id })
    }

    @Test fun anEntryYoungerThanFifteenDaysStays() = runBlocking {
        val dao = db.studio()
        repo.deleteManga(dao.manga(series())!!)
        val entry = repo.trashEntries.value.single()
        val sweep = repo.sweepTrash(now = entry.deletedAt + 14 * day)
        assertTrue(sweep.isEmpty)
        assertEquals(1, repo.trashEntries.value.size)
    }

    @Test fun theOldestEntryGoesFirstWhenTheTrashIsOverItsCap() {
        val trash = StudioTrash(files)
        val older = TrashEntry("a", TrashKind.MANGA, "A", deletedAt = 1_000, bytes = 700L shl 20, pages = 1)
        val newer = TrashEntry("b", TrashKind.MANGA, "B", deletedAt = 2_000, bytes = 700L shl 20, pages = 1)
        val (kept, sweep) = trash.sweep(listOf(newer, older), now = 3_000, keepMs = 15 * day, capBytes = 1024L * 1024 * 1024)
        assertEquals(listOf("a"), sweep.byCap.map { it.id })
        assertEquals(listOf("b"), kept.map { it.id })
        assertEquals(emptyList<Any>(), sweep.byAge)
    }

    @Test fun theSweepUsesTheCapHeChose() {
        val trash = StudioTrash(files)
        val older = TrashEntry("a", TrashKind.MANGA, "A", deletedAt = 1_000, bytes = 400L shl 20, pages = 1)
        val newer = TrashEntry("b", TrashKind.MANGA, "B", deletedAt = 2_000, bytes = 400L shl 20, pages = 1)
        val gigabyte = 1024L * 1024 * 1024

        // 800 MB in all: under the gigabyte the app starts with they both stay, and under half of it the older one goes.
        val (kept, sweep) = trash.sweep(listOf(newer, older), now = 3_000, keepMs = 15 * day, capBytes = gigabyte)
        assertEquals(emptyList<String>(), sweep.byCap.map { it.id })
        assertEquals(2, kept.size)

        val (tighter, tighterSweep) = trash.sweep(listOf(newer, older), now = 3_000, keepMs = 15 * day, capBytes = gigabyte / 2)
        assertEquals(listOf("a"), tighterSweep.byCap.map { it.id })
        assertEquals(listOf("b"), tighter.map { it.id })
    }

    @Test fun permanentDeleteTakesTheFilesWithIt() = runBlocking {
        val dao = db.studio()
        val mangaId = series()
        val pages = dao.pagesOfManga(mangaId)
        repo.deleteManga(dao.manga(mangaId)!!)
        val entry = repo.trashEntries.value.single()

        assertEquals(TrashDelete.DONE, repo.deleteTrashEntry(entry.id))

        assertEquals(emptyList<Any>(), repo.trashEntries.value)
        assertFalse(files.trashDir(entry.id).exists())
        assertFalse(File(files.root, pages[0].dir).exists())
    }

    @Test fun permanentDeleteReportsAnUnreadableIndexAndLeavesTheEntryUntouched() = runBlocking<Unit> {
        val dao = db.studio()
        repo.deleteManga(dao.manga(series("Keep the files"))!!)
        val entry = repo.trashEntries.value.single()
        val index = File(files.trashRoot(), "index.json").apply { writeText("{partial") }
        try {
            assertEquals(TrashDelete.INDEX_UNREADABLE, repo.deleteTrashEntry(entry.id))
            assertEquals(listOf(entry), repo.trashEntries.value)
            assertTrue(files.trashDir(entry.id).exists())
            assertEquals("{partial", index.readText())
        } finally {
            index.delete()
        }
    }

    @Test fun failedFileRemovalKeepsTheRowIndexedAndIsNotSuccess() = runBlocking<Unit> {
        val dao = db.studio()
        val mangaId = series("Fail file removal")
        val pages = dao.pagesOfManga(mangaId)
        repo.deleteManga(dao.manga(mangaId)!!)
        val entry = repo.trashEntries.value.single()
        trashFileDelete = { dir ->
            assertTrue("fixture: removal deleted one original before failing", File(dir, pages.first().file).delete())
            false
        }

        assertEquals(TrashDelete.FILES_STUCK, repo.deleteTrashEntry(entry.id))
        assertTrue(files.trashDir(entry.id).isDirectory)
        assertEquals(listOf(entry), StudioTrash(files).loadOrNull())
        assertEquals(listOf(entry), repo.trashEntries.value)
        assertTrue(File(files.trashDir(entry.id), pages.last().file).isFile)
        assertEquals(TrashRestore.PAGE_FILES_GONE, repo.restoreTrashEntry(entry.id))
        assertEquals(emptyList<Manga>(), dao.allMangas())
        assertTrue("restore refusal does not move the surviving art", File(files.trashDir(entry.id), pages.last().file).isFile)
    }

    @Test fun failedIndexReplacementReportsThePartialDeleteAndCanBeRetried() = runBlocking<Unit> {
        val dao = db.studio()
        repo.deleteManga(dao.manga(series("Fail index write"))!!)
        val entry = repo.trashEntries.value.single()
        val tempPath = File(files.trashRoot(), "index.json.tmp")
        assertTrue("a nonempty directory blocks writing the temporary index", tempPath.mkdir())
        File(tempPath, "blocker").writeText("keep directory nonempty")

        assertEquals(TrashDelete.INDEX_NOT_WRITTEN, repo.deleteTrashEntry(entry.id))
        assertFalse(files.trashDir(entry.id).exists())
        assertEquals(listOf(entry), StudioTrash(files).loadOrNull())
        assertEquals(listOf(entry), repo.trashEntries.value)

        assertEquals(TrashRestore.SNAPSHOT_GONE, repo.restoreTrashEntry(entry.id))
        assertEquals(emptyList<Manga>(), dao.allMangas())
        assertTrue(tempPath.deleteRecursively())
        assertEquals(TrashDelete.DONE, repo.deleteTrashEntry(entry.id))
        assertEquals(emptyList<TrashEntry>(), StudioTrash(files).loadOrNull())
        assertEquals(emptyList<TrashEntry>(), repo.trashEntries.value)
    }

    @Test fun emptyingTheTrashTakesEveryEntry() = runBlocking {
        val dao = db.studio()
        repo.deleteManga(dao.manga(series("A"))!!)
        repo.deleteManga(dao.manga(series("B"))!!)
        assertEquals(2, repo.trashEntries.value.size)
        repo.emptyTrash()
        assertEquals(emptyList<Any>(), repo.trashEntries.value)
        assertEquals(emptyList<String>(), files.trashRoot().listFiles().orEmpty().filter { it.isDirectory }.map { it.name })
    }

    /**
     * "Empty trash" leaves nothing behind, including the directory of a delete whose index line never landed.
     *
     * That directory is younger than the hour a sweep waits, because a delete in flight looks the same as one that
     * died there. The button is not a sweep: it destroys the trash, and a directory it skipped by age would be an
     * "Empty trash" that answered with a trash still holding something.
     */
    @Test fun emptyingTheTrashTakesWhatTheIndexNeverNamed() = runBlocking {
        val dao = db.studio()
        repo.deleteManga(dao.manga(series("A"))!!)
        val stray = files.trashDir("never-named")
        File(stray, "pages/p1").mkdirs()
        File(stray, "pages/p1/original.png").writeText("art")
        File(stray, StudioTrash.ROWS).writeText("{}")

        repo.emptyTrash()

        assertFalse("the button destroys the trash, named by the index or not", stray.exists())
    }

    /**
     * A damaged index is not an empty trash. Every directory under `trash/` used to look like the leftover of a delete
     * whose index line never landed, so one unreadable file deleted every series waiting to be restored.
     */
    @Test fun anUnreadableIndexStopsTheSweepInsteadOfDestroyingTheTrash() = runBlocking {
        val dao = db.studio()
        repo.deleteManga(dao.manga(series())!!)
        val entry = repo.trashEntries.value.single()
        val dir = files.trashDir(entry.id)
        val index = File(files.trashRoot(), StudioTrash.INDEX)
        index.writeText("{ not an index")

        val sweep = repo.sweepTrash(now = entry.deletedAt + 16 * day)

        assertTrue("the sweep says it could not read the index", sweep.unreadable)
        // The trash screen never sees this return value: it watches lastSweep, so a sweep that only answered its caller
        // left the screen silent about the one thing it had to say.
        assertTrue("and the screen hears it through lastSweep", repo.lastSweep.value.unreadable)
        assertTrue("and deletes nothing", dir.exists())
        assertEquals("the damaged index is left as it was", "{ not an index", index.readText())
    }

    /**
     * "Empty trash" refuses for the same reason the sweep does, and takes nothing with it.
     *
     * The button used to read the index through `load()` and then sweep every directory the empty list left unclaimed,
     * so one unreadable file made it destroy every series waiting to be restored. The directories are the only copy in
     * that state, so the button stops and says why on the same [StudioRepository.lastSweep] the screen watches.
     */
    @Test fun emptyingTheTrashRefusesWhenTheIndexCannotBeRead() = runBlocking {
        val dao = db.studio()
        repo.deleteManga(dao.manga(series())!!)
        val entry = repo.trashEntries.value.single()
        val dir = files.trashDir(entry.id)
        File(files.trashRoot(), StudioTrash.INDEX).writeText("{ not an index")

        repo.emptyTrash()

        assertTrue("the screen is told why", repo.lastSweep.value.unreadable)
        assertTrue("the entry is still on disk", dir.exists())
        assertEquals("and the trash still lists it", listOf(entry), repo.trashEntries.value)
    }

    /** The index is replaced, never deleted first: a write that cannot land leaves the trash exactly as it was. */
    @Test fun aFailedIndexWriteKeepsTheOldIndexAndSaysSo() {
        val trash = StudioTrash(files)
        val first = TrashEntry("a", TrashKind.MANGA, "A", deletedAt = 1_000, bytes = 0, pages = 1)
        assertTrue(trash.save(listOf(first)))
        val root = files.trashRoot()
        root.setWritable(false)
        assumeTrue("this file system lets a directory be made read-only", !root.canWrite())
        try {
            assertFalse("a write that cannot land says so", trash.save(listOf(first.copy(title = "B"))))
            assertEquals("and the old index is still there", listOf(first), trash.load())
        } finally {
            root.setWritable(true)
        }
    }

    /**
     * The phone's clock set back, and the trash's age limit read against it.
     *
     * An entry deleted at a time the clock now reads as the future is younger than its limit, not older: the subtraction
     * is negative, and nothing may be removed on the strength of it.
     */
    @Test
    fun aClockSetBackwardsRemovesNothingFromTheTrash() {
        val trash = StudioTrash(files)
        val entry = TrashEntry("a", TrashKind.MANGA, "A", deletedAt = 10 * day, bytes = 1, pages = 1)
        val (kept, sweep) = trash.sweep(
            listOf(entry), now = 10 * day - 365 * day, keepMs = 15 * day, capBytes = 1L shl 30,
        )
        assertEquals(listOf("a"), kept.map { it.id })
        assertTrue("a clock set back made an entry look old enough to delete", sweep.removed.isEmpty())
    }

    /**
     * A limit says an entry is due, not that it is gone.
     *
     * The sweep used to drop the index line whatever the removal answered, so a directory that would not go - a folder
     * another app holds open, a card that turned read-only - left the trash saying it had removed something that was
     * still on the phone, and the entry vanished from a screen that was listing files still sitting on the disk.
     */
    @Test
    fun aFailedSweepRemovalKeepsTheEntryListedAndSaysWhatIsStillOnDisk() = runBlocking<Unit> {
        val dao = db.studio()
        val mangaId = series("The sweep cannot remove this")
        val pages = dao.pagesOfManga(mangaId)
        repo.deleteManga(dao.manga(mangaId)!!)
        val entry = repo.trashEntries.value.single()
        trashFileDelete = { dir ->
            File(dir, pages.first().file).delete()
            false
        }

        val sweep = repo.sweepTrash(now = entry.deletedAt + 16 * day)

        assertEquals("the limit still says the entry was due", listOf(entry.id), sweep.byAge.map { it.id })
        assertEquals("and the sweep says the files are still there", 1, sweep.filesStuck)
        assertFalse("a sweep that left files behind is not an empty one", sweep.isEmpty)
        assertEquals("the screen hears it through lastSweep", 1, repo.lastSweep.value.filesStuck)
        assertTrue("the files really are still on disk", File(files.trashDir(entry.id), pages.last().file).isFile)
        assertEquals("the index still names the entry", listOf(entry), StudioTrash(files).loadOrNull())
        assertEquals("and the screen still lists it", listOf(entry), repo.trashEntries.value)
    }

    /**
     * A list that could not be saved is not a sweep that finished: nothing is deleted on the strength of it, and the
     * card says the list did not land instead of drawing the sweep as complete.
     */
    @Test
    fun aFailedSweepIndexWriteIsSaidOutLoudAndTakesNoOrphan() = runBlocking<Unit> {
        val dao = db.studio()
        repo.deleteManga(dao.manga(series("The sweep cannot write the list"))!!)
        val entry = repo.trashEntries.value.single()
        // A directory no index line names, older than the hour a sweep waits: it would go once the list had landed.
        val stray = files.trashDir("leftover")
        File(stray, "pages/p1").mkdirs()
        assertTrue(stray.setLastModified(System.currentTimeMillis() - 2 * StudioTrash.GRACE_MS))
        val tempPath = File(files.trashRoot(), "index.json.tmp")
        assertTrue("a nonempty directory blocks writing the temporary index", tempPath.mkdir())
        File(tempPath, "blocker").writeText("keep directory nonempty")

        val sweep = repo.sweepTrash(now = entry.deletedAt + 16 * day)

        assertTrue("the sweep says the list did not land", sweep.indexNotWritten)
        assertTrue("and the screen hears it", repo.lastSweep.value.indexNotWritten)
        assertTrue("no directory is taken on a list that did not land", stray.exists())
        assertTrue(tempPath.deleteRecursively())
    }

    /**
     * "Empty trash" that cannot remove the files must not answer with an empty trash.
     *
     * It used to delete what it could, save an empty list and show "Nothing in the trash" over a directory that was
     * still there, with no index line left to name it - so the next sweep saw it as the leftover of a killed delete.
     */
    @Test
    fun emptyingTheTrashWithFilesStuckIsNotSuccessAndKeepsThemListed() = runBlocking<Unit> {
        val dao = db.studio()
        val mangaId = series("Empty cannot remove this")
        val pages = dao.pagesOfManga(mangaId)
        repo.deleteManga(dao.manga(mangaId)!!)
        val entry = repo.trashEntries.value.single()
        trashFileDelete = { dir ->
            File(dir, pages.first().file).delete()
            false
        }

        assertEquals(TrashDelete.FILES_STUCK, repo.emptyTrash())

        assertTrue("the files are still on disk", File(files.trashDir(entry.id), pages.last().file).isFile)
        assertEquals("the entry is still listed on the screen", listOf(entry), repo.trashEntries.value)
        assertEquals("and the index still names it", listOf(entry), StudioTrash(files).loadOrNull())
    }

    /**
     * "Empty trash" says when the list did not land, instead of dropping it without a word.
     *
     * A trash root the phone will not write is the state where the files will not go either: the notice names the files,
     * so the sweep card carries the other half - the list on disk is older than what the button just did.
     */
    @Test
    fun emptyingTheTrashWhenTheListCannotBeSavedSaysSo() = runBlocking<Unit> {
        val dao = db.studio()
        repo.deleteManga(dao.manga(series("Empty cannot write the list"))!!)
        val entry = repo.trashEntries.value.single()
        val root = files.trashRoot()
        root.setWritable(false)
        assumeTrue("this file system lets a directory be made read-only", !root.canWrite())
        try {
            assertEquals(TrashDelete.FILES_STUCK, repo.emptyTrash())
            assertTrue("the list did not land and the screen says so", repo.lastSweep.value.indexNotWritten)
            assertEquals("and what would not go is still listed", listOf(entry), repo.trashEntries.value)
        } finally {
            root.setWritable(true)
        }
    }

    /** The same clock, on the sweep's other half: a directory written in the future is not the leftover of a delete. */
    @Test
    fun aDirectoryWrittenInTheFutureIsNotTreatedAsALeftover() {
        val trash = StudioTrash(files)
        files.trashDir("future").apply { mkdirs() }.setLastModified(System.currentTimeMillis() + 365 * day)
        assertTrue("a directory from the future looked unclaimed", trash.unclaimed(emptyList()).isEmpty())
        assertFalse(trash.orphans(emptyList()).contains("future"))
    }
}
