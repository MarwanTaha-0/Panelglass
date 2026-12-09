package com.smnexstudio.panelglass.feature.studio.source

import android.net.Uri
import com.smnexstudio.panelglass.feature.studio.source.BatchPreflight.Handling
import com.smnexstudio.panelglass.feature.studio.source.BatchPreflight.Question
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What the gate lets the user choose: a chapter that cannot be written is left out of the batch, a folder only he can
 * choose blocks everything, and everything else is his to accept with its cost in front of him.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BatchPreflightChoicesTest {

    private fun chapter(name: String, number: Float?, pages: Int = 10) =
        SourceChapter(name, Uri.EMPTY, ChapterFormat.FOLDER, number, name, pages, 10L, null)

    @Test
    fun aChapterThatCannotBeReadIsSkippedAndTheRestRun() {
        val chosen = listOf(chapter("Ch 001", 1f), chapter("Ch 002", 2f, pages = 0))
        val result = BatchPreflight.run(chosen, destination = null)
        assertEquals(Handling.SKIPPABLE, BatchPreflight.handling(Question.ChapterEmpty("Ch 002")))
        assertTrue(result.hasSkippable)
        assertFalse(result.blocking)
        assertEquals(listOf("Ch 001"), result.withoutProblems(chosen).map { it.name })
    }

    @Test
    fun aChapterThisToolDidNotWriteIsSkippedRatherThanReplaced() {
        val chosen = listOf(chapter("Ch 007", 7f), chapter("Ch 008", 8f))
        val destination = BatchPreflight.Destination("Solo Leveling", listOf(BatchPreflight.ExistingChapter("Ch 007 - Old", 7f, ours = false)))
        val result = BatchPreflight.run(chosen, destination)
        assertTrue(result.hasSkippable)
        assertEquals(listOf("Ch 008"), result.withoutProblems(chosen).map { it.name })
    }

    @Test
    fun aChapterThisToolWroteBeforeIsNotAProblemAtAll() {
        val chosen = listOf(chapter("Ch 007", 7f))
        val destination = BatchPreflight.Destination("Solo Leveling", listOf(BatchPreflight.ExistingChapter("Ch 007", 7f, ours = true)))
        assertTrue(BatchPreflight.run(chosen, destination).clean)
    }

    @Test
    fun aCoverWeDidNotWriteIsSafeToAcceptBecauseItIsNeverReplaced() {
        val chosen = listOf(chapter("Ch 001", 1f))
        val destination = BatchPreflight.Destination("Solo Leveling", cover = BatchPreflight.CoverState.NOT_OURS)
        val result = BatchPreflight.run(chosen, destination)
        assertEquals(1, result.questions.size)
        assertEquals(Handling.SAFE, BatchPreflight.handling(result.questions[0]))
        assertFalse(result.hasSkippable)
        assertEquals(chosen, result.withoutProblems(chosen))
    }

    @Test
    fun twoFoldersForOneSeriesBlockUntilTheUserPicks() {
        val result = BatchPreflight.run(listOf(chapter("Ch 001", 1f)), destination = null, folderCandidates = listOf("Solo Leveling", "Solo Leveling (2)"))
        assertTrue(result.blocking)
        assertTrue(result.hasSkippable.not())
    }

    @Test
    fun aSlowChapterOrALongBatchIsTheUsersToAccept() {
        val many = (1..BatchPreflight.CHAPTER_CAP + 1).map { chapter("Ch $it", it.toFloat()) }
        val long = BatchPreflight.run(many, destination = null)
        assertEquals(Handling.SAFE, BatchPreflight.handling(Question.TooManyChapters(many.size, BatchPreflight.CHAPTER_CAP)))
        assertFalse(long.blocking)
        assertFalse(long.hasSkippable)

        val one = BatchPreflight.run(listOf(chapter("Ch 003", 3f, pages = BatchPreflight.PAGE_CAP + 1)), destination = null)
        assertEquals(Handling.SAFE, BatchPreflight.handling(Question.ChapterTooLong("Ch 003", BatchPreflight.PAGE_CAP + 1)))
        assertFalse(one.hasSkippable)
    }
}
