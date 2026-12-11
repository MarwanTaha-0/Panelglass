package com.smnexstudio.panelglass.core.data.block

import com.smnexstudio.panelglass.core.data.work.StopSignal

/**
 * Fetches the ad and pop-up block lists now, rather than at the daily refresh (Settings > Sites > Block lists).
 * The lists live in `feature:browser` (`BlockListRepository`), which binds this; Settings only asks for an update.
 */
interface BlockListUpdater {
    /**
     * Fetches the lists now, stopping between sources when [stop] is asked for.
     *
     * Three outcomes and not a boolean, because "stopped" is not "failed": a list cancelled before it arrived leaves
     * the list already in use, and telling him the update failed would blame the network for his own tap.
     */
    suspend fun updateNow(stop: StopSignal = StopSignal()): BlockListOutcome
}

/** How an update ended. */
enum class BlockListOutcome {
    /** A fresh list replaced a cached one. */
    UPDATED,

    /** Every source failed. */
    FAILED,

    /** He stopped it. What was already fetched stays cached; nothing was half-written. */
    STOPPED,
}
