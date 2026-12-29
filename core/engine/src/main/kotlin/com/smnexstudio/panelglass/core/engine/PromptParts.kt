package com.smnexstudio.panelglass.core.engine

import com.smnexstudio.panelglass.core.model.ContextPair
import com.smnexstudio.panelglass.core.model.GlossaryMatch
import com.smnexstudio.panelglass.core.model.Settings

/**
 * The pieces every prompt renders the same way: glossary terms and the chapter's preceding lines as `source => target`.
 * Each prompt keeps its own headings and layout (the on-device one is compact); only the renderings live here, so a
 * change to how a term or a line is shown reaches the cloud and the on-device prompts alike.
 */
object PromptParts {
    /**
     * Most terms one prompt carries. A series can hold hundreds, and every one of them was written into every call, on
     * every page: past this the list costs more of the call than it earns.
     */
    const val MAX_TERMS = 80

    /** `- term => rendering` per glossary entry, one per line. */
    fun glossaryList(glossary: Map<String, String>, texts: List<String> = emptyList()): String =
        glossaryTerms(glossary, texts).joinToString("") { "- " + pair(it.first, it.second) + "\n" }

    /** `term => rendering; …` on one line. */
    fun glossaryInline(glossary: Map<String, String>, texts: List<String> = emptyList()): String =
        glossaryTerms(glossary, texts).joinToString("; ") { pair(it.first, it.second) }

    /**
     * The terms themselves, in the order they were stored: the ones [texts] uses, capped at [MAX_TERMS].
     *
     * A prompt that shows them as text uses [glossaryList]; a route that takes them as data (PLaMo's `glossary` in
     * `chat_template_kwargs`) takes them here, so both carry the same page-filtered set.
     */
    fun glossaryTerms(glossary: Map<String, String>, texts: List<String> = emptyList()): List<Pair<String, String>> =
        terms(glossary, texts).map { it.key to it.value }

    /**
     * The blocks a prose prompt carries beyond its own instruction: the lines just before the page, the terms this call
     * uses, and the reader's notes. A block with nothing in it is left out whole, heading included.
     *
     * A shape that answers line for line takes them in its system line, so the user turn it counts stays exactly the
     * lines it asked about.
     */
    fun blocks(
        prior: List<ContextPair>,
        glossary: Map<String, String>,
        texts: List<String>,
        notes: String,
        lines: Int = Settings.CONTEXT_LINES_DEFAULT,
    ): String =
        buildString {
            if (prior.isNotEmpty() && lines > 0) {
                append("Lines just before this page, for continuity only - do not translate them or repeat them:\n")
                append(context(prior, lines))
            }
            val terms = glossaryList(glossary, texts)
            if (terms.isNotBlank()) append("Glossary (always use these renderings):\n").append(terms)
            if (notes.isNotBlank()) {
                append("Notes from the reader about this series (follow them; use the characters' pronouns and genders where the source leaves the subject out):\n")
                append(notes.trim()).append('\n')
            }
        }

    /**
     * The terms a prompt carries: only the ones whose source text occurs in [texts], the page this call is about.
     *
     * A glossary used to ride whole on every call until it passed [MAX_TERMS]. A series' glossary is mostly names and
     * places, and one page uses a handful of them: every other term cost tokens on every page of the chapter to name
     * something that page never says. [MAX_TERMS] still bounds a page that happens to use more than that.
     */
    private fun terms(glossary: Map<String, String>, texts: List<String>): List<Map.Entry<String, String>> {
        if (glossary.isEmpty()) return emptyList()
        val page = texts.joinToString("\n")
        // A term is the same term whatever its case, spacing or punctuation, and a Korean name is followed by its
        // particle with no space: the page used to be searched for the stored characters exactly, so `JIN-WOO` carried
        // none of the glossary that named him and `진우는` carried none of it either.
        return glossary.entries.filter { GlossaryMatch.used(it.key, page) }.take(MAX_TERMS)
    }

    /**
     * `- source => translation` per preceding line (the last [lines], which is Settings › Languages & notes › Context
     * lines), one per line. Zero is no context at all.
     */
    fun context(prior: List<ContextPair>, lines: Int = Settings.CONTEXT_LINES_DEFAULT): String =
        prior.takeLast(lines.coerceAtLeast(0)).joinToString("") { "- " + pair(it.source, it.translation) + "\n" }

    private fun pair(source: String, target: String) = "$source => $target"
}
