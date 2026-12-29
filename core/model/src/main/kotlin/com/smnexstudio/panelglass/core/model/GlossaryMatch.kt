package com.smnexstudio.panelglass.core.model

/**
 * How a glossary term is compared with a page, and with another term.
 *
 * Two names are the same name whatever their case, their punctuation or their spacing: `Jin-Woo`, `Jin Woo` and
 * `jin woo` are one character, and a page that writes him as `Jin-Woo,` is still about him. The comparison used to be
 * the raw characters, so a page that wrote a name in capitals carried none of the glossary that named it, and a series
 * could hold the same character twice under two spellings - two rows, two renderings, and whichever the page matched.
 *
 * Japanese is the exception: it is written without spaces and glues its particles onto a name (`ミナと先輩`), so a term
 * of Chinese characters or kana is looked for inside the text. Every other script matches as a whole token - and Korean,
 * which puts spaces between its words but writes the particle onto the name, matches a token that is the term or the term
 * with one of its particles glued on: `진우는` is `진우` said as the topic of the sentence.
 */
object GlossaryMatch {
    /** Everything that is not a letter or a digit separates words: `Jin-Woo` and `Jin Woo` are the same two words. */
    private val SEPARATORS = Regex("[^\\p{L}\\p{N}]+")

    /** The form two terms are compared in: lower case, words separated by one space, nothing else. */
    fun key(text: String): String = SEPARATORS.replace(text.lowercase(), " ").trim()

    /**
     * Whether [page] uses the term [source]: anywhere in the text for a term of Chinese characters or kana, and as a
     * whole token - in any case or spacing - for every other script.
     */
    fun used(source: String, page: String): Boolean = count(source, page) > 0

    /**
     * How many times [page] says the term [source], by the rule [used] describes: every occurrence for a term of Chinese
     * characters or kana, and every whole-word occurrence - with a Korean particle allowed after it - for every other
     * script.
     *
     * This is the count the automatic glossary is built on. The model's own count used to be believed, and a model that
     * overstates fills a glossary with words the series said twice; the lines are what can be counted.
     */
    fun count(source: String, page: String): Int {
        val term = key(source)
        if (term.isEmpty()) return 0
        val text = key(page)
        if (text.isEmpty()) return 0
        if (term.any { isJapanese(it) }) return occurrences(text, term)
        val korean = term.any { isHangul(it) }
        var total = 0
        var at = text.indexOf(term)
        while (at >= 0) {
            val before = if (at == 0) ' ' else text[at - 1]
            val end = at + term.length
            val after = if (end >= text.length) ' ' else text[end]
            // A name is not part of a longer word - `Mina` is not `Minato`, `진우` is not `김진우` - and Korean glues its
            // particle onto the name, so a Hangul term followed by one of them is still that term.
            if (before == ' ' && (after == ' ' || (korean && after in PARTICLES))) total++
            at = text.indexOf(term, at + 1)
        }
        return total
    }

    /** Non-overlapping occurrences of [term] in [text], which is already normalised. */
    private fun occurrences(text: String, term: String): Int {
        var total = 0
        var at = text.indexOf(term)
        while (at >= 0) {
            total++
            at = text.indexOf(term, at + term.length)
        }
        return total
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
    fun isJapanese(c: Char): Boolean =
        c in '\u4E00'..'\u9FFF' || c in '\u3400'..'\u4DBF' || isKana(c)

    /** Whether [c] is a hiragana or a katakana. */
    fun isKana(c: Char): Boolean = c in '\u3040'..'\u309F' || c in '\u30A0'..'\u30FF'

    /** Whether [c] is a Hangul letter: the script a particle is glued onto a name with. */
    fun isHangul(c: Char): Boolean =
        c in '\uAC00'..'\uD7A3' || c in '\u1100'..'\u11FF' || c in '\u3130'..'\u318F'
}
