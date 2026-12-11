package com.smnexstudio.panelglass.feature.browser

/**
 * Everything a WebView keeps on the phone by itself, behind one seam.
 *
 * The reader writes nothing of its own in a private window, but the WebView does: cookies per site, web storage for the app, the
 * HTTP cache, its back history and anything typed into a form. "It is all gone the moment you close it" is only true if
 * every one of those is wiped, and a wipe is exactly the kind of code that quietly loses a line in a later edit. So the
 * five surfaces are named here, wiped in one function, and a test fails if any of them stops being wiped.
 */
interface PrivateWindowStore {
    fun clearCookies()
    fun clearWebStorage()
    fun clearCache()
    fun clearHistory()
    fun clearFormData()
    /** The private window's own patch store: the translated pages it drew, deleted whole. */
    fun clearPatches()
}

/** Wipes every surface a private window could have written. One line missing here means something survives the close. */
fun wipePrivateWindow(store: PrivateWindowStore) {
    runCatching { store.clearCookies() }
    runCatching { store.clearWebStorage() }
    runCatching { store.clearCache() }
    runCatching { store.clearHistory() }
    runCatching { store.clearFormData() }
    runCatching { store.clearPatches() }
}
