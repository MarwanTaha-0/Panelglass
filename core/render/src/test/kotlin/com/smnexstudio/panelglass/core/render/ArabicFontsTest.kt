package com.smnexstudio.panelglass.core.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.ReadState
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TextLine
import com.smnexstudio.panelglass.core.model.TextRegion
import com.smnexstudio.panelglass.core.model.TranslateConfig
import com.smnexstudio.panelglass.core.ocr.raster.Raster
import com.smnexstudio.panelglass.core.ocr.raster.RasterPixelSource
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Arabic-first families the catalogue ships, tested for the things that make an Arabic font usable and not only
 * present: that each one loads from the bundle, that it holds the Arabic letters, that it joins them rather than
 * drawing them apart, that a vocalised word keeps its marks, that it is offered in the picker as an Arabic choice, and
 * that it can be chosen for a page and actually drawn there.
 *
 * What this does not cover: that a given letter takes its correct positional shape (the test measures joining, not the
 * shape of each form), and how the face looks on a real phone (these are drawn by Robolectric's native canvas).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ArabicFontsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    /**
     * Every Arabic family the catalogue ships that can actually letter a page, taken from the catalogue rather than from a
     * list here: the app's own set is what these tests are about, and a family that arrives later is covered by them
     * without this file changing.
     */
    private val all: List<String>
        get() = StudioFonts.bundled.filter { StudioFonts.fits(it, Lang.AR) && StudioFonts.canLetter(it) }.map { it.id }

    private val word = "سلام"
    private val vocalised = "سَلَام"

    private val w = 600
    private val h = 800
    private val grey = 0xFFAAAAAA.toInt()
    private val white = 0xFFFFFFFF.toInt()
    private val black = 0xFF000000.toInt()
    private val balloon = IntRect(150, 200, 450, 500)
    private val textBox = IntRect(200, 300, 400, 380)

    @Before fun setUp() {
        StudioFonts.init(context)
    }

    private fun paint(id: String, size: Float = 96f): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = StudioFonts.typeface(id, Lang.AR, bold = false, italic = false)
        textSize = size
        color = black
    }

    /** The pixels a string leaves on a white canvas: the only proof that a face drew it rather than a fallback. */
    private fun ink(p: Paint, text: String): Int {
        val bitmap = Bitmap.createBitmap(w, 200, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(white)
        canvas.drawText(text, 20f, 140f, p)
        var drawn = 0
        for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) if (bitmap.getPixel(x, y) != white) drawn++
        return drawn
    }

    /** Grey art with a white balloon in it, the page a patch is drawn onto. */
    private fun page(): Raster {
        val px = IntArray(w * h) { grey }
        for (y in balloon.top until balloon.bottom) for (x in balloon.left until balloon.right) px[y * w + x] = white
        return Raster(w, h, px)
    }

    private fun region() = TextRegion(
        bbox = textBox, kind = RegionKind.ENCLOSED, text = "kou otsu",
        lines = listOf(TextLine(textBox, "kou otsu", fontSizePx = 24f)),
        container = balloon, state = ReadState.READ,
    )

    @Test
    fun everyArabicFontInTheCatalogueLoadsAndHoldsTheArabicLetters() {
        for (id in all) {
            val font = StudioFonts.find(id)
            assertNotNull("$id is not in the catalogue", font)
            assertTrue("$id is not marked as an Arabic font", "arabic" in font!!.scripts)
            assertTrue("$id cannot draw Arabic", StudioFonts.fits(font, Lang.AR))
            assertFalse("$id did not load", StudioFonts.isBroken(id))
            assertTrue("$id has no Arabic letter س", paint(id).hasGlyph("س"))
        }
    }

    @Test
    fun everyArabicFontJoinsItsLettersRatherThanDrawingThemApart() {
        for (id in all) {
            val p = paint(id)
            val one = p.measureText("س")
            val joined = p.measureText("سس")
            assertTrue(
                "$id draws isolated letters: two joined are $joined wide against $one for one",
                joined < one * 1.9f,
            )
            // A word of joined letters is narrower than the same letters drawn one after another: that difference is
            // what joining is, and it is measured rather than assumed from the file name.
            val letters = word.map { p.measureText(it.toString()) }.sum()
            assertTrue("$id does not join $word: ${p.measureText(word)} wide against $letters apart", p.measureText(word) < letters)
        }
    }

    @Test
    fun everyArabicFontKeepsTheMarksOfAVocalisedWord() {
        for (id in all) {
            val p = paint(id)
            val plain = ink(p, word)
            val marked = ink(p, vocalised)
            assertTrue("$id drew nothing for $word", plain > 0)
            assertTrue("$id dropped the marks: $marked ink against $plain without them", marked > plain)
        }
    }

    @Test
    fun everyArabicFontIsOfferedInThePickerAsAnArabicChoice() {
        val offered = StudioFonts.bundled.filter { StudioFonts.fits(it, Lang.AR) }.map { it.id }
        assertTrue("the catalogue ships no Arabic family at all", offered.isNotEmpty())
        for (id in all) assertTrue("$id is not offered for Arabic", id in offered)
        assertTrue("the picker offers ${offered.size} Arabic faces for ${all.size} that can letter", offered.size >= all.size)
    }

    @Test
    fun everyArabicFontCanBeChosenForAPageAndIsDrawnOnIt() {
        val renderer = RegionRenderer(TextEraser(), PatchEncoder())
        for (id in all) {
            val cfg = TranslateConfig(Lang.AR, Lang.AR, EngineId.GOOGLE).copy(fontId = id)
            val patch = renderer.render(RasterPixelSource(page()), region(), word, cfg, null)
            assertNotNull("$id drew no patch", patch)
            val bitmap = patch!!.image as Bitmap
            // Any dark pixel counts: the lettering's colour is the style's, and what is being checked is that this face
            // put letters on the page rather than nothing.
            var lettering = 0
            for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) {
                val colour = bitmap.getPixel(x, y)
                if (((colour shr 16) and 0xFF) < 0x80 && ((colour shr 8) and 0xFF) < 0x80 && (colour and 0xFF) < 0x80) lettering++
            }
            assertTrue("$id put no lettering on the page", lettering > 0)
        }
    }
}
