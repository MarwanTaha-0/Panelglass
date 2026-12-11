package com.smnexstudio.panelglass.core.ui

import androidx.compose.ui.unit.em
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Which labels are spaced. Arabic joins its letters, so the amount the Latin labels carry has to be zero there; a test
 * pins that, because the wrong answer is invisible in a diff and looks like a font problem on the phone.
 */
class LetterSpacingTest {

    @Test fun anArabicLabelIsNotSpaced() {
        assertEquals(0.em, letterSpacingFor("حفظ", 0.08f))
        assertEquals(0.em, letterSpacingFor("إعدادات القارئ", 0.04f))
    }

    @Test fun aLatinLabelKeepsItsSpacing() {
        assertEquals(0.08.em, letterSpacingFor("SAVE", 0.08f))
        assertEquals(0.04.em, letterSpacingFor("Translation", 0.04f))
    }

    @Test fun aLabelThatHoldsArabicAmongLatinWordsIsArabic() {
        // "Panelglass · الإعدادات" is read as one Arabic run: spacing it would break the Arabic half.
        assertEquals(0.em, letterSpacingFor("Panelglass · الإعدادات", 0.08f))
    }

    @Test fun theScriptCheckSeesArabicLettersAndNotLatinOnes() {
        assertTrue(hasArabicScript("مرحبا"))
        assertFalse(hasArabicScript("Panelglass"))
        assertFalse(hasArabicScript(""))
    }
}
