package com.smnexstudio.panelglass.feature.studio.source

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.ImportTarget
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.data.studio.StudioFiles
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.SaveFailure
import com.smnexstudio.panelglass.core.model.SaveFormat
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.feature.studio.MemoryDataStore
import com.smnexstudio.panelglass.feature.studio.export.DirTargets
import com.smnexstudio.panelglass.feature.studio.export.FakeComposer
import com.smnexstudio.panelglass.feature.studio.export.ExportContent
import com.smnexstudio.panelglass.feature.studio.export.PageComposer
import com.smnexstudio.panelglass.feature.studio.export.PageQuality
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

/**
 * A finished chapter written back into the library: the folder it lands in, the archive it becomes instead, and the
 * three ways it does not get written, each said plainly rather than left as a half-written chapter.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChapterSaverTest {

    @get:Rule val tmp = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb
    private lateinit var repo: StudioRepository
    private lateinit var studioRoot: File
    private lateinit var mihon: File
    private val settings = SettingsRepository(MemoryDataStore())
    private val targets = DirTargets()

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        studioRoot = File(context.filesDir, "saver-test").apply { deleteRecursively(); mkdirs() }
        repo = StudioRepository(db, StudioFiles(File(studioRoot, "studio")))
        mihon = tmp.newFolder("Mihon")
        targets.dirs["content://mihon"] = mihon
    }

    @After fun tearDown() {
        db.close()
        studioRoot.deleteRecursively()
    }

    /**
     * A chapter of [n] pages, in a series titled M, with the save folder the user picked and, when [format] is given,
     * the shape. A null [format] leaves the stored setting alone, which is how a test reads the default the app ships.
     */
    private suspend fun chapter(n: Int, format: SaveFormat? = SaveFormat.FOLDER, folder: String? = "content://mihon"): Long {
        val pages = (1..n).map { i ->
            val (rel, dir) = repo.files.newPageDir()
            File(dir, "original.png").writeText("p$i")
            StudioPage(chapterId = 0, index = 0, file = "$rel/original.png", width = 100, height = 150)
        }
        settings.setStudioSaveTreeUri(folder)
        format?.let { settings.setStudioSaveFormat(it) }
        return repo.import(ImportTarget.NewManga(Manga(title = "M", srcLang = Lang.JA, tgtLang = Lang.EN), Chapter(mangaId = 0)), pages)
    }

    private fun saver(failOn: String? = null) = ChapterSaver(
        repo,
        settings,
        SaveDestination(targets),
        FakeComposer { page -> page.file.substringAfterLast('/') }.apply { this.failOn = failOn },
        MihonScan(FakeSourceTree()),
    )

    @Test
    fun aFinishedChapterLandsInItsSeriesFolder() = runBlocking<Unit> {
        val id = chapter(2)
        val saved = saver().save(id)
        assertTrue("$saved", saved is ChapterSave.Saved)
        assertEquals(2, (saved as ChapterSave.Saved).pages)
        val pages = File(mihon, "local/M").walkTopDown().filter { it.isFile && it.name.startsWith("00") }.toList()
        assertEquals("two pages written", 2, pages.size)
        assertTrue(File(mihon, "local/M/.nomedia").exists())
    }

    /**
     * A chapter whose source has its own ComicInfo: the written one is that file, not four fields rebuilt from the
     * database. Everything the source said survives, the language and the page count are added because a real Mihon
     * file carries neither, and the marker is there once.
     */
    @Test
    fun aSavedChapterCopiesItsSourcesComicInfoInsteadOfRebuildingIt() = runBlocking<Unit> {
        val id = chapter(2)
        val source = "<ComicInfo xmlns:ty=\"http://www.w3.org/2001/XMLSchema\"><Title>الفصل ١ - عنوان</Title>" +
            "<Series>M</Series><Number>1</Number><Summary>An English blurb.</Summary><Writer>Writer Name</Writer>" +
            "<Genre>Action, Drama</Genre><Web>https://example.invalid/1</Web>" +
            "<ty:PublishingStatusTachiyomi>Ongoing</ty:PublishingStatusTachiyomi></ComicInfo>"
        val tree = FakeSourceTree().folder("local/M/Ch001").text("local/M/Ch001/ComicInfo.xml", source)
        val saver = ChapterSaver(
            repo, settings, SaveDestination(targets), FakeComposer { page -> page.file.substringAfterLast('/') }, MihonScan(tree),
        )
        val saved = saver.save(id, sourceChapter = "content://mihon/local/M/Ch001")
        assertTrue("$saved", saved is ChapterSave.Saved)
        val written = File(mihon, "local/M").walkTopDown()
            .first { it.isFile && it.name == "ComicInfo.xml" && it.parentFile.name.startsWith("Ch") }.readText()
        for (said in listOf(
            "<Title>الفصل ١ - عنوان</Title>", "<Writer>Writer Name</Writer>", "<Genre>Action, Drama</Genre>",
            "<Web>https://example.invalid/1</Web>", "<ty:PublishingStatusTachiyomi>Ongoing</ty:PublishingStatusTachiyomi>",
        )) assertTrue("$said is missing from the written file:\n$written\nreads=${tree.read}", said in written)
        assertTrue("the target language is added", "<LanguageISO>en</LanguageISO>" in written)
        assertTrue("the real page count is added", "<PageCount>2</PageCount>" in written)
        assertEquals("the marker is there once", 1, Regex("<pg:Panelglass").findAll(written).count())
    }

    /**
     * The description is translated once per series and reused: a chapter file the app wrote earlier, carrying a
     * Summary in the target language, is what the next chapter's file gets. No engine is involved in the save at all.
     */
    @Test
    fun aTranslatedSummaryInTheAppOwnOutputIsReusedForTheNextChapter() = runBlocking<Unit> {
        val id = chapter(2)
        // What an earlier save of this series left behind: an app-written chapter folder with a translated Summary.
        val earlier = File(mihon, "local/M/Ch 000").apply { mkdirs() }
        File(earlier, "ComicInfo.xml").writeText(
            "<ComicInfo><Series>M</Series><Summary>A translated blurb.</Summary>" +
                "<pg:Panelglass xmlns:pg=\"${ComicInfoXml.MARKER_NS}\">translated-by-panelglass</pg:Panelglass></ComicInfo>",
        )
        val source = "<ComicInfo><Series>M</Series><Summary>An English blurb.</Summary></ComicInfo>"
        val tree = FakeSourceTree().folder("local/M/Ch001").text("local/M/Ch001/ComicInfo.xml", source)
        val saver = ChapterSaver(
            repo, settings, SaveDestination(targets), FakeComposer { page -> page.file.substringAfterLast('/') }, MihonScan(tree),
        )
        val saved = saver.save(id, sourceChapter = "content://mihon/local/M/Ch001")
        assertTrue("$saved", saved is ChapterSave.Saved)
        val written = File(mihon, "local/M").walkTopDown()
            .first { it.isFile && it.name == "ComicInfo.xml" && it.parentFile.name.startsWith("Ch") && it.parentFile.name != "Ch 000" }
            .readText()
        assertTrue("the reused Summary is in the chapter file:\n$written", "<Summary>A translated blurb.</Summary>" in written)
        assertFalse("the source's own Summary is not", "<Summary>An English blurb.</Summary>" in written)
        assertFalse("and nothing extra is added to say so", "pg:SummaryLang" in written)
    }

    /**
     * A series whose pages are already in the language it is being translated into: the source's description is the
     * right one, and the save neither asks for a translation nor replaces it with a reuse from elsewhere.
     */
    /**
     * A cancelled description call stops the save; it is not a failure the save swallows.
     *
     * The call was wrapped in `runCatching`, which catches everything - cancellation included. A batch cancelled while
     * the description was being translated went on into the save after the user had stopped it, writing a chapter he
     * had already cancelled. The description itself is best-effort: a failure there only means the save builds it
     * itself, and that stays quiet.
     */
    @Test
    fun aCancelledDescriptionCallStopsTheSave() = runBlocking<Unit> {
        val saver = ChapterSaver(
            repo, settings, SaveDestination(targets), FakeComposer { page -> page.file.substringAfterLast('/') },
            MihonScan(FakeSourceTree()),
            SummarySource { _, _, _ -> throw kotlinx.coroutines.CancellationException("the batch was cancelled") },
        )
        val thrown = runCatching { saver.prepareSummary(1L, null, "M") }
        assertTrue("a cancel carries on rather than being swallowed", thrown.exceptionOrNull() is kotlinx.coroutines.CancellationException)
    }

    /** A description call that fails for any other reason is quiet: the save builds the description itself. */
    @Test
    fun aFailedDescriptionCallIsQuiet() = runBlocking<Unit> {
        val saver = ChapterSaver(
            repo, settings, SaveDestination(targets), FakeComposer { page -> page.file.substringAfterLast('/') },
            MihonScan(FakeSourceTree()),
            SummarySource { _, _, _ -> throw IllegalStateException("the engine said no") },
        )
        saver.prepareSummary(1L, null, "M")
    }

    @Test
    fun aSeriesAlreadyInItsTargetLanguageKeepsItsOwnDescription() = runBlocking<Unit> {
        val id = chapter(2)
        repo.getChapter(id)?.let { repo.updateChapter(it.copy(language = Lang.JA)) }
        val source = "<ComicInfo><Series>M</Series><Summary>日本語のあらすじ。</Summary></ComicInfo>"
        val tree = FakeSourceTree().folder("local/M/Ch001").text("local/M/Ch001/ComicInfo.xml", source)
        val saver = ChapterSaver(
            repo, settings, SaveDestination(targets), FakeComposer { page -> page.file.substringAfterLast('/') }, MihonScan(tree),
        )
        val saved = saver.save(id, sourceChapter = "content://mihon/local/M/Ch001")
        assertTrue("$saved", saved is ChapterSave.Saved)
        val written = File(mihon, "local/M").walkTopDown()
            .first { it.isFile && it.name == "ComicInfo.xml" && it.parentFile.name.startsWith("Ch") }.readText()
        assertTrue("the source's own description is kept:\n$written", "<Summary>日本語のあらすじ。</Summary>" in written)
    }

    @Test
    fun theArchiveShapeWritesOneFileBesideTheSeries() = runBlocking<Unit> {
        val id = chapter(2, format = SaveFormat.CBZ)
        val saved = saver().save(id)
        assertTrue("$saved", saved is ChapterSave.Saved)
        val archives = File(mihon, "local/M").listFiles().orEmpty().filter { it.name.endsWith(".cbz") }
        assertEquals(1, archives.size)
        assertTrue("an archive holds both pages", archives[0].length() > 0)
    }

    @Test
    fun aPhoneThatNeverChoseWritesOneArchive() = runBlocking<Unit> {
        // The default the app ships with, before anyone opens Settings: CBZ, not a folder of images.
        assertEquals(SaveFormat.CBZ, settings.current().studioSaveFormat)
        val id = chapter(2, format = null)
        val saved = saver().save(id)
        assertTrue("$saved", saved is ChapterSave.Saved)
        val series = File(mihon, "local/M")
        assertEquals("one archive, no page folders", 1, series.listFiles().orEmpty().count { it.name.endsWith(".cbz") })
        assertTrue("the pages are inside the archive, not beside it", series.walkTopDown().none { it.isFile && it.name.startsWith("00") })
    }

    @Test
    fun changingTheSettingChangesTheShapeOfTheNextChapter() = runBlocking<Unit> {
        // The Settings row, with no new saver built around it: the writer reads the stored shape at each save, so the
        // very next chapter is written the other way.
        val asFolder = chapter(2, format = SaveFormat.FOLDER)
        assertTrue("$asFolder", saver().save(asFolder) is ChapterSave.Saved)
        assertEquals(0, File(mihon, "local/M").listFiles().orEmpty().count { it.name.endsWith(".cbz") })

        settings.setStudioSaveFormat(SaveFormat.CBZ)
        val asArchive = chapter(2, format = null)
        assertTrue("$asArchive", saver().save(asArchive) is ChapterSave.Saved)
        assertEquals(1, File(mihon, "local/M").listFiles().orEmpty().count { it.name.endsWith(".cbz") })
    }

    @Test
    fun aBatchWithNoSaveFolderWritesNothingAndSaysSo() = runBlocking<Unit> {
        val id = chapter(2, folder = null)
        assertEquals(ChapterSave.NotChosen, saver().save(id))
        assertFalse(File(mihon, "local").exists())
    }

    @Test
    fun aSaveFolderWhoseGrantIsGoneIsReportedRatherThanWrittenTo() = runBlocking<Unit> {
        val id = chapter(2)
        targets.dirs.remove("content://mihon")
        assertEquals(ChapterSave.FolderGone, saver().save(id))
    }

    @Test
    fun aPageThatCannotBeDrawnLeavesNothingBehind() = runBlocking<Unit> {
        val id = chapter(2)
        val failed = saver(failOn = "original.png").save(id)
        assertTrue("$failed", failed is ChapterSave.Failed)
        val left = File(mihon, "local/M").walkTopDown().filter { it.isFile }.toList()
        assertEquals("a half-written chapter is taken back", emptyList<File>(), left)
    }

    /**
     * The cancel Marwan asked for: a save that is stopped while it is writing stops, and the chapter it was writing is
     * taken back rather than left half on disk. The composer is held on the first page, so the cancel lands with the
     * series folder, the marker and a page's file already written.
     */
    @Test
    fun aCancelWhileAChapterIsBeingWrittenLeavesNothingBehind() = runBlocking<Unit> {
        val id = chapter(2)
        val writing = CompletableDeferred<Unit>()
        val hold = CompletableDeferred<Unit>()
        val composer = object : PageComposer {
            override suspend fun write(
                page: StudioPage, tgt: Lang, out: java.io.OutputStream, quality: PageQuality, content: ExportContent,
                accepted: Boolean,
            ): Boolean {
                writing.complete(Unit)
                hold.await()
                out.write("page".toByteArray())
                return true
            }
            override fun estimateBytes(page: StudioPage, quality: PageQuality): Long = 10L
        }
        val saver = ChapterSaver(repo, settings, SaveDestination(targets), composer, MihonScan(FakeSourceTree()))
        val job = launch(Dispatchers.IO) { saver.save(id) }
        // Bounded: a save that never reaches the composer fails the test rather than hanging the run.
        withTimeout(10_000) { writing.await() }
        job.cancelAndJoin()
        val left = File(mihon, "local").walkTopDown().filter { it.isFile }.toList()
        assertEquals("a cancelled save leaves no file behind", emptyList<File>(), left)
    }
    /**
     * The phone fills up while a chapter is being written into the library. The row that comes out of it has to say
     * "space" rather than "try again": the writer wraps the platform's own exception, and a full disk is the one write
     * failure whose fix is a different folder, so the row offers the folder picker instead of a loop.
     */
    @Test
    fun aFullDiskDuringASaveIsReportedAsNoSpace() = runBlocking<Unit> {
        val id = chapter(2)
        targets.failWrites = IOException("write failed: ENOSPC (No space left on device)")
        val failed = saver().save(id)
        assertTrue("$failed", failed is ChapterSave.Failed)
        assertEquals(SaveFailure.NO_SPACE, (failed as ChapterSave.Failed).failure)
        assertEquals(
            "and the chapter it was writing was taken back",
            emptyList<File>(),
            File(mihon, "local").walkTopDown().filter { it.isFile }.toList(),
        )
    }
}
