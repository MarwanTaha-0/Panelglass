package com.smnexstudio.panelglass.feature.browser

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * Where a private window's page images get their cookies.
 *
 * The rule is absolute: while a private window is open, nothing asks the app's jar. The jar is passed in here as a
 * lambda that fails the test if it is called, which is the only way to prove "never" without a real CookieManager.
 */
class PrivateCookieSourceTest {

    @Test
    fun aPrivateWindowAsksItsOwnStoreAndNeverTheAppJar() {
        val store = FakePrivateBrowserStore(cookie = "profile=1")
        val source = cookieSourceForWindow(store) { error("the app's jar must not be asked in a private window") }
        assertEquals("profile=1", source("https://example.test/chapter/1"))
        assertEquals(listOf("https://example.test/chapter/1"), store.asked)
    }

    @Test
    fun anOrdinaryWindowAsksTheAppJar() {
        val source = cookieSourceForWindow(null) { "app=1" }
        assertEquals("app=1", source("https://example.test/chapter/1"))
    }

    @Test
    fun aPrivateWindowWithNoCookiesOfItsOwnGetsNoneRatherThanTheAppJars() {
        val store = FakePrivateBrowserStore(cookie = null)
        val source = cookieSourceForWindow(store) { error("the app's jar must not be asked in a private window") }
        assertNull(source("https://example.test/chapter/1"))
    }
}
