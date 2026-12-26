package com.smnexstudio.panelglass

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.FontRole
import com.smnexstudio.panelglass.core.model.UserFont
import com.smnexstudio.panelglass.core.render.FontEntry
import com.smnexstudio.panelglass.core.render.StudioFonts
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * The two answers the backup layer asks the font layer about a restored pick, checked against the catalogue the app
 * ships and the lettering check itself.
 *
 * The point of these tests is that the seam cannot drift from what the renderer will actually do: "here" is
 * [StudioFonts.canLetter], so a family whose only file is a picker preview - the case that would quietly pass a weaker
 * "does the file exist" rule - answers not here, exactly as a page would refuse to be lettered with it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidFontPresenceTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val presence = AndroidFontPresence()

    private fun init() {
        StudioFonts.init(context)
        StudioFonts.catalogueDir = File(context.filesDir, "fonts/catalogue").apply { deleteRecursively() }
        StudioFonts.setUserFonts(emptyList())
        StudioFonts.roleFonts = null
    }

    @After fun tearDown() {
        StudioFonts.setUserFonts(emptyList())
        StudioFonts.roleFonts = null
    }

    /** A bundled family is a file the app ships: known and here, with the size the catalogue records for it. */
    @Test fun aBundledFamilyIsKnownAndHere() {
        init()
        val entry = StudioFonts.find("cat:tajawal") ?: error("tajawal is not in the catalogue")
        assertTrue("Tajawal is shipped with the app", entry.bundled)
        assertTrue("Tajawal is shipped with the app", presence.known("cat:tajawal"))
        assertTrue("Tajawal is shipped with the app", presence.here("cat:tajawal"))
        assertEquals("the size is the catalogue's own figure", entry.downloadSize, presence.size("cat:tajawal"))
    }

    /** A family offered for download is known and not here until its file lands, and carries the size to show first. */
    @Test fun aDownloadableFamilyIsKnownButNotHereUntilItsFileLands() {
        init()
        val entry = StudioFonts.find("cat:amiri") ?: error("amiri is not in the catalogue")
        assertTrue(presence.known("cat:amiri"))
        assertFalse("no file has been downloaded yet", presence.here("cat:amiri"))
        assertEquals(entry.downloadSize, presence.size("cat:amiri"))

        val file = File(StudioFonts.catalogueDir, entry.download!!.relativePath)
        file.parentFile!!.mkdirs()
        file.writeBytes(fontBytes(entry.downloadSize.toInt()))
        assertTrue("the installed file is what makes a family here", presence.here("cat:amiri"))
    }

    /**
     * A real font's bytes padded to [size]: a file that really landed, at the size the catalogue pins. The downloader
     * checks the hash on the way in; the lettering path only sees the size and that the file starts like a font.
     */
    private fun fontBytes(size: Int): ByteArray =
        context.assets.open("fonts/tajawal/Tajawal-Regular.ttf").use { it.readBytes() }.copyOf(size)

    /**
     * A file of the right length with nothing but zeros in it is not a font, so it is not "here" either: a corrupt file
     * must not be able to keep a pick that would letter in the fallback.
     */
    @Test fun aCorruptFileIsNotHereEvenAtTheRightSize() {
        init()
        val entry = StudioFonts.find("cat:amiri") ?: error("amiri is not in the catalogue")
        val file = File(StudioFonts.catalogueDir, entry.download!!.relativePath)
        file.parentFile!!.mkdirs()
        file.writeBytes(ByteArray(entry.downloadSize.toInt()))
        assertFalse("zeros are not a font", presence.here("cat:amiri"))
        assertFalse("the renderer would not letter with it", StudioFonts.canLetter(entry))
    }

    /** An id no catalogue has is not known, so the restore clears it instead of offering a download nothing serves. */
    @Test fun anIdNoCatalogueHasIsNeitherKnownNorHere() {
        init()
        assertFalse(presence.known("cat:dropped_from_a_later_version"))
        assertFalse(presence.here("cat:dropped_from_a_later_version"))
        assertEquals(0L, presence.size("cat:dropped_from_a_later_version"))
        assertFalse(presence.known("bundled:amiri"))
    }

    /**
     * The preview case: a font whose only file is a picker subset is not a font a page can be lettered with, so the seam
     * must say not here even though a file exists by that name. A weaker "is there a file" check would say here and the
     * restore would keep a pick that letters in the fallback.
     */
    @Test fun aFontWhoseOnlyFileIsAPreviewIsNotHere() {
        init()
        val smuggled = UserFont(
            id = "user:preview",
            displayName = "Preview only",
            family = "Preview only",
            files = mapOf("regular" to FontEntry.PREVIEW_DIR + "amiri.dialogue.ttf"),
            scripts = setOf("arabic"),
            role = FontRole.DIALOGUE,
        )
        StudioFonts.setUserFonts(listOf(smuggled))
        assertTrue("the row exists, so it is a font the app knows", presence.known(smuggled.id))
        assertFalse("a preview is not a lettering file", presence.here(smuggled.id))
    }

    /** Whatever the catalogue holds, the seam answers what the renderer would do with that family, and nothing else. */
    @Test fun hereIsTheLetteringCheckItself() {
        init()
        for (entry in StudioFonts.bundled) {
            assertEquals(entry.id, StudioFonts.canLetter(entry), presence.here(entry.id))
            assertTrue("the catalogue knows ${entry.id}", presence.known(entry.id))
        }
    }
}
