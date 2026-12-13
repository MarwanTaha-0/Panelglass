package com.smnexstudio.panelglass.feature.studio.source

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A folder read that never comes back: the screen is given back, the other tab still works, and a retry does not start a
 * second read on top of the one that is stuck. A scan that keeps moving is never cut off for being slow.
 */
class MihonFolderScanTest {
    @Test
    fun aStuckSaveReadGivesTheScreenBackAndDoesNotHoldUpSourceOrPileUp() = runBlocking {
        val owner = CoroutineScope(SupervisorJob())
        val scanner = MihonFolderScan(idleMs = 400)
        val entered = CompletableDeferred<Unit>()
        val unblock = CountDownLatch(1)
        val calls = AtomicInteger()
        try {
            val first = launch {
                assertNull(
                    "a read that stops moving is ended instead of waited on",
                    scanner.read(owner, MihonSide.SAVE) {
                        calls.incrementAndGet()
                        entered.complete(Unit)
                        // Deliberately blocking: cancelling the coroutine does not stop this call.
                        unblock.await(5, TimeUnit.SECONDS)
                        "late save result"
                    },
                )
            }
            withTimeout(2_000) { entered.await() }
            assertEquals("the other tab reads while the save read is stuck", "source result",
                scanner.read(owner, MihonSide.SOURCE) { "source result" })
            withTimeout(3_000) { first.join() }
            assertNull(
                "a retry waits for the stuck read rather than reading the folder twice at once",
                scanner.read(owner, MihonSide.SAVE) { calls.incrementAndGet(); "duplicate read" },
            )
            assertEquals(1, calls.get())
        } finally {
            unblock.countDown()
            owner.cancel()
        }
    }

    @Test
    fun aSlowScanThatKeepsMovingIsNotCutOff() = runBlocking {
        val owner = CoroutineScope(SupervisorJob())
        val scanner = MihonFolderScan(idleMs = 300)
        try {
            val found = scanner.read(owner, MihonSide.SAVE) { step ->
                repeat(8) {
                    delay(80)
                    step()
                }
                "whole folder"
            }
            assertEquals("a scan that reports progress is never ended for being slow", "whole folder", found)
        } finally {
            owner.cancel()
        }
    }

    @Test
    fun aProviderFailureIsReportedRatherThanTurnedIntoAStall() = runBlocking {
        val owner = CoroutineScope(SupervisorJob())
        try {
            val failure = runCatching {
                MihonFolderScan().read(owner, MihonSide.SAVE) { throw IOException("provider read failed") }
            }.exceptionOrNull()
            assertTrue("what the folder said is kept for the screen to show", failure is IOException)
            assertEquals("provider read failed", failure?.message)
        } finally {
            owner.cancel()
        }
    }
}
