package com.smnexstudio.panelglass.core.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.FontRole
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.UserFont
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.ceil

/**
 * The previews as shipped, drawn: a preview is a real subset of its family, and it is never a font a page can be
 * lettered with.
 *
 * That a preview shapes its sentence exactly as the full font does - same clusters, same advances, same offsets, marks
 * and joins included - is checked at build time by `tools/fonts/check_previews.py`, which has HarfBuzz and the full file
 * to compare against. What is checked here is what the phone shows: the row's own face draws the role's sentence, it is
 * not the fallback drawing it, the mark came through, and an entry that names a preview cannot letter a page - a page
 * given one is lettered in the fallback, pixel for pixel.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class PreviewFaceTest {
    private val assets = File("src/main/assets/fonts")
    private val entries = StudioFonts.parse(File(assets, "catalogue.json").readText())

    @Before fun setUp() {
        StudioFonts.init(ApplicationProvider.getApplicationContext())
        StudioFonts.setUserFonts(emptyList())
        StudioFonts.roleFonts = null
    }

    @After fun tearDown() {
        StudioFonts.setUserFonts(emptyList())
        StudioFonts.roleFonts = null
    }

    private fun paint(face: Typeface) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = face
        textSize = 48f
        color = Color.BLACK
    }

    private fun draw(face: Typeface, text: String): Bitmap {
        val paint = paint(face)
        val bitmap = Bitmap.createBitmap(ceil(paint.measureText(text)).toInt().coerceAtLeast(1) + 12, 96, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawText(text, 6f, 64f, paint)
        return bitmap
    }

    private fun width(face: Typeface, text: String): Float = paint(face).measureText(text)

    private fun ink(bitmap: Bitmap): Int {
        var ink = 0
        for (x in 0 until bitmap.width) for (y in 0 until bitmap.height) if (bitmap.getPixel(x, y) != 0) ink++
        return ink
    }

    private fun samePixels(a: Bitmap, b: Bitmap): Boolean {
        if (a.width != b.width || a.height != b.height) return false
        for (x in 0 until a.width) for (y in 0 until a.height) if (a.getPixel(x, y) != b.getPixel(x, y)) return false
        return true
    }

    private fun sans(): Typeface = StudioFonts.typeface("${FontEntry.SYS}sans", Lang.AR, false, false, FontRole.DIALOGUE)

    /** Every family, every role it serves: the row's own sentence, drawn in the family's own face. */
    @Test fun everyPreviewDrawsItsOwnSentenceInItsOwnFace() {
        for (entry in entries) for (role in entry.roles) {
            val face = StudioFonts.previewFace(entry.id, role)
                ?: throw AssertionError("${entry.id} suits $role and has no preview face for it")
            val line = StudioFonts.sample(Lang.AR, role)
            val drawn = draw(face, line)
            val previewInk = ink(drawn)
            assertTrue("${entry.id}/$role drew nothing for its own sentence", previewInk > 200)
            val fallback = draw(sans(), line)
            assertTrue(
                "${entry.id}/$role drew its sentence exactly as the phone's own font does, so the preview is not drawing it",
                previewInk != ink(fallback) || drawn.width != fallback.width,
            )
        }
    }

    /** A shipped family's preview draws its sentence exactly as the full file beside it does: nothing fell through. */
    @Test fun aBundledFamilysPreviewDrawsExactlyWhatItsFullFileDraws() {
        val bundled = entries.filter { it.bundled }
        assertEquals("the catalogue no longer ships two families", 2, bundled.size)
        for (entry in bundled) for (role in entry.roles) {
            val face = StudioFonts.previewFace(entry.id, role) ?: throw AssertionError("${entry.id}/$role has no preview")
            val line = StudioFonts.sample(Lang.AR, role)
            val full = StudioFonts.typeface(entry.id, Lang.AR, false, false, role)
            val fromPreview = ink(draw(face, line))
            val fromFull = ink(draw(full, line))
            assertEquals(
                "${entry.id}/$role draws its sentence at a different width from its own full file, so the preview lost something",
                width(full, line),
                width(face, line),
                0.5f,
            )
            assertTrue(
                "${entry.id}/$role draws $fromPreview ink where its own full file draws $fromFull, so the preview lost something",
                kotlin.math.abs(fromPreview - fromFull) <= fromFull / 50,
            )
        }
    }

    /** The tanween in the dialogue sentence is in the subset: the same letters with the mark leave more ink. */
    @Test fun everyDialoguePreviewCarriesTheTanween() {
        val dialogue = entries.filter { FontRole.DIALOGUE in it.roles }
        assertEquals("the catalogue no longer offers 22 dialogue families", 22, dialogue.size)
        for (entry in dialogue) {
            val face = StudioFonts.previewFace(entry.id, FontRole.DIALOGUE) ?: throw AssertionError("${entry.id} has no preview")
            assertTrue(
                "${entry.id} lost the tanween mark from its dialogue preview",
                ink(draw(face, "مهلًا")) > ink(draw(face, "مهلا")),
            )
        }
    }

    /**
     * The wall, over the catalogue as shipped: a family that is not on the phone lettered nothing, and what the lettering
     * path answers for it is the language's default, never its preview.
     */
    @Test fun noCatalogueFamilyLettersWithItsPreview() {
        for (entry in entries) {
            val role = entry.roles.first()
            val drawn = StudioFonts.resolveFace(entry.id, Lang.AR, false, false, role)
            if (entry.bundled) {
                assertTrue("${entry.id} is shipped and cannot letter", StudioFonts.canLetter(entry))
                assertEquals("${entry.id} is shipped and drew something else", entry.id, drawn.entry.id)
                continue
            }
            assertFalse("${entry.id} can letter before its file is downloaded", StudioFonts.canLetter(entry))
            assertEquals(
                "${entry.id} is not downloaded and did not fall to the Arabic default",
                StudioFonts.defaultFor(Lang.AR, role),
                drawn.entry.id,
            )
        }
    }

    /**
     * The wall, driven by a file: a font whose only file is a real preview asset is not a font that can letter, and a page
     * given it is lettered in the fallback, pixel for pixel.
     */
    @Test fun aFontWhoseOnlyFileIsAPreviewCannotLetterAPage() {
        val preview = "preview/amiri.dialogue.ttf"
        assertTrue("the fixture $preview is not shipped", File(assets, preview).isFile)
        StudioFonts.setUserFonts(
            listOf(UserFont("user:smuggled", "Smuggled", "Smuggled", mapOf("regular" to preview), setOf("arabic"))),
        )
        val smuggled = StudioFonts.find("user:smuggled") ?: throw AssertionError("the fixture font was not registered")
        assertFalse("a font whose only file is a preview claimed it could letter", StudioFonts.canLetter(smuggled))

        val line = StudioFonts.sample(Lang.AR, FontRole.DIALOGUE)
        val page = StudioFonts.typeface(smuggled.id, Lang.AR, false, false, FontRole.DIALOGUE)
        val previewFace = StudioFonts.previewFace("cat:amiri", FontRole.DIALOGUE)
            ?: throw AssertionError("amiri has no dialogue preview face")
        assertFalse("the page was lettered with the preview", samePixels(draw(page, line), draw(previewFace, line)))
        assertTrue(
            "the page was not lettered in the fallback",
            samePixels(draw(page, line), draw(StudioFonts.typeface(null, Lang.AR, false, false, FontRole.DIALOGUE), line)),
        )
    }

    /** A role a family does not serve has no preview, and asking for one is not an error. */
    @Test fun aRoleAFamilyDoesNotServeHasNoPreviewFace() {
        val sfx = entries.first { FontRole.SFX in it.roles && FontRole.DIALOGUE !in it.roles }
        assertNull("a sound-effect family has a dialogue preview", StudioFonts.previewFace(sfx.id, FontRole.DIALOGUE))
        assertNull("an unknown id has a preview", StudioFonts.previewFace("cat:nothing_here", FontRole.DIALOGUE))
    }
}
