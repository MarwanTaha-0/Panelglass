package com.smnexstudio.panelglass.feature.browser

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pages the reader prepares, from the one on screen forward, and when it stops. */
class PrepareAheadQueueTest {

    private val chapter = listOf("p1", "p2", "p3", "p4", "p5")

    /** Marwan's requirement: preparation starts at the page he is standing on, not the one after it. */
    @Test fun thePageOnScreenIsTheFirstOnePrepared() {
        val q = PrepareAheadQueue(cached = { false }, translate = { 1f })
        assertEquals(listOf("p2", "p3", "p4"), q.pagesFrom(chapter, current = "p2", limit = 3))
    }

    @Test fun theRunCarriesOnForwardFromThere() {
        val q = PrepareAheadQueue(cached = { false }, translate = { 1f })
        assertEquals(listOf("p3", "p4", "p5"), q.pagesFrom(chapter, current = "p3", limit = 5))
    }

    @Test fun pagesAlreadyInTheCacheAreSkipped() {
        val q = PrepareAheadQueue(cached = { it == "p4" }, translate = { 1f })
        assertEquals(listOf("p2", "p3", "p5"), q.pagesFrom(chapter, current = "p2", limit = 4))
    }

    @Test fun zeroMeansNothingIsPrepared() {
        val q = PrepareAheadQueue(cached = { false }, translate = { 1f })
        assertEquals(emptyList<String>(), q.pagesFrom(chapter, current = "p1", limit = 0))
    }

    @Test fun anUnknownCurrentPagePreparesNothing() {
        val q = PrepareAheadQueue(cached = { false }, translate = { 1f })
        assertEquals(emptyList<String>(), q.pagesFrom(chapter, current = null, limit = 3))
        assertEquals(emptyList<String>(), q.pagesFrom(chapter, current = "gone", limit = 3))
    }

    @Test fun theQueueWorksThroughThePagesOneAtATimeInOrder() = runBlocking {
        val seen = mutableListOf<String>()
        val q = PrepareAheadQueue(cached = { false }, translate = { seen += it; 1f })
        q.start(this, "chapter-1", chapter, current = "p2", limit = 2)
        yield()
        assertEquals(listOf("p2", "p3"), seen)
    }

    /**
     * A page whose preparation threw is not a page that was prepared. The count used to advance for it too, so the
     * progress line claimed a page was ready that had no translation behind it.
     */
    @Test fun aPageThatFailedIsNotCountedAsPrepared() = runBlocking {
        val finished = CompletableDeferred<Unit>()
        // onFinished is the run's own end, so the assertion waits for the whole run rather than for the first page.
        val run = PrepareAheadQueue(
            cached = { false },
            translate = { identity -> if (identity == "p2") throw IllegalStateException("engine died") else 1f },
        )
        run.start(this, "chapter-1", chapter, current = "p2", limit = 3, onFinished = { finished.complete(Unit) })
        finished.await()
        assertEquals("a failed page was counted as prepared", 2, run.report.done)
        assertEquals(2f, run.report.screens)
    }

    @Test fun leavingTheChapterStopsThePagesThatWereNotReached() = runBlocking {
        val seen = mutableListOf<String>()
        val gate = CompletableDeferred<Unit>()
        val q = PrepareAheadQueue(
            cached = { false },
            translate = { identity ->
                seen += identity
                if (identity == "p2") gate.await()
                1f
            },
        )
        q.start(this, "chapter-1", chapter, current = "p2", limit = 3)
        yield()
        assertEquals(listOf("p2"), seen)
        q.cancel()
        gate.complete(Unit)
        yield()
        assertEquals(listOf("p2"), seen)
        assertNull(q.preparingFor())
    }

    @Test fun aScrollReAimsTheRunInsteadOfFinishingPagesHePassed() = runBlocking {
        val seen = mutableListOf<String>()
        val q = PrepareAheadQueue(cached = { false }, translate = { seen += it; 1f })
        q.start(this, "chapter-1", chapter, current = "p1", limit = 3)
        yield()
        q.start(this, "chapter-1", chapter, current = "p4", limit = 3)
        yield()
        assertEquals(listOf("p1", "p2", "p3", "p4", "p5"), seen)
    }

    @Test fun aFailingPageDoesNotStopTheOnesAfterIt() = runBlocking {
        val seen = mutableListOf<String>()
        val q = PrepareAheadQueue(
            cached = { false },
            translate = { identity ->
                seen += identity
                if (identity == "p3") error("engine refused this page")
                1f
            },
        )
        q.start(this, "chapter-1", chapter, current = "p2", limit = 3)
        yield()
        assertEquals(listOf("p2", "p3", "p4"), seen)
    }

