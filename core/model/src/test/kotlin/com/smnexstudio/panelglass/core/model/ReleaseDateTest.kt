package com.smnexstudio.panelglass.core.model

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

    @Test fun theShapeIsStillRequired() {
        assertFalse(ReleaseDate.isValid("2024-2-9"))
        assertFalse(ReleaseDate.isValid("29/02/2024"))
        assertFalse(ReleaseDate.isValid("2024-02-29T00:00"))
    }
}
