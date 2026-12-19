package com.smnexstudio.panelglass.feature.studio.source

import com.smnexstudio.panelglass.core.model.ComicInfo
import com.smnexstudio.panelglass.core.model.Lang

/**
 * The series description, translated once and reused.
 *
 * A description belongs to the series, not to a chapter, and translating it per chapter would pay for the same
 * paragraph again on every chapter of a long series. The app's own output in the save folder is where a translation it
 * already made is found again: the series' ComicInfo.xml if it wrote one, or any chapter's ComicInfo.xml it wrote,
 * which its marker answers for.
 *
 * Whether a Summary inside such a file is *translated* is read from the text itself, not from an element the app adds:
 * the ComicInfo keeps only the two changes translating a chapter forces, the language and the marker. A Summary written
 * in the script the target language uses has been translated; one still in the source's script has not.
 *
 * Two cases this cannot answer by script alone, and what is done about them:
 * - a Latin target (English, French, Spanish…) from a Latin source: the scripts are the same, so the text is compared
 *   with the source chapter's own Summary instead. Different text means it was rewritten for this language, the same
 *   text means it is the source's and is translated now.
 * - the source description is already in the target language: nothing needs translating and reusing it is right.
 */
object SummaryReuse {
    /** The scripts each target language is written in, for telling a translated Summary from a copied one. */
    private fun scripts(tgt: Lang): Set<Character.UnicodeScript> = when (tgt) {
        Lang.AR -> setOf(Character.UnicodeScript.ARABIC)
        Lang.RU -> setOf(Character.UnicodeScript.CYRILLIC)
        Lang.HI -> setOf(Character.UnicodeScript.DEVANAGARI)
        Lang.TH -> setOf(Character.UnicodeScript.THAI)
        Lang.JA -> setOf(Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA, Character.UnicodeScript.HAN)
        Lang.KO -> setOf(Character.UnicodeScript.HANGUL, Character.UnicodeScript.HAN)
        Lang.ZH, Lang.ZH_TW -> setOf(Character.UnicodeScript.HAN)
        else -> setOf(Character.UnicodeScript.LATIN)
    }

    /**
     * Whether [text] is written in a script [tgt] uses. Letters only: a description in English with a Japanese title in
     * it is still an English description, so the test is on the letters the text is mostly made of.
     */
    fun inTargetScript(text: String, tgt: Lang): Boolean {
        val wanted = scripts(tgt)
        val letters = text.codePoints().toArray().filter { Character.isLetter(it) }
        if (letters.isEmpty()) return false
        val mine = letters.count { Character.UnicodeScript.of(it) in wanted }
        return mine * 2 > letters.size
    }

    /**
     * The translated Summary [xml] holds, when that file is the app's own and its Summary is in [tgt]'s script and is
     * not the source's own text; null otherwise. [sourceSummary] is the Summary of the chapter being written, when the
     * caller has one, and is what tells a rewritten Latin description from a copied one.
     */
    fun translated(xml: String, tgt: Lang, sourceSummary: String? = null): String? {
        if (!ComicInfoXml.isMarked(xml)) return null
        val summary = ComicInfo.parse(xml).summary.trim()
        if (summary.isBlank()) return null
        if (!inTargetScript(summary, tgt)) return null
        // The source's own words are a translation only when the source is already in the target language, and that can
        // be told only for a target written in a script of its own: an Arabic description beside Arabic pages needs no
        // translation, while an English description beside a French chapter is the source's text however Latin it looks.
        if (sourceSummary != null && summary.equals(sourceSummary.trim(), ignoreCase = true)) {
            val distinctive = scripts(tgt) != setOf(Character.UnicodeScript.LATIN)
            if (!distinctive || !inTargetScript(sourceSummary, tgt)) return null
        }
        return summary
    }

    /**
     * The language [text] is written in, for a route that needs an explicit source pair; [fallback] when its script does
     * not settle it.
     *
     * A description is often written in English beside Korean pages, so the source of a description is read from the
     * description, never from the series' own setting. Latin script is the case that cannot be settled: English, French,
     * Spanish and the rest share it, so a Latin description falls back to the caller's answer rather than a guess.
     */
    fun detectSource(text: String, fallback: Lang): Lang {
        val counts = HashMap<Character.UnicodeScript, Int>()
        text.codePoints().toArray().filter { Character.isLetter(it) }
            .forEach { cp -> counts.merge(Character.UnicodeScript.of(cp), 1, Int::plus) }
        val top = counts.maxByOrNull { it.value }?.key ?: return fallback
        return when (top) {
            Character.UnicodeScript.ARABIC -> Lang.AR
            Character.UnicodeScript.CYRILLIC -> Lang.RU
            Character.UnicodeScript.HANGUL -> Lang.KO
            Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> Lang.JA
            Character.UnicodeScript.DEVANAGARI -> Lang.HI
            Character.UnicodeScript.THAI -> Lang.TH
            Character.UnicodeScript.HAN -> Lang.ZH
            // Latin, and anything a description is not expected to be written in: the caller's own answer.
            else -> fallback
        }
    }

    /** [xml] with [summary] as its Summary, replacing any it had. Nothing else is added: the file keeps two changes. */
    fun withSummary(xml: String, summary: String): String {
        val without = Regex("<Summary>[\\s\\S]*?</Summary>|<Summary/>").replace(xml, "")
        val close = without.lastIndexOf("</ComicInfo>")
        if (close < 0) return without
        return without.substring(0, close) + "<Summary>" + escape(summary.trim()) + "</Summary>" + without.substring(close)
    }

    /** The same escaping the ComicInfo writer uses: the five characters an XML body cannot carry as they are. */
    private fun escape(s: String): String = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&apos;")
}
