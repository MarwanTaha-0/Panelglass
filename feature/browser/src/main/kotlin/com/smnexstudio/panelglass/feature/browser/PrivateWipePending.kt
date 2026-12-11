package com.smnexstudio.panelglass.feature.browser

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewDatabase
import java.io.File

/**
 * The wipe a parked private session still owes when it is closed from the Sites window.
 *
 * A parked session has no reader on screen, so by the time he closes it from outside the window's WebView is gone.
 * What is left to wipe is what the WebView keeps by itself: cookies, web storage, the app-wide HTTP cache and saved
 * form data. None of those need the window's own WebView. The cache is only reachable through an instance, so one is
 * built for the call and dropped.
 *
 * The back/forward list is not in that set: Android keeps it inside the instance, offers no app-wide call for it, and
 * writes nothing to the profile directory, so it dies with the window and there is nothing left to clear.
 *
 * On a device where the window had a profile of its own, none of that app-wide list is run. The window's data is inside
 * its profile, so the profile is deleted whole ([PrivateBrowserStores.deletePrivateProfile]) and the app-wide clears are
 * skipped: `removeAllCookies`, `deleteAllData` and `clearFormData` are one store for the whole app, and running them
 * from a private close would throw away the cookies, site storage and saved form entries of the user's own browsing.
 * The HTTP auth database is cleared either way: no per-profile call exists for it, and a login a private page answered
 * must not be the answer the app gives the user's own browsing afterwards.
 *
 * A close can be interrupted half way, and the crash that interrupts it is exactly when nobody is watching. So the
 * marker is a file, written before the first wipe and deleted after the last one: a start that finds it runs the whole
 * wipe again. It is durable for the same reason the private patch store is emptied again at every start, so the two
 * rules cannot disagree about what survives a kill.
 *
 * The marker also carries which kind of store the window had ([ISOLATED] or [SHARED]), because that decides the whole
 * wipe and the device cannot be asked afterwards: Android System WebView is updated between runs, and profile support
 * can arrive or go away in between. A shared session wiped as a profile one would leave its cookies in the app's own
 * jar and clear the marker over them.
 */
object PrivateWipePending {
    private fun marker(context: Context) = File(context.filesDir, MARKER)

    /**
     * Records that a close has started, before anything is wiped, so a kill cannot skip what comes next.
     *
     * [isolated] is the kind of store the window opened with, and it is written only when the marker is not there yet: a
     * session records its kind once, and a later caller's guess must not overwrite it. That is what makes the close of a
     * parked session use the store that opened it rather than the one the device offers now.
     */
    fun mark(context: Context, isolated: Boolean) {
        val file = marker(context)
        if (file.isFile) return
        runCatching { file.writeText(if (isolated) ISOLATED else SHARED) }
    }

    /** Whether a close was interrupted before it finished wiping. */
    fun isPending(context: Context): Boolean = marker(context).isFile

    /**
     * The kind of store the pending session opened with, or null when no wipe is owed.
     *
     * Null for a marker left by a build that did not record the kind: it says a wipe is owed and not which one, so the
     * caller's own answer stands rather than a guess being invented here.
     */
    fun kind(context: Context): Boolean? {
        val file = marker(context)
        if (!file.isFile) return null
        return when (runCatching { file.readText() }.getOrNull()?.trim()) {
            ISOLATED -> true
            SHARED -> false
            else -> null
        }
    }

    /** Forgets the marker after a close that finished its own wipe. */
    fun clear(context: Context) {
        runCatching { marker(context).delete() }
    }

    /**
     * Closes a parked session: marks, wipes every reachable surface, then forgets the marker.
     *
     * [isolated] is whether the closed window had a profile of its own, which decides the whole wipe: the profile is
     * deleted whole and no app-wide surface is touched, or the app-wide surfaces are cleared as before. A session that
     * already recorded its kind keeps it, so the close follows the store that opened the window; [isolated] is what a
     * session with no record left falls back to, and what the tests hold the two paths apart with.
     */
    fun closeParked(
        context: Context,
        isolated: Boolean = false,
        deleteProfile: () -> Boolean = { PrivateBrowserStores.deletePrivateProfile() },
        wipeHttpAuth: () -> Unit = { clearHttpAuth(context) },
        wipeShared: () -> Unit = { wipeAppWide(context) },
        clearPatches: () -> Unit,
    ) {
        mark(context, isolated)
        // The marker only goes when the wipe it stands for actually happened: a profile delete the platform refused
        // leaves the marker on disk, and the next start's settle finishes the job before anything can read the profile.
        val recorded = kind(context) ?: isolated
        if (wipe(recorded, deleteProfile, wipeHttpAuth, wipeShared, clearPatches)) runCatching { marker(context).delete() }
    }

