package com.smnexstudio.panelglass.feature.studio.source

import com.smnexstudio.panelglass.core.model.ComicInfo

/**
 * The series' `ComicInfo.xml` as the library holds it: copied from the folder the batch read, not rebuilt from a row.
 *
 * A rebuilt file silently drops every field the app does not model - publisher, year, the reading direction of a
 * source that had one - so a series written by this tool carries the source's own file, and the only thing changed is
 * the one field the copy would otherwise lie about: `LanguageISO`, which has to say what the pages are now, not what
 * they were before they were translated.
 */
object ComicInfoXml {
    // Unused today: every writer spells "ComicInfo.xml" itself. Kept as the one place that name should come from.
    /** The file name every reader of local folders looks for. */
    const val NAME = "ComicInfo.xml"

    private val LANGUAGE = Regex("<LanguageISO>[^<]*</LanguageISO>")

    /**
     * [xml] with `LanguageISO` set to [iso], everything else byte for byte as it was. A file that carries no such
     * element gets one before its closing tag, for the same reason: the language is what changed about it.
     */
    fun withLanguage(xml: String, iso: String): String {
        if (iso.isBlank()) return xml
        if (LANGUAGE.containsMatchIn(xml)) return LANGUAGE.replace(xml) { "<LanguageISO>$iso</LanguageISO>" }
        val close = xml.lastIndexOf("</ComicInfo>")
        if (close < 0) return xml
        return xml.substring(0, close) + "<LanguageISO>$iso</LanguageISO>" + xml.substring(close)
    }


    private val PAGE_COUNT = Regex("<PageCount>\\s*([0-9]+)\\s*</PageCount>")

    /**
     * [xml] with `PageCount` set to [pages]: added when the file has none, corrected when it says another number, and
     * left byte for byte when it already says this one.
     *
     * A real Mihon chapter file carries no `PageCount` at all - the file the user sent has none - so a copy that only
     * corrected an existing number would write every chapter with no count at all. Adding it is not an invention: it is
     * the number of pages this app just wrote, which the file has no other way of saying.
     */
    fun withPageCount(xml: String, pages: Int): String {
        val said = PAGE_COUNT.find(xml)?.groupValues?.get(1)?.toIntOrNull()
        if (said == pages) return xml
        if (said != null) return PAGE_COUNT.replace(xml) { "<PageCount>$pages</PageCount>" }
        val close = xml.lastIndexOf("</ComicInfo>")
        if (close < 0) return xml
        return xml.substring(0, close) + "<PageCount>$pages</PageCount>" + xml.substring(close)
    }

    /**
     * The marker a chapter carries when this app translated it: one element, one constant value.
     *
     * Nothing per-chapter is written down, because nothing per-chapter is needed to answer the only question the app
     * asks of a chapter - did I make this? A constant cannot drift, cannot go stale and costs a few bytes. The element is
     * prefixed and declares its own namespace, the way the Mihon status field beside it does, so a reader that does not
     * know it parses the file and skips it.
     */
    const val MARKER_NS = "https://panelglass.smnexstudio.com/comicinfo"

    /** What the marker says. Any chapter carrying it was written by this app. */
    const val MARKER_VALUE = "translated-by-panelglass"

    private val MARKER = Regex("<pg:Panelglass[^>]*>[^<]*</pg:Panelglass>")

    /** [xml] marked as this app's own work, replacing a marker an earlier write left behind. */
    fun withMarker(xml: String): String {
        val stripped = MARKER.replace(xml, "")
        val end = stripped.lastIndexOf("</ComicInfo>")
        if (end < 0) return stripped
        val marker = "<pg:Panelglass xmlns:pg=\"$MARKER_NS\">$MARKER_VALUE</pg:Panelglass>"
        return stripped.substring(0, end) + marker + stripped.substring(end)
    }

    // Read by tests only: nothing in the app asks the file whether it wrote it yet. Kept as the reader for withMarker.
    /** Whether [xml] carries the marker, which is the whole test of whether the chapter came from here. */
    fun isMarked(xml: String): Boolean = MARKER.find(xml)?.value?.contains(MARKER_VALUE) == true

    /**
     * What a series gets when the folder it came from had no `ComicInfo.xml`: its name and the language, and nothing
     * invented. A writer, a year or a genre written here would be the app's guess standing where a fact belongs.
     */
    fun minimal(series: String, iso: String): String =
        ComicInfo(series = series.trim(), languageIso = iso).toXml()
}
