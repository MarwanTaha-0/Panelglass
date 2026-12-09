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

    @Test fun theTimeLeftComesFromHowLongThePagesSoFarTook() {
        // Ten pages in sixty seconds: six seconds a page, twenty left, two minutes.
        val q = BatchQueue.of(listOf(1L), now = 0).copy(pagesTotal = 30, pagesBefore = 10, startedAt = 1_000L)
        assertEquals(120L, q.etaSeconds(now = 61_000L) ?: -1L)
        assertNull(q.copy(pagesBefore = 0).etaSeconds(now = 61_000L), "nothing is estimated before the first page")
        assertNull(q.copy(pagesTotal = 0).etaSeconds(now = 61_000L), "nor without a page count")
        assertEquals(0L, q.copy(pagesTotal = 10).etaSeconds(now = 61_000L) ?: -1L)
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
}
