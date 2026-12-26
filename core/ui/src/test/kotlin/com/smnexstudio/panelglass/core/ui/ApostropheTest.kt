package com.smnexstudio.panelglass.core.ui

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * No string resource may carry a bare apostrophe.
 *
 * aapt rejects one ("does not contain a valid string resource") and the whole build stops at the resource merge - which
 * is how two of tonight's runs went red, on two different notes, an hour apart. Android wants the apostrophe escaped
 * (\') or the whole value wrapped in double quotes; this walks every locale the app ships and fails on any other.
 */
class ApostropheTest {
    @Test
    fun everyLocaleEscapesItsApostrophes() {
        val res = File("src/main/res")
        assertTrue("the resources directory is not where the test expects it: ${res.absolutePath}", res.isDirectory)
        val offenders = mutableListOf<String>()
        res.listFiles { f -> f.isDirectory && f.name.startsWith("values") }?.sortedBy { it.name }?.forEach { dir ->
            val strings = File(dir, "strings.xml")
            if (!strings.isFile) return@forEach
            // One entry per <string name="...">value</string>, which is the shape aapt reads.
            Regex("""<string name="([^"]+)">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
                .findAll(strings.readText())
                .forEach { m ->
                    val name = m.groupValues[1]
                    val value = m.groupValues[2]
                    if (value.startsWith("\"") && value.endsWith("\"")) return@forEach
                    if (Regex("""(?<!\\)'""").containsMatchIn(value)) offenders += "${dir.name}/$name"
                }
        }
        assertTrue("unescaped apostrophes aapt will refuse: $offenders", offenders.isEmpty())
    }
}
