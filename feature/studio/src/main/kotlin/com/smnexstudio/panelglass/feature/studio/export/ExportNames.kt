package com.smnexstudio.panelglass.feature.studio.export

import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.ComicInfo
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.ReleaseDate

/**
 * Names on disk for an export: `<Manga>/<Ch 012 - Title>/001.png … ComicInfo.xml` (docs/STUDIO_PLAN.md › Export).
 * Every name is sanitised for every file system a folder may sit on (FAT on SD cards included): no path separators,
 * no reserved characters, no trailing dots or spaces, no Windows device names, at most [MAX_NAME] characters.
 */
object ExportNames {
    const val MAX_NAME = 80
    const val COMIC_INFO = "ComicInfo.xml"

    /**
     * The file that keeps a folder of pictures out of the gallery. Written into every folder this app puts pages or a
     * cover in, whether it made the folder or found it: a translated chapter left visible in the phone's photos is not
     * something the user asked for.
     */
    const val NO_MEDIA = ".nomedia"
    /**
     * The app's own record of what it wrote in a folder: a small JSON with the file names and the export's time.
     *
     * It is what makes "this file is the app's" a fact rather than a guess. A ComicInfo.xml cannot do that - every
     * comic folder has one, whoever made it - so a page is the app's only when this file names it.
     */
    const val MANIFEST = ".panelglass-export.json"
    /**
     * The manga folder's cover, beside its chapters: what Mihon's local source (and Kavita, Komga) shows for the
     * series. Without it Mihon showed none.
     */
    const val COVER = "cover.jpg"
    /**
     * Left beside a `cover.jpg` this app wrote, so the next export knows the picture is its own to replace.
     *
     * Without it the folder's ComicInfo.xml was read as an answer for the cover as well, and a `cover.jpg` the user put
     * in the folder himself was replaced on every export.
     */
    const val COVER_MARK = ".panelglass-cover"
    /** Ends a clean export's chapter name, so it never replaces the translated export beside it. */
    const val CLEAN_SUFFIX = " (Clean)"
    /**
     * What a file is called while it is being written: `<name>.part`, beside it, renamed over the name once the bytes
     * are all there. A name of this app's own, so what a killed write leaves behind is something the next write clears
     * rather than a file the user has to tell apart from his own.
     */
    const val PART = ".part"

    private val reserved = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")
    private val spaces = Regex("\\s+")
    private val devices = setOf("CON", "PRN", "AUX", "NUL") + (1..9).flatMap { listOf("COM$it", "LPT$it") }
    private val pageFile = Regex("^\\d+\\.(png|jpg)$")

    /** [name] made safe as one file or folder name; [fallback] when nothing is left. */
    fun sanitize(name: String, fallback: String): String {
        var s = name.replace(reserved, " ").replace(spaces, " ").trim().trimEnd('.', ' ').trimStart('.', ' ')
        if (s.length > MAX_NAME) s = cut(s, MAX_NAME).trimEnd('.', ' ')
        if (s.substringBefore('.').uppercase() in devices) s = "_$s"
        return s.ifEmpty { fallback }
    }

    /**
     * [s] cut to at most [max] characters, and never between the two halves of one character.
     *
     * A title is cut by its length, and an emoji is two characters: `take` on a name whose [max]th character is the
     * first half of one leaves half of it behind, which is not text any more. A provider is given that name to create a
     * file with - it can refuse it, or store the replacement character where the picture was - and the name this tool
     * writes and the name a later run looks for stop being the same string. A chapter titled with emoji and long enough
     * to reach the cap is the case; one emoji over the cap is what it takes.
     */
    fun cut(s: String, max: Int): String {
        // A cap of zero or less leaves room for nothing, which is what it says; it used to return the whole string.
        if (max <= 0) return ""
        if (s.length <= max) return s
        val between = s[max - 1].isHighSurrogate() && s[max].isLowSurrogate()
        return s.substring(0, if (between) max - 1 else max)
    }

    /** The manga's folder. */
    fun mangaFolder(m: Manga): String = sanitize(m.title, "Manga")

    /**
     * The chapter's folder: `Ch 012 - Title`, `Ch 012.5`, or the title alone for a chapter without a number; [position]
     * (1-based, in the manga's order) names one with neither, so two never share a folder. A [clean] export's name ends
     * in [CLEAN_SUFFIX], kept whole however long the title.
     */
    fun chapterFolder(c: Chapter, position: Int, clean: Boolean = false): String {
        val name = chapterName(c, position)
        if (!clean) return name
        return cut(name, MAX_NAME - CLEAN_SUFFIX.length).trimEnd('.', ' ') + CLEAN_SUFFIX
    }

    private fun chapterName(c: Chapter, position: Int): String {
        val number = c.numberLabel?.let { n ->
            val whole = n.substringBefore('.')
            val frac = n.substringAfter('.', "")
            "Ch " + whole.padStart(3, '0') + if (frac.isEmpty()) "" else ".$frac"
        }
        val title = c.title.trim()
        val raw = when {
            number != null && title.isNotEmpty() -> "$number - $title"
            number != null -> number
            title.isNotEmpty() -> title
            else -> "Chapter $position"
        }
        return sanitize(raw, "Chapter $position")
    }

    /** A chapter exported as one archive, beside the others in the manga's folder: `Ch 012 - Title.cbz`. */
    fun archiveFile(c: Chapter, position: Int, format: ExportFormat, clean: Boolean = false): String =
        chapterFolder(c, position, clean) + "." + format.extension

    /** Page [index] (0-based) of [count]: `001.png`, wider when the chapter has 1000 pages or more. */
    fun pageFile(index: Int, count: Int, extension: String = "png"): String =
        (index + 1).toString().padStart(maxOf(3, count.toString().length), '0') + "." + extension

    /**
     * A page file an earlier export wrote (`001.png`, `001.jpg`): replaced on overwrite, so no stale page is left
     * behind, nor the other format's copy.
     */
    fun isPageFile(name: String): Boolean = pageFile.matches(name)

    /** The chapter's ComicInfo.xml, from the manga's and chapter's details; [clean] pages have no text, so no language. */
    fun comicInfo(m: Manga, c: Chapter, pages: Int, clean: Boolean = false): ComicInfo {
        val tgt = c.language ?: m.tgtLang
        val date = Regex("^(\\d{4})-(\\d{2})-(\\d{2})$").matchEntire(ReleaseDate.normalize(c.releaseDate).trim())?.groupValues
        return ComicInfo(
            series = m.title,
            localizedSeries = m.altTitle,
            number = c.numberLabel.orEmpty(),
            volume = c.volume,
            title = c.title,
            // Nothing about the series that the folder's own ComicInfo.xml already says: the summary, the writer, the
            // artist and the genre are read from that file where they are shown and stored nowhere, so writing them
            // here would be a second copy that could only drift from the file it came from.
            languageIso = if (clean) "" else tgt.code,
            pageCount = pages,
            year = date?.get(1)?.toIntOrNull(),
            month = date?.get(2)?.toIntOrNull(),
            day = date?.get(3)?.toIntOrNull(),
            notes = c.notes,
            // The pages keep the original art's reading direction.
            manga = if (m.srcLang.rtlReading) "YesAndRightToLeft" else "",
        )
    }
}
