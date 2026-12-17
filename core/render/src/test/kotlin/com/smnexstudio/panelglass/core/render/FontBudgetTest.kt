package com.smnexstudio.panelglass.core.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * The app's whole font budget: the shipped lettering files, the 41 previews and the interface typeface.
 *
 * The plan's ceiling is 1,150,000 bytes for everything the APK carries as a font, and the font assets are Stored
 * (`androidResources { noCompress += listOf("ttf", "otf") }`), so the bytes on disk are the bytes in the APK. A resource
 * font is counted once even when both modules carry a copy: resources merge by name, so the APK holds one file.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FontBudgetTest {
    private val assets = File("src/main/assets/fonts")
    private val entries = StudioFonts.parse(File(assets, "catalogue.json").readText())

    private fun resourceFonts(): Map<String, Long> =
        listOf(File("src/main/res/font"), File("../ui/src/main/res/font"))
            .flatMap { dir -> dir.listFiles().orEmpty().filter { it.extension == "ttf" }.toList() }
            .associate { it.name to it.length() }

    @Test fun theAppStaysInsideTheFontCeiling() {
        val shipped = entries.filter { it.bundled }.flatMap { it.files.values }.map { File(assets, it).length() }.sum()
        val previews = File(assets, "preview").listFiles().orEmpty().filter { it.extension == "ttf" }.sumOf { it.length() }
        val resources = resourceFonts().values.sum()
        val total = shipped + previews + resources
        assertTrue(
            "the app carries $total bytes of fonts (shipped $shipped, previews $previews, resources $resources), " +
                "over the 1,150,000 the plan allows",
            total <= 1_150_000L,
        )
        assertEquals(
            "a resource font the app no longer draws with is still shipped",
            setOf("plus_jakarta_sans.ttf"),
            resourceFonts().keys,
        )
    }
}
