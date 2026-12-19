package com.smnexstudio.panelglass.feature.browser

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The wait's number is the time still to wait, read from the deadline on every tick.
 *
 * A counter that subtracts one per tick drifts: a late tick, a dropped frame or a suspended process leaves it saying a
 * number that is no longer true. Reading the clock again cannot drift, and it is what the line shows.
 */
class WaitCountdownTest {

    private val t0 = 1_000_000L

    @Test
    fun theNumberFallsWithTheClockAndNeverGoesBelowZero() {
        assertEquals(45, remainingWaitSeconds(t0 + 45_000, t0))
        assertEquals(44, remainingWaitSeconds(t0 + 44_000, t0))
        assertEquals(1, remainingWaitSeconds(t0 + 1, t0))
        assertEquals(0, remainingWaitSeconds(t0, t0))
        assertEquals(0, remainingWaitSeconds(t0 - 5_000, t0))
    }

    @Test
    fun aPartialSecondIsRoundedUpSoItNeverSaysZeroWhileItIsStillWaiting() {
        assertEquals(1, remainingWaitSeconds(t0 + 1, t0))
        assertEquals(2, remainingWaitSeconds(t0 + 1_001, t0))
        assertEquals(46, remainingWaitSeconds(t0 + 45_001, t0))
    }

    @Test
    fun aLateTickCostsNothingBecauseTheClockIsReadAgain() {
        // Two ticks 30 s apart, as a suspended app would give: the number is the real remaining time, not 45 minus 2.
        val until = t0 + 45_000
        assertEquals(45, remainingWaitSeconds(until, t0))
        assertEquals(15, remainingWaitSeconds(until, t0 + 30_000))
        assertEquals(0, remainingWaitSeconds(until, t0 + 45_000))
    }
}
