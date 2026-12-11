package com.smnexstudio.panelglass.feature.browser

import android.content.Context
import android.webkit.WebView

/**
 * Clears the app's WebView cache through a view built for the call, and destroys it again.
 *
 * The cache is only reachable through an instance, and the close that needs this one has no window left to ask: a
 * parked session closed from the Sites window, or a kill being settled at the next start. The view is destroyed in a
 * finally because a WebView that is merely dropped keeps its native side and Chromium's share of the process until the
 * collector gets round to it, which on a phone with one reader is never soon.
 *
 * [newWebView] is the seam a test watches the destroy through; the default is the only place the platform is asked.
 */
internal fun clearCacheWithAThrowawayWebView(context: Context) {
    val view = runCatching { newWebView(context) }.getOrNull() ?: return
    try {
        view.clearCache(true)
    } finally {
        runCatching { view.destroy() }
    }
}

/** One WebView for one cache clear. Replaced by a test so the destroy can be seen. */
internal var newWebView: (Context) -> WebView = { WebView(it.applicationContext) }
