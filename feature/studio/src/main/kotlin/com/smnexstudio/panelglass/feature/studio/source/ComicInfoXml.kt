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

    /**
     * What a series gets when the folder it came from had no `ComicInfo.xml`: its name and the language, and nothing
     * invented. A writer, a year or a genre written here would be the app's guess standing where a fact belongs.
     */
    fun minimal(series: String, iso: String): String =
        ComicInfo(series = series.trim(), languageIso = iso).toXml()
}
