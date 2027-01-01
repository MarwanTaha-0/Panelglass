package com.smnexstudio.panelglass.feature.studio

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.ImportTarget
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.data.studio.SeamLayer
import com.smnexstudio.panelglass.core.data.studio.SeamLayers
import com.smnexstudio.panelglass.core.data.studio.StudioFiles
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.StudioPage
import java.io.File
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

/**
 * What the unit's screen is handed when it opens.
 *
 * The screen used to look the unit up by its id alone, so a row pruned by a re-read came back empty and the whole screen
 * was one line saying the unit was not found. The pair he pressed is what it is handed now, and it is shown whether the
 * row is still there or not.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SeamReviewStateTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb
    private lateinit var repo: StudioRepository
    private lateinit var root: File

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        root = File(context.filesDir, "seam-review-state-test").apply { deleteRecursively(); mkdirs() }
        repo = StudioRepository(db, StudioFiles(File(root, "studio")), SettingsRepository(MemoryDataStore()))
    }

    @After fun tearDown() {
        db.close()
        root.deleteRecursively()
    }

    /** One chapter of two pages with a unit between them, and the ids to open it with. */
    private suspend fun chapterWithAUnit(): Triple<Long, StudioPage, StudioPage> {
        val pages = (0 until 2).map { n ->
            val (rel, dir) = repo.files.newPageDir()
            File(dir, "original.png").writeText("p$n")
            StudioPage(chapterId = 0, index = n, file = "$rel/original.png", width = 100, height = 150)
        }
        val chapterId = repo.import(
            ImportTarget.NewManga(Manga(title = "Stardust", srcLang = Lang.JA, tgtLang = Lang.EN), Chapter(mangaId = 0, number = 1f)),
            pages,
        )
        val (host, below) = repo.pageList(chapterId)
        repo.recordSeamFailure(
            host, below, "seam:test", "seam:test", "ごめん", IntRect(0, 0, 10, 10),
            bandWidth = 100, bandRows = 20, seamRow = 10, abovePageHeight = 150,
        )
        return Triple(chapterId, host, below)
    }

    /** The row is there: the screen is handed it, and nothing says anything changed. */
    @Test fun aUnitThatIsStillThereOpensAsItself() = runBlocking {
        val (chapterId, host, below) = chapterWithAUnit()

        val review = seamReviewOf(repo, chapterId, host.id, below.id, "seam:test")

        assertFalse("nothing changed", review.changed)
        assertEquals("the row the list pressed", "seam:test", review.unit?.unitId)
        assertEquals("and the page above it", host.id, review.above?.id)
        assertEquals("and the page below it", below.id, review.below?.id)
        assertTrue("the screen has what it draws", review.loaded)
    }

    /**
     * The row was pruned before the press: the screen still names the pair, and says the unit changed.
     *
     * This is the case that used to open on "not found": the row is gone, so a lookup by the id alone found nothing. The
     * two pages are still in the chapter, and they are what the screen is handed.
     */
    @Test fun aUnitWhoseRowWasPrunedOpensOnThePairAndTheLine() = runBlocking {
        val (chapterId, host, below) = chapterWithAUnit()
        // The prune a re-read does: the row and the layer beside the pages go, and the pages stay where they were.
        repo.forgetSeamUnit(host.id, below.id, "seam:test")

        val review = seamReviewOf(repo, chapterId, host.id, below.id, "seam:test")

        assertTrue("the screen says the unit changed", review.changed)
        assertNull("there is no row left to answer", review.unit)
        assertEquals("the page he pressed is still named", host.id, review.above?.id)
        assertEquals("and so is the page below it", below.id, review.below?.id)
        assertTrue("so the screen has something to draw", review.loaded)
        // The prune takes the layer with the row, so the line is gone as well: the screen draws the sentence and the pair
        // and no line at all, rather than an empty one.
        assertTrue("and the line went with the layer", review.source.isEmpty())
    }

    /**
     * A row whose host page is in another chapter is not this screen's unit.
     *
     * The screen is opened for one chapter, and the row it is handed is the one the list drew: a page that moved to
     * another chapter is not that unit any more, so the screen says the unit changed instead of showing a row from a
     * chapter he is not looking at.
     */
    @Test fun aRowFromAnotherChapterIsNotThisScreensUnit() = runBlocking {
        val (chapterId, host, below) = chapterWithAUnit()
        // A line beside the page, which is what the screen would show if it trusted the file rather than the row.
        SeamLayers(repo.files).write(
            host.file,
            SeamLayer(
                id = "seam:test", box = listOf(0, 0, 10, 10), bandWidth = 100, bandRows = 20, seamRow = 10,
                abovePageHeight = 150, source = "ごめん", target = "sorry", tgt = Lang.EN.code,
            ),
        )

        val review = seamReviewOf(repo, chapterId = chapterId + 1, host.id, below.id, "seam:test")

        assertTrue("the row is not this chapter's", review.changed)
        assertNull("so there is nothing to answer", review.unit)
        assertTrue("and the file's line is not shown as this unit's", review.source.isEmpty())
        assertTrue("nor its translation", review.target.isEmpty())
    }
}
