package com.smnexstudio.panelglass.core.model

/**
 * How a model is asked to translate. Four shapes, because "follow my JSON schema" is a request only a chat model can
 * answer: a translation engine has its own format, and a small one cannot hold a schema at all.
 *
 * The table decides the first guess from the model id. A model the table does not know starts on [NORMAL], and the guard
 * moves it on once - one attempt per contract, once per entry - when its answer comes back without translating. What the
 * table cannot do is infer a fixed language pair or a model that only translates into one language: there the guard
 * catches it and the entry says what came back instead of drawing it.
 */
enum class TranslationContract {
    /** Our JSON contract: a system prompt, a JSON array in, a JSON object out. Every chat model. */
    NORMAL,

    /** A dedicated engine: the language pair as the system message, the raw text as the user turn, plain text back. */
    NMT_PAIR,

    /** One text per line, numbered; the reply must carry the same number of lines, matched in order. */
    NUMBERED_LINES,

    /** "Translate to Arabic:" and the text, one text per call: a model that follows instructions but drops JSON. */
    PLAIN_INSTRUCTION,
    ;

    companion object {
        /** The families known to be engines rather than chat models, matched against the model id. */
        private val PAIR_FAMILIES = listOf(
            "riva-translate", "nllb", "m2m100", "mbart", "opus-mt", "helsinki-opus", "seamless-m4t",
            "madlad400", "indictrans",
        )

        /** The contract a model id is known to take, or null when the table does not know it. */
        fun known(modelId: String): TranslationContract? {
            val id = modelId.trim().lowercase()
            if (id.isEmpty()) return null
            return if (PAIR_FAMILIES.any { id.contains(it) }) NMT_PAIR else null
        }

        /** What an entry starts on: the table's answer, or [NORMAL]. */
        fun startingFor(modelId: String): TranslationContract = known(modelId) ?: NORMAL

        /** Reads a stored name back, defaulting to [NORMAL] rather than throwing on an older value. */
        fun named(name: String?): TranslationContract =
            entries.firstOrNull { it.name == name } ?: NORMAL

        /** The next contract to try when this one was refused by the guard, or null when there is nothing left. */
        fun nextAfter(contract: TranslationContract): TranslationContract? = when (contract) {
            NORMAL -> NUMBERED_LINES
            NUMBERED_LINES -> PLAIN_INSTRUCTION
            PLAIN_INSTRUCTION -> NMT_PAIR
            NMT_PAIR -> null
        }
    }
}

/**
 * Whether a reply is a translation at all, judged on what came back rather than on the request being accepted.
 *
 * Two refusals, and they are the two a reader would see: an answer identical to its source is not a translation, and an
 * answer with none of the target's own script (when the target has one) is not in the target language. A target written
 * in Latin letters - English, Spanish, Indonesian - has no script of its own to check, so only the first applies.
 */
object TranslationGuard {
    /** The characters a target language is written in, or null when it is written in Latin letters like the source. */
    private fun scriptOf(tgt: Lang): IntRange? = when (tgt) {
        Lang.AR -> 0x0600..0x06FF
        Lang.JA -> 0x3040..0x30FF
        Lang.KO -> 0xAC00..0xD7AF
        Lang.ZH, Lang.ZH_TW -> 0x4E00..0x9FFF
        Lang.RU -> 0x0400..0x04FF
        Lang.TH -> 0x0E00..0x0E7F
        Lang.HI -> 0x0900..0x097F
        else -> null
    }

    /** Why [answer] is not a translation of [source], or null when it is usable. */
    fun refusal(answer: String, source: String, tgt: Lang): String? {
        val a = answer.trim()
        val s = source.trim()
        if (a.isEmpty()) return "the model answered nothing"
        if (s.isNotEmpty() && a.equals(s, ignoreCase = true)) return "the model sent the line back untranslated"
        val script = scriptOf(tgt) ?: return null
        // A line with no letters at all - a number, a dash - carries no script to check, and refusing it would be wrong.
        if (a.none { it.isLetter() }) return null
        if (a.none { it.code in script }) return "the model answered in the wrong script for ${tgt.displayName}"
        return null
    }
}
