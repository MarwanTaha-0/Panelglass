package com.smnexstudio.panelglass

import com.smnexstudio.panelglass.core.data.db.DatabaseGate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * The root's screen, from the two answers it waits for.
 *
 * Two things are held down here. The first is the bug: "no look picked yet" used to be read off the settings' placeholder,
 * so a user who chose a look months ago was shown the first-run picker - where one tap would write over the look he
 * chose. The second is that a library answer which has not arrived, or which the open itself recovers, is not a library
 * that cannot be read: the first two keep the opening line, the rest get the screen that explains itself.
 */
class RootScreenTest {

    @Test fun aLibraryThatHasNotAnsweredYetIsTheOpeningLine() {
        for (look in listOf(null, true, false)) {
            assertEquals(RootScreen.OPENING, rootScreen(null, look), "library not answered yet, look $look")
        }
    }

    @Test fun anUnreadVersionIsStillTheOpeningLine() {
        // UNKNOWN: the version could not be read this moment (a journal a killed process left behind, a lock), and the
        // writable open recovers it. Blocking here would lock a recoverable library out of the app for good.
        for (look in listOf(null, true, false)) {
            assertEquals(RootScreen.OPENING, rootScreen(DatabaseGate.State.UNKNOWN, look), "UNKNOWN with look $look")
        }
    }

    @Test fun everyStateThatSaysThisBuildCannotUseTheFileIsTheBlockedScreen() {
        val blocked = listOf(
            DatabaseGate.State.NEWER, // written by a newer build
            DatabaseGate.State.NO_PATH, // a version with no migration path
            DatabaseGate.State.FAILED, // the header looked right and the open still failed
        )
        for (state in blocked) {
            for (look in listOf(null, true, false)) {
                assertEquals(RootScreen.BLOCKED, rootScreen(state, look), "$state with look $look")
            }
        }
    }

    /** Every state has an answer of its own, so one added later cannot quietly inherit the blocked screen. */
    @Test fun everyStateHasAnAnswer() {
        val answered = DatabaseGate.State.entries.map { it to rootScreen(it, true) }
        assertEquals(DatabaseGate.State.entries.size, answered.size)
        for ((state, screen) in answered) {
            // OK is the library, UNKNOWN is still opening (the open recovers it), and the three that say this build
            // cannot use the file are the blocked screen.
            val expected = when (state) {
                DatabaseGate.State.OK -> RootScreen.LIBRARY
                DatabaseGate.State.UNKNOWN -> RootScreen.OPENING
                DatabaseGate.State.NEWER, DatabaseGate.State.NO_PATH, DatabaseGate.State.FAILED -> RootScreen.BLOCKED
            }
            assertEquals(expected, screen, "a state with no answer of its own would inherit one: $state")
        }
    }

    @Test fun aLookThatHasNotBeenReadYetIsNotAFreshInstall() {
        assertEquals(RootScreen.OPENING, rootScreen(DatabaseGate.State.OK, null))
    }

    @Test fun aFreshInstallPicksItsLookFirst() {
        assertEquals(RootScreen.THEME_CHOICE, rootScreen(DatabaseGate.State.OK, false))
    }

    @Test fun aLookAlreadyPickedGoesStraightToTheLibrary() {
        assertEquals(RootScreen.LIBRARY, rootScreen(DatabaseGate.State.OK, true))
    }
}
