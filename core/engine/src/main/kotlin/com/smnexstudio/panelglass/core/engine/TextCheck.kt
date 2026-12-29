package com.smnexstudio.panelglass.core.engine

import com.smnexstudio.panelglass.core.model.GlossaryMatch
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.TextNorm
import com.smnexstudio.panelglass.core.model.TranslateRequest
import com.smnexstudio.panelglass.core.model.TranslatedItem

/**
 * What a translation may and may not contain, whichever engine wrote it.
 *
 * A small on-device model answers a line with the source in front of the translation (`예를 들자면: For example.`) or
 * switches writing system mid-sentence (`I was गहराईly impressed`); a hosted model does both less often, and does them
 * too. The on-device prompt has always refused such a line and asked for it again; the checks live here so the cloud
 * engines refuse it as well, instead of lettering the original into the bubble.
 */
object TextCheck {
    /** The writing systems a translation into [tgt] may use: its own, plus Latin (names, brands) and neutral marks. */
    fun allowedScripts(tgt: Lang): Set<Character.UnicodeScript> = BASE_SCRIPTS + when (tgt) {
        Lang.JA -> setOf(Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA)
        Lang.KO -> setOf(Character.UnicodeScript.HANGUL, Character.UnicodeScript.HAN)
        Lang.ZH, Lang.ZH_TW -> setOf(Character.UnicodeScript.HAN)
        Lang.RU -> setOf(Character.UnicodeScript.CYRILLIC)
        Lang.TH -> setOf(Character.UnicodeScript.THAI)
        Lang.AR -> setOf(Character.UnicodeScript.ARABIC)
        Lang.HI -> setOf(Character.UnicodeScript.DEVANAGARI)
        else -> emptySet()
    }

    /** A letter or combining mark (Devanagari's vowel signs are marks: ा) of a script [allowed] does not hold. */
    private fun isStray(cp: Int, allowed: Set<Character.UnicodeScript>) =
        (Character.isLetter(cp) || isMark(cp)) && Character.UnicodeScript.of(cp) !in allowed

    private fun isMark(cp: Int) = when (Character.getType(cp).toByte()) {
        Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK -> true
        else -> false
    }

    /** Whether [text] holds a letter of a writing system [tgt] does not use (गहराई, もちろん in an English line). */
    fun hasStrayScript(text: String, tgt: Lang): Boolean {
        val allowed = allowedScripts(tgt)
        return text.codePoints().anyMatch { isStray(it, allowed) }
    }

    /**
     * The last resort after a retry: a word holding letters of another writing system than [tgt]'s loses its letters
     * (the model glues Latin onto them: `गहराईly`) and keeps its punctuation, when real words remain
     * (`…, of course もちろん.` → `…, of course.`); a line that is nothing but such words is kept as it is.
     */
    fun withoutStrayScript(text: String, tgt: Lang): String {
        if (!hasStrayScript(text, tgt)) return text
        val allowed = allowedScripts(tgt)
        val rest = text.split(Regex("\\s+")).joinToString(" ") { word ->
            if (word.codePoints().noneMatch { isStray(it, allowed) }) word
            else word.filterNot { it.isLetter() || isMark(it.code) }
        }.replace(Regex("\\s+"), " ").replace(Regex("\\s+([,.!?])"), "$1").trim()
        return if (rest.count { it.isLetter() } >= 2) rest else text
    }

