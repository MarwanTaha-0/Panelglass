package com.smnexstudio.panelglass.feature.studio.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The answers each gate row offers. These are the promises the sheet makes to Marwan: a row he can always leave alone,
 * a folder only he can choose, and a delete that never arrives preselected.
 */
class GateOptionsTest {

    private val all = listOf(
        BatchPreflight.Question.SeriesFolderAmbiguous(listOf("Solo Leveling", "Solo Leveling (Novel)")),
        BatchPreflight.Question.CoverNotOurs("Solo Leveling"),
        BatchPreflight.Question.ChapterExists(7f, "Ch 007 - The Gate"),
        BatchPreflight.Question.NumberUsedTwice(12f, listOf("Ch 012", "Ch 012 - Extra")),
        BatchPreflight.Question.ChapterWithoutNumber("Bonus Story"),
        BatchPreflight.Question.ChapterUnreadable("Ch 004", ChapterFormat.FOLDER),
        BatchPreflight.Question.ChapterEmpty("Ch 005"),
        BatchPreflight.Question.ChapterTooLong("Ch 003", 512),
        BatchPreflight.Question.TooManyChapters(240, BatchPreflight.CHAPTER_CAP),
        BatchPreflight.Question.CoverChoice(6),
    )

    @Test
    fun everyRowOffersAnAnswerExceptTheCoverGrid() {
        all.filterNot { it is BatchPreflight.Question.CoverChoice }.forEach { question ->
            assertTrue("no options for $question", BatchPreflight.options(question).isNotEmpty())
        }
        // The grid above the row is the answer to the cover question, so the row itself offers nothing to tap.
        assertTrue(BatchPreflight.options(BatchPreflight.Question.CoverChoice(6)).isEmpty())
    }

    @Test
    fun nothingThatRemovesAFileIsEverRecommended() {
        all.forEach { question ->
            val recommended = BatchPreflight.recommended(question)
            assertFalse("$question recommends a delete", recommended is BatchPreflight.Option.DeleteForever)
            assertFalse("$question recommends a bin move", recommended is BatchPreflight.Option.Bin)
        }
    }

    @Test
    fun aChapterThatCannotBeReadOffersOnlyLeavingItOut() {
        val options = BatchPreflight.options(BatchPreflight.Question.ChapterUnreadable("Ch 004", ChapterFormat.FOLDER))
        assertEquals(listOf(BatchPreflight.Option.Skip("Ch 004")), options)
        assertEquals(BatchPreflight.Option.Skip("Ch 004"), BatchPreflight.recommended(all[5]))
    }

    @Test
    fun theFolderChoiceOffersAFolderPerCandidateAndNeverASkip() {
        val options = BatchPreflight.options(all[0])
        assertEquals(2, options.size)
        assertTrue(options.all { it is BatchPreflight.Option.Folder })
        assertTrue(options.none { it is BatchPreflight.Option.Skip })
    }

    @Test
    fun aChapterThatIsAlreadyThereOffersTheOldFolderItselfLast() {
        val options = BatchPreflight.options(BatchPreflight.Question.ChapterExists(7f, "Ch 007 - The Gate"))
        assertEquals(BatchPreflight.Option.Skip("Ch 007 - The Gate"), options.first())
        assertEquals(BatchPreflight.Option.Bin("Ch 007 - The Gate"), options[options.lastIndex - 1])
        assertEquals(BatchPreflight.Option.DeleteForever("Ch 007 - The Gate"), options.last())
        // The delete names the exact folder that will go, so the row cannot be about a different one.
        assertEquals("Ch 007 - The Gate", (options.last() as BatchPreflight.Option.DeleteForever).target)
    }

    @Test
    fun aNumberUsedTwiceRunsBothByDefaultAndOnlyTheFirstWhenAsked() {
        val options = BatchPreflight.options(BatchPreflight.Question.NumberUsedTwice(12f, listOf("Ch 012", "Ch 012 - Extra")))
        assertEquals(BatchPreflight.Option.RunBoth(listOf("Ch 012", "Ch 012 - Extra")), options.first())
        assertEquals(BatchPreflight.Option.RunFirst("Ch 012"), options[1])
        assertNotNull(BatchPreflight.recommended(BatchPreflight.Question.NumberUsedTwice(12f, listOf("Ch 012", "Ch 012 - Extra"))))
        assertNull(BatchPreflight.recommended(BatchPreflight.Question.CoverChoice(6)))
    }
}
