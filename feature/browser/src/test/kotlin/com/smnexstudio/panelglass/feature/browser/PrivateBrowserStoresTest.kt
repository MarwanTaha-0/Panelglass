package com.smnexstudio.panelglass.feature.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The one place that decides which private window a device gets.
 *
 * The platform check is a parameter here, so the decision is tested without a device, and the two store factories are
 * recorded, so "the other store was not even built" is asserted rather than assumed.
 */
class PrivateBrowserStoresTest {

    private class Built {
        val asked = mutableListOf<Boolean>()
        val built = mutableListOf<String>()
    }

    private fun choice(supported: Boolean, b: Built): PrivateBrowserStores.Choice =
        PrivateBrowserStores.storeFor(
            multiProfileSupported = { b.asked += supported; supported },
            shared = { b.built += "shared"; FakePrivateBrowserStore(isolated = false) },
            profile = { b.built += "profile"; FakePrivateBrowserStore(isolated = true) },
        )

    @Test
    fun aDeviceWithProfilesGetsTheProfileStore() {
        val b = Built()
        val c = choice(true, b)
        assertEquals(listOf("profile"), b.built)
        assertTrue(c.store.isolated)
        assertFalse(c.needsWebViewUpdate)
    }

    @Test
    fun aDeviceWithoutProfilesGetsTheSharedStoreAndIsOfferedTheUpdate() {
        val b = Built()
        val c = choice(false, b)
        assertEquals(listOf("shared"), b.built)
        assertFalse(c.store.isolated)
        assertTrue(c.needsWebViewUpdate)
    }

    /**
     * The check is asked once per open and its answer is not remembered: a phone whose WebView was updated between two
     * windows gets the profile store on the next one, without a restart.
     */
    @Test
    fun theSupportCheckIsAskedOnEveryOpenAndItsAnswerIsNotRemembered() {
        val b = Built()
        val first = choice(false, b)
        val second = choice(true, b)
        assertEquals(listOf(false, true), b.asked)
        assertNotEquals(first.store.isolated, second.store.isolated)
        assertTrue(first.needsWebViewUpdate)
        assertFalse(second.needsWebViewUpdate)
    }

    /** The update button's target, locked so a typo in the package name is a red test rather than a dead button. */
    @Test
    fun theUpdateButtonPointsAtTheSystemWebViewOnPlay() {
        assertEquals("market://details?id=com.google.android.webview", PrivateBrowserStores.WEBVIEW_PLAY_URI)
        assertEquals("private-window", PrivateBrowserStores.PROFILE_NAME)
    }
}
