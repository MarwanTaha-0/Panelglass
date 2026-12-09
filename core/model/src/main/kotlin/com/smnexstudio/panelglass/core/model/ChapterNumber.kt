package com.smnexstudio.panelglass.core.model

/**
 * The number a chapter stands for, and the order chapters are listed in.
 *
 * Mihon does not put a chapter's number in the folder name: a downloaded chapter is
 * `[scanlator_]chapterName[.<ext>]`, plus on most installs a `_<6 hex>` suffix that is `md5(chapterUrl).take(6)` and
 * cannot be recomputed from the folder. So the number is read from `ComicInfo.xml` first and from the name only as a
 * fallback, and the name is read carefully: the hash suffix is dropped before anything else (a folder called
 * `12_ab12f3` would otherwise read 3, the tail of its own hash), and the number comes from the chapter token rather
 * than from the first number in the string (a scanlator like `C1_` would otherwise read 1).
 *
 * Numbers are compared by value, so `10` comes before `10.5` and `10.5` before `11`, whatever order the folders sort
 * in as text. Chapters with no number (a one-shot, an extra) come last.
 */
object ChapterNumber {

    /** A chapter name read: the number it carries, and what it says after that number. */
    data class Read(val number: Float?, val title: String)

    /** `_ab12f3` at the end of a name: the hash Mihon appends to a downloaded chapter's folder. */
    private val HASH = Regex("_[0-9a-fA-F]{6}$")

    /** `Chapter 12`, `Ch.12.5`, `ch 012`, `第66話`, `#12`: the number right after the chapter token. */
    private val TOKEN = Regex("(?i)(?:^|[^a-z0-9])(?:ch(?:apter|ap)?|第|#)\\s*[._-]?\\s*(\\d+(?:\\.\\d+)?)")

    /** `c012`, `C1_`: the single-letter form, read only when the name carries no explicit token. */
    private val SHORT = Regex("(?i)(?:^|[^a-z0-9])c[._-]?\\s*(\\d+(?:\\.\\d+)?)")

    /** A name that is, or ends in, a bare number: `12`, `Blue Box 12`, `Chapter - 12`. */
    private val TRAILING = Regex("(\\d+(?:\\.\\d+)?)\\s*$")

    /** What an extension may be for it to be dropped from a chapter's name (a folder may contain a dot of its own). */
    private val ARCHIVE_EXT = setOf("cbz", "zip", "7z", "cb7", "rar", "cbr", "tar", "cbt", "epub")

    private val SEPARATORS = charArrayOf('-', '–', '—', ':', '.', '_', ' ', '\t')

    /**
     * The chapter's number: its `ComicInfo.xml` `Number` when it has one, else the number in [name]. Null when neither
     * has one.
     */
    fun parse(comicInfo: String?, name: String?): Float? = number(comicInfo) ?: read(name).number

    /**
     * A `ComicInfo` `Number` as a number: `12`, `012` and `12.50` are 12 and 12.5, `Ch.12` is 12, and `12a` is none,
     * as Mihon itself reads the field.
     */
    fun number(raw: String?): Float? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val digits = TOKEN.find(text)?.groupValues?.get(1) ?: text.trimStart('#').trim()
        return digits.toBigDecimalOrNull()?.stripTrailingZeros()?.toFloat()
    }

    /**
     * A chapter folder or archive name read: its number and the title that follows it. `Chapter 67 - Water Wings` is
     * 67 and `Water Wings`; `12_ab12f3` is 12 and nothing; `Artbook` is no number and the name itself.
     */
    fun read(name: String?): Read {
        val base = clean(name.orEmpty())
        if (base.isEmpty()) return Read(null, "")
        val match = TOKEN.find(base) ?: SHORT.findAll(base).lastOrNull() ?: TRAILING.find(base) ?: return Read(null, base)
        val after = base.substring(minOf(match.range.last + 1, base.length)).trimStart(*SEPARATORS).trim()
        // `第66話`: the counter after the number is part of the token, not a title.
        val title = after.removePrefix("話").removePrefix("话").trim()
        return Read(number(match.groupValues[1]), title)
    }

    /** The number as it is printed (`12`, `12.5`); null when there is none. */
    fun label(number: Float?): String? = number?.let { Chapter.formatNumber(it) }

    /**
     * The order chapters are listed in: numbered ones first and ascending, so `10` before `10.5` and `10.5` before
     * `11`; chapters with no number last. [NaturalOrder] of the names breaks a tie, which also keeps two scanlators'
     * chapter 12 in a stable order.
     */
    fun compare(number: Float?, name: String, otherNumber: Float?, otherName: String): Int = when {
        number != null && otherNumber != null ->
            number.compareTo(otherNumber).takeIf { it != 0 } ?: NaturalOrder.compare(name, otherName)
        number != null -> -1
        otherNumber != null -> 1
        else -> NaturalOrder.compare(name, otherName)
    }

    /** [name] without its archive extension and without Mihon's hash suffix. */
    private fun clean(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        val noExt = if (ext in ARCHIVE_EXT) name.dropLast(ext.length + 1) else name
        return HASH.replace(noExt, "").trim()
    }
}
