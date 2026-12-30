package com.smnexstudio.panelglass.core.model

/**
 * Where the walk over his own Custom AI keys goes when the key whose turn it is stops answering.
 *
 * The rule is his (Dec 30), and it is about the order he arranged, never about rewriting it:
 * - the walk starts at the key he selected, and its **first** move is one step forward;
 * - every move after that looks one step **back** first, because that is the key the run has already worked with;
 * - when that key may not be tried, the walk goes two steps forward from it - which is one step forward from the key
 *   that just failed - skipping every key that may not be tried;
 * - both directions wrap around his order, and when nothing is left the caller reports what each key said.
 *
 * A key that may not be tried is one at its request limit, until the provider's own window passes, or one that refused
 * outright, for the rest of the run.
 */
object KeyWalk {

    /**
     * The first move from the key the walk starts on: one step forward, skipping the keys that may not be tried.
     *
     * Null when there is nowhere to go, which is one key, or every other key blocked.
     */
    fun first(size: Int, from: Int, blocked: (Int) -> Boolean): Int? {
        if (size <= 1) return null
        if (from !in 0 until size) return null
        return forward(size, from, blocked)
    }

    /**
     * Every move after the first: one step back when that key may be tried, and two forward from it when it may not.
     *
     * Null when every other key is blocked, which is where the run stops.
     */
    fun after(size: Int, current: Int, blocked: (Int) -> Boolean): Int? {
        if (size <= 1) return null
        if (current !in 0 until size) return null
        val back = (current - 1 + size) % size
        if (!blocked(back)) return back
        return forward(size, current, blocked)
    }

    /** The first key after [from], one at a time and wrapping, that may be tried; null when there is none. */
    private fun forward(size: Int, from: Int, blocked: (Int) -> Boolean): Int? {
        for (step in 1 until size) {
            val at = (from + step) % size
            if (at == from) continue
            if (!blocked(at)) return at
        }
        return null
    }
}
