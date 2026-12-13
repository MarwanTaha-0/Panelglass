package com.smnexstudio.panelglass.core.data.prefs

import android.content.Context

/**
 * The hosts the reader may navigate to by itself, after he said "allow always" on the bar that asks.
 *
 * Stored by host, never by full URL: a site that has moved keeps the same answer for every page under it, and a link
 * with a query string does not become a second entry.
 *
 * Two homes, and the difference is the point. An ordinary window's list is the file, read and written as it stands, so
 * the answer survives the app - and the Sites list and Settings can take one back from the same place, which is why the
 * list lives here in the data layer rather than with the reader that first writes it. A private window keeps its own set
 * in memory and nothing else, so "always" cannot outlive the window it was given in.
 */
class NavigationAllowList(
    /** The list as it stands when it is asked: the window's own set, or the stored file. */
    private val read: () -> Set<String> = { emptySet() },
    /** Where a change goes: the window's own set, or the stored file. */
    private val write: (Set<String>) -> Unit = {},
) {
    /** Whether [host] was allowed before. An empty host is never allowed: it is not a site to judge. */
    fun allows(host: String?): Boolean = !host.isNullOrEmpty() && read().contains(host.lowercase())

    /** Remembers [host] for this list's lifetime, and writes it out when this list is the one that writes to disk. */
    fun allow(host: String?) {
        if (host.isNullOrEmpty()) return
        write(read() + host.lowercase())
    }

    /**
     * Forgets [host]: the next attempt to move the page by itself asks again.
     *
     * Both spellings of the same site go, `www.` or not ([siteOf]). The bar names the host the page asked with, and the
     * Sites list names a saved address, whose host drops a leading `www.` - forgetting one spelling while the other
     * stayed would leave the site allowed under a name no screen shows.
     */
    fun forget(host: String?) {
        if (host.isNullOrEmpty()) return
        val site = siteOf(host)
        val now = read()
        val left = now.filterNot { siteOf(it) == site }.toSet()
        // One write per change, and none when the host was not on the list: nothing to say to the file.
        if (left.size != now.size) write(left)
    }

    /** Every host on the list, for a backup. */
    fun hosts(): Set<String> = read()

    /**
     * Replaces the list with [hosts], for a restore: one write, so the list never sits half written, and each host is
     * filed the way [allow] files it, so a backup cannot put a spelling on the list that no screen would show.
     */
    fun replace(hosts: Set<String>) {
        write(hosts.map { siteOf(it) }.filter { it.isNotEmpty() }.toSet())
    }

    /** Forgets every host on the list: each one asks again the next time it tries to move the page. */
    fun clear() {
        write(emptySet())
    }

    companion object {
        /** A list that allows nothing and forgets everything: what a window gets before it is wired to one. */
        fun none(): NavigationAllowList {
            // The window's own set: "always" holds while the window lives and never reaches the phone.
            val own = mutableSetOf<String>()
            return NavigationAllowList(read = { own }, write = { next -> own.clear(); own.addAll(next) })
        }

        /** The ordinary window's list: on disk, by host, read and written as it stands. */
        fun onDisk(context: Context): NavigationAllowList {
            val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            return NavigationAllowList(
                read = { prefs.getStringSet(KEY, emptySet())?.toSet().orEmpty() },
                write = { hosts -> prefs.edit().putStringSet(KEY, hosts).apply() },
            )
        }

        /** What counts as the same site: case and a leading `www.` are not part of a host's name. */
        fun siteOf(host: String): String = host.trim().lowercase().removePrefix("www.")

        private const val FILE = "navigation-allowed-hosts"
        private const val KEY = "hosts"
    }
}
