package com.smnexstudio.panelglass.core.engine

/**
 * A Hangul word as Latin letters.
 *
 * A model translating into Arabic sometimes leaves a Korean name in Hangul inside the Arabic line. The bubble cannot
 * letter it - the Arabic font has no glyph for it, and the reader reads Arabic - so the line was refused and the region
 * was left as it was drawn. The glossary answers for the names it holds ([TextCheck.withNamesFrom]); this answers for
 * the ones it does not: the syllable tables of Revised Romanization, which is what a Korean name is written as when it
 * is written in Latin at all.
 *
 * Syllable by syllable, with no sound changes across a syllable boundary: `진우` is `jinu`, not the `jinu` a Korean
 * speaker would run together. A name is being made readable, not pronounced.
 */
object Hangul {
    /** The nineteen initials, in the order the syllable block numbers them. */
    private val INITIALS = listOf(
        "g", "kk", "n", "d", "tt", "r", "m", "b", "pp", "s", "ss", "", "j", "jj", "ch", "k", "t", "p", "h",
    )

    /** The twenty-one vowels. */
    private val MEDIALS = listOf(
        "a", "ae", "ya", "yae", "eo", "e", "yeo", "ye", "o", "wa", "wae", "oe", "yo",
        "u", "wo", "we", "wi", "yu", "eu", "ui", "i",
    )

    /** The twenty-eight finals, the last of which is no final at all. */
    private val FINALS = listOf(
        "", "k", "k", "ks", "n", "nj", "nh", "t", "l", "lk", "lm", "lb", "ls", "lt", "lp", "lh",
        "m", "p", "ps", "t", "t", "ng", "t", "t", "k", "t", "p", "h",
    )

    /** The same nineteen initials, in the letters Arabic writes those sounds with. Silent ㅇ is no letter at all. */
    private val ARABIC_INITIALS = listOf(
        "ك", "كّ", "ن", "د", "تّ", "ر", "م", "ب", "بّ", "س", "سّ", "", "ج", "جّ", "تش", "ك", "ت", "ف", "ه",
    )

    /** The same twenty-one vowels, as the long vowel Arabic writes them with. */
    private val ARABIC_MEDIALS = listOf(
        "ا", "ي", "يا", "يي", "و", "ي", "يو", "يي", "و", "وا", "وي", "وي", "يو",
        "و", "وو", "وي", "وي", "يو", "و", "وي", "ي",
    )

    /** The same twenty-eight finals. Arabic has no final consonant cluster, so a doubled one is written as it sounds. */
    private val ARABIC_FINALS = listOf(
        "", "ك", "ك", "كس", "ن", "نج", "نه", "ت", "ل", "لك", "لم", "لب", "لس", "لت", "لب", "له",
        "م", "ب", "بس", "ت", "ت", "نغ", "ت", "ت", "ك", "ت", "ب", "ه",
    )

    /** The first syllable of the precomposed block, and the number of syllables in it. */
    private const val FIRST = 0xAC00
    private const val COUNT = 11172

    /** Whether every character is a precomposed Hangul syllable, which is the only Hangul this can read. */
    fun holds(text: String): Boolean = text.isNotEmpty() && text.all { it in '\uAC00'..'\uD7A3' }

    /**
     * The Arabic letters a Hangul name is written with, for a translation into Arabic.
     *
     * A Latin romanisation inside an Arabic bubble is not a name the reader can read as a name: the line is Arabic, and
     * the reader's own script is what a name in it looks like. The letters are the ones Arabic uses for these sounds -
     * 진우 is جينو - and the vowels are long vowels, which is how a foreign name is written in Arabic.
     */
    fun arabic(text: String): String = buildString(text.length * 2) {
        for (c in text) {
            val index = c.code - FIRST
            if (index < 0 || index >= COUNT) {
                append(c)
                continue
            }
            append(ARABIC_INITIALS[index / 588])
            append(ARABIC_MEDIALS[(index % 588) / 28])
            append(ARABIC_FINALS[index % 28])
        }
    }

    /** [text] in Latin letters; anything that is not a Hangul syllable is left as it is. */
    fun romanize(text: String): String = buildString(text.length * 2) {
        for (c in text) {
            val index = c.code - FIRST
            if (index < 0 || index >= COUNT) {
                append(c)
                continue
            }
            append(INITIALS[index / 588])
            append(MEDIALS[(index % 588) / 28])
            append(FINALS[index % 28])
        }
    }
}
