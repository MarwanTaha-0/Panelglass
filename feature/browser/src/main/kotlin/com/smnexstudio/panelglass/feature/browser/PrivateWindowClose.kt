package com.smnexstudio.panelglass.feature.browser

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * One private window's close: the window's WebView is let go, then the store erases, then the marker is forgotten only
 * when nothing was left behind.
 *
 * The order is the whole point. A store reaches the HTTP cache and the back/forward list through the window's own
 * WebView, and a close takes that WebView away with it: the reader pops, and its view model destroys the view. A store
 * still holding the reference then asks a destroyed instance, which clears nothing, so the fallback the store already
 * has for a close with no window (a throwaway WebView for the cache, nothing for the history) never ran and the cache
 * outlived the window. Releasing first makes every close take the path a parked session already takes.
 *
 * [releaseWebView] runs on the caller's thread, before anything is erased, because the reference lives in the screen's
 * state and the screen is what is going away. [forgetMarker] is the pending-wipe marker's own clear: it is skipped when
 * a surface refused, so the next start finishes the job.
 */
internal fun closePrivateWindow(
    store: PrivateBrowserStore,
    releaseWebView: () -> Unit,
    scope: CoroutineScope,
    forgetMarker: () -> Unit,
): Job {
    releaseWebView()
    return scope.launch {
        val left = store.erase()
        if (left.isEmpty()) forgetMarker()
    }
}
