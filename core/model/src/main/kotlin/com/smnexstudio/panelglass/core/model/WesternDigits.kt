package com.smnexstudio.panelglass.core.model

/**
 * The two digit sets an Arabic or Persian keyboard writes, turned into ASCII: Arabic-Indic (`\u0660`-`\u0669`) and
 * Extended Arabic-Indic (`\u06F0`-`\u06F9`).
 *
 * One place, because more than one field reads them back: a release date typed on an Arabic keyboard and a file size
 * the platform formatted in the phone's own digits both have to come out the way the rest of the app writes numbers.
 */
object WesternDigits {
    fun of(text: String): String = buildString(text.length) {
        for (c in text) {
            append(
                when (c) {
                    in '\u0660'..'\u0669' -> '0' + (c - '\u0660')
                    in '\u06F0'..'\u06F9' -> '0' + (c - '\u06F0')
                    else -> c
                },
            )
        }
    }
}
