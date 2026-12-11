package com.smnexstudio.panelglass.core.ocr

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * A detector that failed to load is tried again on a later page instead of being off for the life of the process, and
 * a broken model is not reloaded on every page.
 */
class RetryGateTest {
    @Test fun theFirstAttemptAlwaysRuns() {
        assertTrue(RetryGate.shouldAttempt(now = 1_000L, lastAttemptAt = 0L))
    }

    @Test fun aFailureIsNotRetriedOnTheNextPage() {
        assertFalse(RetryGate.shouldAttempt(now = 1_000L, lastAttemptAt = 900L))
    }

    @Test fun theNextPageAfterTheGapTriesAgain() {
        assertTrue(RetryGate.shouldAttempt(now = 1_000L, lastAttemptAt = 1_000L - RetryGate.MIN_GAP_MS))
        assertFalse(RetryGate.shouldAttempt(now = 1_000L, lastAttemptAt = 1_000L - RetryGate.MIN_GAP_MS + 1))
    }
}
