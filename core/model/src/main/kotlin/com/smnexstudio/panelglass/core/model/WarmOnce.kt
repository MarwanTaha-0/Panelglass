package com.smnexstudio.panelglass.core.model

/**
 * Whether a model session still owes its warm-up read.
 *
 * The first page of a session pays for paging the weights in and for the runtime's first-run allocations, and a short
 * throwaway read makes that page cheaper at the cost of one wasted inference. Every page after it would pay that same
 * cost for nothing, so the warm-up runs once per session: [needed] is false while the session is the one that was
 * warmed, and true again as soon as the session is rebuilt ([reset]) or the thing it was built from changes ([stamp],
 * a model file version or a language).
 *
 * In memory only, deliberately: a process that starts, including one resuming a batch, has no session yet and warms on
 * its first page.
 */
class WarmOnce {
    @Volatile private var stamp: Any? = null
    @Volatile private var warm = false

    /** True while the session built from [stamp] has not been warmed. */
    fun needed(stamp: Any?): Boolean = !warm || this.stamp != stamp

    /** The warm-up read for the session built from [stamp] has run. */
    fun done(stamp: Any?) {
        this.stamp = stamp
        warm = true
    }

    /** The session is gone: the next page warms again. */
    fun reset() {
        warm = false
        stamp = null
    }
}
