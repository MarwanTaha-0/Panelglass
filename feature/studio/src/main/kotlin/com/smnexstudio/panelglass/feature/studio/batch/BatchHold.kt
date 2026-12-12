package com.smnexstudio.panelglass.feature.studio.batch

import javax.inject.Inject
import javax.inject.Singleton

/**
 * The chapters a batch is holding right now, as the runner sees them, in memory.
 *
 * The record in [com.smnexstudio.panelglass.core.data.prefs.SettingsRepository] lags the queue it is written from: it
 * is written after the batch has already taken the room, so anything that asks the record "is this chapter free" can be
 * answered no when the batch took it a moment ago. The runner feeds this on every change, so the answer is the live
 * one, and reading it costs no disk.
 *
 * [held] is null until a batch has been seen in this process, and that null is the answer a fresh process needs: with
 * no live queue to ask, the record is still the right source.
 */
@Singleton
class BatchHold @Inject constructor() {
    @Volatile private var chapters: Set<Long>? = null

    /** The chapters held now, or null when this process has not seen a batch at all. */
    fun held(): Set<Long>? = chapters

    /** Replaces what is held; the runner calls this whenever its queue changes. */
    fun feed(chapters: Set<Long>) {
        this.chapters = chapters
    }
}