    /**
     * Runs a wipe an interrupted close still owes, if any. Called at app start and again when a private window opens,
     * so the worst case is bounded by the next launch rather than by the close having gone well.
     *
     * The wipe is the one the marker recorded, not the one [isolated] describes now: the answer the device gives at this
     * start belongs to this start, and the session that left the marker may have run under the other kind of store.
     */
    fun settle(
        context: Context,
        isolated: Boolean = false,
        deleteProfile: () -> Boolean = { PrivateBrowserStores.deletePrivateProfile() },
        wipeHttpAuth: () -> Unit = { clearHttpAuth(context) },
        wipeShared: () -> Unit = { wipeAppWide(context) },
        clearPatches: () -> Unit,
    ) {
        if (!isPending(context)) return
        val recorded = kind(context) ?: isolated
        if (wipe(recorded, deleteProfile, wipeHttpAuth, wipeShared, clearPatches)) runCatching { marker(context).delete() }
    }

    /**
     * The branch the whole object turns on: a profile window's data is inside its profile, so one delete covers it and
     * the app-wide stores are left alone; the fallback window shares those stores, so they are cleared.
     *
     * [wipeShared] and [deleteProfile] are parameters so a test can watch which of the two ran. The app-wide block is
     * the one that must not run for a profile window, and it is also the one no rig can read back: `WebViewDatabase`
     * and `WebStorage` are one store for the app with no getter worth trusting under Robolectric.
     */
    private fun wipe(
        isolated: Boolean,
        deleteProfile: () -> Boolean,
        wipeHttpAuth: () -> Unit,
        wipeShared: () -> Unit,
        clearPatches: () -> Unit,
    ): Boolean {
        if (isolated) {
            // The whole of what the window kept is inside its profile, so one delete covers it. Nothing app-wide runs:
            // the user's own cookies, site storage and saved forms are in those same app-wide stores.
            //
            // HTTP auth is the one exception, and it is the same exception the stores make: the platform has no
            // per-profile call for it, so the login a private page answered would otherwise outlive the window.
            //
            // A refused delete is the normal outcome once this process has loaded the profile, and it means the window
            // kept what the last session put there. The store clears those surfaces again at the next open, with the
            // new WebView in hand; the marker is what carries that debt across the two.
            val deleted = runCatching { deleteProfile() }.getOrDefault(false)
            runCatching { wipeHttpAuth() }
            runCatching { clearPatches() }
            return deleted
        }
        wipeShared()
        runCatching { clearPatches() }
        return true
    }

    /** Every surface the app shares with a window that has no profile of its own. */
    private fun wipeAppWide(context: Context) {
        runCatching {
            CookieManager.getInstance().removeAllCookies(null)
            // Cookies reach disk lazily: without the flush the removal is only in memory.
            CookieManager.getInstance().flush()
        }
        runCatching { WebStorage.getInstance().deleteAllData() }
        runCatching { WebViewDatabase.getInstance(context).clearFormData() }
        // The WebView's HTTP auth database is app-wide too, and a login a private page answered must not outlive it.
        clearHttpAuth(context)
        // A WebView may only be built on the main thread, so off it the cache clear is posted rather than skipped.
        val clearCache = Runnable { runCatching { WebView(context.applicationContext).clearCache(true) } }
        if (Looper.myLooper() == Looper.getMainLooper()) clearCache.run() else Handler(Looper.getMainLooper()).post(clearCache)
    }

    internal const val MARKER = "private-wipe-pending"
    private const val ISOLATED = "isolated"
    private const val SHARED = "shared"
}
