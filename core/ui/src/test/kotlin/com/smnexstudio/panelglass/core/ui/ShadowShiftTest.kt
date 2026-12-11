package com.smnexstudio.panelglass.core.ui

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Which side a card's shadow falls on. The space for it is reserved at `end`, and `end` is the right in English and the
 * left in Arabic, so an offset that does not follow the direction puts the shadow under the card and leaves a gap on the
 * other edge - which is exactly what one of the two cards did.
 */
class ShadowShiftTest {

    @Test
    fun inEnglishTheShadowFallsToTheRight() {
        assertEquals(3.5.dp, shadowShift(3.5.dp, rtl = false))
    }

    @Test
    fun inArabicItFallsToTheLeft() {
        assertEquals((-3.5).dp, shadowShift(3.5.dp, rtl = true))
    }

    /** The two are mirror images, not the same number twice: a sign that never changes would pass one of the tests. */
    @Test
    fun theTwoDirectionsAreMirrorImages() {
        assertEquals(-shadowShift(7.dp, rtl = false), shadowShift(7.dp, rtl = true))
    }
}
