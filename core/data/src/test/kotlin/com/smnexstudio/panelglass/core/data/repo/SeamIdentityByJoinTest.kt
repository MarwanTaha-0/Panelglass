package com.smnexstudio.panelglass.core.data.repo

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.studio.SeamLayer
import com.smnexstudio.panelglass.core.data.studio.StudioFiles
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.StudioPage
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * A unit's identity is its join, and that has to hold where the row is written, not only where it is read.
 *
 * The row is filed under an id that carries the box, and an ordinary re-read moves that box by a few pixels. Recording a
 * failure or saving a line by id alone then wrote a second row for one join: the old row kept its failure (or his
 * answer) and the new one said the opposite, so a chapter counted a join with no line that had one, and the export
 * refused it. Both writes look the row up by overlap now, the same rule the reader's lookups use.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SeamIdentityByJoinTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val root = File(context.cacheDir, "seam-identity-test")
    private lateinit var db: PanelglassDb
    private lateinit var repo: StudioRepository

    @Before fun setUp() {
        root.deleteRecursively()
        root.mkdirs()
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        repo = StudioRepository(db, StudioFiles(root))
    }

    @After fun tearDown() = db.close()

    /** Two pages of one chapter, with a directory each so a unit could be written beside them. */
    private suspend fun twoPages(): Pair<StudioPage, StudioPage> {
        val made = (1..2).map { i ->
            val (rel, dir) = repo.files.newPageDir()
            File(dir, "original.png").writeText("page-$i")
            StudioPage(chapterId = 0, index = i - 1, file = "$rel/original.png", width = 100, height = 150)
        }
        val manga = Manga(title = "Seam", srcLang = Lang.JA, tgtLang = Lang.EN)
        val chapterId = repo.import(ImportTarget.NewManga(manga, Chapter(mangaId = 0, number = 1f)), made)
        val pages = repo.pageList(chapterId)
        return pages[0] to pages[1]
    }

    private fun layer(id: String, box: List<Int>) = SeamLayer(
        id = id, box = box, bandWidth = 100, bandRows = 20, seamRow = 10, abovePageHeight = 150,
        source = "ごめん", target = "sorry", tgt = Lang.EN.code,
    )

    /** The same join read two pixels over is one row, not two: the chapter counts one join, not a pair of them. */
    @Test fun aFailureAtAMovedBoxIsTheSameUnit() = runBlocking<Unit> {
        val (host, below) = twoPages()
        repo.recordSeamFailure(
            host, below, unitId = "seam:${host.id}:10,10,50x30", reason = "no line",
            sourceText = "ごめん", box = IntRect(10, 10, 60, 40),
            bandWidth = 100, bandRows = 20, seamRow = 10, abovePageHeight = 150,
        )
        assertEquals("the unit is unfinished", 1, repo.unfinishedSeams(host.chapterId))

        // The run that follows reads the same join with its box two pixels over.
        repo.recordSeamFailure(
            host, below, unitId = "seam:${host.id}:12,12,52x32", reason = "no line",
            sourceText = "ごめん", box = IntRect(12, 12, 62, 42),
            bandWidth = 100, bandRows = 20, seamRow = 10, abovePageHeight = 150,
        )

        val rows = repo.seamRows(host.id)
        assertEquals("one row for one join, whatever box it was read at: ${rows.map { it.unitId }}", 1, rows.size)
        assertEquals("and the chapter still counts one join with no line", 1, repo.unfinishedSeams(host.chapterId))
        assertEquals("the second reply is the second attempt, not a second unit", 2, rows.single().attempts)
    }

    /** A line saved at the moved box closes that same row, and his answer on it is still his. */
    @Test fun aLineSavedAtAMovedBoxClosesTheRowAndKeepsHisAnswer() = runBlocking<Unit> {
        val (host, below) = twoPages()
        repo.recordSeamFailure(
            host, below, unitId = "seam:${host.id}:10,10,50x30", reason = "no line",
            sourceText = "ごめん", box = IntRect(10, 10, 60, 40),
            bandWidth = 100, bandRows = 20, seamRow = 10, abovePageHeight = 150,
        )
        repo.acceptSeam(repo.seamRows(host.id).single().id)
        assertEquals("he answered, so the chapter is clear", 0, repo.unfinishedSeams(host.chapterId))

        // The line comes back on a later run, filed under the box that moved.
        repo.saveSeam(host, below, layer("seam:${host.id}:12,12,52x32", listOf(12, 12, 62, 42)))

        val rows = repo.seamRows(host.id)
        assertEquals("the line is written on the join's own row, not beside it: ${rows.map { it.unitId }}", 1, rows.size)
        assertTrue("and his acceptance stands, because a line is not his answer changing", rows.single().accepted)
        assertEquals("nothing is left to answer on the chapter", 0, repo.unfinishedSeams(host.chapterId))
        assertTrue("so the chapter can be written", repo.chapterIsClear(host.chapterId))
    }
}
