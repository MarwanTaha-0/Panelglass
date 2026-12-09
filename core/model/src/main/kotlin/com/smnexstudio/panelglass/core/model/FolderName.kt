package com.smnexstudio.panelglass.core.model

/**
 * How a folder's name is compared to another, so a series is not split into two folders because one name has a
 * capital, a space or a hyphen in a different place.
 *
 * The comparison folds case, drops every character that is not a letter or a digit (so `Solo-Leveling`, `Solo Leveling`
 * and `solo.leveling` are one key), and folds the Arabic forms that are written differently but read the same: the
 * alef with and without a hamza, the alef maqsura against the yeh, and the teh marbuta against the heh. It does not
 * strip leading zeros, because a name is not a number; chapter numbers are compared by value elsewhere.
 *
 * A key is only ever used to decide whether two names *might* be the same thing. A match on the key is reported as a
 * name match, never as an exact one, so the report can say which it was.
 */
object FolderName {

    /** The comparison key of [name]: case-folded, punctuation dropped, Arabic letter variants folded. */
    fun key(name: String): String {
        val folded = name.lowercase()
            .replace('\u0623', '\u0627') // alef with hamza above
            .replace('\u0625', '\u0627') // alef with hamza below
            .replace('\u0622', '\u0627') // alef with madda
            .replace('\u0649', '\u064A') // alef maqsura to yeh
            .replace('\u0629', '\u0647') // teh marbuta to heh
        return folded.filter { it.isLetterOrDigit() }
    }

    /** Whether two names are the same folder for our purposes; [exact] is true when they are identical as written. */
    fun same(a: String, b: String): Match = when {
        a.trim() == b.trim() -> Match(true, exact = true)
        key(a) == key(b) -> Match(true, exact = false)
        else -> Match(false, exact = false)
    }

    /** The answer to [same]: whether they match, and whether the match was on the exact string or only on the key. */
    data class Match(val same: Boolean, val exact: Boolean)
}
