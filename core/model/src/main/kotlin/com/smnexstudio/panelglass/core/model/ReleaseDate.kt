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
        val trimmed = normalize(text).trim()
        if (trimmed.isEmpty()) return true
        if (!SHAPE.matches(trimmed)) return false
        return try {
            LocalDate.parse(trimmed)
            true
        } catch (e: DateTimeParseException) {
            false
        }
    }

    /**
     * [text] as this field reads and stores it: ASCII digits, and the parts joined with `-`.
     *
     * An Arabic keyboard writes the day in Arabic-Indic digits (`٢٠٢٤-٠٥-٠١`) and puts the Arabic decimal separator
     * between the parts (`٢٠٢٤٫٠٥٫٠١`), and a Persian keyboard writes `۰-۹`. Read as ASCII none of that matched, so a day
     * the user could see on the screen was refused as if it were not a date at all, and Save stayed greyed with nothing
     * to say why. The separator a phone writes, and a full stop, become the dash this field stores, so what is saved is
     * one shape whatever keyboard wrote it, and the export reads it with the same pattern.
     */
    fun normalize(text: String): String = buildString(text.length) {
        for (c in text) {
            append(
                when (c) {
                    in '\u0660'..'\u0669' -> '0' + (c - '\u0660')
                    in '\u06F0'..'\u06F9' -> '0' + (c - '\u06F0')
                    '\u066B', '.' -> '-'
                    else -> c
                },
            )
        }
    }
}
