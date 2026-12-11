package com.smnexstudio.panelglass.core.ui

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * What the private window is doing, for the one control that shows it.
 *
 * The window itself is a reader route, so the Sites window underneath it cannot see the page's progress from its own
 * state. This is the smallest thing that closes that gap: the private reader reports, the button reads, and nothing is
 * stored anywhere. It lives in memory only, which is what the window promises: when the app dies, so does this.
 */
enum class PrivateWindowPhase {
    /** No private window: the button offers to open one. */
    CLOSED,

    /** A window is open and its first page has not landed: the spinner sits where the icon would be. */
    OPENING,

    /** The first page landed. */
    OPEN,

    /** A later page is loading, after one had landed. */
    LOADING,
}

object PrivateWindowStatus {
    private val _phase = MutableStateFlow(PrivateWindowPhase.CLOSED)
    val phase: StateFlow<PrivateWindowPhase> = _phase.asStateFlow()

    /** Whether a page has landed at least once in this window, so a later load reads as LOADING and not as OPENING. */
    private var landed = false

    /** A private window opened: it is loading until its first page arrives. */
    fun opened() {
        landed = false
        _phase.value = PrivateWindowPhase.OPENING
    }

    /** The page's progress, 0 to 100, as the reader already tracks it. Ignored when no private window is open. */
    fun report(percent: Int) {
        if (_phase.value == PrivateWindowPhase.CLOSED) return
        if (percent >= 100) {
            landed = true
            _phase.value = PrivateWindowPhase.OPEN
        } else {
            _phase.value = if (landed) PrivateWindowPhase.LOADING else PrivateWindowPhase.OPENING
        }
    }

    /** The window closed: nothing is left to report, and nothing was kept. */
    fun closed() {
        landed = false
        _phase.value = PrivateWindowPhase.CLOSED
    }
}
