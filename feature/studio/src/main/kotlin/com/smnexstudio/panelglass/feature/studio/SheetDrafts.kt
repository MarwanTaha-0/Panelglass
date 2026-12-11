package com.smnexstudio.panelglass.feature.studio

import androidx.compose.runtime.mutableStateMapOf

/**
 * The drafts a screen keeps for the sheets it opens, held outside the sheet itself.
 *
 * A sheet used to own its draft, so closing it threw the typing away, and the row it is handed comes from a live flow,
 * so a background write restarted the form and took the typing with it. The screen owns the draft instead: the sheet
 * reads it, reports every edit here, and closing is only a way to look at the page again. It is dropped in exactly two
 * places, saving and the discard action, which are the two the user means as a decision.
 *
 * Plain Kotlin on purpose: a `ModalBottomSheet` draws its content in a window of its own, so a Compose test cannot
 * reliably reach the fields, and this is the part worth holding still anyway.
 */
class SheetDrafts<T> {
    private val drafts = mutableStateMapOf<Long, T>()

    /** What the sheet should show: the draft he already started, or the row as it stands now. */
    fun shown(id: Long, row: T): T = drafts[id] ?: row

    /** The draft as it stands, or null when there is none: for a sheet that takes an optional draft. */
    fun shownOrNull(id: Long): T? = drafts[id]

    /** An edit, kept by the screen rather than by the sheet. */
    fun keep(id: Long, draft: T) {
        drafts[id] = draft
    }

    /** Saving, or the discard action: the two moments the draft stops being one. */
    fun drop(id: Long) {
        drafts.remove(id)
    }

    /** Whether an unsaved draft exists, which is what shows the discard action. */
    fun has(id: Long): Boolean = drafts.containsKey(id)
}
