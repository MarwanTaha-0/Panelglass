package com.smnexstudio.panelglass.core.engine

import com.smnexstudio.panelglass.core.model.ContextPair

/**
 * The pieces every prompt renders the same way: glossary terms and the chapter's preceding lines as `source => target`.
 * Each prompt keeps its own headings and layout (the on-device one is compact); only the renderings live here, so a
 * change to how a term or a line is shown reaches the cloud and the on-device prompts alike.
 */
object PromptParts {
    /** Preceding lines a prompt shows: enough to keep a conversation going, few enough to stay cheap. */
    const val CONTEXT_LINES = 2

    /**
     * Most terms one prompt carries. A series can hold hundreds, and every one of them was written into every call, on
     * every page: past this the list costs more of the call than it earns.
     */
    const val MAX_TERMS = 80

    /** `- term => rendering` per glossary entry, one per line. */
    fun glossaryList(glossary: Map<String, String>, texts: List<String> = emptyList()): String =
        terms(glossary, texts).joinToString("") { "- " + pair(it.key, it.value) + "\n" }

    /** `term => rendering; …` on one line. */
    fun glossaryInline(glossary: Map<String, String>, texts: List<String> = emptyList()): String =
        terms(glossary, texts).joinToString("; ") { pair(it.key, it.value) }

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
        return glossary.entries.filter { page.contains(it.key) }.take(MAX_TERMS)
    }

    /** `- source => translation` per preceding line (the last [CONTEXT_LINES]), one per line. */
    fun context(prior: List<ContextPair>): String = prior.takeLast(CONTEXT_LINES).joinToString("") { "- " + pair(it.source, it.translation) + "\n" }

    private fun pair(source: String, target: String) = "$source => $target"
}
