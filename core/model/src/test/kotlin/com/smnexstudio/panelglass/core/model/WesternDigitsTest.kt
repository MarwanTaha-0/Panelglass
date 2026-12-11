package com.smnexstudio.panelglass.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The digit fold both a date field and a formatted size read through. */
class WesternDigitsTest {

    @Test
    fun bothDigitSetsBecomeAscii() {
        assertEquals("2024-05-01", WesternDigits.of("\u0662\u0660\u0662\u0664-05-01"))
        assertEquals("2024-05-01", WesternDigits.of("\u06F2\u06F0\u06F2\u06F4-05-01"))
    }

    @Test
    fun theRestOfTheTextIsUntouched() {
        assertEquals("31 MB", WesternDigits.of("31 MB"))
        assertEquals("", WesternDigits.of(""))
    }
}
