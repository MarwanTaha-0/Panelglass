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

    /**
     * A window that is still open owes no wipe, whatever happens to the screen it was drawn on.
     *
     * The wipe used to hang off the reader screen's dispose, so opening Settings from inside the window - a navigation,
     * not a close - ended the session and wiped it while he was still in it. The wipe now runs only from a close.
     */
    @Test fun aWindowThatIsStillOpenWipesNothing() {
        PrivateWindowSession.open("https://example.test/chapter/12")
        assertEquals(0, wipes, "nothing has closed, so nothing is wiped")
        assertEquals(
            "https://example.test/chapter/12",
            PrivateWindowSession.pageToOpen(private = true, routeUrl = ""),
            "the page is still there to come back to",
        )
    }

    @Test fun backWalksTheHistoryAndOnlyLeavesAtTheEnd() {
        assertEquals(PrivateBack.HISTORY, privateBackAction(canGoBack = true), "there is a page behind this one")
        assertEquals(PrivateBack.CLOSE, privateBackAction(canGoBack = false), "nothing behind it: back leaves the window")
    }

    /**
     * Coming back to the parked page is the same session, and the session is what says so.
     *
     * The reader route needs the answer before it draws anything: a returned window is not prepared and its store is not
     * emptied, because the jar still holds what the page logged in with. Clearing it there is what logged him out of the
     * page he came back to. A page that is not the parked one is a new window, and a new window starts clean.
     */
    @Test fun comingBackToTheParkedPageIsAResumeAndAnyOtherPageIsANewWindow() {
        PrivateWindowSession.open("https://example.test/chapter/12")
        PrivateWindowSession.stepOut("https://example.test/chapter/12")
        assertTrue(PrivateWindowSession.open("https://example.test/chapter/12"), "the parked page came back")
        assertTrue(PrivateWindowSession.resumed, "the window now open is the one he stepped out of")
        assertNull(PrivateWindowSession.parkedUrl.value, "it is open again, so nothing is parked")

        PrivateWindowSession.stepOut("https://example.test/chapter/12")
        assertFalse(PrivateWindowSession.open("https://example.test/other"), "another page is not the parked session")
        assertFalse(PrivateWindowSession.resumed, "a new window opens clean")
    }

    @Test fun aWindowOpenedFromNothingIsNotAResume() {
        PrivateWindowSession.clearParked()
        assertFalse(PrivateWindowSession.open("https://example.test/chapter/12"))
        assertFalse(PrivateWindowSession.resumed)
    }

    @Test fun steppingOutOrClosingForgetsThatTheWindowWasResumed() {
        PrivateWindowSession.open("https://example.test/chapter/12")
        PrivateWindowSession.stepOut("https://example.test/chapter/12")
        PrivateWindowSession.open("https://example.test/chapter/12")
        PrivateWindowSession.stepOut("https://example.test/chapter/12")
        assertFalse(PrivateWindowSession.resumed, "a window he stepped out of is not one that is open")
        PrivateWindowSession.close(wipe)
        assertFalse(PrivateWindowSession.resumed)
    }

    /**
     * The second tap on the button that opens a private window, landing before the first open has finished navigating.
     *
     * A page he never stepped out of answers false, and that answer is what makes the Sites window clear the store
     * before the page's first request. The second tap asked the same question a moment later and got "fresh window"
     * again, so the clear ran under the window the first tap had just opened: the page he had just opened was logged out
     * of, and the same screen was pushed twice. The page the window is already on is the same open.
     */
    @Test fun aSecondTapOnThePageTheWindowAlreadyHasIsNotAFreshWindow() {
        assertFalse(PrivateWindowSession.open("https://example.test/chapter/12"), "the first open of a page is a fresh window")
        assertTrue(PrivateWindowSession.open("https://example.test/chapter/12"), "the second tap is the same open, so nothing may be prepared for it")
    }

    /** The same on a window he stepped out of: the second tap must not turn the resume into a fresh window either. */
    @Test fun aSecondTapOnAResumedSessionStaysAResume() {
        PrivateWindowSession.stepOut("https://example.test/chapter/12")
        assertTrue(PrivateWindowSession.open("https://example.test/chapter/12"))
        assertTrue(PrivateWindowSession.open("https://example.test/chapter/12"), "the second tap is the same open")
        assertTrue(PrivateWindowSession.resumed, "the window is still the one he stepped out of")
    }
}
