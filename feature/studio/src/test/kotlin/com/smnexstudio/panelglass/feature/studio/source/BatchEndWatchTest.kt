package com.smnexstudio.panelglass.feature.studio.source

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * When the save folder's list is read again without a tap.
 *
 * A batch finishing is the only thing that changes the save folder while the screen is open, so it is the only event
 * that should rescan: rescanning on every queue change would re-read a big folder while the batch is still writing.
 */
class BatchEndWatchTest {

    @Test
    fun theSaveSideIsReadAgainWhenTheBatchStops() {
        var rescans = 0
        val watch = BatchEndWatch(side = { MihonSide.SAVE }, rescan = { rescans++ })
        watch.onQueue(true)
        assertEquals("nothing is read again while the batch is still running", 0, rescans)
        watch.onQueue(false)
        assertEquals("the list is read once the batch has stopped", 1, rescans)
        watch.onQueue(false)
        assertEquals("a queue that stays stopped does not read again", 1, rescans)
    }

    @Test
    fun theLibrarySideIsNotReadAgainBecauseABatchCannotChangeIt() {
        var rescans = 0
        val watch = BatchEndWatch(side = { MihonSide.SOURCE }, rescan = { rescans++ })
        watch.onQueue(true)
        watch.onQueue(false)
        assertEquals("the read-only library is untouched by a batch, so it is not rescanned", 0, rescans)
    }

    @Test
    fun aQueueThatWasNeverRunningDoesNotReadAnything() {
        var rescans = 0
        val watch = BatchEndWatch(side = { MihonSide.SAVE }, rescan = { rescans++ })
        watch.onQueue(null)
        watch.onQueue(false)
        assertEquals("no batch started, so nothing was written and nothing is read again", 0, rescans)
    }
}
