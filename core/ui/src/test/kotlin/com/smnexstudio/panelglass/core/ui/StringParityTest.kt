package com.smnexstudio.panelglass.core.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The Arabic strings are the app's second language, not an extra: a key added to `values` and not to `values-ar` shows
 * up in English in the middle of an Arabic screen. This walks the two files and says which key is missing, so a new
 * string cannot be added without its Arabic one.
 *
 * Keys marked `translatable="false"` are left out on purpose: they are format names ("CBZ", "ZIP") that read the same in
 * every language, and Android falls back to the default for them by design.
 */
class StringParityTest {

    private val default = File("src/main/res/values/strings.xml")
    private val arabic = File("src/main/res/values-ar/strings.xml")

    @Test
    fun everyTranslatableStringIsInArabic() {
        val missing = translatableKeys(default.readText()) - keys(arabic.readText())
        assertTrue("missing from values-ar: ${missing.sorted()}", missing.isEmpty())
    }

    /** The check above only guards anything if it notices a key going missing, so this plays that edit. */
    @Test
    fun theCheckWouldNoticeAMissingString() {
        val added = translatableKeys("""    <string name="a_brand_new_key">x</string>""")
        assertTrue(added.contains("a_brand_new_key"))
        assertTrue((added - keys(arabic.readText())).isNotEmpty())
    }

    /** A key that says it needs no translation is not one of them, and is not reported as missing. */
    @Test
    fun aStringMarkedUntranslatableIsNotExpectedInArabic() {
        val keys = translatableKeys("""    <string name="format_name" translatable="false">CBZ</string>""")
        assertTrue(keys.isEmpty())
    }

    private fun keys(xml: String): Set<String> =
        Regex("""<string name="([^"]+)"""").findAll(xml).map { it.groupValues[1] }.toSet()

    private fun translatableKeys(xml: String): Set<String> =
        Regex("""<string name="([^"]+)"([^>]*)>""").findAll(xml)
            .filter { !it.groupValues[2].contains("translatable=\"false\"") }
            .map { it.groupValues[1] }.toSet()
}