    /**
     * The names a line carries in a writing system [tgt] cannot use, written the way the line can carry them.
     *
     * The glossary answers first: a run of foreign letters that is a term the series keeps - with a Korean particle glued
     * on, which is how Korean writes it - becomes the rendering the glossary holds, so a name reaches the bubble in the
     * reader's own script instead of in the page's. A run the glossary does not hold is transliterated when it is Hangul,
     * and left alone otherwise for [withoutStrayScript] to clear. What a bubble must never do is letter the original as it
     * stands, and what it used to do instead was drop the whole line: one Hangul name cost the sentence around it.
     */
    fun withNamesFrom(text: String, glossary: Map<String, String>, tgt: Lang): String {
        if (text.isEmpty()) return text
        val allowed = allowedScripts(tgt)
        if (text.codePoints().noneMatch { isStray(it, allowed) }) return text
        // A line with not one letter of the target's own script is not a translation - unless it is a name the series
        // knows, which is a bubble that is only a name and is lettered from the glossary. Anything else is the source,
        // and the stray-script sweep after this is what takes it: transliterating a whole sentence of the original into
        // the bubble is the thing this file exists to stop.
        val hasTargetLetter = text.codePoints().anyMatch { Character.isLetter(it) && Character.UnicodeScript.of(it) in allowed }
        if (!hasTargetLetter && glossary.none { (source, _) -> GlossaryMatch.used(source, text) }) return text
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (!isStray(cp, allowed)) {
                out.appendCodePoint(cp)
                i += Character.charCount(cp)
                continue
            }
            // One run of foreign letters: a name, and the particle Korean glues onto it.
            val run = StringBuilder()
            while (i < text.length) {
                val c = text.codePointAt(i)
                if (!isStray(c, allowed)) break
                run.appendCodePoint(c)
                i += Character.charCount(c)
            }
            val name = run.toString()
            val held = glossaryName(name, glossary)
            out.append(
                held ?: when {
                    // A name is short. A longer run is a sentence the model did not translate, and the sweep takes it.
                    // The letters are the target's own - an Arabic bubble gets جينو, not a Latin romanisation of it -
                    // and the particle Korean glues onto the name goes with the grammar, not with the name.
                    Hangul.holds(name) && name.length <= MAX_NAME_CHARS -> {
                        val bare = GlossaryMatch.withoutParticle(name)
                        if (tgt == Lang.AR) Hangul.arabic(bare) else Hangul.romanize(bare)
                    }
                    else -> name
                },
            )
        }
        return out.toString()
    }

    /**
     * The glossary's rendering of a name a line carries, or null when the glossary does not hold it.
     *
     * The comparison is the one the prompt makes ([GlossaryMatch]): a particle glued onto the name (진우는) is part of
     * the match and not of the rendering, because the glossary holds 진우 and the marker after it is grammar the target
     * language does not spell out. The longest term that matches wins, so a full name is not answered by its first half.
     */
    private fun glossaryName(name: String, glossary: Map<String, String>): String? {
        var best: Pair<String, String>? = null
        for ((source, target) in glossary) {
            if (target.isBlank() || !GlossaryMatch.startsWithTerm(source, name)) continue
            if (best == null || GlossaryMatch.key(source).length > GlossaryMatch.key(best.first).length) {
                best = source to target
            }
        }
        return best?.second
    }

    /** More than half the letters are CJK: the model repeated the source instead of translating it. */
    fun isEcho(text: String): Boolean {
        val letters = text.filter { it.isLetter() }
        if (letters.isEmpty()) return false
        return letters.count(TextNorm::isCjk) * 2 > letters.length
    }

    /**
     * A reply that repeats the source before its translation, `예를 들자면: For example.` or `元気 => Fine`, is cut to
     * the translation: lettered as it came, the source script went back onto the page. Only for a non-CJK target,
     * and only when what precedes the separator is the source itself or mostly CJK.
     */
    fun withoutSource(text: String, source: String, tgt: Lang): String {
        if (tgt.isCjk) return text
        val src = oneLine(source)
        if (src.isNotEmpty() && text.startsWith(src)) {
            val rest = text.substring(src.length).trimStart().removePrefix("=>").removePrefix("->").removePrefix("→")
                .trimStart(':', '：', '-', '–', '—', '=', ' ')
            if (rest.any { it.isLetter() } && !isEcho(rest)) return rest.trim()
        }
        val m = SOURCE_PREFIX.find(text) ?: return text
        val head = m.groupValues[1]; val rest = m.groupValues[2].trim()
        return if (isEcho(head) && rest.any { it.isLetter() } && !isEcho(rest)) rest else text
    }

    /**
     * The reply as it may be lettered: a line that repeats the source is cut to its translation, a stray writing system
     * inside it is cleaned, and a line that is still the source, or still holds a script the target cannot use, is
     * dropped to nothing. The caller leaves such a region as drawn rather than lettering the original over it.
     */
    fun tidy(items: List<TranslatedItem>, req: TranslateRequest): List<TranslatedItem> {
        val byI = req.items.associateBy { it.i }
        return items.map { item ->
            // What the engine read itself is the source too, for an engine that reads the crops.
            val source = item.source?.takeIf { it.isNotBlank() } ?: byI[item.i]?.text.orEmpty()
            var text = withoutSource(withoutMarkup(item.text), source, req.tgt)
            // A name the glossary knows goes in as the series writes it, and a Hangul one it does not is transliterated,
            // before the stray-script sweep that would otherwise take the name - and with it the line.
            text = withNamesFrom(text, req.glossary, req.tgt)
            if (hasStrayScript(text, req.tgt)) text = withoutStrayScript(text, req.tgt)
            item.copy(text = if (isUsable(text, req.tgt)) text else "")
        }
    }

    /**
     * A line with the markup a model wraps it in taken out: HTML tags and their escapes, and the emphasis Markdown puts
     * around a word. Drawn, they are lettering in the bubble. Only a pair of emphasis marks goes, so a line holding a
     * lone `*` or `_` keeps it, and a `<` with no tag after it is a character.
     */
    fun withoutMarkup(text: String): String {
        var t = TAG.replace(text, "")
        t = ENTITY.replace(t) { e -> ENTITIES[e.value] ?: e.value }
        for (r in EMPHASIS) t = r.replace(t, "$1")
        return t.trim()
    }

    /** Whether [text] may be lettered into a bubble of [tgt]: not blank, not the source, in the target's own scripts. */
    fun isUsable(text: String, tgt: Lang): Boolean =
        text.isNotBlank() && (tgt.isCjk || !isEcho(text)) && !hasStrayScript(text, tgt)

    private fun oneLine(text: String) = text.replace(Regex("\\s*\\n\\s*"), " ").trim()

    /** Longest run of Hangul a name may be: past this it is a sentence, not a name. */
    private const val MAX_NAME_CHARS = 24

    /** An HTML tag a reply wrapped a line in (`<b>`, `</i>`, `<br/>`): a letter after the `<`, so `a < b` is not one. */
    private val TAG = Regex("</?[a-zA-Z][a-zA-Z0-9]*(\\s[^<>]*)?/?>")
    /** An escape a reply wrote instead of the character (`&amp;`, `&#39;`). */
    private val ENTITY = Regex("&(amp|lt|gt|quot|apos|#39|#x27|nbsp);")
    private val ENTITIES = mapOf(
        "&amp;" to "&", "&lt;" to "<", "&gt;" to ">", "&quot;" to "\"", "&apos;" to "'",
        "&#39;" to "'", "&#x27;" to "'", "&nbsp;" to " ",
    )
    /** Emphasis around a word, as a pair. A lone mark is not markup. */
    private val EMPHASIS = listOf(
        Regex("\\*\\*(.+?)\\*\\*"), Regex("__(.+?)__"), Regex("~~(.+?)~~"), Regex("`([^`]+)`"),
        Regex("\\*([^*\\s][^*]*?)\\*"), Regex("_([^_\\s][^_]*?)_"),
    )

    /** `head: rest`, `head => rest`, `head → rest`: a possible copy of the source before the translation. */
    private val SOURCE_PREFIX = Regex("""^(.+?)\s*(?:=>|->|→|[:：])\s*(.+)$""")
    private val BASE_SCRIPTS = setOf(Character.UnicodeScript.LATIN, Character.UnicodeScript.COMMON, Character.UnicodeScript.INHERITED)
}
