package com.smnexstudio.panelglass.feature.studio.source

import android.net.Uri
import com.smnexstudio.panelglass.core.model.BatchItem
import com.smnexstudio.panelglass.core.model.BatchQueue
import com.smnexstudio.panelglass.core.model.BatchSource
import com.smnexstudio.panelglass.core.model.BatchStatus
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A second Start over chapters a batch already holds is refused: importing them again makes a second row for one
 * chapter and pays the engine for every page twice.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BatchOverlapTest {

    private val series = "Solo Leveling"

    private fun chapter(number: Float) = SourceChapter(
        name = "Chapter $number",
        uri = Uri.parse("content://mihon/$series/$number"),
        format = ChapterFormat.FOLDER,
        number = number,
        title = "",
        pages = 20,
        size = 0,
        info = null,
    )

    private fun item(number: Float, status: BatchStatus = BatchStatus.QUEUED) = BatchItem(
        chapterId = number.toLong(),
        status = status,
        source = BatchSource(
            uri = "content://mihon/$series/$number",
            name = "Chapter $number",
            series = series,
            format = ChapterFormat.FOLDER.name,
            number = number,
            pages = 20,
        ),
    )

    private fun queue(vararg items: BatchItem) = BatchQueue(items = items.toList())

    @Test fun chaptersABatchIsRunningAreAlreadyHeld() {
        val running = queue(item(1f, BatchStatus.RUNNING), item(2f), item(3f))
        assertEquals(2, BatchOverlap.count(series, listOf(chapter(1f), chapter(2f)), running))
    }

    @Test fun aChapterTheRunningBatchHasFinishedIsHisToRunAgain() {
        val running = queue(item(1f, BatchStatus.DONE), item(2f))
        assertEquals(0, BatchOverlap.count(series, listOf(chapter(1f)), running))
    }

    @Test fun aBatchWaitingItsTurnHoldsItsChaptersToo() {
        val running = queue(item(1f, BatchStatus.RUNNING))
        val waiting = queue(item(4f), item(5f))
        assertEquals(1, BatchOverlap.count(series, listOf(chapter(5f)), running, listOf(waiting)))
    }

    @Test fun aBatchThatIsOverHoldsNothing() {
        // A finished record is kept for its summary: nothing in it is about to run, so a start is not a duplicate.
        val done = queue(item(1f, BatchStatus.DONE), item(2f, BatchStatus.CANCELLED))
        assertEquals(0, BatchOverlap.count(series, listOf(chapter(1f), chapter(2f)), done))
    }

    @Test fun anotherSeriesWithTheSameNumbersIsNotAnOverlap() {
        val running = queue(item(1f, BatchStatus.RUNNING))
        val other = chapter(1f).copy(uri = Uri.parse("content://mihon/Blue Box/1"))
        assertEquals(0, BatchOverlap.count("Blue Box", listOf(other), running))
    }

    @Test fun aRecordWithNoDocumentFallsBackToItsSeriesAndNumber() {
        val nameless = BatchItem(
            chapterId = 7,
            status = BatchStatus.RUNNING,
            source = BatchSource(uri = "", name = "Chapter 3", series = series, format = ChapterFormat.CBZ.name, number = 3f),
        )
        assertEquals(1, BatchOverlap.count(series, listOf(chapter(3f)), queue(nameless)))
        assertEquals(0, BatchOverlap.count(series, listOf(chapter(4f)), queue(nameless)))
    }

    @Test fun noBatchAtAllIsNoOverlap() {
        assertEquals(0, BatchOverlap.count(series, listOf(chapter(1f)), null))
    }
}
