package com.smnexstudio.panelglass.feature.studio.export

import com.smnexstudio.panelglass.feature.studio.source.SaveDestination

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.ImportTarget
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.data.studio.StudioFiles
import com.smnexstudio.panelglass.core.model.BatchItem
import com.smnexstudio.panelglass.core.model.BatchQueue
import com.smnexstudio.panelglass.core.model.BatchStatus
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.ComicInfo
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.SeamRow
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.core.model.StudioStage
import com.smnexstudio.panelglass.feature.studio.StorageSpace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
import java.io.IOException
import java.io.OutputStream
import java.util.zip.ZipFile
import java.util.concurrent.atomic.AtomicBoolean

/** Exports into plain directories (the MediaStore / SAF seam replaced): layout, archives, overwrite, space and failures. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StudioExporterTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb
    private lateinit var repo: StudioRepository
    private lateinit var settings: SettingsRepository
    private lateinit var root: File
    private lateinit var downloads: File
    private lateinit var picked: File
    private val targets = DirTargets()
    /** How many pages the composer was asked for: two exports of one chapter ask twice. */
    private var composed = 0
    private val composer = FakeComposer { page -> composed++; repo.files.file(page.file).readText() }

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        root = File(context.filesDir, "export-test").apply { deleteRecursively(); mkdirs() }
        downloads = File(root, "Download/Panelglass").apply { mkdirs() }
        picked = File(root, "picked").apply { mkdirs() }
        repo = StudioRepository(db, StudioFiles(File(root, "studio")))
        settings = SettingsRepository(PreferenceDataStoreFactory.create { File(root, "settings.preferences_pb") })
        targets.dirs[null] = downloads
        targets.dirs[picked.path] = picked
    }

    @After fun tearDown() {
        db.close()
        root.deleteRecursively()
    }

    private fun exporter() = StudioExporter(repo, targets, composer, settings, SaveDestination(targets))

    private fun pages(n: Int, tag: String) = (1..n).map { i ->
        val (rel, dir) = repo.files.newPageDir()
        File(dir, "original.png").writeText("$tag$i")
        StudioPage(chapterId = 0, index = 0, file = "$rel/original.png", width = 100, height = 150)
    }

    /** A manga "Stardust" with a chapter 12 "Bread" of [n] pages; returns (mangaId, chapterId). */
    private suspend fun manga(n: Int): Pair<Long, Long> {
        val ch = repo.import(
            ImportTarget.NewManga(Manga(title = "Stardust", srcLang = Lang.JA, tgtLang = Lang.EN), Chapter(mangaId = 0, number = 12f, title = "Bread")),
            pages(n, "a"),
        )
        return repo.getChapter(ch)!!.mangaId to ch
    }

    /**
     * Two presses of Start that overlap do not both run.
     *
     * start() reads the field, then joins what it found, then claims it and launches: a second press that lands in that
     * window reads the same empty field, so two exports run at once over the same chapters, each with its own part
     * files under the same names.
     */
    @Test fun aSecondStartWhileTheFirstIsStillBeingSetUpDoesNotReplaceIt() = runBlocking<Unit> {
        val (m, ch) = manga(2)
        val ch2 = repo.import(ImportTarget.NewChapter(m, Chapter(mangaId = m, number = 13f)), pages(2, "b"))
        val e = exporter()
        val inFirst = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val once = AtomicBoolean(false)
        e.beforeClaim = {
            if (once.compareAndSet(false, true)) {
                inFirst.complete(Unit)
                runBlocking { release.await() }
            }
        }
        val first = launch(Dispatchers.IO) { e.start(m, listOf(ch), null, ExportFormat.IMAGES, PageQuality.PNG) }
        withTimeout(10_000) { inFirst.await() }
        // The second press arrives while the first is between its check and its claim.
        val second = launch(Dispatchers.IO) { e.start(m, listOf(ch2), null, ExportFormat.IMAGES, PageQuality.PNG) }
        delay(300)
        release.complete(Unit)
        first.join()
        second.join()
        val deadline = System.currentTimeMillis() + 20_000
        while (System.currentTimeMillis() < deadline && e.run.value?.active != false) delay(20)
        // The destination, not a count of composer calls: what two exports at once leave behind is a second chapter's
        // folder written under the first one's, and that is what he would have to find and clear.
        val folders = downloads.listFiles().orEmpty().filter { it.isDirectory }.map { it.name }
        assertEquals("one chapter's folder, not two exports writing at once", 1, folders.size)
    }

    /**
     * A chapter a batch is working through is refused, not exported under it.
     *
     * The batch writes the chapter and then drops its working copy as it goes: an export reading that chapter at the
     * same moment ends on a page it cannot read, after part of the chapter is already written into the destination, and
     * the folder it leaves has no manifest, so the next export asks about it as though someone else had put it there.
     * The refusal writes nothing and says which batch is in the way.
     */
    @Test fun aChapterARunningBatchHoldsIsRefusedRatherThanExportedUnderIt() = runBlocking {
        val (m, ch) = manga(2)
        settings.setStudioBatch(
            BatchQueue(items = listOf(BatchItem(ch, BatchStatus.RUNNING)), current = 0, startedAt = 1L),
        )
        val e = exporter()

        e.start(m, listOf(ch), null, ExportFormat.IMAGES, PageQuality.PNG)

        val run = e.run.value!!
        assertEquals(ExportPhase.FAILED, run.phase)
        assertEquals(ExportError.BATCH_RUNNING, run.error)
        assertFalse("nothing was written into the destination", File(downloads, "Stardust").exists())
    }

    /**
     * A chapter whose join has no line is refused, not exported with the scan's own balloon still empty.
     *
     * The run could not carry the unit and nobody answered it: exporting writes the page as the scan left it, and the
     * line that should have filled that balloon is gone with the run. The refusal names the chapter's card, where both
     * answers are - retry the join, or accept it as it is.
     */
    @Test fun aChapterWhoseJoinHasNoLineIsRefusedRatherThanExportedWithItEmpty() = runBlocking<Unit> {
        val (m, ch) = manga(2)
        val two = repo.pages(ch).first()
        db.seams().insert(
            SeamRow(
                unitId = "unit-1", hostPageId = two[0].id, belowPageId = two[1].id,
                boxLeft = 0, boxTop = 0, boxRight = 10, boxBottom = 10,
                bandWidth = 10, bandRows = 20, seamRow = 10, abovePageHeight = 150,
                failed = "no line across the join",
            ),
        )
        val e = exporter()

        e.start(m, listOf(ch), null, ExportFormat.IMAGES, PageQuality.PNG)

        val run = e.run.value!!
        assertEquals(ExportPhase.FAILED, run.phase)
        assertEquals(ExportError.UNITS_UNFINISHED, run.error)
        assertFalse("nothing was written into the destination", File(downloads, "Stardust").exists())
    }

    /** The same chapter once he has accepted the join: nothing is missing from it any more, so it exports. */
    @Test fun aChapterWhoseJoinHeAcceptedIsExported() = runBlocking<Unit> {
        val (m, ch) = manga(2)
        val two = repo.pages(ch).first()
        val id = db.seams().insert(
            SeamRow(
                unitId = "unit-1", hostPageId = two[0].id, belowPageId = two[1].id,
                boxLeft = 0, boxTop = 0, boxRight = 10, boxBottom = 10,
                bandWidth = 10, bandRows = 20, seamRow = 10, abovePageHeight = 150,
                failed = "no line across the join",
            ),
        )
        repo.acceptSeam(id)
        val e = exporter()

        e.start(m, listOf(ch), null, ExportFormat.IMAGES, PageQuality.PNG)
        withTimeout(20_000) { e.run.first { it?.active == false } }

        val run = e.run.value!!
        assertEquals(ExportPhase.DONE, run.phase)
        assertTrue("the chapter was written", File(downloads, "Stardust").exists())
    }

    /** A chapter the batch has already finished is exported as any other: nothing of the batch writes it any more. */
    @Test fun aChapterTheBatchAlreadyFinishedIsExportedAsAnyOther() = runBlocking {
        val (m, ch) = manga(2)
        settings.setStudioBatch(
            BatchQueue(items = listOf(BatchItem(ch, BatchStatus.DONE)), current = 0, startedAt = 1L),
        )
        val e = exporter()

        e.start(m, listOf(ch), null, ExportFormat.IMAGES, PageQuality.PNG)
        withTimeout(20_000) { e.run.first { it?.active == false } }

        assertEquals(ExportPhase.DONE, e.run.value!!.phase)
        assertTrue(File(downloads, "Stardust/Ch 012 - Bread").isDirectory)
    }

    @Test fun byDefaultPagesAndComicInfoGoToDownloads() = runBlocking {
        val (m, ch) = manga(3)
        val e = exporter()
        e.export(m, listOf(ch), e.folderFor(m), ExportFormat.IMAGES)
        val dir = File(downloads, "Stardust/Ch 012 - Bread")
        // The manifest is part of what an export writes now: it is how the next export knows which files here are the
        // app's own, so a folder it did not write is asked about instead of taken over.
        assertEquals(listOf(ExportNames.MANIFEST, "001.png", "002.png", "003.png", "ComicInfo.xml"), dir.list()!!.sorted())
        assertEquals("page:a2:EN", File(dir, "002.png").readText())
        val info = ComicInfo.parse(File(dir, "ComicInfo.xml").readText())
        assertEquals("Stardust", info.series)
        assertEquals("12", info.number)
        assertEquals(3, info.pageCount)
        val run = e.run.value!!
        assertEquals(ExportPhase.DONE, run.phase)
        assertEquals(3, run.written)
        assertEquals("Panelglass/Stardust/Ch 012 - Bread", run.where)
    }

    /**
     * A series folder that is already there receives the chapters and nothing else: the marker and the cover belong to
     * the making of a folder, and this export did not make this one.
     */
    @Test fun aSeriesFolderThatIsAlreadyThereGetsTheChaptersAndNothingElse() = runBlocking {
        val (m, ch) = manga(2)
        val dir = File(downloads, "Stardust").apply { mkdirs() }

        exporter().export(m, listOf(ch), null, ExportFormat.IMAGES)

        assertTrue("the chapter is written", File(dir, "Ch 012 - Bread/001.png").isFile)
        assertFalse("no marker into a folder the export did not make", File(dir, ExportNames.NO_MEDIA).exists())
        assertFalse("and no cover either", File(dir, ExportNames.COVER).exists())
    }

    @Test fun aCbzHoldsThePagesAndComicInfo() = runBlocking {
        val (m, ch) = manga(2)
        val e = exporter()
        e.export(m, listOf(ch), null, ExportFormat.CBZ)
        val cbz = File(downloads, "Stardust/Ch 012 - Bread.cbz")
        assertTrue(cbz.isFile)
        ZipFile(cbz).use { z ->
            assertEquals(listOf("001.png", "002.png", "ComicInfo.xml"), z.entries().toList().map { it.name })
            assertEquals("page:a2:EN", z.getInputStream(z.getEntry("002.png")).readBytes().decodeToString())
        }
        assertEquals(1, e.existing(m, listOf(ch), null, ExportFormat.CBZ))
        assertEquals("a ZIP is another file", 0, e.existing(m, listOf(ch), null, ExportFormat.ZIP))
    }

    /**
     * Mihon's local source (and Kavita, Komga) take a series' cover from `cover.jpg` in its folder and its details
     * from the folder's ComicInfo.xml; without them Mihon showed no cover and "Unknown" status.
     */
    @Test fun theMangaFolderGetsItsCoverAndSeriesDetails() = runBlocking {
        val (m, ch) = manga(2)
        repo.updateManga(repo.getManga(m)!!.copy(status = com.smnexstudio.panelglass.core.model.MangaStatus.ONGOING, summary = "Invented"))
        val e = exporter()
        e.export(m, listOf(ch), null, ExportFormat.CBZ)
        val dir = File(downloads, "Stardust")
        // The marker keeps the series folder - its cover and its pages - out of the phone's photos.
        assertEquals(
            listOf(ExportNames.NO_MEDIA, ExportNames.COVER_MARK, "Ch 012 - Bread.cbz", "ComicInfo.xml", "cover.jpg"),
            dir.list()!!.sorted(),
        )
        // No cover was set: the first page, as the export shows it.
        assertEquals("page:a1:EN", File(dir, "cover.jpg").readText())
        val series = ComicInfo.parse(File(dir, "ComicInfo.xml").readText())
        assertEquals("Stardust", series.series)
        // The export copies the series' own ComicInfo from the save folder and rebuilds nothing; with no save folder
        // picked there is no such file, so the export writes what it actually knows and invents nothing. What the row
        // happens to hold is not a source: it is not where the writer, the summary or the status live any more.
        assertEquals("", series.summary)
        assertEquals("", series.publishingStatus)
        assertEquals("", series.number)
        ZipFile(File(dir, "Ch 012 - Bread.cbz")).use { z ->
            assertEquals("", ComicInfo.parse(z.getInputStream(z.getEntry("ComicInfo.xml")).readBytes().decodeToString()).publishingStatus)
        }
        assertEquals(ExportPhase.DONE, e.run.value!!.phase)
    }

    @Test fun aCoverTheUserPutInTheFolderIsNotReplaced() = runBlocking {
        val (m, ch) = manga(1)
        repo.files.cover(m).apply { parentFile!!.mkdirs(); writeText("studio-cover") }
        // A cover somebody put in the manga folder himself, before the app ever wrote there.
        File(downloads, "Stardust").mkdirs()
        File(downloads, "Stardust/cover.jpg").writeText("his own cover")
        val e = exporter()
        e.export(m, listOf(ch), null, ExportFormat.IMAGES)
        assertEquals("his own cover", File(downloads, "Stardust/cover.jpg").readText())
    }

    /**
     * The cover goes in with the folder: an export that makes the folder writes it, and an export that finds the folder
     * writes the chapters and leaves the cover alone, even when the Studio's own cover has changed since.
     */
    @Test fun theStudiosCoverIsExportedWithTheFolderAndAnExistingFolderKeepsIt() = runBlocking {
        val (m, ch) = manga(1)
        val cover = repo.files.cover(m).apply { parentFile!!.mkdirs(); writeText("studio-cover-1") }
        val e = exporter()
        e.export(m, listOf(ch), null, ExportFormat.IMAGES)
        assertEquals("studio-cover-1", File(downloads, "Stardust/cover.jpg").readText())
        cover.writeText("studio-cover-2")
        e.export(m, listOf(ch), null, ExportFormat.IMAGES)
        assertEquals(
            "a folder that was already there keeps the cover it has",
            "studio-cover-1", File(downloads, "Stardust/cover.jpg").readText(),
        )
    }

    @Test fun aFirstPageThatCannotBeDrawnLeavesNoCoverButTheExportSucceeds() = runBlocking {
        val (m, _) = manga(2)
        val later = repo.import(ImportTarget.NewChapter(m, Chapter(mangaId = 0, number = 13f)), pages(1, "b"))
        composer.failOn = "a1" // the manga's first page
        val e = exporter()
        e.export(m, listOf(later), null, ExportFormat.CBZ)
        assertEquals(ExportPhase.DONE, e.run.value!!.phase)
        assertFalse(File(downloads, "Stardust/cover.jpg").exists())
        assertTrue(File(downloads, "Stardust/ComicInfo.xml").isFile)
    }

    /**
     * Page files the app cannot show it wrote stop the export before anything is written. The app's own record of what
     * it wrote is the only proof it has: no manifest, and the folder is the user's.
     */
    @Test fun pageFilesTheAppDidNotWriteStopTheExportBeforeItWrites() = runBlocking {
        val (m, ch) = manga(2)
        val dir = File(downloads, "Stardust/Ch 012 - Bread").apply { mkdirs() }
        val mine = (1..5).map { "%03d.png".format(it) }
        mine.forEach { File(dir, it).writeText("mine") }
        val e = exporter()
        e.export(m, listOf(ch), null, ExportFormat.IMAGES)
        val run = e.run.value!!
        assertEquals(ExportPhase.BLOCKED, run.phase)
        assertEquals(listOf(ForeignFiles("Ch 012 - Bread", mine)), run.foreign)
        assertEquals("nothing was written", mine, dir.list()!!.sorted())
        assertEquals("mine", File(dir, "001.png").readText())
    }

    /**
     * A folder downloaded from Mihon carries a ComicInfo.xml too, so that file proves nothing: without the app's own
     * manifest, every page in it is the user's and the export stops.
     */
    @Test fun aFolderFromAnotherToolIsNotMistakenForTheAppsOwn() = runBlocking {
        val (m, ch) = manga(2)
        val dir = File(downloads, "Stardust/Ch 012 - Bread").apply { mkdirs() }
        val theirs = (1..3).map { "%03d.jpg".format(it) }
        theirs.forEach { File(dir, it).writeText("theirs") }
        File(dir, ExportNames.COMIC_INFO).writeText(ComicInfo.parse("<ComicInfo/>").copy(pageCount = 3).toXml())
        val e = exporter()
        e.export(m, listOf(ch), null, ExportFormat.IMAGES)
        assertEquals(ExportPhase.BLOCKED, e.run.value!!.phase)
        assertEquals(listOf(ForeignFiles("Ch 012 - Bread", theirs)), e.run.value!!.foreign)
        assertEquals(theirs + ExportNames.COMIC_INFO, dir.list()!!.sorted())
        assertEquals("theirs", File(dir, "001.jpg").readText())
    }

    /** The answer that loses nothing: a folder beside the files, which stay exactly as they were. */
    @Test fun theSubfolderAnswerWritesBesideTheFilesItFound() = runBlocking {
        val (m, ch) = manga(2)
        val dir = File(downloads, "Stardust/Ch 012 - Bread").apply { mkdirs() }
        val mine = (1..5).map { "%03d.png".format(it) }
        mine.forEach { File(dir, it).writeText("mine") }
        val e = exporter()
        e.export(m, listOf(ch), null, ExportFormat.IMAGES, foreign = ForeignChoice.SUBFOLDER)
        assertEquals(ExportPhase.DONE, e.run.value!!.phase)
        val beside = File(downloads, "Stardust/Ch 012 - Bread (2)")
        assertEquals(
            listOf(ExportNames.MANIFEST, "001.png", "002.png", ExportNames.COMIC_INFO),
            beside.list()!!.sorted(),
        )
        assertEquals("the files it found are untouched", mine, dir.list()!!.sorted())
        assertEquals("mine", File(dir, "005.png").readText())
    }

    /** The answer that takes the folder over: its pages are replaced, and the ones this export does not write go. */
    @Test fun theReplaceAnswerOverwritesAndClearsTheFolder() = runBlocking {
        val (m, ch) = manga(2)
        val dir = File(downloads, "Stardust/Ch 012 - Bread").apply { mkdirs() }
        (1..5).forEach { File(dir, "%03d.png".format(it)).writeText("mine") }
        File(dir, "notes.txt").writeText("mine")
        val e = exporter()
        e.export(m, listOf(ch), null, ExportFormat.IMAGES, foreign = ForeignChoice.REPLACE)
        assertEquals(ExportPhase.DONE, e.run.value!!.phase)
        assertEquals(
            listOf(ExportNames.MANIFEST, "001.png", "002.png", ExportNames.COMIC_INFO, "notes.txt"),
            dir.list()!!.sorted(),
        )
        assertEquals("page:a1:EN", File(dir, "001.png").readText())
        assertEquals("a file that is not a page is kept", "mine", File(dir, "notes.txt").readText())
    }

    /**
     * A folder the app wrote itself needs no answer: its manifest names the pages it wrote, so the ones past this
     * export's last go without asking.
     */
    @Test fun aFolderTheAppWroteItselfIsCleanedWithoutAsking() = runBlocking {
        val (m, ch) = manga(2)
        val e = exporter()
        e.export(m, listOf(ch), null, ExportFormat.IMAGES)
        assertEquals(ExportPhase.DONE, e.run.value!!.phase)
        val dir = File(downloads, "Stardust/Ch 012 - Bread")
        File(dir, "003.png").writeText("old")
        File(dir, ExportNames.MANIFEST).writeText(
            "{\"format\":\"panelglass-export\",\"version\":1,\"at\":1,\"files\":[\"001.png\",\"002.png\",\"003.png\",\"ComicInfo.xml\"]}",
        )
        e.export(m, listOf(ch), null, ExportFormat.IMAGES)
        assertEquals(ExportPhase.DONE, e.run.value!!.phase)
        assertEquals(emptyList<ForeignFiles>(), e.run.value!!.foreign)
        assertEquals(listOf(ExportNames.MANIFEST, "001.png", "002.png", ExportNames.COMIC_INFO), dir.list()!!.sorted())
        assertEquals("page:a1:EN", File(dir, "001.png").readText())
    }

}
