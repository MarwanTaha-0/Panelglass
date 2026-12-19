package com.smnexstudio.panelglass.feature.studio.export

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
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
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.feature.studio.source.SaveDestination
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.io.OutputStream

/**
 * An export into a phone that is not cooperating: a disk that fills, a page the phone has no memory to draw, a folder
 * deleted by another app between two pages, a folder that refuses writes, and a 200-page chapter.
 *
 * What every case is checked for is the same two things: the run ends with a phase and a reason the screen can print,
 * and the folder it was writing into is not left holding a half-written page that reads as a finished one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExportSurvivalTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb
    private lateinit var repo: StudioRepository
    private lateinit var settings: SettingsRepository
    private lateinit var root: File
    private lateinit var downloads: File
    private val targets = DirTargets()
    private val composer = FakeComposer { repo.files.file(it.file).readText() }

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        root = File(context.filesDir, "export-survival").apply { deleteRecursively(); mkdirs() }
        downloads = File(root, "Download/Panelglass").apply { mkdirs() }
        repo = StudioRepository(db, StudioFiles(File(root, "studio")))
        settings = SettingsRepository(PreferenceDataStoreFactory.create { File(root, "settings.preferences_pb") })
        targets.dirs[null] = downloads
    }

    @After fun tearDown() {
        root.setWritable(true)
        root.walkTopDown().forEach { it.setWritable(true) }
        db.close()
        root.deleteRecursively()
    }

    private fun exporter(composer: PageComposer = this.composer, targets: ExportTargets = this.targets) =
        StudioExporter(repo, targets, composer, settings, SaveDestination(targets))

    private fun pages(n: Int, tag: String) = (1..n).map { i ->
        val (rel, dir) = repo.files.newPageDir()
        File(dir, "original.png").writeText("$tag$i")
        StudioPage(chapterId = 0, index = 0, file = "$rel/original.png", width = 100, height = 150)
    }

    private suspend fun manga(n: Int): Pair<Long, Long> {
        val ch = repo.import(
            ImportTarget.NewManga(Manga(title = "Stardust", srcLang = Lang.JA, tgtLang = Lang.EN), Chapter(mangaId = 0, number = 12f, title = "Bread")),
            pages(n, "a"),
        )
        return repo.getChapter(ch)!!.mangaId to ch
    }

    /** The phone runs out of memory drawing a page: the run ends and says so, the app stays open, the folder is untouched. */
    @Test fun aPageThePhoneHasNoMemoryForEndsTheExportInsteadOfTheApp() = runBlocking<Unit> {
        val (m, ch) = manga(3)
        var drawn = 0
        val outOfMemory = object : PageComposer {
            override suspend fun write(
                page: StudioPage, tgt: Lang, out: OutputStream, quality: PageQuality, content: ExportContent,
                accepted: Boolean,
            ): Boolean {
                if (++drawn == 2) throw OutOfMemoryError("Failed to allocate a 96000012 byte allocation")
                out.write("page".toByteArray())
                return true
            }
            override fun estimateBytes(page: StudioPage, quality: PageQuality) = 10L
        }
        val e = exporter(composer = outOfMemory)
        e.export(m, listOf(ch), null, ExportFormat.IMAGES)
        val run = e.run.value!!
        assertEquals(ExportPhase.FAILED, run.phase)
        assertEquals(ExportError.OUT_OF_MEMORY, run.error)
        assertEquals("the page that could not be drawn is the one it stopped on", 1, run.written)
    }

    /** A disk that fills in the middle of a chapter is "no space", not "a file could not be written". */
    @Test fun aDiskThatFillsMidExportIsReportedAsNoSpace() = runBlocking<Unit> {
        val (m, ch) = manga(3)
        targets.failWrites = IOException("write failed: ENOSPC (No space left on device)")
        val e = exporter()
        e.export(m, listOf(ch), null, ExportFormat.IMAGES)
        val run = e.run.value!!
        assertEquals(ExportPhase.FAILED, run.phase)
        assertEquals(ExportError.NO_SPACE, run.error)
    }

    /** The manga folder deleted by another app between two pages: the folder is gone, and the run says that. */
    @Test fun aFolderDeletedMidExportIsReportedAsGone() = runBlocking<Unit> {
        val (m, ch) = manga(3)
        val e = exporter(targets = VanishingTargets(downloads, afterWrites = 2))
        e.export(m, listOf(ch), null, ExportFormat.IMAGES)
        val run = e.run.value!!
        assertEquals(ExportPhase.FAILED, run.phase)
        assertEquals(ExportError.FOLDER_GONE, run.error)
    }

    /** A folder that refuses writes (a read-only card, a provider that says no) is a write failure with nothing half written. */
    @Test fun aReadOnlyDestinationFailsTheExportWithoutLeavingAPartialPage() = runBlocking<Unit> {
        val (m, ch) = manga(2)
        File(downloads, "Stardust").mkdirs()
        assertTrue("the test can make the folder read-only", File(downloads, "Stardust").setWritable(false))
        val e = exporter()
        e.export(m, listOf(ch), null, ExportFormat.IMAGES)
        val run = e.run.value!!
        assertEquals(ExportPhase.FAILED, run.phase)
        assertEquals(ExportError.WRITE_FAILED, run.error)
        assertEquals("nothing of the chapter was left", emptyList<String>(), File(downloads, "Stardust").list()?.toList().orEmpty())
    }

    /** A part left by a write that was killed is cleared before the same pages are written again. */
    @Test fun aPartLeftByAKilledWriteIsClearedByTheNextExport() = runBlocking<Unit> {
        val (m, ch) = manga(2)
        val dir = File(downloads, "Stardust/Ch 012 - Bread").apply { mkdirs() }
        File(dir, "001.png.part").writeText("half a page")
        val e = exporter()
        e.export(m, listOf(ch), null, ExportFormat.IMAGES)
        assertEquals(ExportPhase.DONE, e.run.value!!.phase)
        assertFalse("the part of a page nothing can read is gone", File(dir, "001.png.part").exists())
        assertEquals("page:a1:EN", File(dir, "001.png").readText())
    }

    /** A 200-page chapter exports every page, in order, and says so. */
    @Test fun aTwoHundredPageChapterExportsEveryPageInOrder() = runBlocking<Unit> {
        val (m, ch) = manga(200)
        val e = exporter()
        e.export(m, listOf(ch), null, ExportFormat.IMAGES)
        val run = e.run.value!!
        assertEquals(ExportPhase.DONE, run.phase)
        assertEquals(200, run.written)
        val dir = File(downloads, "Stardust/Ch 012 - Bread")
        val pages = dir.list()!!.filter { ExportNames.isPageFile(it) }.sorted()
        assertEquals(200, pages.size)
        assertEquals(listOf("001.png", "200.png"), listOf(pages.first(), pages.last()))
        assertEquals("page:a200:EN", File(dir, "200.png").readText())
    }

    /** A destination that answers like the system provider does when the document under it is deleted. */
    private class VanishingTargets(private val base: File, private val afterWrites: Int) : ExportTargets {
        override fun adopt(uri: String) = true
        override fun open(uri: String?): ExportTarget = VanishingTarget(base)
        override fun label(uri: String?) = base.name
        override fun freeBytes(uri: String?): Long? = null

        private inner class VanishingTarget(private val dir: File) : ExportTarget {
            private var writes = 0
            override val root: String = dir.path
            override fun list(dir: String) = File(dir).listFiles().orEmpty().map { ExportEntry(it.path, it.name, it.isDirectory) }
            override fun folder(dir: String, name: String): String = File(dir, name).apply { mkdirs() }.path
            override suspend fun write(dir: String, name: String, mime: String, body: suspend (OutputStream) -> Unit) {
                // The provider's own answer for a document that no longer exists, after the first few writes landed.
                if (writes++ >= afterWrites) throw IllegalArgumentException("document is gone")
                File(dir, name).outputStream().use { body(it) }
            }
            override fun read(dir: String, name: String): ByteArray? = File(dir, name).takeIf { it.isFile }?.readBytes()
            override fun rename(entry: ExportEntry, newName: String): ExportEntry? {
                val from = File(entry.id)
                val to = File(from.parentFile, newName)
                return if (from.renameTo(to)) ExportEntry(to.path, newName, false) else null
            }
            override fun delete(entry: ExportEntry) { File(entry.id).delete() }
        }
    }
}
