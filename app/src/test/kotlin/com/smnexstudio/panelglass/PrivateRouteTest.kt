package com.smnexstudio.panelglass

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * The private window's route carries no page.
 *
 * Navigation keeps its back stack in Android's saved state, which survives a process death: a page carried in the route
 * comes back after a kill, and a private page that comes back is one the app kept. The page lives in the session's
 * memory instead, so this test is the promise that the route never holds it.
 */
class PrivateRouteTest {
    @Test
    fun aPrivateRouteCarriesNoPage() {
        val route = Routes.privateWindow()
        assertEquals("reader?private=true", route)
        assertFalse("no address in the route", route.contains("url="))
    }
}
