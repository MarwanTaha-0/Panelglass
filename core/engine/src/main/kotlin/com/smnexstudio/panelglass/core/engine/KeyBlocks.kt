package com.smnexstudio.panelglass.core.engine

import javax.inject.Inject
import javax.inject.Singleton

/**
 * Which of his keys may not be tried, and until when: the memory of one run's walk.
 *
 * In memory only, and held for the life of the process - nothing here is stored, so a restart begins at the key he
 * selected with every key available again. [clear] is what a new run calls, so a key that refused is given its chance
 * again rather than being banned until the app restarts.
 *
 * A key at its request limit is blocked for the window the provider itself named, and is available again once that
 * passes; a key that refused outright is blocked until the run ends. [now] is injected so a test can move the clock.
 *
 * The walk reads and writes this from more than one thread at a time - a page, the prepare-ahead pass and the glossary's
 * own call can be in flight together - so every entry point is synchronized.
 */
@Singleton
class KeyBlocks(private val now: () -> Long) {
    /**
     * One for the process, built by the container.
     *
     * A test that wants to move the clock builds its own with the primary constructor: the injected one takes the wall
     * clock, and the injection point stays a plain no-argument constructor rather than a function nothing can provide.
     */
    @Inject constructor() : this(System::currentTimeMillis)

    private val until = HashMap<String, Long>()

    /** Whether [id] may not be tried now. An expired window is dropped as it is read. */
    @Synchronized
    fun isBlocked(id: String): Boolean {
        val at = until[id] ?: return false
        if (at <= now()) {
            until.remove(id)
            return false
        }
        return true
    }

    /** The key at [id] is at its request limit: it may be tried again once [windowMs] has passed. */
    @Synchronized
    fun limitedFor(id: String, windowMs: Long) {
        until[id] = now() + windowMs.coerceAtLeast(0)
    }

    /** The key at [id] refused, or its quota is spent: nothing in this run is worth asking it again. */
    @Synchronized
    fun refusedForRun(id: String) {
        until[id] = Long.MAX_VALUE
    }

    /** A key that answered, or one he chose himself, is available again whatever an earlier call said about it. */
    @Synchronized
    fun answered(id: String) {
        until.remove(id)
    }

    /** A new run starts with every key given its chance again. */
    @Synchronized
    fun clear() = until.clear()
}
