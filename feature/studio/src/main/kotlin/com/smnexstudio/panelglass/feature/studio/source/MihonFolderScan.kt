package com.smnexstudio.panelglass.feature.studio.source

import android.os.CancellationSignal
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The scan of the folder on screen, with a way out of a read that never comes back.
 *
 * A DocumentsProvider query and an archive read are blocking calls that take no cancellation: one of them that never
 * returns leaves the screen on [MihonUi.Scanning] with nothing to say, which is what a folder on a card that has gone
 * quiet looked like. A scan is also allowed to take minutes - a big library is a lot of folders - so the thing watched
 * is *movement*, not the clock: the walk reports every folder it opens, and only a whole window with no folder opened
 * ends the wait. A slow folder keeps its scan; a silent one gives the screen back.
 *
 * The read runs beside the screen's refresh job rather than inside it, so the wait can end without joining a call that
 * ignores cancellation. At most one read per tab is in flight: a retry cannot pile a second read onto a stuck one, and a
 * stuck Save read does not hold up the Source tab. A late worker only ever returns a value; it never writes the screen.
 */
internal class MihonFolderScan(private val idleMs: Long = 90_000L) {
    private val source = Semaphore(1)
    private val save = Semaphore(1)

    /**
     * [scan]'s answer, or null when it stopped moving for a whole window.
     *
     * [scan] is handed the step to call as it opens each folder or chapter. A failure is rethrown here so the screen can
     * say what it was; the null answer is only ever "it went quiet", which the screen says in its own words.
     */
    suspend fun <T : Any> read(scope: CoroutineScope, side: MihonSide, scan: suspend (step: () -> Unit) -> T): T? {
        val gate = if (side == MihonSide.SAVE) save else source
        val steps = AtomicInteger()
        // The one thing a provider query listens to. Cancelled when the screen stops waiting for the read. Absent where
        // there is no device under the class: a unit test runs against the framework's stubs, which answer nothing, so
        // both building the handle and cancelling it are attempted and a stub leaves the read exactly as it was.
        val signal = runCatching { CancellationSignal() }.getOrNull()
        val worker = scope.async(Dispatchers.IO) {
            gate.withPermit {
                // Nothing the folder does may cancel the screen's own scope: a provider refusing one folder is a scan
                // that failed, which the refresh reports, not a screen that stops working.
                try {
                    val context = signal?.let { ScanSignal(it) } ?: kotlin.coroutines.EmptyCoroutineContext
                    Result.success(withContext(context) { scan { steps.incrementAndGet() } })
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (failure: Throwable) {
                    Result.failure(failure)
                }
            }
        }
        try {
            var seen = 0
            while (true) {
                val settled = withTimeoutOrNull(idleMs) { worker.await() }
                if (settled != null) return settled.getOrThrow()
                if (steps.get() == seen) return null
                seen = steps.get()
            }
        } finally {
            runCatching { signal?.cancel() }
            worker.cancel()
        }
    }
}
