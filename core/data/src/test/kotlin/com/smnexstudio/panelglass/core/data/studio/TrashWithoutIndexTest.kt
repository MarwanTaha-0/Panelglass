package com.smnexstudio.panelglass.core.data.studio

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.model.Manga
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

/**
 * A trash whose index file is not there while its entries are.
 *
 * That is what a delete leaves behind when the index write fails - a full card is exactly when it does - and what a
 * delete interrupted between its entry directory and its index line leaves behind too. Reading it as an empty trash
 * made every entry directory look unclaimed, and the sweep deleted all of them: one missing file, the whole trash gone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TrashWithoutIndexTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb
    private lateinit var root: File
    private lateinit var files: StudioFiles
    private lateinit var repo: StudioRepository

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        root = File(context.filesDir, "studio-no-index-test").apply { deleteRecursively() }
        files = StudioFiles(root)
        repo = StudioRepository(db, files)
    }

    @After fun tearDown() {
        db.close()
        root.deleteRecursively()
    }

    /** An entry as a delete writes it: its own directory with the rows and the art, and no index line naming it. */
    private fun orphanedEntry(id: String): File {
        val dir = files.trashDir(id)
        File(dir, "pages/p1").mkdirs()
        File(dir, "pages/p1/original.png").writeText("art")
        StudioTrash(files).writeSnapshot(id, TrashSnapshot(manga = Manga(title = "A")))
        return dir
    }

    /**
     * No index file at all is healed, not refused.
     *
     * The directories are the only copy of those pages, and their own rows say what they are, so the sweep puts them
     * back into an index instead of leaving a trash that refuses every sweep, every empty and every delete for good.
     * A file that is there and unreadable is still a refusal, which [StudioTrashTest] pins.
     */
    @Test fun aTrashWithoutAnIndexHealsInsteadOfBeingDestroyed() = runBlocking {
        val dir = orphanedEntry("abc")
        assertFalse("the test needs no index file", File(files.trashRoot(), StudioTrash.INDEX).exists())

        // Old enough for a sweep to judge it: the grace period is the sweep's own rule, not a licence to leave the
        // entry unclaimed, and the entry is healed whatever its age because its rows are complete.
        val sweep = repo.sweepTrash(now = System.currentTimeMillis() + 2 * StudioTrash.GRACE_MS)

        assertFalse("a trash that can be healed is not an unreadable one", sweep.unreadable)
        assertTrue("the entry's files are still there", File(dir, "pages/p1/original.png").exists())
        assertTrue("the entry's rows are still there", File(dir, StudioTrash.ROWS).exists())
        val index = File(files.trashRoot(), StudioTrash.INDEX)
        assertTrue("the entry is named again", index.isFile)
        assertTrue("and the index names it", index.readText().contains("abc"))
        assertEquals("and the trash lists it", listOf("abc"), repo.trashEntries.value.map { it.id })
    }

    @Test fun aTrashThatIsReallyEmptyStillSweeps() = runBlocking {
        files.trashRoot().mkdirs()

        val sweep = repo.sweepTrash()

        assertFalse("an empty trash is not an unreadable one", sweep.unreadable)
    }
}
