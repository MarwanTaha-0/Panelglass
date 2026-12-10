package com.smnexstudio.panelglass.feature.browser

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pages the reader prepares below the one on screen, and when it stops. */
class PrepareAheadQueueTest {

    private val chapter = listOf("p1", "p2", "p3", "p4", "p5")

    @Test fun thePagesBelowTheOneOnScreenAreTheNextOnesInTheChapter() {
        val q = PrepareAheadQueue(cached = { false }, translate = {})
        assertEquals(listOf("p3", "p4", "p5"), q.pagesBelow(chapter, current = "p2", limit = 3))
    }

    @Test fun thePageOnScreenIsNeverInTheQueue() {
        val q = PrepareAheadQueue(cached = { false }, translate = {})
        val work = q.pagesBelow(chapter, current = "p3", limit = 5)
        assertTrue(work.none { it == "p3" })
        assertEquals(listOf("p4", "p5"), work)
    }

    @Test fun pagesAlreadyInTheCacheAreSkipped() {
        val q = PrepareAheadQueue(cached = { it == "p4" }, translate = {})
        assertEquals(listOf("p3", "p5"), q.pagesBelow(chapter, current = "p2", limit = 3))
    }

    @Test fun zeroMeansNothingIsPrepared() {
        val q = PrepareAheadQueue(cached = { false }, translate = {})
        assertEquals(emptyList<String>(), q.pagesBelow(chapter, current = "p1", limit = 0))
    }

    @Test fun anUnknownCurrentPagePreparesNothing() {
        val q = PrepareAheadQueue(cached = { false }, translate = {})
        assertEquals(emptyList<String>(), q.pagesBelow(chapter, current = null, limit = 3))
        assertEquals(emptyList<String>(), q.pagesBelow(chapter, current = "gone", limit = 3))
    }

    @Test fun theQueueWorksThroughThePagesOneAtATimeInOrder() = runBlocking {
        val seen = mutableListOf<String>()
        val q = PrepareAheadQueue(cached = { false }, translate = { seen += it })
        q.start(this, "chapter-1", chapter, current = "p2", limit = 2)
        yield()
        assertEquals(listOf("p3", "p4"), seen)
    }

    @Test fun leavingTheChapterStopsThePagesThatWereNotReached() = runBlocking {
        val seen = mutableListOf<String>()
        val gate = CompletableDeferred<Unit>()
        val q = PrepareAheadQueue(
            cached = { false },
            translate = { identity ->
                seen += identity
                if (identity == "p3") gate.await()
            },
        )
        q.start(this, "chapter-1", chapter, current = "p2", limit = 3)
        yield()
        assertEquals(listOf("p3"), seen)
        q.cancel()
        gate.complete(Unit)
        yield()
        assertEquals(listOf("p3"), seen)
        assertNull(q.preparingFor())
    }

    @Test fun aScrollReAimsTheRunInsteadOfFinishingPagesHePassed() = runBlocking {
        val seen = mutableListOf<String>()
        val q = PrepareAheadQueue(cached = { false }, translate = { seen += it })
        q.start(this, "chapter-1", chapter, current = "p1", limit = 3)
        yield()
        q.start(this, "chapter-1", chapter, current = "p4", limit = 3)
        yield()
        assertEquals(listOf("p2", "p3", "p4", "p5"), seen)
    }

    @Test fun aFailingPageDoesNotStopTheOnesAfterIt() = runBlocking {
        val seen = mutableListOf<String>()
        val q = PrepareAheadQueue(
            cached = { false },
            translate = { identity ->
                seen += identity
                if (identity == "p3") error("engine refused this page")
            },
        )
        q.start(this, "chapter-1", chapter, current = "p2", limit = 3)
        yield()
        assertEquals(listOf("p3", "p4", "p5"), seen)
    }

    @Test fun aRunReportsTheChapterItIsPreparingFor() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val q = PrepareAheadQueue(cached = { false }, translate = { gate.await() })
        q.start(this, "chapter-7", chapter, current = "p1", limit = 1)
        yield()
        assertEquals("chapter-7", q.preparingFor())
        gate.complete(Unit)
        yield()
        assertNull(q.preparingFor())
    }
}
