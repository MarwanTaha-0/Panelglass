package com.smnexstudio.panelglass.core.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Every language is a language the app ships, not an extra: a key added to `values` and not to a `values-*` folder shows
 * up in English in the middle of a screen written in that language. This walks every locale folder and says which key
 * is missing, so a new string cannot be added without its other fifteen.
 *
 * Plurals are walked the same way, and they are the reason this file reads every file in a folder rather than
 * `strings.xml` alone: a plural added recently lands in `plurals.xml`, a missing one says nothing at build time, and
 * Android falls back to the default language for it - an English sentence under an Arabic choice in the batch's cancel
 * dialog, which is exactly the bug this test is here to catch.
 *
 * The arguments are checked as well as the names. A translation that drops `%2$s`, or gives `%1$d` where the sentence
 * has a string, compiles and then throws at runtime (`MissingFormatArgumentException`) or prints the wrong thing, and no
 * compiler sees it. A translation may use fewer arguments than the default - Arabic and Russian spell the number in
 * words in their singular and dual forms - but it may never invent one the default does not declare, nor change what an
 * argument is.
 *
 * Keys marked `translatable="false"` are left out on purpose: they are format names ("CBZ", "ZIP") that read the same in
 * every language, and Android falls back to the default for them by design.
 */
class StringParityTest {

    private val default = File("src/main/res/values")

    /** Every locale the app ships: `values-night` is a theme qualifier, not a language, and carries no strings. */
    private val locales: List<File> = File("src/main/res").listFiles { file ->
        file.isDirectory && file.name.startsWith("values-") && file.name != "values-night"
    }.orEmpty().sortedBy { it.name }

    @Test
    fun everyLocaleHasEveryTranslatableString() {
        val wanted = translatableKeys(default)
        for (locale in locales) {
            val missing = wanted - keys(locale, STRING)
            assertTrue("missing from ${locale.name}: ${missing.sorted()}", missing.isEmpty())
        }
    }

    @Test
    fun everyLocaleHasALocalFontBadge() {
        for (locale in listOf(default) + locales) {
            assertTrue("missing local font badge in ${locale.name}", !stringsIn(locale)["studio_font_already_local"].isNullOrBlank())
        }
    }

    @Test
    fun everyPrepareAheadStatusMessageHasText() {
        for (locale in listOf(default) + locales) {
            val blank = stringsIn(locale).filter { (name, value) ->
                (name.startsWith("prefetch_live_") || name.startsWith("prefetch_why_") ||
                    name in setOf("prefetch_no_page", "prefetch_no_state")) &&
                    value.trim().trim('"').isBlank()
            }.keys
            assertTrue("blank prepare-ahead status in ${locale.name}: ${blank.sorted()}", blank.isEmpty())
        }
    }

    @Test
    fun everyLocaleHasEveryPlural() {
        val wanted = keys(default, PLURAL)
        for (locale in locales) {
            val missing = wanted - keys(locale, PLURAL)
            assertTrue("missing from ${locale.name}: ${missing.sorted()}", missing.isEmpty())
        }
    }

    /** No sentence takes an argument its own language does not declare, and none changes what an argument is. */
    @Test
    fun everyLocaleTakesTheSameArgumentsAsTheDefault() {
        val baseStrings = stringsIn(default)
        val basePlurals = pluralsIn(default)
        for (locale in locales) {
            val problems = mutableListOf<String>()
            for ((key, text) in stringsIn(locale)) {
                val want = baseStrings[key]?.let(::argumentsOf) ?: continue
                if (want.isEmpty()) continue
                argumentProblem(want, argumentsOf(text))?.let { problems += "$key ($it)" }
            }
            for ((key, forms) in pluralsIn(locale)) {
                val want = basePlurals[key]?.get("other")?.let(::argumentsOf) ?: continue
                for ((quantity, text) in forms) {
                    argumentProblem(want, argumentsOf(text))?.let { problems += "$key:$quantity ($it)" }
                }
            }
            assertTrue("${locale.name}: ${problems.sorted()}", problems.isEmpty())
        }
    }

    /** The check above only guards anything if it notices a key going missing, so this plays that edit. */
    @Test
    fun theCheckWouldNoticeAMissingString() {
        val added = translatableKeysOf("""    <string name="a_brand_new_key">x</string>""")
        assertTrue(added.contains("a_brand_new_key"))
        assertTrue((added - keys(File("src/main/res/values-ar"), STRING)).isNotEmpty())
    }

    @Test
    fun theCheckWouldNoticeAMissingPlural() {
        val added = keysOf("""    <plurals name="a_brand_new_plural"><item quantity="other">%d x</item></plurals>""", PLURAL)
        assertTrue(added.contains("a_brand_new_plural"))
        assertTrue((added - keys(File("src/main/res/values-ar"), PLURAL)).isNotEmpty())
    }

