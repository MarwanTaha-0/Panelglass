package com.smnexstudio.panelglass.feature.studio.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The order the settings pages are tried in, and what happens when the device takes none of them.
 *
 * The chain is what keeps him out of a list he has to search: the page for this app alone comes first, the list of every
 * app second, and the app's own details page last.
 */
class BackgroundGuardTest {

    private val chain = listOf("this app", "the list", "details")

    @Test fun theFirstPageTheDeviceTakesIsTheOneOpened() {
        assertEquals("this app", BackgroundGuard.firstAvailable(chain) { true })
        assertEquals("the list", BackgroundGuard.firstAvailable(chain) { it != "this app" })
        assertEquals("details", BackgroundGuard.firstAvailable(chain) { it == "details" })
    }

    @Test fun aDeviceThatTakesNoneOfThemAnswersNothing() {
        assertNull(BackgroundGuard.firstAvailable(chain) { false })
    }
}
