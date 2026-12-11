package com.smnexstudio.panelglass.feature.studio.source

import com.smnexstudio.panelglass.core.model.BatchQueue
import com.smnexstudio.panelglass.core.model.BatchSource
import com.smnexstudio.panelglass.core.model.BatchStatus

/**
 * Which of the chapters about to start a batch a batch already going, or one waiting its turn, is holding.
 *
 * A second Start over the same chapters used to queue a second batch behind the first. The copy-in imports every
 * chapter it is given, so the same chapter was imported a second time - a second row in the library for one chapter -
 * and every page of it was paid for a second time, while the first batch's own copy of the same chapter was still on
 * its way. Two Starts a moment apart is what a double tap on the sheet's button makes, so the second one is refused
 * rather than queued.
 *
 * A chapter is recognised by the document it was copied from, which is the one thing it keeps across a copy-in, and by
 * its series and number, which is what a record with no document in it has to go on. Only chapters with work left
 * count: one the running batch has finished is his to translate again if he wants to.
 */
internal object BatchOverlap {

    /**
     * How many of [chosen] chapters of [series] a batch that is running ([running]) or waiting ([waiting]) already
     * holds.
     */
    fun count(
        series: String,
        chosen: List<SourceChapter>,
        running: BatchQueue?,
        waiting: List<BatchQueue> = emptyList(),
    ): Int {
        val held = (listOfNotNull(running) + waiting).filter { it.active }.flatMap { queue -> heldBy(queue) }
        if (held.isEmpty()) return 0
        val documents = held.mapNotNull { it.uri.takeIf(String::isNotBlank) }.toSet()
        val numbers = held.mapNotNull { numberKey(it.series, it.number) }.toSet()
        return chosen.count { chapter ->
            chapter.uri.toString() in documents || numberKey(series, chapter.number)?.let { it in numbers } == true
        }
    }

    /** The chapters [queue] still has work for; empty for a batch that is over. */
    private fun heldBy(queue: BatchQueue): List<BatchSource> = queue.items
        .filter { it.status != BatchStatus.DONE && it.status != BatchStatus.CANCELLED }
        .mapNotNull { it.source }

    /** What a chapter is known by when the record names no document: the series it belongs to and its number. */
    private fun numberKey(series: String, number: Float?): String? =
        number?.let { series.trim().lowercase() + "|" + it }
}
