package com.smnexstudio.panelglass.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** A release date is a day that exists, not a string shaped like one. */
class ReleaseDateTest {
    @Test fun theLeapDayOfALeapYearIsADay() = assertTrue(ReleaseDate.isValid("2024-02-29"))

    @Test fun theSameDayInAnOrdinaryYearIsNot() = assertFalse(ReleaseDate.isValid("2023-02-29"))

    @Test fun aMonthPastDecemberIsNot() = assertFalse(ReleaseDate.isValid("2024-13-01"))

    @Test fun aDayPastTheMonthIsNot() {
        assertFalse(ReleaseDate.isValid("2024-04-31"))
        assertTrue(ReleaseDate.isValid("2024-04-30"))
    }

    @Test fun aDayThatCannotExistAtAllIsNot() = assertFalse(ReleaseDate.isValid("2024-99-99"))

    /** The century rule is part of the calendar: 1900 was not a leap year, 2000 was. */
    @Test fun aCenturyThatSkipsTheLeapDay() {
        assertFalse(ReleaseDate.isValid("1900-02-29"))
        assertTrue(ReleaseDate.isValid("2000-02-29"))
    }

    @Test fun aBlankDateMeansNotKnown() = assertTrue(ReleaseDate.isValid(""))

    /** An Arabic keyboard writes the day in its own digits, and the Arabic separator between its parts. */
    @Test fun arabicIndicDigitsAreTheSameDay() {
        assertTrue(ReleaseDate.isValid("٢٠٢٤-٠٥-٠١"))
        assertTrue(ReleaseDate.isValid("٢٠٢٤٫٠٥٫٠١"))
        assertEquals("2024-05-01", ReleaseDate.normalize("٢٠٢٤٫٠٥٫٠١"))
    }

    @Test fun persianDigitsAreTheSameDay() {
        assertTrue(ReleaseDate.isValid("۲۰۲۴-۰۵-۰۱"))
        assertEquals("2024-05-01", ReleaseDate.normalize("۲۰۲۴-۰۵-۰۱"))
    }

    /** A full stop between the parts is the same day; what the field stores is the dash. */
    @Test fun aFullStopIsTheFieldsSeparator() {
        assertTrue(ReleaseDate.isValid("2024.05.01"))
        assertEquals("2024-05-01", ReleaseDate.normalize("2024.05.01"))
    }

    @Test fun theShapeIsStillRequired() {
        assertFalse(ReleaseDate.isValid("2024-2-9"))
        assertFalse(ReleaseDate.isValid("29/02/2024"))
        assertFalse(ReleaseDate.isValid("2024-02-29T00:00"))
    }
}
