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
 * A close can be interrupted half way, and the crash that interrupts it is exactly when nobody is watching. So the
 * marker is a file, written before the first wipe and deleted after the last one: a start that finds it runs the whole
 * wipe again. It is durable for the same reason the private patch store is emptied again at every start, so the two
 * rules cannot disagree about what survives a kill.
 */
object PrivateWipePending {
    private fun marker(context: Context) = File(context.filesDir, MARKER)

    /** Records that a close has started, before anything is wiped, so a kill cannot skip what comes next. */
    fun mark(context: Context) {
        runCatching { marker(context).createNewFile() }
    }

    /** Whether a close was interrupted before it finished wiping. */
    fun isPending(context: Context): Boolean = marker(context).isFile

    /** Forgets the marker after a close that finished its own wipe. */
    fun clear(context: Context) {
        runCatching { marker(context).delete() }
    }

    /** Closes a parked session: marks, wipes every reachable surface, then forgets the marker. */
    fun closeParked(context: Context, clearPatches: () -> Unit) {
        mark(context)
        wipe(context, clearPatches)
        runCatching { marker(context).delete() }
    }

    /**
     * Runs a wipe an interrupted close still owes, if any. Called at app start and again when a private window opens,
     * so the worst case is bounded by the next launch rather than by the close having gone well.
     */
    fun settle(context: Context, clearPatches: () -> Unit) {
        if (!isPending(context)) return
        wipe(context, clearPatches)
        runCatching { marker(context).delete() }
    }

    private fun wipe(context: Context, clearPatches: () -> Unit) {
        runCatching {
            CookieManager.getInstance().removeAllCookies(null)
            // Cookies reach disk lazily: without the flush the removal is only in memory.
            CookieManager.getInstance().flush()
        }
        runCatching { WebStorage.getInstance().deleteAllData() }
        runCatching { WebViewDatabase.getInstance(context).clearFormData() }
        runCatching { clearPatches() }
        // A WebView may only be built on the main thread, so off it the cache clear is posted rather than skipped.
        val clearCache = Runnable { runCatching { WebView(context.applicationContext).clearCache(true) } }
        if (Looper.myLooper() == Looper.getMainLooper()) clearCache.run() else Handler(Looper.getMainLooper()).post(clearCache)
    }

    private const val MARKER = "private-wipe-pending"
}
