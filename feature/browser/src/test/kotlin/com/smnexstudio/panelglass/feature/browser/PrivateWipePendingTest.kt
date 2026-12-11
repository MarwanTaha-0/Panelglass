package com.smnexstudio.panelglass.feature.browser

import android.app.Application
import android.webkit.WebViewDatabase
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    /**
     * The window had a profile of its own, so the close deletes that profile and stops there.
     *
     * Every app-wide surface is skipped on this path: `removeAllCookies`, `deleteAllData`, `clearFormData` and the HTTP
     * auth database are one store for the whole app, so running them from a private close throws away the cookies,
     * site storage and saved forms of the user's own browsing. That is the opposite of what the profile exists for.
     */
    @Test
    fun closingAProfileWindowDeletesItsProfileAndLeavesTheAppsOwnDataAlone() {
        var deleted = false
        var wipedAppWide = false
        var patchesCleared = false
        PrivateWipePending.closeParked(
            context,
            isolated = true,
            deleteProfile = {
                deleted = true
                true
            },
            wipeShared = { wipedAppWide = true },
        ) { patchesCleared = true }
        assertTrue("the closed window's own profile was not deleted", deleted)
        assertTrue("the closed window's patch store was not emptied", patchesCleared)
        assertFalse(
            "closing a private window wiped the app-wide stores the user's own browsing lives in",
            wipedAppWide,
        )
        assertFalse("the marker outlived a close that finished", PrivateWipePending.isPending(context))
    }

    /**
     * A profile delete the platform refused is not a finished close.
     *
     * The refusal is the normal outcome once this process has loaded the profile, and it means the profile still holds
     * what the last session put there. Clearing the marker over it would tell the next start that nothing is owed, and
     * the next private window would open on the previous session's cookies.
     */
    @Test
    fun aRefusedProfileDeleteLeavesTheMarkerForTheNextStart() {
        PrivateWipePending.closeParked(
            context,
            isolated = true,
            deleteProfile = { false },
            wipeShared = { error("an isolated close must never run the app-wide wipe") },
        ) { }
        assertTrue(
            "the marker was cleared although the window's profile was still on disk",
            PrivateWipePending.isPending(context),
        )
    }

    @Test
    fun theMarkerIsGoneOnceTheWipeFinished() {
        PrivateWipePending.closeParked(context) { }
        assertFalse(PrivateWipePending.isPending(context))
    }
}
