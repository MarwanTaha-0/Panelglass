package com.smnexstudio.panelglass.feature.browser

import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.KeyTrouble
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The bar offers Resume exactly where a walk stopped and left a place to carry on from, and nowhere else.
 *
 * The two stops that leave that place are covered separately: one provider refusing the call, and every one of his own
 * keys refusing it the same way. The second is the one that used to be missed, because the control was keyed on the
 * failure's shape instead of on the remembered stop, so the line above it promised a Resume the bar did not have.
 */
class ReaderResumeOfferTest {

    private fun stoppedAt(failure: EngineFailure) = ScreenSession(
        active = true,
        error = "stopped",
        failure = failure,
        scan = null,
        scanStoppedAt = 840,
    )

    @Test
    fun aRateLimitThatStoppedTheWalkOffersResume() {
        assertTrue(
            "a rate limit that stopped the scan left a place to carry on from, and the bar offers nothing",
            stoppedAt(EngineFailure.RateLimited(EngineId.GEMINI)).offersResume(),
        )
    }

    @Test
    fun everyKeyRefusingTheSameWayAlsoOffersResume() {
        // The scan stops for this failure too, and its line reads "Resume carries on from this spot".
        val exhausted = EngineFailure.CustomKeysExhausted(
            EngineId.CUSTOM,
            keys = listOf(
                KeyTrouble("key 1", EngineFailure.RateLimited(EngineId.CUSTOM)),
                KeyTrouble("key 2", EngineFailure.RateLimited(EngineId.CUSTOM)),
            ),
        )
        assertTrue(
            "every key was refused for the same rate limit, so the walk stopped with a place to carry on from",
            stoppedAt(exhausted).offersResume(),
        )
    }

    @Test
    fun aRunningWalkOffersNothing() {
        assertFalse(
            "a walk in progress has Cancel scan, not Resume",
            ScreenSession(active = true, scan = ScanProgress(step = 3, steps = 40)).offersResume(),
        )
    }

    @Test
    fun aSessionThatNeverStoppedOffersNothing() {
        assertFalse(
            "nothing stopped, so there is nothing to carry on from",
            ScreenSession(active = true, working = true).offersResume(),
        )
    }
}
