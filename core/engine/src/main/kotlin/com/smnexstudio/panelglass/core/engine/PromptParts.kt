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
     * The terms a prompt carries: the ones whose source text occurs in [texts] (this call's page) first, then the rest in
     * the map's own order, at most [MAX_TERMS]. A glossary inside the cap is shown whole.
     */
    private fun terms(glossary: Map<String, String>, texts: List<String>): List<Map.Entry<String, String>> {
        if (glossary.size <= MAX_TERMS) return glossary.entries.toList()
        val page = texts.joinToString("\n")
        val onPage = glossary.entries.filter { page.contains(it.key) }
        val rest = glossary.entries.filterNot { page.contains(it.key) }
        return (onPage + rest).take(MAX_TERMS)
    }

    /** `- source => translation` per preceding line (the last [CONTEXT_LINES]), one per line. */
    fun context(prior: List<ContextPair>): String = prior.takeLast(CONTEXT_LINES).joinToString("") { "- " + pair(it.source, it.translation) + "\n" }

    private fun pair(source: String, target: String) = "$source => $target"
}
