package com.smnexstudio.panelglass.core.model

/**
 * How a glossary term is compared with a page, and with another term.
 *
 * Two names are the same name whatever their case, their punctuation or their spacing: `Jin-Woo`, `Jin Woo` and
 * `jin woo` are one character, and a page that writes him as `Jin-Woo,` is still about him. The comparison used to be
 * the raw characters, so a page that wrote a name in capitals carried none of the glossary that named it, and a series
 * could hold the same character twice under two spellings - two rows, two renderings, and whichever the page matched.
 *
 * A Korean name also arrives with its particle glued on (`진우는`, `진우가`), because that is how Korean writes it: a key
 * that ends in Hangul matches a word that begins with it and goes on with one of the particles Korean glues there.
 */
object GlossaryMatch {
    /** Everything that is not a letter or a digit separates words: `Jin-Woo` and `Jin Woo` are the same two words. */
    private val SEPARATORS = Regex("[^\\p{L}\\p{N}]+")

    /** The form two terms are compared in: lower case, words separated by one space, nothing else. */
    fun key(text: String): String = SEPARATORS.replace(text.lowercase(), " ").trim()

    /** Whether [page] uses the term [source] as a whole word, in any case or spacing, with a particle allowed after it. */
    fun used(source: String, page: String): Boolean {
        val term = key(source)
        if (term.isEmpty()) return false
        val text = key(page)
        if (text.isEmpty()) return false
        var at = text.indexOf(term)
        while (at >= 0) {
            val before = if (at == 0) ' ' else text[at - 1]
            val end = at + term.length
            val after = if (end >= text.length) ' ' else text[end]
            // A name is not part of a longer word, and a Hangul name is followed by its particle with no space. The
            // particle is what tells the two apart: 진우는 is the name, 진우리 is a longer word that starts the same way.
            if (before == ' ' && (after == ' ' || (isHangul(term.last()) && after in PARTICLES))) return true
            at = text.indexOf(term, at + 1)
        }
        return false
    }

    /**
     * The particles Korean writes onto a name with no space: the topic and subject markers, the object marker, and the
     * handful of case particles that follow a person's name in ordinary prose. One of these after a Hangul name is that
     * name, and anything else after it is the name going on into a longer word.
     */
    private val PARTICLES = "은는이가을를에의도만과와로로서께한부까처보마조야여".toSet()

    /** Whether [c] is a Hangul letter: the script a particle is glued onto a name with. */
    fun isHangul(c: Char): Boolean =
        c in '\uAC00'..'\uD7A3' || c in '\u1100'..'\u11FF' || c in '\u3130'..'\u318F'
}
