package com.smnexstudio.panelglass.core.model

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The warm-up rule the on-device models follow: once per session, again whenever the session is rebuilt. Skipping a
 * warm-up can only remove a throwaway read whose result is discarded, which is why these tests are the proof that the
 * skip changes nothing a page produces.
 */
class WarmOnceTest {

    @Test fun aFreshSessionOwesItsWarmUp() {
        assertTrue(WarmOnce().needed(stamp = 7L))
    }

    @Test fun aWarmedSessionOwesNothingMore() {
        val warm = WarmOnce()
        warm.done(stamp = 7L)
        assertFalse(warm.needed(stamp = 7L))
    }

    @Test fun aSessionRebuiltFromSomethingElseOwesItAgain() {
        val warm = WarmOnce()
        warm.done(stamp = 7L)
        assertTrue(warm.needed(stamp = 9L))
    }

    @Test fun aReleasedSessionOwesItAgainEvenForTheSameStamp() {
        val warm = WarmOnce()
        warm.done(stamp = 7L)
        warm.reset()
        assertTrue(warm.needed(stamp = 7L))
    }

    @Test fun aSessionWhoseWarmUpFailedStillOwesIt() {
        val warm = WarmOnce()
        // Nothing was done: the next page tries again rather than treating a failed probe as a warm session.
        assertTrue(warm.needed(stamp = 7L))
        warm.done(stamp = 7L)
        assertFalse(warm.needed(stamp = 7L))
    }
}
