package com.smnexstudio.panelglass.core.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The Arabic strings are the app's second language, not an extra: a key added to `values` and not to `values-ar` shows
 * up in English in the middle of an Arabic screen. This walks the two folders and says which key is missing, so a new
 * string cannot be added without its Arabic one.
 *
 * Plurals are walked the same way, and they are the reason this file reads both files in a folder rather than
 * `strings.xml` alone: a plural added recently lands in `plurals.xml`, a missing one says nothing at build time, and
 * Android falls back to the default language for it - an English sentence under an Arabic choice in the batch's cancel
 * dialog, which is exactly the bug this test is here to catch.
 *
 * Keys marked `translatable="false"` are left out on purpose: they are format names ("CBZ", "ZIP") that read the same in
 * every language, and Android falls back to the default for them by design.
 */
class StringParityTest {

    private val default = File("src/main/res/values")
    private val arabic = File("src/main/res/values-ar")

    @Test
    fun everyTranslatableStringIsInArabic() {
        val missing = translatableKeys(default) - keys(arabic, STRING)
        assertTrue("missing from values-ar: ${missing.sorted()}", missing.isEmpty())
    }

    @Test
    fun everyPluralIsInArabic() {
        val missing = keys(default, PLURAL) - keys(arabic, PLURAL)
        assertTrue("missing from values-ar: ${missing.sorted()}", missing.isEmpty())
    }

    /** The check above only guards anything if it notices a key going missing, so this plays that edit. */
    @Test
    fun theCheckWouldNoticeAMissingString() {
        val added = translatableKeysOf("""    <string name="a_brand_new_key">x</string>""")
        assertTrue(added.contains("a_brand_new_key"))
        assertTrue((added - keys(arabic, STRING)).isNotEmpty())
    }

    @Test
    fun theCheckWouldNoticeAMissingPlural() {
        val added = keysOf("""    <plurals name="a_brand_new_plural"><item quantity="other">%d x</item></plurals>""", PLURAL)
        assertTrue(added.contains("a_brand_new_plural"))
        assertTrue((added - keys(arabic, PLURAL)).isNotEmpty())
    }

    /** A key that says it needs no translation is not one of them, and is not reported as missing. */
    @Test
    fun aStringMarkedUntranslatableIsNotExpectedInArabic() {
        val keys = translatableKeysOf("""    <string name="format_name" translatable="false">CBZ</string>""")
        assertTrue(keys.isEmpty())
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

    private companion object {
        val STRING = Regex("""<string name="([^"]+)"([^>]*)>""")
        val PLURAL = Regex("""<plurals name="([^"]+)"""")
    }
}
