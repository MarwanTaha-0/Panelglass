package com.smnexstudio.panelglass.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The batch record: where it is, how much is left, and where a resumed one starts. */
class StudioBatchTest {
    @Test fun aBatchOfThreeChaptersStartsAtTheFirstAndCountsThemOneByOne() {
        val q = BatchQueue.of(listOf(11L, 22L, 33L), now = 5_000L)
        assertEquals(3, q.size)
        assertEquals(1, q.position)
        assertEquals(listOf(BatchStatus.QUEUED, BatchStatus.QUEUED, BatchStatus.QUEUED), q.items.map { it.status })
        assertTrue(q.active)
        assertEquals(0, q.resumeIndex())
    }

    @Test fun thePositionIsTheChapterBeingWorkedOnCountedFromOne() {
        val q = BatchQueue.of(listOf(11L, 22L, 33L), now = 0).copy(current = 2)
        assertEquals(3, q.position)
        // A record written by an older version cannot point past its own chapters.
        assertEquals(3, q.copy(current = 9).position)
    }

    @Test fun thePercentIsTheBatchesPagesNotTheChapters() {
        val q = BatchQueue.of(listOf(1L, 2L), now = 0).copy(pagesTotal = 30, pagesBefore = 10, pagesInCurrent = 5)
        assertEquals(15, q.pagesDone)
        assertEquals(50, q.percent())
    }

    @Test fun theTimeLeftComesFromTheWorkThePagesTook() {
        // Ten timed pages in sixty seconds: six seconds a page, twenty left, two minutes.
        val q = BatchQueue.of(listOf(1L), now = 0)
            .copy(pagesTotal = 30, pagesBefore = 10)
            .withWork(pages = BatchQueue.FREE_PAGES, ms = 9_000L)
            .withWork(pages = 10, ms = 60_000L)
        assertEquals(120L, q.etaSeconds() ?: -1L)
        assertNull(q.copy(pagesTotal = 0).etaSeconds(), "nothing is estimated without a page count")
        assertEquals(0L, q.copy(pagesTotal = 10).etaSeconds() ?: -1L, "nothing is left")
    }

    /**
     * The first two pages of a batch are not timed: the model is loading during them, and their seconds per page say
     * nothing about the rest of the series.
     */
    @Test fun theFirstTwoPagesAreCountedButNotTimed() {
        val q = BatchQueue.of(listOf(1L), now = 0).copy(pagesTotal = 30, pagesBefore = 3)
            .withWork(pages = 2, ms = 20_000L)
        assertEquals(2, q.workPages)
        assertEquals(0L, q.workMs, "the loading pages are counted and their time is dropped")
        assertNull(q.etaSeconds(), "nothing is estimated from two pages")
        val third = q.withWork(pages = 1, ms = 3_000L)
        assertEquals(3, third.workPages)
        assertEquals(3_000L, third.workMs)
        assertEquals(81L, third.etaSeconds() ?: -1L, "three seconds a page, twenty-seven pages left: eighty-one seconds")
    }

    /** A batch that carries on after a stop builds its estimate again from the pages it works after the stop. */
    @Test fun carryingOnStartsTheEstimateOver() {
        val q = BatchQueue.of(listOf(1L), now = 0).copy(pagesTotal = 30)
            .withWork(pages = 12, ms = 60_000L)
        assertEquals(12, q.workPages)
        val fresh = q.withFreshEstimate()
        assertEquals(0, fresh.workPages)
        assertEquals(0L, fresh.workMs)
        assertNull(fresh.etaSeconds(), "no base for an estimate until three pages are worked again")
        assertTrue(fresh.pagesTotal == 30 && fresh.size == 1, "and the rest of the record is untouched")
    }

    @Test fun aStatusChangeKeepsTheRestOfTheQueue() {
        val q = BatchQueue.of(listOf(11L, 22L, 33L), now = 0).withStatus(1, BatchStatus.RUNNING)
        assertEquals(listOf(11L, 22L, 33L), q.items.map { it.chapterId })
        assertEquals(BatchStatus.RUNNING, q.items[1].status)
        assertEquals(q, q.withStatus(9, BatchStatus.DONE))
    }

    @Test fun aResumedBatchStartsAtItsFirstUnfinishedChapter() {
        val q = BatchQueue.of(listOf(11L, 22L, 33L), now = 0)
            .withStatus(0, BatchStatus.DONE).withStatus(1, BatchStatus.CANCELLED)
        assertEquals(2, q.resumeIndex())
        assertTrue(q.active)
        val done = q.withStatus(2, BatchStatus.DONE)
        assertFalse(done.active)
        assertNull(done.resumeIndex())
    }

    @Test fun aChapterWhoseCopiesAreGoneIsNotDoneAndIsWhereTheBatchCarriesOn() {
        val q = BatchQueue.of(listOf(11L, 22L, 33L), now = 0)
            .withStatus(0, BatchStatus.DONE).withStatus(1, BatchStatus.NEEDS_COPY)
        assertTrue(q.active)
        assertEquals(1, q.resumeIndex())
        assertEquals(2, q.items.count { it.status != BatchStatus.DONE })
    }

    /**
     * A chapter a press wrote is done in the batch that was waiting on it, and that batch carries on past it.
     *
     * The press stood the batch aside and ran the chapter the batch was holding as its current item. Left as work to do,
     * the drive found no chapter in the Studio - the press had written it and released its copy - and copied it in from
     * the source tree again, translating it a second time from page one.
     */
    @Test fun aChapterAnotherPressWroteIsDoneInTheWaitingBatch() {
        val q = BatchQueue.of(listOf(11L, 22L, 33L), now = 0).withStatus(0, BatchStatus.RUNNING)

        val settled = q.settledChapter(11L)

        assertEquals(BatchStatus.DONE, settled.items[0].status)
        assertEquals(1, settled.resumeIndex(), "the batch starts at the chapter behind it")
        // A chapter this batch does not hold is left exactly as it was.
        assertEquals(q.items, q.settledChapter(99L).items)
    }
}
