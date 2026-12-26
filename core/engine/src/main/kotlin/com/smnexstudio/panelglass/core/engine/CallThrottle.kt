package com.smnexstudio.panelglass.core.engine

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A per-minute budget on the engine layer: how many calls may start in any sixty seconds.
 *
 * It is what stands between a batch and a provider's own rate limit. A batch runs page after page with no gap, which is
 * 40 calls a minute and more on a fast provider; the bucket lets a set number start and makes the next one wait only
 * until the window has room, so nothing is slowed down while the budget lasts and nothing is fired into a wall when it
 * does not.
 *
 * Off is the default and costs nothing: [acquire] returns at once when the limit is zero or less.
 */
@Singleton
class CallThrottle @Inject constructor() {
    private val mutex = Mutex()

    /** The starts still inside the window, oldest first. */
    private val starts = ArrayDeque<Long>()

    /** The clock, a seam for tests. */
    internal var now: () -> Long = System::currentTimeMillis

    /** The window a budget is counted over: a minute, shortened in tests so they do not sleep one. */
    internal var windowMs: Long = 60_000L

    /** Waits until a call may start under [perMinute], or returns at once when there is no limit. */
    suspend fun acquire(perMinute: Int) {
        if (perMinute <= 0) return
        while (true) {
            val wait = mutex.withLock {
                val t = now()
                while (starts.isNotEmpty() && t - starts.first() >= windowMs) starts.removeFirst()
                if (starts.size < perMinute) {
                    starts.addLast(t)
                    0L
                } else {
                    // Room opens when the oldest start leaves the window.
                    (starts.first() + windowMs - t).coerceAtLeast(1L)
                }
            }
            if (wait <= 0L) return
            // A wait is not a slow call: it is the app holding a request back on purpose, so the stage watchdog is told
            // about it and gives that time back instead of failing the page for it.
            waiting.incrementAndGet()
            // The work this wait belongs to, when it has a ledger: a reader's page must not be given time back because a
            // Studio batch, in another coroutine, is waiting on the same budget.
            val ledger = kotlin.coroutines.coroutineContext.waitLedger
            ledger?.enter()
            onWait?.invoke(true)
            try {
                delay(wait)
            } finally {
                ledger?.leave()
                waiting.decrementAndGet()
                onWait?.invoke(false)
            }
        }
    }

    companion object {
        /**
         * How many per-minute budget waits are in progress right now, across every engine and every screen.
         *
         * The stage watchdog reads this to leave the wait out of its cap: a page that is waiting for its own limit to
         * open is not a page whose engine has stalled. Read-only outside this class.
         */
        private val waiting = java.util.concurrent.atomic.AtomicInteger()
        val isWaiting: Boolean get() = waiting.get() > 0

        /**
         * Told when a wait starts (true) and when it lets go (false), so the screen can say it is waiting on the limit
         * instead of pretending to work. Null when nobody is watching.
         */
        @Volatile var onWait: ((Boolean) -> Unit)? = null
    }
}
