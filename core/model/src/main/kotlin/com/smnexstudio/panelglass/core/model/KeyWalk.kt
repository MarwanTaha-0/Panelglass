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
 * outright, for the rest of the run ([KeyBlocks] holds both).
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

/**
 * Which of his keys may not be tried, and until when: the memory of one session's walk.
 *
 * In memory only, and held by whatever owns the walk for the life of the process - nothing here is stored, so a restart
 * begins at the key he selected with every key available again.
 *
 * A key at its request limit is blocked for the window the provider itself named, and is available again once that
 * passes; a key that refused outright is blocked for the rest of the run. [now] is injected so a test can move the clock.
 */
class KeyBlocks(private val now: () -> Long = System::currentTimeMillis) {
    private val until = HashMap<String, Long>()

    /** Whether [id] may not be tried now. An expired window is dropped as it is read. */
    fun isBlocked(id: String): Boolean {
        val at = until[id] ?: return false
        if (at <= now()) {
            until.remove(id)
            return false
        }
        return true
    }

    /** The key at [id] is at its request limit: it may be tried again once [windowMs] has passed. */
    fun limitedFor(id: String, windowMs: Long) {
        until[id] = now() + windowMs.coerceAtLeast(0)
    }

    /** The key at [id] refused, or its quota is spent: nothing in this run is worth asking it again. */
    fun refusedForRun(id: String) {
        until[id] = Long.MAX_VALUE
    }

    /** A key that answered is available again, whatever an earlier call said about it. */
    fun answered(id: String) {
        until.remove(id)
    }

    /** A new run starts with every key given its chance again. */
    fun clear() = until.clear()
}
