package com.smnexstudio.panelglass.feature.browser

import com.smnexstudio.panelglass.core.model.EngineFailure

/**
 * The plan of a whole-page scan: where to stop, and what to keep.
 *
 * Pure logic, so it can be tested without a WebView: the scan loop in the reader only moves the page and asks the
 * pipeline to translate what is on screen.
 */
data class ScanProgress(val step: Int, val steps: Int, val gaps: Int = 0)

/**
 * A rate limit the scan is sitting out: how many seconds are left, counted from the wait the provider asked for. The
 * bar says it is waiting and for how long, and Stop stays live, so the pause is the app's own and not a hung run.
 */
data class ScanWait(val seconds: Int, val until: Long = 0L)

/**
 * The seconds still to wait, from the deadline rather than from a counter that ticks: a late or skipped tick then costs
 * nothing, because the next one reads the clock again. Rounded up, so it never says 0 while it is still waiting.
 */
fun remainingWaitSeconds(until: Long, now: Long): Int =
    (((until - now).coerceAtLeast(0L)) + 999L).toInt() / 1000

/** The page as measured now, in view pixels at the current zoom. */
data class PageMetrics(val pageHeight: Int, val viewportHeight: Int, val scrollY: Int)

object PageScanPlan {
    /** How much of the viewport one step covers; the rest overlaps, so a bubble cut by an edge is whole in the next. */
    const val STEP_FRACTION = 0.7f

    /** A very long page would take forever; the scan stops there. */
    const val MAX_STEPS = 120

    /** How far one step goes, in pixels. */
    fun stepPx(viewportHeight: Int): Int = (viewportHeight * STEP_FRACTION).toInt().coerceAtLeast(1)

    /** How far the page can be scrolled: its height less the viewport. */
    fun maxScrollY(pageHeight: Int, viewportHeight: Int): Int = (pageHeight - viewportHeight).coerceAtLeast(0)

    /**
     * The scroll offsets to capture: 0, one step, two steps, … and always the last one (the bottom of the page).
     * Ascending, without duplicates, at most [MAX_STEPS] of them.
     */
    fun positions(pageHeight: Int, viewportHeight: Int): List<Int> {
        val max = maxScrollY(pageHeight, viewportHeight)
        if (max <= 0) return listOf(0)
        val step = stepPx(viewportHeight)
        val out = ArrayList<Int>()
        var y = 0
        while (y < max && out.size < MAX_STEPS) {
            out += y
            y += step
        }
        // The bottom of the page is always one of the stops (the last step may jump over it).
        if (out.size < MAX_STEPS && out.lastOrNull() != max) out += max
        return out
    }

    /** How many stops a scan of this page has. */
    fun steps(pageHeight: Int, viewportHeight: Int): Int = positions(pageHeight, viewportHeight).size

    /**
     * The items to keep, with the ones farthest from the viewport dropped first until the total fits [budget]. The
     * original order is kept: the patches are drawn in the order they were made.
     */
    fun <T> evictFarthest(items: List<T>, budget: Long, bytes: (T) -> Long, distance: (T) -> Int): List<T> {
        if (items.isEmpty()) return items
        var total = items.sumOf(bytes)
        if (total <= budget) return items
        // The farthest first. Equally far ones go in the order they were made (the later one first), so the
        // result is the same every time.
        val byDistance = items.withIndex().sortedWith(
            compareByDescending<IndexedValue<T>>({ distance(it.value) }).thenByDescending { it.index },
        )
        val dropped = HashSet<Int>()
        for (entry in byDistance) {
            if (total <= budget) break
            dropped += entry.index
            total -= bytes(entry.value)
        }
        return items.filterIndexed { index, _ -> index !in dropped }
    }

    /** The page's URL without its #fragment, for "did the page change" checks. */
    fun pageKey(url: String): String = url.substringBefore('#')

    /** How far the page may miss a scroll target before it is taken for a page that does not scroll as a window. */
    const val SCROLL_EPSILON = 2

    /** Whether the page went where it was scrolled to: a page that scrolls inside an element stays put. */
    fun moved(target: Int, at: Int): Boolean = kotlin.math.abs(at - target) <= SCROLL_EPSILON

    /** The stop after [y]: one step further, never past the bottom of the page ([maxScrollY]). */
    fun nextStop(y: Int, maxScrollY: Int, viewportHeight: Int): Int = minOf(y + stepPx(viewportHeight), maxScrollY)

    /** At the bottom ([y]), whether a lazy page grew enough to be scrolled further. */
    fun grew(y: Int, newMaxScrollY: Int): Boolean = newMaxScrollY > y + 1

    /** Failures that end the scan at once: every further stop would fail the same way, and the bar offers the fix. */
    fun endsScan(f: EngineFailure?): Boolean =
        f is EngineFailure.MissingKey || f is EngineFailure.QuotaExceeded || f is EngineFailure.PackMissing

    /**
     * Failures worth another try at the same stop; any other failure leaves a gap.
     *
     * A rate limit belongs here with the busy and the dropped: the provider said "not now", not "never", and the scan
     * waits the number it asked for before asking again rather than moving on and spending the next stop's request on
     * the same refusal.
     */
    fun isTransient(f: EngineFailure?): Boolean =
        f is EngineFailure.Overloaded || f is EngineFailure.Network || f is EngineFailure.Unavailable ||
            f is EngineFailure.RateLimited

    /**
     * How long the scan waits before trying the same stop again after [f], in ms: a rate limit waits what the provider
     * asked for, capped at the one ceiling the engine layer also uses; anything else waits the scan's own short backoff.
     */
    fun retryWaitMs(f: EngineFailure, attempt: Int): Long = when (f) {
        // The engine layer already waited what the provider asked before it handed the refusal back, so the scan tries
        // the stop again at once rather than waiting a second time for the same number.
        is EngineFailure.RateLimited -> 0L
        else -> 2_000L * attempt
    }
}
