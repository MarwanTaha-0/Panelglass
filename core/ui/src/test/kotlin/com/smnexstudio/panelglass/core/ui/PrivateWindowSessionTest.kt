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

    @Test fun backWalksTheHistoryAndOnlyLeavesAtTheEnd() {
        assertEquals(PrivateBack.HISTORY, privateBackAction(canGoBack = true), "there is a page behind this one")
        assertEquals(PrivateBack.CLOSE, privateBackAction(canGoBack = false), "nothing behind it: back leaves the window")
    }
}
