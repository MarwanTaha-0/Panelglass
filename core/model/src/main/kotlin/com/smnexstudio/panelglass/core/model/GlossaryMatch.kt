package com.smnexstudio.panelglass.core.model

/**
 * How a glossary term is compared with a page, and with another term.
 *
 * Two names are the same name whatever their case, their punctuation or their spacing: `Jin-Woo`, `Jin Woo` and
 * `jin woo` are one character, and a page that writes him as `Jin-Woo,` is still about him. The comparison used to be
 * the raw characters, so a page that wrote a name in capitals carried none of the glossary that named it, and a series
 * could hold the same character twice under two spellings - two rows, two renderings, and whichever the page matched.
 *
 * A name written in Chinese characters or kana has no spaces around it to match on, and Japanese glues its particles on
 * the same way (`ミナと先輩`): a term of those scripts is looked for inside the text, which is what the comparison did
 * before this and what those languages need. A term of any other script is a word, and is matched as one.
 */
object GlossaryMatch {
    /** Everything that is not a letter or a digit separates words: `Jin-Woo` and `Jin Woo` are the same two words. */
    private val SEPARATORS = Regex("[^\\p{L}\\p{N}]+")

    /** The form two terms are compared in: lower case, words separated by one space, nothing else. */
    fun key(text: String): String = SEPARATORS.replace(text.lowercase(), " ").trim()

    /**
     * Whether [page] uses the term [source]: anywhere in the text for a term of Chinese characters or kana, and as a
     * whole word - in any case or spacing - for every other script.
     */
    fun used(source: String, page: String): Boolean {
        val term = key(source)
        if (term.isEmpty()) return false
        val text = key(page)
        if (text.isEmpty()) return false
        if (term.any { isCjk(it) }) return text.contains(term)
        var at = text.indexOf(term)
        while (at >= 0) {
            val before = if (at == 0) ' ' else text[at - 1]
            val end = at + term.length
            val after = if (end >= text.length) ' ' else text[end]
            // A name is not part of a longer word: `Mina` is not `Minato`, and `진우` is not `김진우`.
            if (before == ' ' && after == ' ') return true
            at = text.indexOf(term, at + 1)
        }
        return false
    }

    /**
     * Whether [text] is the term itself, or the term with one of the particles it is written with glued on: `진우는` and
     * `ミナと` are those terms, while `진우리` is a longer word that only starts the same way.
     *
     * The strict form of [used], for the one place a match is written into a line ([TextCheck.withNamesFrom]): there the
     * term replaces what it matched, so a longer word must not be answered with a name it merely begins with.
     */
    fun startsWithTerm(source: String, text: String): Boolean {
        val term = key(source)
        val whole = key(text)
        if (term.isEmpty() || whole.isEmpty()) return false
        if (whole == term) return true
        if (!whole.startsWith(term)) return false
        val rest = whole.substring(term.length).trim()
        if (rest.isEmpty() || rest.length > 3) return false
        return when {
            rest.all { isHangul(it) } -> rest.first() in PARTICLES
            rest.all { isKana(it) } -> rest.first() in KANA_PARTICLES
            else -> false
        }
    }

    /**
     * The particles Korean writes onto a name with no space: the topic and subject markers, the object marker, and the
     * handful of case particles that follow a person's name in ordinary prose. One of these after a Hangul name is that
     * name, and anything else after it is the name going on into a longer word.
     */
    private val PARTICLES = "은는이가을를에의도만과와로로서께한부까처보마조야여".toSet()

    /** The particles Japanese glues onto a name: ミナは, ミナと, ミナの. */
    private val KANA_PARTICLES = "はがをにでとものへやかねよなだわぞぜさ".toSet()

    /** Whether [c] is a Chinese character, a hiragana or a katakana: the scripts written without spaces. */
    fun isCjk(c: Char): Boolean =
        c in '\u4E00'..'\u9FFF' || c in '\u3400'..'\u4DBF' || isKana(c) || isHangul(c)

    /** Whether [c] is a hiragana or a katakana. */
    fun isKana(c: Char): Boolean = c in '\u3040'..'\u309F' || c in '\u30A0'..'\u30FF'

    /** Whether [c] is a Hangul letter: the script a particle is glued onto a name with. */
    fun isHangul(c: Char): Boolean =
        c in '\uAC00'..'\uD7A3' || c in '\u1100'..'\u11FF' || c in '\u3130'..'\u318F'
}
