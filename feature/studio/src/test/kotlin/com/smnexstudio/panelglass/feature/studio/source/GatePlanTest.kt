package com.smnexstudio.panelglass.feature.studio.source

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What each gate row's own answer does to the run.
 *
 * These are the promises the rows make: an answer that leaves a chapter out leaves only that chapter out, an answer that
 * keeps one of two chapters sharing a number keeps that one, and a row nobody answered runs the answer it recommends
 * rather than nothing or everything. The answers that only say where the run writes are checked where they are applied.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GatePlanTest {

    private fun chapter(name: String, number: Float?, pages: Int = 18) =
        SourceChapter(name, Uri.EMPTY, ChapterFormat.FOLDER, number, name, pages, 1_000L, null)

    private val chapters = listOf(
        chapter("Ch 001", 1f),
        chapter("Ch 002", 2f),
        chapter("Ch 003", 3f),
        chapter("Ch 004", 4f),
    )

    @Test fun startingRequiresAtLeastOneChapterAfterAnswersAreApplied() {
        val one = chapters.take(1)
        val names = listOf(BatchPreflight.Question.ChapterTooLong(one.single().name, 512))
        assertFalse(BatchPreflight.canStart(names, mapOf(0 to BatchPreflight.Option.Skip(one.single().name)), one))
        assertTrue(BatchPreflight.canStart(names, mapOf(0 to BatchPreflight.Option.Skip(one.single().name)), chapters))
    }

    @Test
    fun aSkippedChapterIsLeftOutAndTheRestRun() {
        val questions = listOf(BatchPreflight.Question.ChapterTooLong("Ch 003", 512))
        val run = BatchPreflight.plan(questions, listOf(BatchPreflight.Option.Skip("Ch 003")), chapters)

        assertEquals(listOf("Ch 001", "Ch 002", "Ch 004"), run.chapters.map { it.name })
    }

    @Test
    fun aChapterTheFolderAlreadyHoldsIsLeftOutByItsNumber() {
        // The answer names the folder that is already there, not the chapter the sheet selected, so the number is what
        // ties the two together.
        val questions = listOf(BatchPreflight.Question.ChapterExists(2f, "Ch 002 - The Gate"))
        val run = BatchPreflight.plan(questions, listOf(BatchPreflight.Option.Skip("Ch 002 - The Gate")), chapters)

        assertEquals(listOf("Ch 001", "Ch 003", "Ch 004"), run.chapters.map { it.name })
    }

    @Test
    fun theDoubledNumberRunsOnlyTheOneHeKept() {
        val doubled = chapters + chapter("Ch 002 - Extra", 2f)
        val questions = listOf(
            BatchPreflight.Question.NumberUsedTwice(2f, listOf("Ch 002", "Ch 002 - Extra")),
        )
        val run = BatchPreflight.plan(questions, listOf(BatchPreflight.Option.RunFirst("Ch 002")), doubled)

        assertEquals(listOf("Ch 001", "Ch 002", "Ch 003", "Ch 004"), run.chapters.map { it.name })
    }

    @Test
    fun theCapAnswerCutsTheRunAtTheCap() {
        val questions = listOf(BatchPreflight.Question.TooManyChapters(4, 2))
        val run = BatchPreflight.plan(questions, listOf(BatchPreflight.Option.FirstChapters(2)), chapters)

        assertEquals(listOf("Ch 001", "Ch 002"), run.chapters.map { it.name })
    }

    @Test
    fun theCapIsAppliedAfterTheRowsHaveTakenChaptersOut() {
        // Cutting first and then dropping one would run one chapter fewer than the cap he agreed to.
        val questions = listOf(
            BatchPreflight.Question.TooManyChapters(4, 2),
            BatchPreflight.Question.ChapterEmpty("Ch 001"),
        )
        val answers = listOf(BatchPreflight.Option.FirstChapters(2), BatchPreflight.Option.Skip("Ch 001"))
        val run = BatchPreflight.plan(questions, answers, chapters)

        assertEquals(listOf("Ch 002", "Ch 003"), run.chapters.map { it.name })
    }

    @Test
    fun aRowWithNoAnswerRunsTheAnswerItRecommends() {
        val questions = listOf(BatchPreflight.Question.ChapterUnreadable("Ch 004", ChapterFormat.FOLDER))
        val run = BatchPreflight.plan(questions, listOf(null), chapters)

        assertEquals(listOf("Ch 001", "Ch 002", "Ch 003"), run.chapters.map { it.name })
    }

    @Test
    fun theChapterHeKeptBesideHisOwnRunsAndIsWrittenBeside() {
        // His folder stays as it is: the chapter still runs, and the plan says the writer must not take the name that
        // is already there. The plan names the chapter by its source ("Ch 002"), not by the folder it found ("Ch 002 -
        // The Gate"): the writer looks the chapter up by the name its source gave it, and nothing else would match.
        val questions = listOf(BatchPreflight.Question.ChapterExists(2f, "Ch 002 - The Gate"))
        val run = BatchPreflight.plan(questions, listOf(BatchPreflight.Option.CopyBeside("Ch 002 - The Gate")), chapters)

        assertEquals(chapters.map { it.name }, run.chapters.map { it.name })
        assertEquals(listOf("Ch 002"), run.beside)
    }

    @Test
    fun theAnswerNamesTheChapterByItsSourceAndNotByTheFolderItFound() {
        // The two names come from two tools: the save destination holds "Ch 012 - Title", which this app wrote, and the
        // Mihon tree holds "Chapter 12", which whoever ripped the chapter wrote. One chapter, two names, and the number
        // is what says so. Carrying the folder's name into the run is what let a save write over the user's own pages.
        val chosen = listOf(chapter("Chapter 12", 12f))
        val questions = listOf(BatchPreflight.Question.ChapterExists(12f, "Ch 012 - Title"))
        val run = BatchPreflight.plan(questions, listOf(BatchPreflight.Option.CopyBeside("Ch 012 - Title")), chosen)

        assertEquals(listOf("Chapter 12"), run.beside)
        assertEquals("and nothing here allows replacing his folder", emptyList<String>(), run.replace)
    }

    @Test
    fun runAnywayIsTheOnlyAnswerThatAllowsReplacingHisFolder() {
        val chosen = listOf(chapter("Chapter 12", 12f))
        val questions = listOf(BatchPreflight.Question.ChapterExists(12f, "Ch 012 - Title"))
        val run = BatchPreflight.plan(questions, listOf(BatchPreflight.Option.RunAnyway("Ch 012 - Title", 0)), chosen)

        assertEquals(listOf("Chapter 12"), run.replace)
        assertEquals("and ours is not written beside it as well", emptyList<String>(), run.beside)
    }

    @Test
    fun aChapterPastThePageCapIsNotAChapterHeMayReplace() {
        // "Run it anyway" answers two different rows. Only the row about a folder the save destination already holds
        // says anything about replacing: a chapter that is merely long must not come out of the plan as permission.
        val questions = listOf(BatchPreflight.Question.ChapterTooLong("Ch 003", 512))
        val run = BatchPreflight.plan(questions, listOf(BatchPreflight.Option.RunAnyway("Ch 003", 512)), chapters)

        assertEquals(emptyList<String>(), run.replace)
        assertEquals(emptyList<String>(), run.beside)
    }

    @Test
    fun aChapterWrittenBesideAnotherGetsTheWordTheSeriesFolderUses() {
        assertEquals("Ch 002 - The Gate trans", BatchPreflight.besideName("Ch 002 - The Gate"))
        assertEquals("Ch 002 - The Gate trans", BatchPreflight.besideName("  Ch 002 - The Gate  "))
    }

    @Test
    fun theCoverRowChangesNothing() {
        val questions = listOf(BatchPreflight.Question.CoverChoice(6))
        val run = BatchPreflight.plan(questions, listOf(null), chapters)

        assertEquals(chapters.map { it.name }, run.chapters.map { it.name })
    }

    @Test
    fun aChapterHeMarkedForDeletionIsNamedInThePlan() {
        val questions = listOf(BatchPreflight.Question.ChapterExists(2f, "Ch 002 - The Gate"))
        val run = BatchPreflight.plan(questions, listOf(BatchPreflight.Option.DeleteForever("Ch 002 - The Gate")), chapters)

        assertEquals(listOf("Ch 002 - The Gate"), run.delete)
        assertEquals("nothing of his is written beside", emptyList<String>(), run.beside)
    }

    @Test
    fun theChapterStillRunsWhenHisCopyIsMarkedForDeletion() {
        // Unlike leaving it out, this answer clears the way: the folder that was in the way is the thing being removed,
        // so the chapter the sheet selected is written into the place it made.
        val questions = listOf(BatchPreflight.Question.ChapterExists(2f, "Ch 002 - The Gate"))
        val run = BatchPreflight.plan(questions, listOf(BatchPreflight.Option.DeleteForever("Ch 002 - The Gate")), chapters)

        assertEquals(chapters.map { it.name }, run.chapters.map { it.name })
    }

    @Test
    fun aRowNobodyAnsweredDeletesNothing() {
        val questions = listOf(BatchPreflight.Question.ChapterExists(2f, "Ch 002 - The Gate"))
        val run = BatchPreflight.plan(questions, listOf(null), chapters)

        assertEquals("the recommended answer leaves his folder alone", emptyList<String>(), run.delete)
    }
}
