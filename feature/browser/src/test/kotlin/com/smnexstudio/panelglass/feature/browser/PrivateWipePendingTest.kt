package com.smnexstudio.panelglass.feature.browser

import android.app.Application
import android.webkit.WebViewDatabase
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The wipe a close owes, on the surfaces that are only reachable with a Context.
 *
 * Cookies, web storage, the HTTP cache and form data are covered where the window's own WebView is; HTTP auth
 * credentials are not reachable from there at all, and a private page behind a login would keep them for the whole app.
 */
@RunWith(RobolectricTestRunner::class)
class PrivateWipePendingTest {
    private val context: Application = ApplicationProvider.getApplicationContext()

    @Test
    fun closingAParkedSessionForgetsHttpAuthCredentials() {
        val db = WebViewDatabase.getInstance(context)
        db.setHttpAuthUsernamePassword("read.example", "Manga", "marwan", "secret")
        PrivateWipePending.closeParked(context) { }
        assertNull(
            "a private page's login stayed in the WebView's own database",
            db.getHttpAuthUsernamePassword("read.example", "Manga"),
        )
    }

    /**
     * The in-app close wipes through the store seam, which has no Context: HTTP auth credentials are cleared from the
     * context the pending-wipe object was handed at app start, so closing the window on screen forgets them too.
     */
    @Test
    fun closingTheWindowOnScreenForgetsHttpAuthCredentials() {
        PrivateWipePending.mark(context)
        val db = WebViewDatabase.getInstance(context)
        db.setHttpAuthUsernamePassword("read.example", "Manga", "marwan", "secret")
        wipePrivateWindow(object : PrivateWindowStore {
            override fun clearCookies() {}
            override fun clearWebStorage() {}
            override fun clearCache() {}
            override fun clearHistory() {}
            override fun clearFormData() {}
            override fun clearPatches() {}
        })
        assertNull(
            "a private page's login survived closing the window on screen",
            db.getHttpAuthUsernamePassword("read.example", "Manga"),
        )
    }

    @Test
    fun theMarkerIsGoneOnceTheWipeFinished() {
        PrivateWipePending.closeParked(context) { }
        assertFalse(PrivateWipePending.isPending(context))
    }
}
