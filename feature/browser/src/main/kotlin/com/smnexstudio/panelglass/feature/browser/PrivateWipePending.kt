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
 * That is the cross-contamination the profile exists to stop, and it was happening in the other direction.
 *
 * A close can be interrupted half way, and the crash that interrupts it is exactly when nobody is watching. So the
 * marker is a file, written before the first wipe and deleted after the last one: a start that finds it runs the whole
 * wipe again. It is durable for the same reason the private patch store is emptied again at every start, so the two
 * rules cannot disagree about what survives a kill.
 */
object PrivateWipePending {
    private fun marker(context: Context) = File(context.filesDir, MARKER)

    /**
     * The app context, recorded at every entry point.
     *
     * The in-app close wipes through [wipePrivateWindow], which has no Context of its own, and the WebView's HTTP auth
     * credentials are the one surface that can only be cleared app-wide. Holding the context here is what lets that
     * path clear them without every caller passing one.
     */
    private var app: Context? = null

    /** Records that a close has started, before anything is wiped, so a kill cannot skip what comes next. */
    fun mark(context: Context) {
        app = context.applicationContext
        runCatching { marker(context).createNewFile() }
    }

    /** Whether a close was interrupted before it finished wiping. */
    fun isPending(context: Context): Boolean = marker(context).isFile

    /** Forgets the marker after a close that finished its own wipe. */
    fun clear(context: Context) {
        runCatching { marker(context).delete() }
    }

    /**
     * Closes a parked session: marks, wipes every reachable surface, then forgets the marker.
     *
     * [isolated] is whether the closed window had a profile of its own, which decides the whole wipe: the profile is
     * deleted whole and no app-wide surface is touched, or the app-wide surfaces are cleared as before. It is a
     * parameter rather than a lookup so the two paths can be held apart by a test.
     */
    fun closeParked(
        context: Context,
        isolated: Boolean = false,
        deleteProfile: () -> Boolean = { PrivateBrowserStores.deletePrivateProfile() },
        wipeShared: () -> Unit = { wipeAppWide(context) },
        clearPatches: () -> Unit,
    ) {
        mark(context)
        // The marker only goes when the wipe it stands for actually happened: a profile delete the platform refused
        // leaves the marker on disk, and the next start's settle finishes the job before anything can read the profile.
        if (wipe(isolated, deleteProfile, wipeShared, clearPatches)) runCatching { marker(context).delete() }
    }

    /**
     * Runs a wipe an interrupted close still owes, if any. Called at app start and again when a private window opens,
     * so the worst case is bounded by the next launch rather than by the close having gone well.
     */
    fun settle(
        context: Context,
        isolated: Boolean = false,
        deleteProfile: () -> Boolean = { PrivateBrowserStores.deletePrivateProfile() },
        wipeShared: () -> Unit = { wipeAppWide(context) },
        clearPatches: () -> Unit,
    ) {
        app = context.applicationContext
        if (!isPending(context)) return
        if (wipe(isolated, deleteProfile, wipeShared, clearPatches)) runCatching { marker(context).delete() }
    }

    /**
     * Forgets the WebView's HTTP auth credentials. The WebView offers no per-window call for them, only this app-wide
     * one, so it is the one surface a private window's store cannot clear by itself.
     */
    fun clearHttpAuthNow() {
        val context = app ?: return
        runCatching { WebViewDatabase.getInstance(context).clearHttpAuthUsernamePassword() }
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
        wipeShared: () -> Unit,
        clearPatches: () -> Unit,
    ): Boolean {
        if (isolated) {
            // The whole of what the window kept is inside its profile, so one delete covers it. Nothing app-wide runs:
            // the user's own cookies, site storage and saved forms are in those same app-wide stores.
            //
            // A refused delete is the normal outcome once this process has loaded the profile, and it means the window
            // kept what the last session put there. The store clears those surfaces again at the next open, with the
            // new WebView in hand; the marker is what carries that debt across the two.
            val deleted = runCatching { deleteProfile() }.getOrDefault(false)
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
        runCatching { WebViewDatabase.getInstance(context).clearHttpAuthUsernamePassword() }
        // A WebView may only be built on the main thread, so off it the cache clear is posted rather than skipped.
        val clearCache = Runnable { runCatching { WebView(context.applicationContext).clearCache(true) } }
        if (Looper.myLooper() == Looper.getMainLooper()) clearCache.run() else Handler(Looper.getMainLooper()).post(clearCache)
    }

    private const val MARKER = "private-wipe-pending"
}
