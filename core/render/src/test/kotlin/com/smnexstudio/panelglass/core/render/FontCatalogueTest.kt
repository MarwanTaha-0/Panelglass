package com.smnexstudio.panelglass.core.render

import com.smnexstudio.panelglass.core.model.FontRole
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.RoleFonts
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
     * The wall around the previews, with the previews shipped.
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
            scripts = setOf("arabic"), preview = mapOf(FontRole.DIALOGUE to "preview/not_downloaded.dialogue.ttf"),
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
                """"preview":{"dialogue":"preview/sneaky.dialogue.ttf"},"files":{"regular":"preview/sneaky.dialogue.ttf"}}]}""",
        )
        assertEquals("a preview survived into the lettering files", emptyMap<String, String>(), parsed.single().files)
        assertEquals(
            "the parser lost the dialogue preview",
            mapOf(FontRole.DIALOGUE to "preview/sneaky.dialogue.ttf"),
            parsed.single().preview,
        )
    }

    /** The previews are keyed by the role whose sentence they carry: a word this build does not know is not a role. */
    @Test fun previewsAreReadPerRoleAndNothingElse() {
        val parsed = StudioFonts.parse(
            """{"fonts":[{"id":"two","name":"Two","roles":["dialogue","caption"],"scripts":["arabic"],""" +
                """"preview":{"dialogue":"preview/two.dialogue.ttf","caption":"preview/two.caption.ttf","nonsense":"preview/two.ttf"}}]}""",
        ).single()
        assertEquals(
            mapOf(FontRole.DIALOGUE to "preview/two.dialogue.ttf", FontRole.CAPTION to "preview/two.caption.ttf"),
            parsed.preview,
        )
        assertEquals("a family that suits two roles lost one", setOf(FontRole.DIALOGUE, FontRole.CAPTION), parsed.roles)
        assertTrue("a bare preview string became a preview", StudioFonts.parse(
            """{"fonts":[{"id":"flat","name":"Flat","role":"dialogue","scripts":["arabic"],"preview":"preview/flat.ttf"}]}""",
        ).single().preview.isEmpty())
    }

    /**
     * The app ships Arabic and only Arabic, so the table has two cases now: Arabic resolves to a family in the catalogue
     * that can actually letter, and every other script resolves to the phone's own font.
     */
    /**
     * Nothing rides along: every font file in the assets is either one the catalogue says it ships or a picker preview,
     * so a full face left behind by a family that was cut cannot quietly undo what the previews saved.
     */
    @Test fun theAssetsHoldOnlyTheShippedFamiliesAndTheirPreviews() {
        val shipped = entries.filter { it.bundled }.flatMap { it.files.values }.toSet()
        val stray = assets.walkTopDown()
            .filter { it.isFile && (it.extension == "ttf" || it.extension == "otf") }
            .map { it.relativeTo(assets).path }
            .filterNot { it in shipped || it.startsWith(FontEntry.PREVIEW_DIR) }
            .toList()
        assertTrue("these font files are neither a shipped family nor a preview: $stray", stray.isEmpty())
    }

    /**
     * What the whole catalogue costs to download, added up from the sizes it pins. A family added, dropped or re-pinned
     * moves this number, and it is noticed here rather than on his data plan.
     */
    @Test fun theCatalogueCostsTheBytesThePlanAllowed() {
        assertEquals("the 34 families no longer add up to the plan's figure", 9_502_504L, entries.sumOf { it.downloadSize })
    }

    @Test fun everyLanguageDefaultDrawsItsScript() {
        for (role in FontRole.entries) {
            val arabic = StudioFonts.defaultId(Lang.AR, role)
            val entry = entries.firstOrNull { it.id == arabic }
            assertTrue("$role in Arabic resolves to $arabic, which the catalogue does not carry", entry != null)
            assertTrue("$role in Arabic resolves to $arabic, which is not shipped", entry!!.bundled)
            assertTrue("$role in Arabic resolves to $arabic, which cannot letter a page", StudioFonts.canLetter(entry))
            assertTrue("$role in Arabic resolves to $arabic, which does not suit $role", entry.suits(role))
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

    /** The catalogue as the app ships it: every family pinned, two of them shipped, the roles it says it has. */
    @Test fun theCatalogueIsTheThirtyFourArabicFamilies() {
        assertEquals(34, entries.size)
        assertEquals(22, entries.count { it.suits(FontRole.DIALOGUE) })
        assertEquals(12, entries.count { it.suits(FontRole.SFX) })
        assertEquals(7, entries.count { it.suits(FontRole.CAPTION) })
        assertEquals("a family that suits two roles must appear under both", 7, entries.count { it.roles.size > 1 })
        assertEquals(setOf("cat:tajawal", "cat:lalezar"), entries.filter { it.bundled }.map { it.id }.toSet())
        assertEquals("two families with the same id", entries.size, entries.map { it.id }.toSet().size)
        for (e in entries) {
            assertTrue("${e.id} draws no Arabic", "arabic" in e.scripts)
            assertTrue("${e.id} is a picker row with no role", e.roles.isNotEmpty())
        }
    }

    /**
     * The previews as shipped: one asset per role each family serves, at the path the catalogue names, with the bytes the
     * catalogue recorded and the licence the family came with.
     */
    @Test fun everyRoleHasAPreviewWithItsBytesAndItsLicence() {
        val json = org.json.JSONObject(File(assets, "catalogue.json").readText()).getJSONArray("fonts")
        val perRole = HashMap<String, Int>()
        var files = 0
        var total = 0L
        for (i in 0 until json.length()) {
            val o = json.getJSONObject(i)
            val id = o.getString("id")
            val roles = o.getJSONArray("roles").let { a -> (0 until a.length()).map { a.getString(it) } }
            val previews = o.getJSONObject("preview")
            val hashes = o.getJSONObject("previewSha256")
            assertEquals("$id's previews are not one per role", roles.toSet(), previews.keys().asSequence().toSet())
            for (role in roles) {
                val path = previews.getString(role)
                assertTrue("$id/$role previews from $path, which is not a preview path", path.startsWith(FontEntry.PREVIEW_DIR))
                val file = File(assets, path)
                assertTrue("missing preview ${file.path}", file.isFile)
                val sha = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
                assertEquals("${file.path} is not the bytes the catalogue recorded", hashes.getString(role), sha)
                assertTrue("no licence beside ${file.path}", File(assets, "preview/$id.OFL.txt").isFile)
                assertTrue("${file.path} is ${file.length()} bytes, over the 65,000 a preview may cost", file.length() <= 65_000)
                total += file.length()
                files++
                perRole[role] = (perRole[role] ?: 0) + 1
            }
        }
        assertEquals("the picker draws 41 previews", 41, files)
        assertEquals("22 families letter balloons", 22, perRole["dialogue"])
        assertEquals("12 families letter sound effects", 12, perRole["sfx"])
        assertEquals("7 families letter captions", 7, perRole["caption"])
        assertTrue("the previews cost $total bytes together, over the 520,000 the plan allows", total <= 520_000L)
        assertTrue("the previews cost $total bytes, far below what the picker needs", total > 400_000L)
    }

    /**
     * Every family carries the file it is downloaded from, with the size and the hash the pinned commit serves: a wrong
     * or moved file has to fail here rather than on his phone, and a full download is the number the plan promised.
     */
    @Test fun everyFamilyCarriesItsPinnedDownload() {
        var total = 0L
        for (e in entries) {
            val url = e.downloadUrl ?: throw AssertionError("${e.id} has no download url")
            assertTrue("${e.id} is not pinned to an https file: $url", url.startsWith("https://"))
            assertTrue("${e.id} has no size", e.downloadSize > 0)
            val hash = e.downloadSha256.orEmpty()
            assertEquals("${e.id} has no pinned SHA-256", 64, hash.length)
            assertTrue("${e.id}'s SHA-256 is not hex: $hash", hash.all { it in "0123456789abcdef" })
            // Brackets in a variable font's file name must be percent-encoded, or the URL is a different one.
            assertFalse("${e.id}'s url carries a raw bracket: $url", url.contains('[') || url.contains(']'))
            total += e.downloadSize
        }
        assertEquals("a full download is not the 9,502,504 bytes the plan measured", 9_502_504L, total)
    }

    /** A shipped family has its files; a downloaded one has none until he downloads it. Never both, never neither. */
    @Test fun aFamilyIsEitherShippedOrDownloaded() {
        for (e in entries) {
            if (e.bundled) {
                assertTrue("${e.id} is marked shipped but names no file", e.files.isNotEmpty())
                for ((style, file) in e.files) {
                    assertTrue("missing shipped ${e.id}/$style at $file", File(assets, file).isFile)
                }
                assertTrue("${e.id} is shipped but cannot letter", StudioFonts.canLetter(e))
            } else {
                assertTrue("${e.id} is downloaded but already names a lettering file", e.files.isEmpty())
                assertTrue("${e.id} cannot resolve its pinned download", e.download != null)
                assertFalse("${e.id} is downloaded and claims it can letter", StudioFonts.canLetter(e))
            }
        }
    }

    @Test fun localMatchingUsesTheOriginalFamilyNameAndNeedsEquality() {
        val amiri = cat("cat:amiri")
        val local = amiri.copy(id = "user:already-here", name = "My favourite font", family = "  ＡＭＩＲＩ  ")
        val partial = local.copy(id = "user:other", family = "Amiri Quran")
        assertEquals(mapOf(amiri.id to local), StudioFonts.localMatches(entries, listOf(local, partial)))
        assertTrue(StudioFonts.localMatches(entries, listOf(partial)).isEmpty())
    }

    @Test fun eitherKindOfFamilyNameCollisionPreventsLocalMatching() {
        val amiri = cat("cat:amiri")
        val local = amiri.copy(id = "user:first")
        val localTwin = local.copy(id = "user:second", family = " amiri ")
        val catalogueTwin = amiri.copy(id = "cat:another", family = "AMIRI")
        assertTrue(StudioFonts.localMatches(entries, listOf(local, localTwin)).isEmpty())
        assertTrue(StudioFonts.localMatches(entries + catalogueTwin, listOf(local)).isEmpty())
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
    /**
     * The rule for the four saved picks - the reader's font, and the Studio's dialogue, captions and sound effects -
     * when the family a pick names cannot letter a page.
     *
     * It resolves to Auto, silently: no sheet, no question, and the pick itself is not cleared. Auto is the app's own
     * default for that kind of text, which is Tajawal for Arabic dialogue and captions and Lalezar for Arabic sound
     * effects - not the phone's sans, which is what a pick the catalogue had lost used to fall to.
     */
    @Test fun aSavedPickThatCannotLetterResolvesToTheAppsOwnDefault() {
        val before = StudioFonts.roleFonts
        try {
            // One pick per kind of text, each naming a family this catalogue does not have at all.
            StudioFonts.roleFonts = RoleFonts("cat:gone_dialogue", "cat:gone_caption", "cat:gone_sfx")
            for ((role, auto) in listOf(
                FontRole.DIALOGUE to "cat:tajawal",
                FontRole.CAPTION to "cat:tajawal",
                FontRole.SFX to "cat:lalezar",
            )) {
                assertEquals(
                    "a saved ${role.name.lowercase()} that left the catalogue did not resolve to $auto",
                    auto, StudioFonts.defaultFor(Lang.AR, role),
                )
                assertEquals(
                    "the lettering path and defaultFor disagree about ${role.name.lowercase()}",
                    auto, StudioFonts.entryFor(StudioFonts.defaultId(Lang.AR, role), Lang.AR, role)?.id,
                )
            }
            // The reader's own pick is the fourth one, and the same rule answers it.
            assertEquals(
                "the reader's pick is not resolved the way dialogue is",
                "cat:tajawal", StudioFonts.entryFor("cat:gone_reader", Lang.AR, FontRole.DIALOGUE)?.id,
            )
            // A family the catalogue still has but this phone has not downloaded resolves the same way.
            StudioFonts.roleFonts = RoleFonts(dialogue = "cat:almarai")
            assertFalse("Almarai is on this phone in this test, so it proves nothing", StudioFonts.canLetter(cat("cat:almarai")))
            assertEquals(
                "a pick whose family is not on the phone did not resolve to the default",
                "cat:tajawal", StudioFonts.defaultFor(Lang.AR, FontRole.DIALOGUE),
            )
            // Outside Arabic the app's own default is the phone's sans, and the rule still answers Auto rather than an
            // Arabic family the page could not draw.
            assertEquals("a pick for a Japanese page did not resolve to the phone's sans", "sys:sans", StudioFonts.defaultFor(Lang.JA, FontRole.DIALOGUE))
            // A pick that can letter is left alone: this is a rule for what cannot, not a reset of what can.
            StudioFonts.roleFonts = RoleFonts(dialogue = "cat:tajawal")
            assertEquals("a pick that can letter was replaced", "cat:tajawal", StudioFonts.defaultFor(Lang.AR, FontRole.DIALOGUE))
        } finally {
            StudioFonts.roleFonts = before
        }
    }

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
