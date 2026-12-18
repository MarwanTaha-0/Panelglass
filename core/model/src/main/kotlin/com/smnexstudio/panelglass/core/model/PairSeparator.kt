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
    /** U+27E6 on its own: the default, because it is what was measured - twelve lines out for twelve lines in, one call. */
    const val SINGLE = "\u27E6"

    /** "(##)": measured, and behind the single bracket. No letter and no digit, so there is nothing in it to translate. */
    const val HASH = "(##)"

    /** U+27E6 and U+27E7, the white square brackets, written together: measured, and behind the hash pair. */
    const val PAIR = "\u27E6\u27E7"

    /** The pipe triple: the first marker measured to survive, kept last because a model may read it as punctuation. */
    const val PIPES = " ||| "

    /** The candidates, in the order they are tried. */
    val CANDIDATES: List<String> = listOf(SINGLE, HASH, PAIR, PIPES)

    /** The candidate a probe starts at: the one measured to survive. */
    val DEFAULT: String get() = CANDIDATES.first()

    /**
     * Every character a candidate is made of, and the lookalike that replaces it in a line. A line of the page must not
     * be able to forge a separator, so none of these characters ever reaches the model inside a line. The lookalike is
     * chosen to read the way the line read - a bracket stays a bracket, a hash becomes a number sign - because the line
     * is going to be translated and drawn, and a marker-proof copy of it is no use if it no longer says what it said.
     */
    private val MARKS: Map<Char, Char> = mapOf(
        '|' to '/',
        '\u241F' to '\u00B7',
        '\u27E6' to '[',
        '\u27E7' to ']',
        '(' to '[',
        ')' to ']',
        '#' to '\u2116',
    )

    /** [text] with every character a candidate is made of replaced by one that is not: the sentinel is the only one there. */
    fun clean(text: String): String = buildString(text.length) {
        for (ch in text) append(MARKS[ch] ?: ch)
    }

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
