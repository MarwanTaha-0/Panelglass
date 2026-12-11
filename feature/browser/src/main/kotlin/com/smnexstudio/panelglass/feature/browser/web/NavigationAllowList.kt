package com.smnexstudio.panelglass.feature.browser.web

import android.content.Context

/**
 * The hosts the reader may navigate to by itself, after he said "allow always" on the bar that asks.
 *
 * Stored by host, never by full URL: a site that has moved keeps the same answer for every page under it, and a link
 * with a query string does not become a second entry.
 *
 * Two homes, and the difference is the point. An ordinary window writes to disk, so the answer survives the app. A
 * private window keeps its own list in memory and nothing else, so "always" cannot outlive the window it was given in:
 * the list is a field of that window's state, and the wipe that ends the session takes it with it.
 */
class NavigationAllowList(
    private val stored: MutableSet<String> = mutableSetOf(),
    private val persist: (Set<String>) -> Unit = {},
) {
    /** Whether [host] was allowed before. An empty host is never allowed: it is not a site to judge. */
    fun allows(host: String?): Boolean = !host.isNullOrEmpty() && stored.contains(host.lowercase())

    /** Remembers [host] for this list's lifetime, and writes it out when this list is the one that writes to disk. */
    fun allow(host: String?) {
        if (host.isNullOrEmpty()) return
        stored += host.lowercase()
        persist(stored.toSet())
    }

    // Unused in the app: no caller yet. Kept as allow()'s counterpart for a "forget these sites" action.
    fun clear() {
        stored.clear()
        persist(emptySet())
    }

    companion object {
        /** A list that allows nothing and forgets everything: what a window gets before it is wired to one. */
        fun none() = NavigationAllowList()

        /** The ordinary window's list: on disk, by host, and read once when the reader is built. */
        fun onDisk(context: Context): NavigationAllowList {
            val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            return NavigationAllowList(
                stored = prefs.getStringSet(KEY, emptySet())?.toMutableSet() ?: mutableSetOf(),
                persist = { hosts -> prefs.edit().putStringSet(KEY, hosts).apply() },
            )
        }

        private const val FILE = "navigation-allowed-hosts"
        private const val KEY = "hosts"
    }
}
