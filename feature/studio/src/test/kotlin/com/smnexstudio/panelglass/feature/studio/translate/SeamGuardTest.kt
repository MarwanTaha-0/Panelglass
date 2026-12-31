package com.smnexstudio.panelglass.feature.studio.translate

import com.smnexstudio.panelglass.core.model.EngineId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The guard that keeps a chapter from paying a call per page for a unit its engine keeps dropping.
 *
 * The unit rides inside the page's own call, so a page that carries one costs nothing extra. When the engine drops it
 * the unit is sent once on its own, and that call is only worth paying for an engine that answers it: two pages in a
 * row without a unit is the engine, and the rest of the chapter goes without rather than paying again and again. A
 * unit that comes back is an engine that answers, and the count starts over.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SeamGuardTest {

    @Test fun onePageWithoutAUnitIsAPageNotAPattern() {
        val guard = SeamGuard()
        guard.record(answered = false, engine = EngineId.GOOGLE)
        assertTrue("a second page is still worth asking", guard.asks)
        assertEquals(null, guard.droppedBy)
    }

    @Test fun twoPagesInARowStopTheRetryForTheChapter() {
        val guard = SeamGuard()
        guard.record(answered = false, engine = EngineId.GOOGLE)
        guard.record(answered = false, engine = EngineId.GOOGLE)
        assertFalse("the engine has dropped it twice in a row", guard.asks)
        assertEquals(EngineId.GOOGLE, guard.droppedBy)
    }

    /** A unit that comes back is the engine answering it: the count is the run of pages without one, not a total. */
    @Test fun aUnitThatComesBackClearsTheCount() {
        val guard = SeamGuard()
        guard.record(answered = false, engine = EngineId.GOOGLE)
        guard.record(answered = true, engine = EngineId.GOOGLE)
        guard.record(answered = false, engine = EngineId.GOOGLE)
        assertTrue("one page after an answer is not a pattern", guard.asks)
    }

    /** The chapter's line says how many pages went without their unit, which is the number the guard exists to bound. */
    @Test fun theChapterCountsThePagesItWentWithout() {
        val guard = SeamGuard()
        guard.record(answered = false, engine = EngineId.GOOGLE)
        guard.record(answered = false, engine = EngineId.GOOGLE)
        repeat(3) { guard.skipped() }
        assertEquals(3, guard.skipped)
        assertEquals("the engine that made it stop is named for the chapter's line", EngineId.GOOGLE, guard.droppedBy)
    }
}
