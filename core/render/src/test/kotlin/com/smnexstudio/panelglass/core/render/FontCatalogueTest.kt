package com.smnexstudio.panelglass.core.render

import com.smnexstudio.panelglass.core.model.FontRole
import com.smnexstudio.panelglass.core.model.Lang
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest

/** The bundled font catalogue as shipped (assets/fonts/catalogue.json), checked against the files beside it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FontCatalogueTest {
    private val assets = File("src/main/assets/fonts")
    private val entries = StudioFonts.parse(File(assets, "catalogue.json").readText())

    @org.junit.Before fun setUp() {
        StudioFonts.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())
    }
    private fun cat(id: String) = entries.first { it.id == id }

    @Test fun everyFileIsThereWithItsPinnedHash() {
        val json = org.json.JSONObject(File(assets, "catalogue.json").readText()).getJSONArray("fonts")
        for (i in 0 until json.length()) {
            val o = json.getJSONObject(i)
            val files = o.optJSONObject("files") ?: continue
            val hashes = o.getJSONObject("sha256")
            for (style in files.keys()) {
                val f = File(assets, files.getString(style))
                assertTrue("missing ${f.path}", f.isFile)
                val sha = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
                assertEquals(f.path, hashes.getString(style), sha)
            }
            // Every family carries its licence.
            File(assets, files.getString("regular")).parentFile?.let { assertTrue("no licence beside ${it.name}", File(it, "OFL.txt").isFile) }
        }
    }

    /**
     * The wall around the previews, before there are any previews.
     *
     * A preview is a subset of a font: it draws its own sample sentence and lets every other glyph fall through to the
     * system font, silently. These three assertions are what stops one ever reaching a page - no lettering file may name a
     * preview, an entry with only a preview cannot letter, and the catalogue cannot smuggle a preview path into `files`.
     */
    @Test fun noLetteringFileIsAPreview() {
        for (entry in entries) {
            for ((style, file) in entry.files) {
                assertTrue(
                    "the lettering file for ${entry.id}/$style is $file, which is a preview",
                    !file.startsWith(FontEntry.PREVIEW_DIR),
                )
            }
        }
    }

    @Test fun anEntryWithOnlyAPreviewCannotLetter() {
        val previewOnly = FontEntry(
            id = "cat:not_downloaded", name = "Not downloaded", role = FontRole.DIALOGUE, tags = emptyList(),
            scripts = setOf("arabic"), preview = "preview/not_downloaded.dialogue.ttf",
        )
        assertFalse("an entry with no lettering file was allowed to letter a page", StudioFonts.canLetter(previewOnly))
        val smuggled = previewOnly.copy(files = mapOf("regular" to "preview/not_downloaded.dialogue.ttf"))
        assertFalse("a preview path in files was allowed to letter a page", StudioFonts.canLetter(smuggled))
        assertTrue(
            "the phone's own font was refused, which would leave the fallback chain with nothing",
            StudioFonts.canLetter(FontEntry("sys:sans", "Sans", FontRole.DIALOGUE, emptyList(), setOf("latin"))),
        )
    }

    @Test fun theCatalogueCannotPutAPreviewInTheLetteringPath() {
        val parsed = StudioFonts.parse(
            """{"fonts":[{"id":"sneaky","name":"Sneaky","role":"dialogue","scripts":["arabic"],""" +
                """"preview":"preview/sneaky.dialogue.ttf","files":{"regular":"preview/sneaky.dialogue.ttf"}}]}""",
        )
        assertEquals("a preview survived into the lettering files", emptyMap<String, String>(), parsed.single().files)
        assertEquals("preview/sneaky.dialogue.ttf", parsed.single().preview)
    }

    /**
     * The app ships Arabic and only Arabic, so the table has two cases now: Arabic resolves to a family in the catalogue
     * that can actually letter, and every other script resolves to the phone's own font.
     */
    @Test fun everyLanguageDefaultDrawsItsScript() {
        for (role in FontRole.entries) {
            val arabic = StudioFonts.defaultId(Lang.AR, role)
            assertTrue("$role in Arabic resolves to $arabic, which the catalogue does not ship", entries.any { it.id == arabic })
            assertTrue("$role in Arabic resolves to $arabic, which cannot letter a page", StudioFonts.canLetter(cat(arabic)))
            assertTrue("$role in Arabic resolves to $arabic, which does not draw Arabic", "arabic" in cat(arabic).scripts)
        }
        for (lang in Lang.entries) for (role in FontRole.entries) {
            if (lang == Lang.AR) continue
            assertEquals(
                "$role in ${lang.name} does not fall to the phone's own font",
                "${FontEntry.SYS}sans",
                StudioFonts.defaultId(lang, role),
            )
        }
    }

    /** The two families the app ships, read out of the catalogue, plus the fields a downloaded family will need. */
    @Test fun rolesAndVariationsAreRead() {
        assertEquals(FontRole.DIALOGUE, cat("cat:tajawal").role)
        assertEquals(FontRole.SFX, cat("cat:lalezar").role)
        assertTrue(cat("cat:tajawal").files.keys.containsAll(listOf("regular", "bold")))
        assertEquals(setOf("lalezar", "tajawal"), entries.map { it.id.removePrefix(FontEntry.CAT) }.toSet())
        // A res-backed family and a variable family still parse, which is what the downloaded catalogue is made of.
        val parsed = StudioFonts.parse(
            """{"fonts":[{"id":"res_one","name":"Res One","role":"sfx","scripts":["latin"],"res":"plus_jakarta_sans"},""" +
                """{"id":"var_one","name":"Var One","role":"dialogue","scripts":["arabic"],"variation":"'wght' 800",""" +
                """"boldVariation":"'wght' 700","files":{"regular":"var_one/VarOne.ttf"}}]}""",
        )
        assertEquals("plus_jakarta_sans", parsed[0].res)
        assertEquals("'wght' 800", parsed[1].variation)
        assertEquals("'wght' 700", parsed[1].boldVariation)
    }

    @Test fun searchIgnoresCaseAndAccentsAndNeedsEveryWord() {
        assertTrue(StudioFonts.matches("COMIC", "Comic Neue", "handwritten"))
        assertTrue(StudioFonts.matches("comic hand", "Comic Neue", "handwritten"))
        assertFalse(StudioFonts.matches("comic horror", "Comic Neue", "handwritten"))
        assertTrue(StudioFonts.matches("tieng", "Tiếng Việt"))
        assertTrue(StudioFonts.matches("viet", "Tiếng Việt"))
        assertTrue(StudioFonts.matches("", "anything"))
    }

    /**
     * The reader's fonts from before the catalogue. Those families have left the app, so what has to hold now is that a
     * choice saved back then still draws: it falls to the Arabic default rather than to nothing.
     */
    @Test fun anEarlierReaderFontThatLeftStillDraws() {
        val left = com.smnexstudio.panelglass.core.model.BubbleFont.entries
            .map { it.fontId }
            .filter { id -> entries.none { it.id == id } }
        assertTrue("no earlier reader font left the catalogue, so this test proves nothing", left.isNotEmpty())
        for (id in left) {
            val drawn = StudioFonts.entryFor(id, Lang.AR, FontRole.DIALOGUE)
            assertEquals("a saved $id did not fall back to the Arabic default", "cat:tajawal", drawn?.id)
        }
    }
}
