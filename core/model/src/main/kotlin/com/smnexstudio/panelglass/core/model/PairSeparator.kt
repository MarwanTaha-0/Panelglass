package com.smnexstudio.panelglass.core.model

/**
 * The marker that goes between a page's lines when the pair contract sends them in one call.
 *
 * Which marker a model leaves alone is not something to be argued about: it can drop one, read it as a number, or
 * translate it. So the marker is probed - tried on the entry's first page, kept once its count survives, and used with
 * nothing probed again. A page no candidate survives is asked line by line, so a dropped marker costs that one page and
 * never the run.
 *
 * The ladder is short on purpose, and it is measured rather than guessed: "(##)" first everywhere, because it came back
 * with eleven exact markers and twelve parts in order on both models he uses, on the same twelve-line page. The rest
 * are only offered to the model they were measured on, because each of them failed on the other one:
 *
 * - Riva's dedicated en-ar form: [==] and (#_?), in his order. [==] came back at the start of the reply as well on
 *   Nano Omni (one part too many) and (#_?) lost its parentheses there.
 * - Nano Omni with thinking off: (?/?), and only when that thinking-off was confirmed by the provider's own reply.
 *   Riva turned its question marks into Arabic ones, so nothing matched.
 *
 * A model measured on neither gets "(##)" and nothing else. One live sample is evidence, not a guarantee: a marker that
 * does not survive costs that one page call and is skipped, and the count has to match exactly - a near-miss is not a
 * split, and a marker the model rewrote is not the marker that was sent.
 */
object PairSeparator {
    /** "(##)": the default everywhere. Measured on both models, twelve lines, one page, in order. */
    const val HASH = "(##)"

    /** "[==]": measured on Riva's en-ar form only. */
    const val BRACKET_EQ = "[==]"

    /** "(#_?)": measured on Riva's en-ar form only. */
    const val HASH_Q = "(#_?)"

    /** "(?/?)": measured on Nano Omni with thinking off confirmed, only. */
    const val QUESTION = "(?/?)"

    /** The model ids the extra candidates were measured on. Matched as a substring of the id the server is asked for. */
    const val MEASURED_RIVA = "riva-translate-4b-instruct"
    const val MEASURED_NANO_OMNI = "nemotron-3-nano-omni"

    /**
     * Which ladder a remembered marker was found on.
     *
     * A marker is only used when this version of the ladder found it: the ladder changed, and a marker stored under an
     * older one would otherwise quietly win over the new default for ever. Bumping this makes every entry probe once
     * more, and a marker found now is kept as it was.
     */
    const val VERSION = 3

    /**
     * The candidates to try for [model], in order: "(##)" first, and then only what was measured on that exact model -
     * and, for Nano Omni, only when its thinking-off was confirmed, because that is the mode it was measured in.
     */
    fun candidatesFor(model: String, thinkingOffConfirmed: Boolean): List<String> = when {
        model.contains(MEASURED_NANO_OMNI) -> if (thinkingOffConfirmed) listOf(HASH, QUESTION) else listOf(HASH)
        model.contains(MEASURED_RIVA) -> listOf(HASH, BRACKET_EQ, HASH_Q)
        else -> listOf(HASH)
    }

    /** Whether any line of the page carries [marker] itself: that candidate cannot be used for this page. */
    fun collides(lines: List<String>, marker: String): Boolean = lines.any { it.contains(marker) }

    /** [marker] as it is stored on an entry, with the ladder it was found on. */
    fun encode(marker: String): String = "$VERSION|$marker"

    /** The marker stored on an entry, or null when there is none or an older ladder found it. */
    fun decode(stored: String?): String? {
        if (stored == null) return null
        val cut = stored.indexOf('|')
        if (cut <= 0 || stored.substring(0, cut) != VERSION.toString()) return null
        return stored.substring(cut + 1).takeIf { it.isNotBlank() }
    }

    /** The candidate a probe starts at. */
    val DEFAULT: String = HASH

    /** The number a model puts in front of a line of its own accord: "1. ", "2) ", "3: ". */
    private val NUMBERING = Regex("^\\s*(\\d{1,3})[.):]\\s+")

    /**
     * The segments with a numbering the model added taken off, when it numbered every one of them 1..n in order.
     *
     * The pair contract asks for lines, not for a numbered list, and a model that answers with one is still answering
     * the page: the number is the model's, not the text's, and drawing it on a bubble would be wrong. The prefix is
     * taken off only when the whole reply is numbered in order, because a line that starts with a number of its own -
     * a year, a count - must keep it, and one numbered reply is not enough to start eating those.
     *
     * This rule is inferred, not measured: the reply that came back numbered did not say whether the numbers were the
     * model's or the person's own line numbering, so it only fires when every line is numbered 1..n in order and the
     * count already matches the lines sent.
     */
    fun unnumber(segments: List<String>): List<String> {
        if (segments.size < 2) return segments
        val numbers = segments.map { NUMBERING.find(it)?.groupValues?.get(1)?.toIntOrNull() }
        if (numbers.withIndex().any { (i, n) -> n != i + 1 }) return segments
        return segments.map { it.replaceFirst(NUMBERING, "") }
    }
}
