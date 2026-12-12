package com.smnexstudio.panelglass.feature.studio.source

import android.net.Uri
import com.smnexstudio.panelglass.feature.studio.export.ExportEntry
import com.smnexstudio.panelglass.feature.studio.export.ExportTarget
import com.smnexstudio.panelglass.feature.studio.export.ExportTargets
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.io.OutputStream

/**
 * Writing a chapter back into Mihon's library on a phone that runs out of room, loses a folder to another app, or is
 * handed a folder it cannot write in.
 *
 * The promise every case checks is the one the writer makes: a chapter that fails is taken back whole, and the reason
 * survives to the caller with the platform's own exception still attached to it, because that is what tells "free some
 * space" apart from "try again".
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LocalSaveSurvivalTest {

    @get:Rule val tmp = TemporaryFolder()

    private lateinit var root: File
    private val targets = FailingTargets()

    private fun save(): LocalSave {
        root = tmp.newFolder("Mihon")
        targets.base = root
        return LocalSave(targets.open(null)!!)
    }

    private fun chapter(number: Float?, name: String) =
        SourceChapter(name, Uri.EMPTY, ChapterFormat.FOLDER, number, name, 2, 10L, null)

    private fun body(index: Int, out: OutputStream) = out.write("page$index".toByteArray())

    private fun filesUnder(dir: File): List<File> =
        if (!dir.exists()) emptyList() else dir.walkTopDown().filter { it.isFile }.toList()

    /** A disk that fills while the pages are being written takes back the series folder it made, and keeps the cause. */
    @Test
    fun aDiskThatFillsMidChapterLeavesNothingBehind() = runBlocking<Unit> {
        val save = save()
        // The chapter's marker and the series' .nomedia land; the first page is where the disk fills.
        targets.failWriteAt = 3
        targets.failWith = IOException("write failed: ENOSPC (No space left on device)")
        val failed = try {
            save.chapter("Solo Leveling", chapter(1f, "Chapter 1"), listOf("001.png", "002.png")) { i, out -> body(i, out) }
            null
        } catch (e: LocalSave.SaveFailed) {
            e
        }
        assertNotNull("the save failed", failed)
        assertEquals(LocalSave.SaveFailed.Reason.WRITE_FAILED, failed!!.reason)
        assertTrue("the platform's own exception is still attached, which is how a full disk is recognised", failed.cause is IOException)
        assertTrue("a failed save takes back the series folder it made", !File(root, "local/Solo Leveling").exists())
        assertEquals(emptyList<File>(), filesUnder(File(root, "local")))
    }

    /** The series folder deleted by another app between two chapters is made again, and the second chapter still lands. */
    @Test
    fun aSeriesFolderDeletedBetweenChaptersIsCreatedAgain() = runBlocking<Unit> {
        val save = save()
        save.chapter("Solo Leveling", chapter(1f, "Chapter 1"), listOf("001.png")) { i, out -> body(i, out) }
        val series = File(root, "local/Solo Leveling")
        assertTrue(series.isDirectory)
        // The user, or another app, deletes the whole folder while the batch is between chapters.
        series.deleteRecursively()
        save.chapter("Solo Leveling", chapter(2f, "Chapter 2"), listOf("001.png")) { i, out -> body(i, out) }
        assertTrue("the second chapter was written into a folder made again", File(series, "Chapter 2/001.png").isFile)
    }

    /** A series folder that refuses writes is a write failure, and the chapter before it is left exactly as it was. */
    @Test
    fun aReadOnlySeriesFolderIsAWriteFailureAndKeepsTheChapterThatWasThere() = runBlocking<Unit> {
        val save = save()
        save.chapter("Solo Leveling", chapter(1f, "Chapter 1"), listOf("001.png")) { i, out -> body(i, out) }
        val series = File(root, "local/Solo Leveling")
        val before = filesUnder(series).map { it.relativeTo(series).path }.sorted()
        assertTrue(series.setWritable(false))
        val failed = try {
            save.chapter("Solo Leveling", chapter(2f, "Chapter 2"), listOf("001.png")) { i, out -> body(i, out) }
            null
        } catch (e: LocalSave.SaveFailed) {
            e
        } finally {
            series.setWritable(true)
        }
        assertNotNull("a read-only folder cannot be written into", failed)
        assertEquals(LocalSave.SaveFailed.Reason.WRITE_FAILED, failed!!.reason)
        assertEquals("and the chapter that was there is untouched", before, filesUnder(series).map { it.relativeTo(series).path }.sorted())
    }

    /** A local folder that cannot even be listed is "no local folder", which the row answers with the folder picker. */
    @Test
    fun aLocalFolderThatCannotBeListedIsReportedAsNoLocal() = runBlocking<Unit> {
        val save = save()
        targets.failList = true
        val failed = try {
            save.chapter("Solo Leveling", chapter(1f, "Chapter 1"), listOf("001.png")) { i, out -> body(i, out) }
            null
        } catch (e: LocalSave.SaveFailed) {
            e
        }
        assertNotNull(failed)
        assertEquals(LocalSave.SaveFailed.Reason.NO_LOCAL, failed!!.reason)
        assertEquals("nothing was written into it while looking", emptyList<String>(), File(root, "local").list()?.toList().orEmpty())
    }

    /**
     * A destination on a plain directory that can be told to fail: the [writeAt]-th write throws, and a listing can be
     * refused. Everything else behaves like the phone's own storage provider.
     */
    private class FailingTargets : ExportTargets {
        lateinit var base: File
        var failWriteAt = Int.MAX_VALUE
        var failWith: IOException = IOException("write failed")
        var failList = false
        private var writes = 0

        override fun adopt(uri: String) = true
        override fun open(uri: String?): ExportTarget = Target(base)
        override fun label(uri: String?) = base.name
        override fun freeBytes(uri: String?): Long? = null

        private inner class Target(private val dir: File) : ExportTarget {
            override val root: String = dir.path

            override fun list(dir: String): List<ExportEntry> {
                if (failList) throw IOException("the folder cannot be listed")
                return File(dir).listFiles().orEmpty().map { ExportEntry(it.path, it.name, it.isDirectory) }
            }

            override fun folder(dir: String, name: String): String = File(dir, name).apply { mkdirs() }.path

            override suspend fun write(dir: String, name: String, mime: String, body: suspend (OutputStream) -> Unit) {
                if (++writes >= failWriteAt) throw failWith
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
