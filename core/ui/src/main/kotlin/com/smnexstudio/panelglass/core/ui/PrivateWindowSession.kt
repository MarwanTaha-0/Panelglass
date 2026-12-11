package com.smnexstudio.panelglass.core.ui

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
 * reachable, on the same page, from a marker in the Sites window.
 *
 * So there is one close that wipes ([close]) and one step-out that does not ([stepOut]), and the only thing that tells
 * them apart is whether a page is parked here when the window goes away. That is deliberately a single fact rather than
 * a flag on each exit: a wipe attached to one button's click handler is exactly the bug this replaces, because the
 * device back button never goes through that handler.
 *
 * The wipe itself is passed in rather than named here, because what a WebView keeps is the browser module's business and
 * this object is read by the Sites window too. Nothing here is written to disk: a parked session lives in memory, so
 * killing the app leaves nothing behind and the next launch starts a clean window with no page restored.
 */
object PrivateWindowSession {
    private val _parkedUrl = MutableStateFlow<String?>(null)

    /**
     * The page the private window on screen is showing, held in memory only.
     *
     * It is what the window opens on, and it is deliberately not part of the route: the route survives a process death
     * through Android's saved state, and a page that came back that way is a private page the app kept. In memory, a
     * window restored after a kill finds nothing to open and the Sites window is what he sees.
     */
    private val _current = MutableStateFlow<String?>(null)

    /** The page the open private window is on; null when no private window is open. */
    val current: StateFlow<String?> = _current.asStateFlow()

    /** The page he stepped out from, or null when there is nothing to go back to. Read by the marker in the reader. */
    val parkedUrl: StateFlow<String?> = _parkedUrl.asStateFlow()

    /** Whether the window now open is the parked session coming back. See [resumed]. */
    private var resumedParked = false

    /**
     * Whether the private window now open is the one he stepped out of, rather than a new one.
     *
     * The reader route reads it once, to know whether this window starts where the last one stopped. A returned window is
     * the same session: its store still holds what the page logged in with, so the clear a fresh window needs before its
     * first request is the very thing that would log him out of the page he came back to. Memory only, like the page
     * itself: after a kill there is no window and nothing to resume, so this is false and a new window opens clean.
     */
    val resumed: Boolean get() = resumedParked

    /** Whether the window that is going away must take its traces with it: it must, unless he only stepped out. */
    fun leavingWipes(): Boolean = _parkedUrl.value == null

    /**
     * A private window is opening on [url]: remembered here, not in the route, so it cannot outlive the process.
     *
     * Answers whether this window replaced the parked page, which is [resumed] for the route that follows. Only the page
     * he actually stepped out from counts: any other page is a new window, and a new window starts clean.
     *
     * A page the window is already on answers true as well, because that open has happened: a second tap on the button
     * that opens the window arrives while the first open is still clearing the store and navigating, and the answer it
     * used to get was "fresh window" a second time. The caller then cleared the store of the window it had just opened,
     * which is the same clear that logs him out of a page he came back to. Nothing is prepared for an open that is
     * already under way.
     */
    fun open(url: String): Boolean {
        if (_current.value == url) return true
        val resuming = _parkedUrl.value == url
        _current.value = url
        _parkedUrl.value = null
        resumedParked = resuming
        return resuming
    }

    /** He stepped out: the page stays reachable and nothing is wiped. */
    fun stepOut(url: String) {
        _current.value = null
        _parkedUrl.value = url
        resumedParked = false
    }

    /** He closed it, or back left the end of the history: the parked page is forgotten and every surface is wiped. */
    fun close(wipe: () -> Unit) {
        _current.value = null
        _parkedUrl.value = null
        resumedParked = false
        wipe()
    }

    /** Forgets the parked page without wiping, for an exit whose window wipes itself as it goes away. */
    fun clearParked() {
        _current.value = null
        _parkedUrl.value = null
        resumedParked = false
    }

    /**
     * The page a reader screen should show: the route's own page for an ordinary window, and for a private one the page
     * held in memory, which is null after a kill.
     */
    fun pageToOpen(private: Boolean, routeUrl: String): String? = if (private) _current.value else routeUrl
}
