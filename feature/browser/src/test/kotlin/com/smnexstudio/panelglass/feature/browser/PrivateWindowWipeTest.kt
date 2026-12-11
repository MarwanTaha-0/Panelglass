package com.smnexstudio.panelglass.feature.browser

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Closing the private window has to wipe everything the WebView kept on its own, and a wipe that loses a line still
 * looks right in review. This records which surfaces were wiped, so a missing one is a red test rather than a promise
 * nobody checked.
 */
class PrivateWindowWipeTest {
    private class Recording : PrivateWindowStore {
        val wiped = mutableListOf<String>()
        override fun clearCookies() { wiped += "cookies" }
        override fun clearWebStorage() { wiped += "web storage" }
        override fun clearCache() { wiped += "cache" }
        override fun clearHistory() { wiped += "history" }
        override fun clearFormData() { wiped += "form data" }
        override fun clearPatches() { wiped += "patches" }
    }

    @Test
    fun closingAPrivateWindowWipesEverySurfaceTheWebViewKept() {
        val store = Recording()
        wipePrivateWindow(store)
        assertEquals(listOf("cookies", "web storage", "cache", "history", "form data", "patches"), store.wiped)
    }

    /** One surface refusing to clear must not stop the others: a failure on the way out still leaves the rest wiped. */
    @Test
    fun oneSurfaceFailingDoesNotStopTheRest() {
        val store = object : PrivateWindowStore {
            val wiped = mutableListOf<String>()
            override fun clearCookies() { error("the cookie store is unavailable") }
            override fun clearWebStorage() { wiped += "web storage" }
            override fun clearCache() { wiped += "cache" }
            override fun clearHistory() { wiped += "history" }
            override fun clearFormData() { wiped += "form data" }
            override fun clearPatches() { wiped += "patches" }
        }
        wipePrivateWindow(store)
        assertEquals(listOf("web storage", "cache", "history", "form data", "patches"), store.wiped)
    }
}
