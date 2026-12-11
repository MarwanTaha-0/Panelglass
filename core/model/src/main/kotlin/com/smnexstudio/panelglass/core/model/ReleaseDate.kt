package com.smnexstudio.panelglass.core.model

import java.time.LocalDate
import java.time.format.DateTimeParseException

/**
 * A chapter's release date, as the Studio stores it: `YYYY-MM-DD`.
 *
 * The shape alone is not a date. `2024-99-99` matches the pattern and was saved as a release date, and so was the 31st
 * of April: a value the app cannot read back as a day is a value the user finds wrong later with no way to see why it
 * was accepted. Parsing is the check - [LocalDate] refuses a month past 12 and a day past the month's length, and it
 * keeps the 29th of February in the years that have one.
 */
object ReleaseDate {
    private val SHAPE = Regex("\\d{4}-\\d{2}-\\d{2}")

    /** Whether [text] is a day that exists, written `YYYY-MM-DD`. Blank is allowed: it means the date is not known. */
    fun isValid(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return true
        if (!SHAPE.matches(trimmed)) return false
        return try {
            LocalDate.parse(trimmed)
            true
        } catch (e: DateTimeParseException) {
            false
        }
    }
}
