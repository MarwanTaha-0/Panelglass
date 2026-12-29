package com.smnexstudio.panelglass.core.data.repo

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.studio.StudioFiles
import com.smnexstudio.panelglass.core.model.GlossaryEntry
import com.smnexstudio.panelglass.core.model.SeriesLine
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
 * What a glossary build reads off a series: the opening chapter and the newest lines, and nothing in the middle.
 *
 * The build used to read the oldest lines, which meant a series that filed more than one call's worth of them was asked
 * about its first chapters for ever: a character who first appeared in chapter five never entered the glossary, however
 * often she came back. Every line here is invented.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GlossaryLinesTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val opened = mutableListOf<PanelglassDb>()
    private val root = File(context.cacheDir, "studio-lines-test").apply { mkdirs() }

    private lateinit var db: PanelglassDb

    private fun repo(): StudioRepository {
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        opened += db
        return StudioRepository(db, StudioFiles(root))
    }

    @Before fun clean() {
        root.deleteRecursively()
    }

    @After fun tearDown() = opened.forEach { it.close() }

    /** [chapters] chapters of [perChapter] lines each, filed in reading order. */
    private suspend fun file(repo: StudioRepository, chapters: Int, perChapter: Int) {
        val lines = ArrayList<SeriesLine>()
        var at = 0L
        for (chapter in 1..chapters) {
            for (i in 1..perChapter) {
                at++
                lines += SeriesLine(seriesKey = GlossaryEntry.studioKey(7), chapterId = chapter.toLong(), source = "line-$at", target = "سطر-$at", at = at)
            }
        }
        db.seriesLines().insertAll(lines)
    }

    @Test fun theOpeningChapterAndTheNewestLinesAreRead() = runBlocking<Unit> {
        val repo = repo()
        file(repo, chapters = 5, perChapter = 20)

        val read = repo.glossaryLines(7L, limit = 40).map { it.source }

        assertEquals(40, read.size)
        // A quarter of the room to the chapter that introduces the cast, the rest to what the series says now.
        assertTrue("the opening chapter is missing from what the build reads", read.containsAll((1..10).map { "line-$it" }))
        assertTrue("the newest lines are missing from what the build reads", read.contains("line-100"))
        assertFalse("a line from the middle of the series took room from the newest ones", read.contains("line-50"))
        // The line a character first said in the last chapter is read, which is the whole point of the change.
        assertTrue(read.contains("line-81"))
    }

    @Test fun aSeriesThatFitsTheLimitIsReadOnce() = runBlocking<Unit> {
        val repo = repo()
        file(repo, chapters = 2, perChapter = 5)

        val read = repo.glossaryLines(7L, limit = 40).map { it.source }

        assertEquals((1..10).map { "line-$it" }, read)
        assertEquals("a line was read twice", read.distinct().size, read.size)
    }
}
