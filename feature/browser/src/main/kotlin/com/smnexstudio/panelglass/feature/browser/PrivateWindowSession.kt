package com.smnexstudio.panelglass.feature.browser

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * What the device back button does in a private window.
 *
 * [HISTORY] walks the page history, which is what a browser does and what he asked for: back is the page's back until
 * there is no page behind it. [CLOSE] is the only one that leaves the window, and leaving is what wipes.
 */
enum class PrivateBack { HISTORY, CLOSE }

/** Back walks the history while there is one, and leaves the window only when there is nothing behind the page. */
fun privateBackAction(canGoBack: Boolean): PrivateBack = if (canGoBack) PrivateBack.HISTORY else PrivateBack.CLOSE

/**
 * The private window's session, and the one place that decides whether leaving it wipes.
 *
 * He settled three exits and they are not the same path: back at the end of the history closes and wipes with no
 * question; the X asks whether to step out or close completely; and stepping out wipes nothing and leaves the session
 * reachable, on the same page, from a marker in the reader.
 *
 * So there is one close that wipes ([close]) and one step-out that does not ([stepOut]), and the only thing that tells
 * them apart is whether a page is parked here when the window goes away. That is deliberately a single fact rather than
 * a flag on each exit: a wipe attached to one button's click handler is exactly the bug this replaces, because the
 * device back button never goes through that handler.
 *
 * Nothing here is written to disk. A parked session lives in memory, so killing the app leaves nothing behind and the
 * next launch starts a clean window with no page restored, which is what he was told.
 */
object PrivateWindowSession {
    private val _parkedUrl = MutableStateFlow<String?>(null)

    /** The page he stepped out from, or null when there is nothing to go back to. Read by the marker in the reader. */
    val parkedUrl: StateFlow<String?> = _parkedUrl.asStateFlow()

    /** Whether the window that is going away must take its traces with it: it must, unless he only stepped out. */
    fun leavingWipes(): Boolean = _parkedUrl.value == null

    /** He stepped out: the page stays reachable and nothing is wiped. */
    fun stepOut(url: String) {
        _parkedUrl.value = url
    }

    /** He closed it, or back left the end of the history: the parked page is forgotten and every surface is wiped. */
    fun close(store: PrivateWindowStore) {
        _parkedUrl.value = null
        wipePrivateWindow(store)
    }

    /** Forgets the parked page without wiping, for a session that never had a window to wipe. */
    fun clearParked() {
        _parkedUrl.value = null
    }
}
