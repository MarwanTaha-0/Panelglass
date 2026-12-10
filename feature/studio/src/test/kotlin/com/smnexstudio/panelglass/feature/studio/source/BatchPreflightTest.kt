package com.smnexstudio.panelglass.feature.studio.source

import android.net.Uri
import com.smnexstudio.panelglass.feature.studio.source.BatchPreflight.CoverState
import com.smnexstudio.panelglass.feature.studio.source.BatchPreflight.Destination
import com.smnexstudio.panelglass.feature.studio.source.BatchPreflight.ExistingChapter
import com.smnexstudio.panelglass.feature.studio.source.BatchPreflight.Question
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The questions a batch asks before it writes anything, and the ones it must not ask. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BatchPreflightTest {

    private fun chapter(name: String, number: Float?, pages: Int = 18, format: ChapterFormat = ChapterFormat.FOLDER) =
        SourceChapter(name, Uri.EMPTY, format, number, name, pages, 1_000L, null)

    @Test
    fun aCleanSeriesAgainstAnEmptyDestinationAsksNothing() {
        val result = BatchPreflight.run(listOf(chapter("Chapter 1", 1f), chapter("Chapter 2", 2f)), destination = null)
        assertTrue(result.clean)
    }

    @Test
    fun aSeriesThatAlreadyHasAFolderIsOfferedOneBesideItNamedTrans() {
        val choice = BatchPreflight.folderChoice(Destination("Solo Leveling"))
        assertEquals("the folder that is there is the default", "Solo Leveling", choice?.folder)
        assertEquals("the new one is the same name with trans appended", "Solo Leveling trans", choice?.trans)
        assertTrue("a name that is not taken yet can be created", choice!!.canChooseTrans)
    }

    @Test
    fun aTransFolderThatAlreadyHoldsChaptersWithdrawsTheSecondAnswer() {
        val choice = BatchPreflight.folderChoice(Destination("Solo Leveling"), transChapters = 12)
        assertEquals(12, choice?.transChapters)
        assertFalse("nothing is merged into a folder that is already there", choice!!.canChooseTrans)
    }

    @Test
    fun aSeriesWithNoFolderInTheSaveFolderHasNothingToChoose() {
        assertNull(BatchPreflight.folderChoice(null))
    }

    @Test
    fun aChapterTheDestinationAlreadyHoldsAndWeDidNotWriteIsAQuestion() {
        val destination = Destination("Solo Leveling", listOf(ExistingChapter("Chapter 2", 2f, ours = false)))
        val result = BatchPreflight.run(listOf(chapter("Chapter 2", 2f)), destination)
        assertEquals(listOf(Question.ChapterExists(2f, "Chapter 2")), result.questions)
    }

    @Test
    fun aChapterWeWroteOurselvesIsNotAQuestion() {
        val destination = Destination("Solo Leveling", listOf(ExistingChapter("Chapter 2", 2f, ours = true)))
        val result = BatchPreflight.run(listOf(chapter("Chapter 2", 2f)), destination)
        assertTrue(result.clean)
    }

    @Test
    fun aCoverWeDidNotWriteIsAQuestion() {
        val destination = Destination("Solo Leveling", cover = CoverState.NOT_OURS)
        val result = BatchPreflight.run(listOf(chapter("Chapter 1", 1f)), destination)
        assertEquals(listOf(Question.CoverNotOurs("Solo Leveling")), result.questions)
    }

    @Test
    fun theFirstPageMihonBorrowsAsACoverIsNotACoverWeAskAbout() {
        val destination = Destination("Solo Leveling", cover = CoverState.BORROWED_FIRST_PAGE)
        val result = BatchPreflight.run(listOf(chapter("Chapter 1", 1f)), destination)
        assertTrue(result.clean)
    }

    @Test
    fun twoChaptersWithOneNumberAreAQuestion() {
        val result = BatchPreflight.run(listOf(chapter("Chapter 7", 7f), chapter("Chapter 7 (2)", 7f)), destination = null)
        assertEquals(listOf(Question.NumberUsedTwice(7f, listOf("Chapter 7", "Chapter 7 (2)"))), result.questions)
    }

    @Test
    fun aChapterWithNoNumberIsAQuestion() {
        val result = BatchPreflight.run(listOf(chapter("Artbook", null)), destination = null)
        assertEquals(listOf(Question.ChapterWithoutNumber("Artbook")), result.questions)
    }

    @Test
    fun anEmptyChapterIsAQuestion() {
        val result = BatchPreflight.run(listOf(chapter("Chapter 3", 3f, pages = 0)), destination = null)
        assertEquals(listOf(Question.ChapterEmpty("Chapter 3")), result.questions)
    }

    @Test
    fun aChapterPastThePageCapIsAQuestion() {
        val result = BatchPreflight.run(listOf(chapter("Chapter 4", 4f, pages = BatchPreflight.PAGE_CAP + 1)), destination = null)
        assertEquals(listOf(Question.ChapterTooLong("Chapter 4", BatchPreflight.PAGE_CAP + 1)), result.questions)
    }

    @Test
    fun aFormatTheImporterCannotReadIsAQuestion() {
        val result = BatchPreflight.run(listOf(chapter("Chapter 5", 5f, format = ChapterFormat.RAR)), destination = null)
        assertEquals(listOf(Question.ChapterUnreadable("Chapter 5", ChapterFormat.RAR)), result.questions)
    }

    @Test
    fun twoFoldersThatCouldBeTheSameSeriesAreAQuestion() {
        val result = BatchPreflight.run(
            listOf(chapter("Chapter 1", 1f)), destination = null,
            folderCandidates = listOf("Solo Leveling", "Solo leveling (2)"),
        )
        assertEquals(listOf(Question.SeriesFolderAmbiguous(listOf("Solo Leveling", "Solo leveling (2)"))), result.questions)
    }

    @Test
    fun aCoverThatIsTheFirstPageByteForByteIsMihonsBorrowedOne() {
        val page = byteArrayOf(1, 2, 3, 4)
        assertTrue(BatchPreflight.borrowedCover(page.copyOf(), page))
    }

    @Test
    fun aCoverThatDiffersFromTheFirstPageCannotBeCalledMihons() {
        val result = BatchPreflight.borrowedCover(byteArrayOf(9, 9), byteArrayOf(1, 2, 3, 4))
        assertEquals(false, result)
    }
}
