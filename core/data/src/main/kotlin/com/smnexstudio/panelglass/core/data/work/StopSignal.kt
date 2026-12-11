package com.smnexstudio.panelglass.core.data.work

import java.util.concurrent.atomic.AtomicBoolean

/**
 * The user's "stop" for work that is already running, read by that work between its own steps.
 *
 * Cancelling the coroutine would be shorter and would be wrong: a cancel lands wherever the thread happens to be,
 * including halfway through writing a file or between a list's fetch and its rename, so a stop would leave the phone in
 * a state a finished run never produces. This is asked at the points the work chooses - between sources, between
 * chapters, between files - so what a stop leaves behind is exactly what a run that had reached that point would have
 * left, and the work can say it stopped rather than claiming it finished.
 *
 * One instance per operation, so asking to stop one thing cannot stop another, and asking after the work is done does
 * nothing.
 */
class StopSignal {
    private val flag = AtomicBoolean(false)

    /** Asks the work to stop at its next step. Safe from any thread, and from the screen while the work runs. */
    fun ask() {
        flag.set(true)
    }

    /** Whether the stop has been asked for. The work reads this; nothing else should act on it. */
    fun asked(): Boolean = flag.get()
}
