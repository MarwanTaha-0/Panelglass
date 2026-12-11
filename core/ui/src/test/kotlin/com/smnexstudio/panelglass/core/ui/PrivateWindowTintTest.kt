package com.smnexstudio.panelglass.core.ui

import androidx.compose.ui.graphics.Color
import com.smnexstudio.panelglass.core.model.PrivateWindowTint
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The private window's colour is his setting now, not a constant in the app.
 *
 * These are the checks that keep it one: the ground follows the choice, the four choices are four colours, the shades
 * above the ground are walked from it rather than fixed, and the accent and the type stay put so the four nights differ
 * in exactly one thing - the thing he is choosing.
 */
class PrivateWindowTintTest {
    @Test fun theWindowGroundIsTheChosenNight() {
        assertEquals(Color(0xFF1B2440), privateWindowColors(PrivateWindowTint.NAVY).ink)
        assertEquals(Color(0xFF12302B), privateWindowColors(PrivateWindowTint.TEAL).ink)
        assertEquals(Color(0xFF2A2038), privateWindowColors(PrivateWindowTint.PURPLE).ink)
        assertEquals(Color(0xFF0B0D10), privateWindowColors(PrivateWindowTint.NIGHT).ink)
    }

    @Test fun theFourNightsAreFourDifferentGrounds() {
        val grounds = PrivateWindowTint.entries.map { privateWindowColors(it).ink }
        assertEquals(grounds.size, grounds.toSet().size)
    }

    /** A card the same colour as its ground is the failure four hand-written tables would eventually let in. */
    @Test fun theShadesAboveTheGroundAreWalkedFromIt() {
        for (tint in PrivateWindowTint.entries) {
            val palette = privateWindowColors(tint)
            assertNotEquals(palette.ink, palette.card, "$tint card")
            assertNotEquals(palette.ink, palette.inkRaised, "$tint raised")
            assertNotEquals(palette.ink, palette.border, "$tint border")
            assertTrue(palette.card.red > palette.ink.red && palette.card.green > palette.ink.green && palette.card.blue > palette.ink.blue, "$tint card sits above the ground")
        }
    }

    @Test fun theAccentAndTheTypeStayPut() {
        val base = privateWindowColors(PrivateWindowTint.NAVY)
        for (tint in PrivateWindowTint.entries) {
            val palette = privateWindowColors(tint)
            assertEquals(base.yellow, palette.yellow, "the accent is the app's, whatever the night")
            assertEquals(base.bg, palette.bg, "the type on the ground does not change with it")
            assertEquals(base.inkSoft, palette.inkSoft, "$tint soft type")
        }
    }

    @Test fun anUnknownStoredValueOpensTheDefaultNight() {
        assertEquals(PrivateWindowTint.NAVY, PrivateWindowTint.fromId("something-gone"))
        assertEquals(PrivateWindowTint.TEAL, PrivateWindowTint.fromId("teal"))
        assertEquals(PrivateWindowTint.DEFAULT, PrivateWindowTint.NAVY)
    }
}
