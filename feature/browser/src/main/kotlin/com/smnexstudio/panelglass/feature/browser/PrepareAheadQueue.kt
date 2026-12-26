package com.smnexstudio.panelglass.feature.browser

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * Prepares the pages below the one he is reading, so scrolling down finds a translated page instead of a spinner.
 *
 * The unit is the page image, not the viewport: he scrolls inside a chapter, so the queue works through the next images
 * in the same chapter, in document order, strictly one at a time, starting with the current image. Anything already
 * in the prepared store is skipped rather than translated again.
 *
 * The whole run is cancelled when he leaves the chapter or the site, and a new run always replaces the old one, so the
 * queue can never be working on a chapter he has moved away from.
 */
class PrepareAheadQueue(
    /** Whether this page identity is already translated and stored, in which case there is nothing to do for it. */
    private val cached: (String) -> Boolean,
    /**
     * Whether the queue may work now. Asked again for every page, because the connection can change while a chapter is
     * being read: a run that started on Wi-Fi stops where it is instead of finishing its list on mobile data.
     */
    private val allowed: () -> Boolean = { true },
    /**
     * Translates one page identity and stores the result, returning how many screens that page turned out to be.
     *
     * The budget is measured in screens, not pages: four screens is several short pages on one site and one long one on
     * another, and a page whose windows run past the budget is left partly prepared rather than refused.
     */
    private val translate: suspend (String) -> Float,
) {
    private var chapter: String? = null
    private var job: Job? = null
    internal data class Report(val active: String? = null, val pending: List<String> = emptyList(),
        val done: Int = 0, val screens: Float = 0f, val stop: String = "none")
    internal var report = Report()
        private set

    /**
     * The pages the run in progress has not started yet, the one it is on first; empty when nothing is running.
     *
     * It is what a second [start] is compared against: the run is left alone while the page it is paying for is still
     * the first page the new work asks for.
     */
    private var pending: List<String> = emptyList()

    /**
     * The identities a run should work through, starting at [current] itself.
     *
     * Marwan's requirement: preparation starts at the page he is standing on, not the one after it. The page on screen is
     * read the same whole-image way as the ones ahead of it, which is also what removes the quality difference between a
     * page that was prepared and a page that was translated from the viewport.
     */
    fun pagesFrom(pages: List<String>, current: String?, limit: Int): List<String> {
        if (limit <= 0 || current == null) return emptyList()
        val at = pages.indexOf(current)
        if (at < 0) return emptyList()
        return pages.drop(at).take(limit).filterNot(cached)
    }

    /**
     * Starts preparing at [current] and continues down.
     *
     * A scroll re-aims the queue at what is now below the screen instead of finishing pages he has passed. A viewport
     * that translates again without moving on - the same page captured twice, a scroll of a few pixels - asks for the
     * same list it asked for a moment ago, and the run in progress is left where it is: it is already translating the
     * first page of that list, and cancelling it to rebuild the same list threw that page away after paying for it.
     * The run keeps its own list, which starts at the same page and is the same pages below it.
     */
    fun start(
        scope: CoroutineScope,
        chapter: String,
        pages: List<String>,
        current: String?,
        limit: Int,
        budgetScreens: Int = Int.MAX_VALUE,
        /**
         * The most pages one run may prepare, whatever the screen budget says.
         *
         * A churn guard, not a memory guard: the patch store is capped in bytes, so a site of short pages could otherwise
         * prepare more pages than it holds and evict the oldest before he ever reaches them, paying for them twice.
         */
        maxPages: Int = MAX_PAGES,
        /** Called on normal completion or when a cap is reached, not when work is cancelled or disallowed. */
        onFinished: () -> Unit = {},
    ) {
        val work = pagesFrom(pages, current, limit)
        if (job?.isActive == true && this.chapter == chapter && work.isNotEmpty() && pending.firstOrNull() == work.first()) return
        cancel()
        this.chapter = chapter
        if (work.isEmpty()) return
        pending = work
        report = Report(pending = work, stop = "running")
        job = scope.launch {
            var screens = 0f
            // Pages that actually prepared. A page whose translation threw is not one of them: counting it made the
            // progress line say a page was ready when it was not, and the count is what he reads as "done".
            var prepared = 0
            for ((index, identity) in work.withIndex()) {
                pending = work.subList(index, work.size)
                ensureActive()
                // Per page, not once at the start: the phone can drop off Wi-Fi in the middle of a chapter, and the
                // pages he has not reached yet are the ones that would be paid for out of his mobile data.
                if (!allowed()) {
                    report = report.copy(active = null, stop = "disallowed")
                    return@launch
                }
                // The budget gates starting a page, never finishing one: a page already begun is left as far as it got.
                if (screens >= budgetScreens || index >= maxPages) {
                    report = report.copy(active = null, stop = if (screens >= budgetScreens) "screen-budget" else "image-cap")
                    break
                }
                report = report.copy(active = identity, pending = work.drop(index + 1))
                val used = try { translate(identity) } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: Exception) { null }
                // A page that failed costs no screen and is not counted as prepared; the failure itself still surfaces
                // where it did before, on that page when he reaches it.
                if (used != null) { screens += used; prepared++ }
                report = report.copy(active = null, screens = screens, done = prepared)
            }
            ensureActive()
            if (report.stop == "running") report = report.copy(stop = "window-finished")
            onFinished()
        }
    }

    /** Stops the run in progress, for leaving the chapter, leaving the site, or turning the setting off. */
    fun cancel() {
        if (job?.isActive == true) report = report.copy(active = null, stop = "cancelled")
        job?.cancel()
        job = null
        chapter = null
        pending = emptyList()
    }

    // Unused in the app: only a test asks. Kept as the queue's own report of what it is working on.
    /** The chapter a run is preparing for, or null when nothing is running. */
    fun preparingFor(): String? = if (job?.isActive == true) chapter else null

    companion object {
        /** About what the patch store holds at 24 MB with ordinary pages: beyond it, pages are paid for and evicted. */
        const val MAX_PAGES = 8
    }
}
