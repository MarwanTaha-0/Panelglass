package com.smnexstudio.panelglass.core.engine

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import java.util.concurrent.atomic.AtomicInteger

/**
 * The waits happening inside one piece of work, so a watchdog can leave them out of its cap without leaving out another
 * surface's waits.
 *
 * A stage's cap is about one page: a page that is slow is a page to give up on. A wait the app chose - the per-minute
 * budget holding a request back, or a provider's own Retry-After - is not slowness, so the cap gives that time back. The
 * count used to be global, which meant a Studio batch waiting on the budget also gave time back to the reader's page: a
 * reader that had genuinely stalled never failed, because something else, somewhere, was waiting.
 *
 * A ledger rides the coroutine context of the work it belongs to ([WaitScope]); the engine layer increments the ledger it
 * finds there, and the watchdog that created it reads it.
 */
class WaitLedger {
    private val waiting = AtomicInteger()

    /** Whether this piece of work is inside a wait the app or the provider chose. */
    val isWaiting: Boolean get() = waiting.get() > 0

    fun enter() { waiting.incrementAndGet() }
    fun leave() { waiting.decrementAndGet() }
}

/** The ledger of the work running in this coroutine, when there is one. */
class WaitScope(val ledger: WaitLedger) : AbstractCoroutineContextElement(WaitScope) {
    companion object Key : CoroutineContext.Key<WaitScope>
}

/** The ledger this coroutine's waits belong to, or null when nothing is watching it. */
internal val kotlin.coroutines.CoroutineContext.waitLedger: WaitLedger? get() = this[WaitScope]?.ledger
