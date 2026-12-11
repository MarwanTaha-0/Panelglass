package com.smnexstudio.panelglass.feature.studio.source

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * One start at a time on the Mihon screen.
 *
 * The window this closes is the one before anything is on screen: the questions read both folders first, so a second tap
 * on Start in that time is a second copy of the same series and a second run on the engine he pays for.
 */
class StartLatchTest {

    @Test
    fun aSecondStartIsRefusedWhileTheFirstIsInFlight() {
        val latch = StartLatch()
        assertTrue("the first start takes it", latch.take())
        assertFalse("a tap during the questions is not another batch", latch.take())
        assertTrue("and the first one is still the one that holds it", latch.busy)
    }

    @Test
    fun theNextStartIsAllowedOnceTheBatchIsWithTheRunner() {
        val latch = StartLatch()
        latch.take()
        latch.release()
        assertFalse("nothing is in flight once the start let go", latch.busy)
        assertTrue("so the next series can be started", latch.take())
    }

    @Test
    fun lettingGoTwiceIsNotAStart() {
        val latch = StartLatch()
        latch.take()
        latch.release()
        latch.release()
        assertTrue(latch.take())
        assertFalse("the latch is still a latch after a second release", latch.take())
    }
}
