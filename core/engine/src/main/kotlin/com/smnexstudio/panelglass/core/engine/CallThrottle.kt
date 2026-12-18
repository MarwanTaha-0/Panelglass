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
            delay(wait)
        }
    }

}
