package com.smnexstudio.panelglass.core.engine

import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicInteger

/**
 * A wait the provider itself asked for, counted while it happens.
 *
 * A `429` with a `Retry-After` is the provider telling the app to come back in a given number of seconds, and
 * [EngineRetry] honours that number up to a minute. That sleep is not a stalled engine: the reply already arrived, and
 * the app is doing exactly what it was told. But the reader's watchdog cannot tell a sleep from a hang by looking at the
 * clock, so a page whose provider asked for 40 s was failed at 25 s with "too long" - the one failure the retry existed
 * to prevent.
 *
 * The counter is what the stage watchdog reads, the same way it reads [CallThrottle.isWaiting] for the app's own
 * per-minute budget wait: a wait neither the page nor the engine chose to spend on work is not charged against the cap.
 */
object ProviderWait {
    private val waiting = AtomicInteger()

    /** Whether any call, anywhere, is inside a wait the provider asked for. Read-only outside this object. */
    val isWaiting: Boolean get() = waiting.get() > 0

    /**
     * Sleep for [waitMs] with the wait counted, so a watchdog over this call leaves that time out of its cap.
     *
     * A cancellation (Stop, or the watchdog giving up on something else) still ends the wait and still decrements: the
     * count says "a wait is happening", never "a wait happened once".
     */
    suspend fun during(waitMs: Long) {
        waiting.incrementAndGet()
        val ledger = kotlin.coroutines.coroutineContext.waitLedger
        ledger?.enter()
        try {
            delay(waitMs)
        } finally {
            ledger?.leave()
            waiting.decrementAndGet()
        }
    }
}
