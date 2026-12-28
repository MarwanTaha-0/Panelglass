package com.smnexstudio.panelglass.core.model

/**
 * How a model is asked to translate. Five shapes, because "follow my JSON schema" is a request only a chat model can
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

    /**
     * PreferredAI's PLaMo Translate models: one user turn holding the page's lines separated by newlines, and the target
     * language in the request's own `chat_template_kwargs` rather than in a system message.
     *
     * These models are translation engines wearing a chat endpoint: they refuse any system message (HTTP 400, "Provide
     * source/translation pairs followed by one user message") and refuse a request without `target_lang`, so not one of
     * the four shapes above can reach them. The lines come back one per line in the order they were sent, which is why
     * this shape is one request per page and needs no separator of its own.
     */
    PLAMO_TRANSLATE,
    ;

    companion object {
        /** The families known to be engines rather than chat models, matched against the model id. */
        private val PAIR_FAMILIES = listOf(
            "riva-translate", "nllb", "m2m100", "mbart", "opus-mt", "helsinki-opus", "seamless-m4t",
            "madlad400", "indictrans",
        )

        /**
         * Whether this model id is one of PreferredAI's PLaMo Translate models.
         *
         * Both halves are needed: `plamo-3.0-translate` and `plamo-3.0-translate-trial` are translation engines, while
         * the rest of the PLaMo family are ordinary chat models that would answer the JSON contract like any other.
         */
        fun plamoTranslate(modelId: String): Boolean {
            val id = modelId.trim().lowercase()
            return id.contains("plamo") && id.contains("translate")
        }

        /**
         * The code a PLaMo Translate model names a language by: the plain ISO 639-1 one the template takes.
         *
         * `ar` and not `ar-EG`, `zh` and not `zh-TW`: the template maps a region-qualified code to nothing it knows, and
         * answers HTTP 400 for a request that carries one.
         */
        fun plamoCode(lang: Lang): String = lang.code.substringBefore('-').lowercase()

        /** The contract a model id is known to take, or null when the table does not know it. */
        fun known(modelId: String): TranslationContract? {
            val id = modelId.trim().lowercase()
            if (id.isEmpty()) return null
            return when {
                plamoTranslate(id) -> PLAMO_TRANSLATE
                PAIR_FAMILIES.any { id.contains(it) } -> NMT_PAIR
                else -> null
            }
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
            // PLaMo's shape is the only one its models accept: another shape is a guaranteed refusal that would spend
            // the key to learn nothing, so the ladder ends rather than guessing at a chat format for an engine.
            NMT_PAIR -> null
            PLAMO_TRANSLATE -> null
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

    /**
     * One word, as a bubble of a manga page carries one: a shout, an effect, a single name.
     *
     * Spaces alone will not do it: Japanese and Chinese write without spaces between words, so `こんにちは、元気ですか`
     * carries none and would be called one word, and every page of a Japanese or Korean chapter would read as a page of
     * single words. What is measured is the word with the marks around it taken off - punctuation and symbols at either
     * end, which `GOAL!` and `huh...?` carry - and then two things inside it: a space, or a sentence's own separator
     * (`,` `.` `!` `?` `;` `:` and their full-width and CJK forms), make it a line rather than a word. A hyphen is not a
     * separator (`Spider-Man` is a name), an apostrophe is not one (`don't`), and a decimal point is left as one word's
     * (`3.5` is not a word, which is the one place this reads a number as a line).
     *
     * A page of these is a page of shouts and sound effects, and a model that will not translate one is not a model that
     * failed the page: the pipeline leaves such a bubble as the page drew it. A refusal says something about the shape
     * only when a real line was asked for, so the engines' page-level refusal does not apply to a page of these.
     */
    fun singleToken(text: String): Boolean {
        var start = 0
        var end = text.length
        while (start < end && edgeMark(text[start])) start++
        while (end > start && edgeMark(text[end - 1])) end--
        if (start >= end) return false
        for (i in start until end) {
            val c = text[i]
            if (c.isWhitespace() || c in SENTENCE_SEPARATORS) return false
        }
        return true
    }

    /**
     * A mark a word carries without becoming a line: the punctuation and symbols at either end of it.
     *
     * Classified by Unicode's own categories rather than listed, so the quotes, brackets, dashes and emoji a page puts
     * around a shout are all of them, in every script.
     */
    private fun edgeMark(c: Char): Boolean = c.isWhitespace() || when (Character.getType(c).toByte()) {
        Character.DASH_PUNCTUATION, Character.START_PUNCTUATION, Character.END_PUNCTUATION,
        Character.CONNECTOR_PUNCTUATION, Character.OTHER_PUNCTUATION,
        Character.INITIAL_QUOTE_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION,
        Character.MATH_SYMBOL, Character.CURRENCY_SYMBOL, Character.MODIFIER_SYMBOL, Character.OTHER_SYMBOL,
        -> true
        else -> false
    }

    /**
     * What ends a sentence inside a line: the ASCII marks, and the full-width and CJK ones a manga page writes them in.
     *
     * `…` and `・` are here as well: a page that writes two words around one of them is writing a line, not a word.
     */
    private const val SENTENCE_SEPARATORS = ",.!?;:،；：。，！？…・、"
}
