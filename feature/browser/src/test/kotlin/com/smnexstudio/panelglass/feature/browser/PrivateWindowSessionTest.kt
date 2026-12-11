package com.smnexstudio.panelglass.feature.browser

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The three exits he settled, as rules rather than as three click handlers.
 *
 * A wipe that lives in the X's own handler only cleans up the one exit that goes through it, and the device back button
 * never does. These tests hold the rule instead: leaving wipes unless he only stepped out.
 */
class PrivateWindowSessionTest {
    /** Every surface, counted, so a wipe that loses a line is visible rather than plausible. */
    private class CountingStore : PrivateWindowStore {
        var cookies = 0
        var storage = 0
        var cache = 0
        var history = 0
        var form = 0
        override fun clearCookies() { cookies++ }
        override fun clearWebStorage() { storage++ }
        override fun clearCache() { cache++ }
        override fun clearHistory() { history++ }
        override fun clearFormData() { form++ }
        fun total() = cookies + storage + cache + history + form
    }

    @AfterEach fun noSessionLeaksBetweenTests() = PrivateWindowSession.clearParked()

    @Test fun closingWipesEverySurface() {
        val store = CountingStore()
        PrivateWindowSession.close(store)
        assertEquals(5, store.total(), "all five surfaces, once each")
        assertNull(PrivateWindowSession.parkedUrl.value, "a closed session has no page to return to")
    }

    @Test fun steppingOutWipesNothingAndKeepsThePage() {
        val store = CountingStore()
        PrivateWindowSession.stepOut("https://example.test/chapter/12")
        assertEquals(0, store.total(), "stepping out is not leaving: nothing is wiped")
        assertEquals("https://example.test/chapter/12", PrivateWindowSession.parkedUrl.value)
        assertFalse(PrivateWindowSession.leavingWipes(), "the window going away must not wipe a stepped-out session")
    }

    @Test fun aParkedSessionStillWipesWhenItIsClosedLater() {
        val store = CountingStore()
        PrivateWindowSession.stepOut("https://example.test/chapter/12")
        PrivateWindowSession.close(store)
        assertEquals(5, store.total())
        assertTrue(PrivateWindowSession.leavingWipes())
    }

    @Test fun backWalksTheHistoryAndOnlyLeavesAtTheEnd() {
        assertEquals(PrivateBack.HISTORY, privateBackAction(canGoBack = true), "there is a page behind this one")
        assertEquals(PrivateBack.CLOSE, privateBackAction(canGoBack = false), "nothing behind it: back leaves the window")
    }
}
