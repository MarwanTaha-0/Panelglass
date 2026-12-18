package com.smnexstudio.panelglass.core.model

/**
 * The marker that goes between a page's lines when the pair contract sends them in one call.
 *
 * A model may read punctuation as punctuation: it can drop a marker, turn it into a number or translate it, and which
 * of those it does is not something to be argued about. So the marker is probed instead: the candidates are tried in
 * order on the first page an entry translates, and the first one that comes back with its count intact is remembered on
 * the entry and used from then on, with nothing probed again. A page no candidate survives is asked line by line, so a
 * dropped marker costs that one page and never the run.
 *
 * The order is by what the live endpoint has actually done, not by what looks safe:
 *
 * - the single U+27E6 is the default, because it is what was measured: a twelve-line page joined with it came back as
 *   twelve lines in order, one call, 124 prompt tokens and 112 completion tokens. An ordinary page costs one request;
 * - the hash pair "(##)" and the bracket pair ⟦⟧ are measured too and sit behind it, in that order, and the pipe
 *   triple last - the first marker measured to survive, and the one a model is likeliest to read as punctuation;
 * - every candidate in the ladder has been measured, and nothing else goes in it: a rare symbol is a symbol a model
 *   ignores (U+241F, the unit separator, came back with no separators at all from six lines joined with it), and a
 *   literal with English in it is a literal a model may translate ("<<<SEP>>>"). Both were tried and are out.
 */
object PairSeparator {
    /**
     * "(##)": the default. Measured on both models he uses - Riva's dedicated en-ar form and Nano Omni with thinking
     * off - on the same twelve-line page: eleven exact markers, twelve parts, in his order, both times.
     */
    const val HASH = "(##)"

    /** "[==]": measured on Riva only. On Nano Omni it also came back at the start of the reply, so the count was one
     *  too many and the page was not split on it. */
    const val BRACKET_EQ = "[==]"

    /** "(?/?)": measured on Nano Omni only. Riva turned the question marks into Arabic ones, so nothing matched. */
    const val QUESTION = "(?/?)"

    /** "(#_?)": measured on Riva only. Nano Omni dropped the parentheses. */
    const val HASH_Q = "(#_?)"

    /** U+27E6 on its own: measured on Riva, dropped by Nano Omni. */
    const val SINGLE = "\u27E6"

    /** U+27E6 and U+27E7, the white square brackets, written together: measured, and behind the hash pair. */
    const val PAIR = "\u27E6\u27E7"

    /** The pipe triple: the first marker measured to survive, kept last because a model may read it as punctuation. */
    const val PIPES = " ||| "

    /**
     * The candidates, in the order they are tried: the four he asked for in the order he gave them - each measured on
     * the same twelve-line page, and each failing on at least one of the two models except (##) - and then the three
     * the app had before.
     *
     * A candidate a model does not survive costs that one page call and is skipped: the count has to match exactly and
     * a near-miss is not a split. That is what makes it safe to keep a candidate only one model was measured on - it
     * cannot corrupt a page, and the entry stops at the first one that works.
     */
    val CANDIDATES: List<String> = listOf(HASH, BRACKET_EQ, QUESTION, HASH_Q, SINGLE, PAIR, PIPES)

    /**
     * Which ladder a remembered marker was found on.
     *
     * A marker is only used when this version of the ladder found it: the default changed, and a marker stored under the
     * old one would otherwise quietly win over the new default for ever. Bumping this makes every entry probe once more,
     * and a marker found now is kept as it was.
     */
    const val VERSION = 2

    /** [marker] as it is stored on an entry, with the ladder it was found on. */
    fun encode(marker: String): String = "$VERSION|$marker"

    /** The marker stored on an entry, or null when there is none or an older ladder found it. */
    fun decode(stored: String?): String? {
        if (stored == null) return null
        val cut = stored.indexOf('|')
        if (cut <= 0 || stored.substring(0, cut) != VERSION.toString()) return null
        return stored.substring(cut + 1).takeIf { it in CANDIDATES }
    }

    /** The candidate a probe starts at: the one measured on both models. */
    val DEFAULT: String get() = CANDIDATES.first()

    /**
     * Every character any candidate is made of. They are taken out of a line of the page before the lines are joined,
     * so a line cannot forge a marker and the only one in the request is the separator itself.
     *
     * Taken out, not swapped for a lookalike: a lookalike is one more character that could turn out to be part of a
     * candidate later, and a marker-proof copy of a line that no longer says what it said is no use anyway. Whitespace
     * stays: the space in the pipe candidate is not a character a line can use to forge it, because the pipes
     * themselves are gone from every line before the lines are joined.
     */
    private val MARKS: Set<Char> = CANDIDATES.flatMap { it.toList() }.filterNot { it.isWhitespace() }.toSet()

    /** [text] with every character a candidate is made of taken out: the separator is the only one in the request. */
    fun clean(text: String): String = text.filter { it !in MARKS }

    /** The number a model puts in front of a line of its own accord: "1. ", "2) ", "3: ". */
    private val NUMBERING = Regex("^\\s*(\\d{1,3})[.):]\\s+")

    /**
     * The segments with a numbering the model added taken off, when it numbered every one of them 1..n in order.
     *
     * The pair contract asks for lines, not for a numbered list, and a model that answers with one is still answering
     * the page: the number is the model's, not the text's, and drawing it on a bubble would be wrong. The prefix is
     * taken off only when the whole reply is numbered in order, because a line that starts with a number of its own -
     * a year, a count - must keep it, and one numbered reply is not enough to start eating those.
     */
    fun unnumber(segments: List<String>): List<String> {
        if (segments.size < 2) return segments
        val numbers = segments.map { NUMBERING.find(it)?.groupValues?.get(1)?.toIntOrNull() }
        if (numbers.withIndex().any { (i, n) -> n != i + 1 }) return segments
        return segments.map { it.replaceFirst(NUMBERING, "") }
    }
}
