package com.smnexstudio.panelglass.core.engine

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Which of his keys may not be tried, and for how long: a limit has the provider's own window, a refusal has the run.
 *
 * The last test is the reason every entry point is synchronized: a page, the prepare-ahead pass and the glossary's own
 * call are in flight together and all three read and write this.
 */
class KeyBlocksTest {
    private var clock = 0L
    private val blocks = KeyBlocks(now = { clock })

    @Test
    fun aKeyAtItsLimitComesBackWhenTheWindowPasses() {
        blocks.limitedFor("c1", 30_000)
        assertTrue(blocks.isBlocked("c1"))
        clock += 29_999
        assertTrue(blocks.isBlocked("c1"), "the key came back before its window passed")
        clock += 1
        assertFalse(blocks.isBlocked("c1"), "the key never came back")
    }

    @Test
    fun aRefusalStaysOutUntilTheRunEnds() {
        blocks.refusedForRun("c2")
        clock += 24L * 60 * 60 * 1000
        assertTrue(blocks.isBlocked("c2"), "a refused key came back on its own")
        blocks.clear()
        assertFalse(blocks.isBlocked("c2"), "a new run did not give the key its chance again")
    }

    @Test
    fun aKeyThatAnsweredOrThatHeChoseIsAvailableAgain() {
        blocks.limitedFor("c3", 60_000)
        blocks.answered("c3")
        assertFalse(blocks.isBlocked("c3"))
    }

    @Test
    fun everyEntryPointSurvivesManyThreadsAtOnce() {
        val threads = 8
        val perThread = 500
        val start = CountDownLatch(1)
        val failures = AtomicInteger()
        val workers = (0 until threads).map { t ->
            Thread {
                start.await()
                repeat(perThread) { i ->
                    val id = "c${(t + i) % 6}"
                    runCatching {
                        blocks.limitedFor(id, (i % 50).toLong())
                        blocks.isBlocked(id)
                        if (i % 7 == 0) blocks.refusedForRun(id)
                        if (i % 11 == 0) blocks.answered(id)
                        if (i % 97 == 0) blocks.clear()
                    }.onFailure { failures.incrementAndGet() }
                }
            }.apply { start() }
        }
        start.countDown()
        workers.forEach { it.join(TimeUnit.SECONDS.toMillis(20)) }
        assertEquals(0, failures.get(), "the block memory threw while several calls were in flight")
    }
}
