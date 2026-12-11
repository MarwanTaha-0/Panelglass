package com.smnexstudio.panelglass.feature.browser.block

import java.io.Reader

/**
 * The element-hiding half of a filter list: the `##` rules, turned into one stylesheet the reader injects into the
 * page. `##selector` is generic and applies on every site; `site##selector` applies only on that site and its
 * subdomains, because a rule written for one site is evidence about that site and about nowhere else.
 *
 * What never reaches the sheet: scriptlets (`##+js(...)`), the lists' own extended syntax (`:style(...)`, `:has(...)`,
 * `:contains(...)` and the rest, which a page's CSS parser refuses and which would take the whole rule down with it),
 * exceptions (`#@#`, which remove a selector instead of adding one), and anything that would hide the page itself (a
 * bare element name, `*`). The sheet is split into [CHUNK]-selector rules, so one selector a page refuses costs that
 * chunk and never the rest of the list.
 */
class CosmeticRules private constructor(
    private val generic: List<String>,
    private val bySite: Map<String, List<String>>,
) {
    val size: Int get() = generic.size + bySite.values.sumOf { it.size }

    /** The generic rules as one stylesheet: built once, the same text on every page. */
    val genericCss: String by lazy { sheetOf(generic) }

    /** The whole sheet for a page on [host]: the generic rules, plus the ones written for that site. */
    fun cssFor(host: String): String {
        val site = siteRules(host.lowercase().trimEnd('.'))
        return if (site.isNullOrEmpty()) genericCss else genericCss + sheetOf(site)
    }

    /** The rules naming [host] or any parent of it (`a.b.example` → `b.example` → `example`), or null. */
    private fun siteRules(host: String): List<String>? {
        if (bySite.isEmpty() || host.isEmpty()) return null
        var h = host
        while (true) {
            bySite[h]?.let { return it }
            val dot = h.indexOf('.')
            if (dot < 0) return null
            h = h.substring(dot + 1)
        }
    }

    private fun sheetOf(selectors: List<String>): String {
        if (selectors.isEmpty()) return ""
        val out = StringBuilder(selectors.size * 24)
        var i = 0
        while (i < selectors.size) {
            val end = minOf(i + CHUNK, selectors.size)
            for (j in i until end) {
                if (j > i) out.append(',')
                out.append(selectors[j])
            }
            out.append("{display:none!important}\n")
            i = end
        }
        return out.toString()
    }

    companion object {
        /** Selectors per rule: a page that refuses one costs that rule and not the whole sheet. */
        private const val CHUNK = 400

        /** Longer than any real selector, and a sign of a line that is not one. */
        private const val MAX_SELECTOR = 300

        val EMPTY = CosmeticRules(emptyList(), emptyMap())

        /** Syntax a page's own CSS parser does not have: it would invalidate every selector in the rule it sits in. */
        private val UNSUPPORTED = listOf(
            "+js(", ":style(", ":remove(", ":remove-attr(", ":remove-class(", ":contains(", ":has(", ":matches-",
            ":matches(", ":matches-css", ":xpath(", ":upward(", ":nth-ancestor(", ":watch-attr(", ":min-text-length(",
            ":others(", ":if(", ":if-not(", ":-abp-", "##", "#@#", "#?#", "#$#", "#%#", "$$",
        )

        fun parse(text: CharSequence): CosmeticRules = parse(text.lineSequence())

        fun parse(reader: Reader): CosmeticRules = parse(reader.buffered().lineSequence())

        private fun parse(lines: Sequence<String>): CosmeticRules {
            val generic = LinkedHashSet<String>()
            val genericExceptions = HashSet<String>()
            val sites = HashMap<String, LinkedHashSet<String>>()
            val siteExceptions = HashMap<String, MutableSet<String>>()
            for (raw in lines) {
                val line = raw.trim()
                // `!` comments, `[Adblock Plus 2.0]` headers, and the `#?#`/`#$#` lines: extended CSS and script
                // injection, which are not a stylesheet and are not this reader's to run.
                if (line.isEmpty() || line[0] == '!' || line[0] == '[') continue
                val sep = when {
                    line.contains("#@#") -> "#@#"
                    line.contains("##") -> "##"
                    else -> continue
                }
                val at = line.indexOf(sep)
                val scope = line.substring(0, at).trim()
                val selector = line.substring(at + sep.length).trim()
                val domains = if (scope.isEmpty()) emptyList() else scope.split(',').map { it.trim() }
                // `~site##rule` and a blank domain cannot be said in one sheet: skipped, never widened to everywhere.
                if (domains.any { it.isEmpty() || it.startsWith("~") }) continue
                if (!isPlainSelector(selector)) continue
                if (sep == "#@#") {
                    if (domains.isEmpty()) genericExceptions += selector
                    else for (d in domains) siteExceptions.getOrPut(keyOf(d)) { HashSet() } += selector
                } else {
                    if (domains.isEmpty()) generic += selector
                    else for (d in domains) sites.getOrPut(keyOf(d)) { LinkedHashSet() } += selector
                }
            }
            generic.removeAll(genericExceptions)
            val bySite = HashMap<String, List<String>>(sites.size)
            for ((domain, rules) in sites) {
                rules.removeAll(siteExceptions[domain].orEmpty())
                if (rules.isNotEmpty()) bySite[domain] = rules.toList()
            }
            return CosmeticRules(generic.toList(), bySite)
        }

        /** `*.example.com` and `.example.com` are `example.com`; matching walks the page's host upwards. */
        private fun keyOf(domain: String): String =
            domain.lowercase().removePrefix("*.").removePrefix(".").trimEnd('.')

        /** Rules a page's own CSS parser accepts, and that cannot hide the page itself. */
        private fun isPlainSelector(selector: String): Boolean {
            if (selector.isEmpty() || selector.length > MAX_SELECTOR) return false
            if (selector.any { it == '{' || it == '}' || it == ';' || it == '<' || it == '>' || it == '@' || it == '\u0000' }) return false
            if (selector.startsWith("+js(")) return false
            for (bad in UNSUPPORTED) if (selector.contains(bad)) return false
            // A bare element name (`##div`) or `*` is the page, not an ad box in it.
            if (selector == "*" || selector.all { it.isLetterOrDigit() || it == '-' || it == '_' || it == '*' }) return false
            return true
        }

        /**
         * The script that puts [css] into a page: one style element, its text replaced rather than stacked on every
         * page start, appended as soon as there is a document element to append it to.
         */
        fun scriptFor(css: String): String =
            "(function(){var c=" + jsString(css) + ";var s=document.getElementById('__mt_ads');" +
                "if(!s){s=document.createElement('style');s.id='__mt_ads';var r=document.head||document.documentElement;" +
                "if(r){r.appendChild(s);}else{document.addEventListener('DOMContentLoaded',function(){" +
                "(document.head||document.documentElement).appendChild(s);});}}s.textContent=c;})();"

        /**
         * [s] as one JavaScript string literal: the quotes, backslashes, newlines and the two line separators a
         * JavaScript parser also ends a line on. A stylesheet that is handed over unescaped is a script that stops
         * halfway and hides nothing.
         */
        internal fun jsString(s: String): String {
            val out = StringBuilder(s.length + 16).append('"')
            for (ch in s) when {
                ch == '\\' -> out.append("\\\\")
                ch == '"' -> out.append("\\\"")
                ch == '\n' -> out.append("\\n")
                ch == '\r' -> out.append("\\r")
                ch == '\u2028' -> out.append("\\u2028")
                ch == '\u2029' -> out.append("\\u2029")
                ch < ' ' -> out.append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                else -> out.append(ch)
            }
            return out.append('"').toString()
        }
    }
}
