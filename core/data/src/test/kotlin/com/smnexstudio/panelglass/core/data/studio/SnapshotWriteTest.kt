package com.smnexstudio.panelglass.core.data.studio

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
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

/**
 * The rows a trash entry holds, written where a full card can fail in the middle of the write.
 *
 * The rows are the only description of what the entry holds. Written straight over the old file, a write that failed
 * left them truncated or empty: the files were all there and nothing could ever put them back, and no one was told.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SnapshotWriteTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var root: File
    private lateinit var files: StudioFiles
    private lateinit var trash: StudioTrash

    @Before fun setUp() {
        root = File(context.filesDir, "studio-snapshot-test").apply { deleteRecursively() }
        files = StudioFiles(root)
        trash = StudioTrash(files)
    }

    @After fun tearDown() {
        files.trashDir("abc").setWritable(true)
        root.deleteRecursively()
    }

    private fun snapshot(title: String) = TrashSnapshot(
        manga = Manga(title = title, srcLang = Lang.JA, tgtLang = Lang.EN),
        chapters = listOf(TrashedChapter(Chapter(mangaId = 0, number = 1f), emptyList())),
    )

    @Test fun theRowsLandedWhenTheWriteSaysSo() {
        assertTrue(trash.writeSnapshot("abc", snapshot("first")))
        assertEquals("first", trash.readSnapshot("abc")!!.manga!!.title)
    }

    @Test fun aWriteThatCannotLandsLeavesTheRowsItFound() {
        assertTrue(trash.writeSnapshot("abc", snapshot("first")))
        val dir = files.trashDir("abc")
        assertTrue("the test needs a directory it cannot write", dir.setWritable(false))

        assertFalse("a write that could not land must not report success", trash.writeSnapshot("abc", snapshot("second")))

        dir.setWritable(true)
        assertEquals("the rows of the entry were destroyed by a failed write", "first", trash.readSnapshot("abc")!!.manga!!.title)
    }
}