    /** A key that says it needs no translation is not one of them, and is not reported as missing. */
    @Test
    fun aStringMarkedUntranslatableIsNotExpectedInArabic() {
        val keys = translatableKeysOf("""    <string name="format_name" translatable="false">CBZ</string>""")
        assertTrue(keys.isEmpty())
    }

    /** A dropped argument, a changed one and an invented one are all noticed; a form that uses fewer is not. */
    @Test
    fun theArgumentCheckNoticesWhatItIsFor() {
        val want = argumentsOf("%1\$d items · %2\$s")
        assertTrue(argumentProblem(want, argumentsOf("%1\$d items")) == null)
        assertTrue(argumentProblem(want, argumentsOf("%1\$s items · %2\$s")) != null)
        assertTrue(argumentProblem(want, argumentsOf("%1\$d items · %2\$s · %3\$s")) != null)
    }

    /**
     * The arguments a format declares, by the position they are handed in at.
     *
     * An indexed conversion names its own position; a plain one takes the next. Both are read, because the app writes
     * both, and `%%` is a literal percent rather than an argument.
     */
    private fun argumentsOf(format: String): Map<Int, Char> {
        val out = LinkedHashMap<Int, Char>()
        var implicit = 0
        for (m in SPEC.findAll(format)) {
            val index = m.groupValues[1].takeIf { it.isNotEmpty() }?.toInt()
            val letter = m.groupValues[2][0]
            if (index == null) {
                implicit++
                out.putIfAbsent(implicit, letter)
            } else {
                out.putIfAbsent(index, letter)
            }
        }
        return out
    }

    /** What is wrong with [got] against [want], or null: fewer arguments is allowed, a different one is not. */
    private fun argumentProblem(want: Map<Int, Char>, got: Map<Int, Char>): String? {
        for ((index, letter) in got) {
            val expected = want[index] ?: return "uses %$index\$$letter, which the default does not declare"
            if (expected != letter) return "uses %$index\$$letter where the default has %$index\$$expected"
        }
        return null
    }

    /** Every file in [dir]: a key lives in `strings.xml` or in the `plurals.xml` beside it, depending on when it came. */
    private fun keys(dir: File, pattern: Regex): Set<String> =
        dir.listFiles { file -> file.name.endsWith(".xml") }.orEmpty()
            .flatMap { keysOf(it.readText(), pattern) }
            .toSet()

    private fun keysOf(xml: String, pattern: Regex): Set<String> =
        pattern.findAll(xml).map { it.groupValues[1] }.toSet()

    private fun translatableKeys(dir: File): Set<String> =
        dir.listFiles { file -> file.name.endsWith(".xml") }.orEmpty()
            .flatMap { translatableKeysOf(it.readText()) }
            .toSet()

    private fun translatableKeysOf(xml: String): Set<String> =
        STRING.findAll(xml)
            .filter { !it.groupValues[2].contains("translatable=\"false\"") }
            .map { it.groupValues[1] }
            .toSet()

    /** Every translatable string in [dir], by key. */
    private fun stringsIn(dir: File): Map<String, String> =
        dir.listFiles { file -> file.name.endsWith(".xml") }.orEmpty()
            .flatMap { file ->
                STRING.findAll(file.readText())
                    .filter { !it.groupValues[2].contains("translatable=\"false\"") }
                    .map { it.groupValues[1] to it.groupValues[3] }
            }
            .toMap()

    /** Every plural in [dir], by key and then by quantity. */
    private fun pluralsIn(dir: File): Map<String, Map<String, String>> =
        dir.listFiles { file -> file.name.endsWith(".xml") }.orEmpty()
            .flatMap { file ->
                PLURAL.findAll(file.readText()).map { plural ->
                    plural.groupValues[1] to ITEM.findAll(plural.groupValues[2])
                        .associate { it.groupValues[1] to it.groupValues[2] }
                }
            }
            .toMap()

    private companion object {
        val STRING = Regex("""<string name="([^"]+)"([^>]*)>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
        val PLURAL = Regex("""<plurals name="([^"]+)"[^>]*>(.*?)</plurals>""", RegexOption.DOT_MATCHES_ALL)
        val ITEM = Regex("""<item quantity="(\w+)">(.*?)</item>""", RegexOption.DOT_MATCHES_ALL)

        /**
         * One conversion: an optional position (`1$`), flags, width and precision, then the kind of argument it takes.
         *
         * The position is captured without its `$`, because the number is read as an Int: a group that kept the `$`
         * made every string that names its arguments throw NumberFormatException instead of being checked.
         */
        val SPEC = Regex("%(?!%)(?:(\\d+)\\$)?[-#+ 0,(]*\\d*(?:\\.\\d+)?([sdfxXobeEgGhcnaA])")
    }
}
