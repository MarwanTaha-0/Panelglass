package com.smnexstudio.panelglass.core.ui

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
    private var wipes = 0
    private val wipe: () -> Unit = { wipes++ }

    @AfterEach fun noSessionLeaksBetweenTests() {
        PrivateWindowSession.clearParked()
        wipes = 0
    }

    @Test fun closingWipesAndForgetsThePage() {
        PrivateWindowSession.close(wipe)
        assertEquals(1, wipes, "closing wipes, once")
        assertNull(PrivateWindowSession.parkedUrl.value, "a closed session has no page to return to")
    }

    @Test fun steppingOutWipesNothingAndKeepsThePage() {
        PrivateWindowSession.stepOut("https://example.test/chapter/12")
        assertEquals(0, wipes, "stepping out is not leaving: nothing is wiped")
        assertEquals("https://example.test/chapter/12", PrivateWindowSession.parkedUrl.value)
        assertFalse(PrivateWindowSession.leavingWipes(), "the window going away must not wipe a stepped-out session")
    }

    @Test fun aParkedSessionStillWipesWhenItIsClosedLater() {
        PrivateWindowSession.stepOut("https://example.test/chapter/12")
        PrivateWindowSession.close(wipe)
        assertEquals(1, wipes)
        assertTrue(PrivateWindowSession.leavingWipes())
        assertNull(PrivateWindowSession.parkedUrl.value)
    }

    /** The page a private window opens on is held in memory, so the route can carry none of it. */
    @Test fun aPrivateWindowOpensThePageItHoldsAndNothingFromTheRoute() {
        PrivateWindowSession.open("https://example.test/chapter/12")
        assertEquals("https://example.test/chapter/12", PrivateWindowSession.pageToOpen(private = true, routeUrl = ""))
        assertEquals("https://example.test/other", PrivateWindowSession.pageToOpen(private = false, routeUrl = "https://example.test/other"), "a normal window still opens its route's page")
    }

    /**
     * A private route restored after a kill has nothing to open: the page was in memory, and the memory is gone.
     *
     * This is the whole point of keeping it out of the route - Android hands the route back through its saved state,
     * and a private page that comes back that way is a page the app kept.
     */
    @Test fun aRestoredPrivateRouteHasNothingToOpen() {
        PrivateWindowSession.clearParked()
        assertNull(PrivateWindowSession.pageToOpen(private = true, routeUrl = "https://example.test/chapter/12"), "nothing survives a kill")
    }

    @Test fun steppingOutForgetsTheCurrentPageAndKeepsTheParkedOne() {
        PrivateWindowSession.open("https://example.test/chapter/12")
        PrivateWindowSession.stepOut("https://example.test/chapter/12")
        assertNull(PrivateWindowSession.current.value, "the window is gone: it is showing nothing")
        assertEquals("https://example.test/chapter/12", PrivateWindowSession.parkedUrl.value)
    }

    @Test fun backWalksTheHistoryAndOnlyLeavesAtTheEnd() {
        assertEquals(PrivateBack.HISTORY, privateBackAction(canGoBack = true), "there is a page behind this one")
        assertEquals(PrivateBack.CLOSE, privateBackAction(canGoBack = false), "nothing behind it: back leaves the window")
    }
}
