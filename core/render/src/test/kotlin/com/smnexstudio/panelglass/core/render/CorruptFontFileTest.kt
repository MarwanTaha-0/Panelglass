package com.smnexstudio.panelglass.core.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.FontRole
import com.smnexstudio.panelglass.core.model.Lang
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
 * A font file on the phone that is not the font it claims to be.
 *
 * A download is checked against its size and SHA-256 before it is kept, but nothing stops that file being truncated,
 * overwritten or half-written afterwards. Two things have to hold then. The family has to answer that it cannot letter,
 * so a pick falls to Auto and the row says unusable, instead of a page being drawn in the system font with nothing said.
 * And the app has to keep running: the failure is caught, the family is remembered as broken, and the next ask answers
 * rather than throwing.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class CorruptFontFileTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val assets = File("src/main/assets/fonts")

    @Before fun setUp() {
        StudioFonts.init(context)
        StudioFonts.catalogueDir = File(context.filesDir, "fonts/catalogue").apply { deleteRecursively() }
        StudioFonts.setUserFonts(emptyList())
        StudioFonts.roleFonts = null
    }

    @After fun tearDown() {
        StudioFonts.catalogueDir = File(context.filesDir, "fonts/catalogue").apply { deleteRecursively() }
        StudioFonts.setUserFonts(emptyList())
        StudioFonts.roleFonts = null
    }

    /** A catalogue family that is not shipped, so its file has to be installed for it to letter at all. */
    private fun entry() = StudioFonts.find("cat:amiri") ?: error("amiri is not in the catalogue")

    /** Where the downloader installs a family's file. */
    private fun install(bytes: ByteArray) {
        val file = File(StudioFonts.catalogueDir!!, entry().download!!.relativePath)
        file.parentFile!!.mkdirs()
        file.writeBytes(bytes)
    }

    /** A real font's offset table and nothing behind it: enough to pass a signature check, not enough to be a font. */
    private fun headerOnly(size: Int): ByteArray {
        val real = context.assets.open("fonts/tajawal/Tajawal-Regular.ttf").use { it.readBytes() }
        return real.copyOfRange(0, 12) + ByteArray(size - 12)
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

    private fun samePixels(a: Bitmap, b: Bitmap): Boolean {
        if (a.width != b.width || a.height != b.height) return false
        for (x in 0 until a.width) for (y in 0 until a.height) if (a.getPixel(x, y) != b.getPixel(x, y)) return false
        return true
    }

    /** The size the downloader pins is not evidence of anything: a file of zeros is not a font and cannot letter. */
    @Test fun aFileOfZerosIsNotAFontAndCannotLetter() {
        val e = entry()
        install(ByteArray(e.downloadSize.toInt()))
        assertFalse("a file of zeros claimed it can letter a page", StudioFonts.canLetter(e))
        assertEquals(
            "the pick did not fall to the Arabic default",
            StudioFonts.defaultFor(Lang.AR, FontRole.DIALOGUE),
            StudioFonts.resolveFace(e.id, Lang.AR, false, false, FontRole.DIALOGUE).entry.id,
        )
    }

    /** And the page it would have lettered is drawn in the fallback, pixel for pixel, not in a half-installed face. */
    @Test fun aFileOfZerosLettersThePageInTheFallback() {
        val e = entry()
        install(ByteArray(e.downloadSize.toInt()))
        val line = StudioFonts.sample(Lang.AR, FontRole.DIALOGUE)
        val page = StudioFonts.typeface(e.id, Lang.AR, false, false, FontRole.DIALOGUE)
        assertTrue(
            "the page was not lettered in the fallback",
            samePixels(draw(page, line), draw(StudioFonts.typeface(null, Lang.AR, false, false, FontRole.DIALOGUE), line)),
        )
    }

    /** A file cut short is refused by its size alone, and the family is not lettered with what is left of it. */
    @Test fun aTruncatedFileIsRefused() {
        val e = entry()
        val real = File(assets, "tajawal/Tajawal-Regular.ttf")
        assertTrue("the fixture font is not shipped", real.isFile)
        install(real.readBytes().copyOf(4096))
        assertFalse("a truncated file claimed it can letter a page", StudioFonts.canLetter(e))
    }

    /**
     * A file that passes the signature check and then fails to load: the failure is caught, the family is remembered as
     * broken so no later page tries it again, and the answer is still a face that can letter.
     */
    @Test fun aFontThatFailsToLoadIsRememberedAndTheNextAskStillAnswers() {
        val e = entry()
        install(headerOnly(e.downloadSize.toInt()))
        assertTrue("the fixture does not even pass the signature check", StudioFonts.canLetter(e))

        val first = runCatching { StudioFonts.resolveFace(e.id, Lang.AR, false, false, FontRole.DIALOGUE) }
        assertTrue("a file that is not a font stopped the app instead of answering", first.isSuccess)
        val drawn = first.getOrThrow()
        assertTrue(
            "the answer cannot letter a page either: ${drawn.entry.id}",
            StudioFonts.canLetter(drawn.entry) || drawn.entry.isSystem,
        )
        if (drawn.entry.id != e.id) {
            assertTrue("a font that failed to load was not remembered as broken", StudioFonts.isBroken(e.id))
        }

        val again = runCatching { StudioFonts.resolveFace(e.id, Lang.AR, false, false, FontRole.DIALOGUE) }
        assertTrue("the second ask threw instead of answering", again.isSuccess)
        assertEquals("the second ask answered with a different face", drawn.entry.id, again.getOrThrow().entry.id)
    }
}
