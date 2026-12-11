package com.smnexstudio.panelglass.feature.browser

import android.webkit.WebSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The settings a private window runs with, held to the two cases: a window with a profile of its own browses normally,
 * a window that shares the app's store writes nothing, and form data is off in both.
 *
 * The second half of the file checks that the stores actually hand these out, so a store cannot quietly keep the
 * shared pair while claiming to be isolated.
 */
class PrivateWindowSettingsTest {

    @Test
    fun aWindowWithItsOwnProfileBrowsesNormally() {
        val s = PrivateWindowSettings.forStore(isolated = true)
        assertEquals(WebSettings.LOAD_DEFAULT, s.cacheMode)
        assertTrue(s.domStorageEnabled)
        assertTrue(s.databaseEnabled)
        assertFalse(s.saveFormData)
    }

    @Test
    fun aWindowSharingTheAppsStoreWritesNothing() {
        val s = PrivateWindowSettings.forStore(isolated = false)
        assertEquals(WebSettings.LOAD_NO_CACHE, s.cacheMode)
        assertFalse(s.domStorageEnabled)
        assertFalse(s.databaseEnabled)
        assertFalse(s.saveFormData)
    }

    /** The one setting that is the same in both cases, and the reason it is: WebViewDatabase is the app's, not a store's. */
    @Test
    fun formDataIsOffWhicheverStoreTheWindowHas() {
        assertFalse(PrivateWindowSettings.ISOLATED.saveFormData)
        assertFalse(PrivateWindowSettings.SHARED.saveFormData)
    }

    /** The two pairs are not the same pair, so the assertions above cannot both pass by accident. */
    @Test
    fun theTwoStoresDoNotShareOneSetting() {
        assertNotEquals(PrivateWindowSettings.ISOLATED, PrivateWindowSettings.SHARED)
    }

    /**
     * Every store hands out the pair its isolation implies: the fake through the interface's own mapping, and the two
     * real stores because they do not override it.
     */
    @Test
    fun aStoreHandsOutTheSettingsItsIsolationImplies() {
        assertEquals(PrivateWindowSettings.ISOLATED, FakePrivateBrowserStore(isolated = true).settings)
        assertEquals(PrivateWindowSettings.SHARED, FakePrivateBrowserStore(isolated = false).settings)
        assertEquals(PrivateWindowSettings.ISOLATED, profileStore().settings)
        assertEquals(PrivateWindowSettings.SHARED, sharedStore().settings)
    }

    private fun profileStore() = ProfileBrowserStore(
        attachProfile = { error("there is no WebView in a JVM test") },
        deleteProfile = { },
        cookies = { },
        webStorage = { },
        cache = { },
        history = { },
        httpAuth = { },
        patches = { },
        cookieFor = { null },
    )

    private fun sharedStore() = SharedBrowserStore(
        cookies = { },
        webStorage = { },
        cache = { },
        history = { },
        formData = { },
        httpAuth = { },
        patches = { },
        cookieFor = { null },
    )
}
