package com.smnexstudio.panelglass.feature.studio.translate

import com.smnexstudio.panelglass.core.model.BatchQueue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * When the run service takes itself down.
 *
 * The service is what keeps a batch alive with the app in the background: its notification and its wake lock are the
 * difference between a batch that runs and a batch the system stops. It used to stop whenever nothing was active at
 * that instant - and at a chapter boundary the finished chapter is done before the next one is queued, so there is an
 * instant with nothing active while the batch is very much alive. The next chapter then asked Android for a foreground
 * service from the background, which Android refuses, and the batch stopped with no notification and no lock.
 *
 * These assert the rule, not the service: a batch that exists keeps the service up, whatever its items say at that
 * instant; only the user's own pause, or no batch and no run at all, takes it down.
 */
class RunServiceLifecycleTest {
    /** A batch of two chapters, sitting at the boundary: the first done, the second not yet queued. */
    private fun boundaryBatch(): BatchQueue {
        val queue = BatchQueue.of(listOf(11L, 12L), 1L, emptyMap())
        return queue.copy(items = queue.items.map { it.copy(status = com.smnexstudio.panelglass.core.model.BatchStatus.DONE) })
    }

    private fun runningBatch(): BatchQueue = BatchQueue.of(listOf(11L, 12L), 1L, emptyMap())

    @Test
    fun aBatchKeepsTheServiceUpEvenWithNothingActiveAtThatInstant() {
        val boundary = boundaryBatch()
        assertFalse("a chapter boundary is not the end of the batch", boundary.active)
        assertFalse(
            "the service must not stop while a batch exists",
            shouldStopService(userPaused = false, run = null, batch = boundary),
        )
    }

    @Test
    fun aRunningChapterOrARunningBatchKeepsItUp() {
        assertFalse(shouldStopService(userPaused = false, run = null, batch = runningBatch()))
    }

    @Test
    fun withNoBatchAndNoRunItGoesAway() {
        assertTrue(shouldStopService(userPaused = false, run = null, batch = null))
    }

    @Test
    fun theUsersOwnPauseTakesItDownEvenWithABatch() {
        assertTrue(shouldStopService(userPaused = true, run = null, batch = runningBatch()))
    }
}
