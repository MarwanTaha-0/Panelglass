package com.smnexstudio.panelglass.core.model

/**
 * What the automatic glossary refuses to store, whatever the engine sends back.
 *
 * Two guards that complement each other. [GlossaryStopwords] is a published list of function words, and it can only
 * cover the languages somebody published one for. The rule below needs no list and works on any language: a term of one
 * word that the series says in a large share of its lines is a word the series uses everywhere, which is what a
 * function word looks like from the inside.
 *
 * Neither guard can touch an entry he wrote: [AutoGlossary.plan] runs them over what the engine found, before a row is
 * made, and his own rows never come from there.
 */
internal object GlossaryFilter {
    /** Shortest single word a term may be. Two letters is "is", "he", "في", "من" - a function word, not a name. */
    const val MIN_TOKEN_CHARS = 3

    /**
     * The share of a build's lines a single word may appear in before it is read as a word the series uses everywhere.
     *
     * A character's name is said when the character is on the page; a function word is in the sentence whether or not
     * anybody is. One line in five is well above any name's reach across a whole series and well below what "the" or
     * "في" reach in dialogue, so it separates the two without needing a list.
     */
    const val COMMON_SHARE = 0.20

    /**
     * How often a word has to appear before the share rule may reject it at all.
     *
     * The share alone would judge a first chapter by twenty lines: three of twenty is 15%, and a name said three times
     * in a short chapter is a name, not a function word. Below this count the list is the only guard, which is right:
     * a word said a handful of times has not shown that the series uses it everywhere.
     */
    const val COMMON_COUNT = 8

    /**
     * Whether one term the engine found is refused before it can become a row.
     *
     * [linesRead] is how many lines this build read - the same lines the count came from - and zero means the caller has
     * no such number, which turns the share rule off rather than guessing a denominator.
     */
    fun rejects(source: String, count: Int, linesRead: Int): Boolean {
        val text = source.trim()
        if (text.isEmpty()) return true
        // A term with no letter in it at all is punctuation, a number or a symbol: nothing a name could be.
        if (text.none { it.isLetter() }) return true
        val tokens = text.split(' ', '\t', '\n').filter { it.isNotBlank() }
        // An article in front of a word does not make it a name: "The Crow" is judged as "Crow". Written the other way
        // round, a phrase was never a function word at all, and "The" plus anything walked through every guard.
        val bare = tokens.dropWhile { it.lowercase() in ARTICLES || it in ARTICLES }.ifEmpty { tokens }
        // A phrase is never a function word: the guards below are about one word standing on its own.
        if (bare.size != 1) return false
        val word = bare.single()
        // A two-kana or two-han name is a name; a two-letter Latin or Arabic word is "is", "he", "في", "من".
        if (word.length < MIN_TOKEN_CHARS && word.none { it.isCjk() }) return true
        if (word.lowercase() in GlossaryStopwords.words) return true
        if (linesRead > 0 && count >= COMMON_COUNT && count.toDouble() / linesRead > COMMON_SHARE) return true
        return false
    }

    /**
     * Whether [text] is written in [lang]'s own script: most of its letters are.
     *
     * A rendering the app files as a translation has to be in the language it was translated into. A term whose
     * rendering is the original string again, or a row of Latin letters in an Arabic series, is not a translation of
     * anything: it teaches the model nothing, and it takes a line of every prompt the series makes.
     */
    fun inScript(text: String, lang: Lang): Boolean {
        // Counted over the letters, and most of them have to be in the script: one letter was enough before, so a
        // rendering that is mostly Latin with a single Arabic character in it passed as an Arabic one - and a rendering
        // in the wrong script is not a translation of this series at all.
        val letters = text.filter { it.isLetter() }
        if (letters.isEmpty()) return false
        return letters.count { letter -> inScript(letter, lang) } * 2 > letters.length
    }

    private fun inScript(letter: Char, lang: Lang): Boolean =
        when (lang) {
            Lang.AR -> letter in '\u0600'..'\u06FF' || letter in '\u0750'..'\u077F' ||
                letter in '\uFB50'..'\uFDFF' || letter in '\uFE70'..'\uFEFF'
            Lang.RU -> letter in '\u0400'..'\u04FF'
            Lang.HI -> letter in '\u0900'..'\u097F'
            Lang.TH -> letter in '\u0E00'..'\u0E7F'
            Lang.JA -> letter in '\u3040'..'\u30FF' || letter in '\u4E00'..'\u9FFF'
            Lang.KO -> letter in '\uAC00'..'\uD7AF' || letter in '\u1100'..'\u11FF'
            Lang.ZH, Lang.ZH_TW -> letter in '\u4E00'..'\u9FFF'
            // The Latin-script targets, accents included.
            else -> letter in 'a'..'z' || letter in 'A'..'Z' || letter in '\u00C0'..'\u024F'
        }

    /**
     * The articles a word may be written with, for the judgement below: English's "the" and Arabic's "ال".
     *
     * They are dropped to judge a source phrase, never to name a term - [AutoGlossary.key] takes off the English one
     * only, because «ال» is the first two letters of a name as often as it is an article.
     */
    private val ARTICLES = setOf("the", "ال")

    /** Whether a character is written in Chinese, Japanese or Korean, where two characters are an ordinary name. */
    private fun Char.isCjk(): Boolean = code in 0x3040..0x30FF || code in 0x3400..0x4DBF ||
        code in 0x4E00..0x9FFF || code in 0xF900..0xFAFF || code in 0xAC00..0xD7AF
}
