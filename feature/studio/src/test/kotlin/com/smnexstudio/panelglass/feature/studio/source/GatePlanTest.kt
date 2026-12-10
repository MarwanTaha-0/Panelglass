package com.smnexstudio.panelglass.feature.studio.source

import android.net.Uri
import org.junit.Assert.assertEquals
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
        // is already there.
        val questions = listOf(BatchPreflight.Question.ChapterExists(2f, "Ch 002 - The Gate"))
        val run = BatchPreflight.plan(questions, listOf(BatchPreflight.Option.CopyBeside("Ch 002 - The Gate")), chapters)

        assertEquals(chapters.map { it.name }, run.chapters.map { it.name })
        assertEquals(listOf("Ch 002 - The Gate"), run.beside)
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