    /**
     * The reader translates the viewport again on every scroll, so the queue is asked for the same pages it is already
     * working on. That ask must leave the run alone: it was cancelling the job and rebuilding the same list, and the
     * page the engine had already been paid for went with it.
     */
    @Test fun askingForTheSamePagesAgainLeavesTheRunAlone() = runBlocking {
        val seen = mutableListOf<String>()
        val gate = CompletableDeferred<Unit>()
        val q = PrepareAheadQueue(
            cached = { false },
            translate = { identity ->
                seen += identity
                if (identity == "p2") gate.await()
                1f
            },
        )
        q.start(this, "chapter-1", chapter, current = "p2", limit = 2)
        yield()
        assertEquals(listOf("p2"), seen)
        // The same viewport, the same work list, while p2 is still in flight.
        q.start(this, "chapter-1", chapter, current = "p2", limit = 2)
        gate.complete(Unit)
        yield()
        assertEquals("the page after it is still reached", listOf("p2", "p3"), seen)
    }

    /** A scroll that moves the head of the work on is still a re-aim: the run it replaces is the one on an old page. */
    @Test fun askingForDifferentPagesReplacesTheRun() = runBlocking {
        val seen = mutableListOf<String>()
        val gate = CompletableDeferred<Unit>()
        var oldRunExited = false
        val q = PrepareAheadQueue(
            cached = { false },
            translate = { identity ->
                seen += identity
                if (identity == "p1") try {
                    gate.await()
                } finally {
                    oldRunExited = true
                }
                1f
            },
        )
        q.start(this, "chapter-1", chapter, current = "p1", limit = 2)
        yield()
        assertEquals(listOf("p1"), seen)
        q.start(this, "chapter-1", chapter, current = "p4", limit = 2)
        yield()
        assertTrue("the suspended old page was cancelled without releasing it", oldRunExited)
        assertEquals(listOf("p1", "p4", "p5"), seen)
    }

    @Test fun aRunReportsTheChapterItIsPreparingFor() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val q = PrepareAheadQueue(cached = { false }, translate = { gate.await(); 1f })
        q.start(this, "chapter-7", chapter, current = "p1", limit = 1)
        yield()
        assertEquals("chapter-7", q.preparingFor())
        gate.complete(Unit)
        yield()
        assertNull(q.preparingFor())
    }

    /**
     * The queue on a connection the setting does not allow: nothing is fetched, and nothing is even started. This is the
     * mobile-data case, and it is the whole reason the queue asks before each page.
     */
    @Test fun aQueueThatMayNotRunPreparesNothing() = runBlocking {
        val seen = mutableListOf<String>()
        val q = PrepareAheadQueue(cached = { false }, allowed = { false }, translate = { seen += it; 1f })
        q.start(this, "chapter-1", chapter, current = "p1", limit = 4)
        yield()
        assertEquals(emptyList<String>(), seen)
    }

    @Test fun aFortyScreenBudgetStillStopsAfterEightImages() = runBlocking {
        val pages = (1..12).map { "p$it" }
        val seen = mutableListOf<String>()
        val q = PrepareAheadQueue(cached = { false }, translate = { seen += it; 1f })
        q.start(this, "chapter-1", pages, current = "p1", limit = 40, budgetScreens = 40)
        yield()
        assertEquals(pages.take(8), seen)
    }

    @Test fun aSpentBudgetFinishesWithoutStartingTheNextImage() = runBlocking {
        val seen = mutableListOf<String>()
        var finished = false
        val q = PrepareAheadQueue(cached = { false }, translate = { seen += it; 2f })
        q.start(this, "chapter-1", chapter, current = "p1", limit = 4, budgetScreens = 2,
            onFinished = { finished = true })
        yield()
        assertEquals(listOf("p1"), seen)
        assertTrue(finished)
    }

    /**
     * A chapter that started on Wi-Fi and carried on into mobile data: the page being translated when the connection
     * changed is finished, and the ones behind it are not started.
     */
    @Test fun losingTheConnectionStopsTheRunWhereItIs() = runBlocking {
        val seen = mutableListOf<String>()
        var allowed = true
        val q = PrepareAheadQueue(
            cached = { false },
            allowed = { allowed },
            translate = { identity ->
                seen += identity
                allowed = false
                1f
            },
        )
        q.start(this, "chapter-1", chapter, current = "p1", limit = 4)
        yield()
        assertEquals(listOf("p1"), seen)
    }
}
