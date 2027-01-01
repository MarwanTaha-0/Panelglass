package com.smnexstudio.panelglass.core.render

import android.graphics.Paint
import android.text.TextPaint
import com.smnexstudio.panelglass.core.model.Lang
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The line spacing a language is drawn with.
 *
 * Arabic carries its marks above and below the line and crowds the line under it at the spacing that suits Latin and
 * Japanese, so it is drawn with more air: 1.15 against 0.95, his own number.
 * Every other language keeps what it has always had, and nothing here touches the size the text is fitted at - the
 * multiplier is the only difference.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TextFitTest {

    private fun paint() = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 40f }

    @Test
    fun arabicIsDrawnWithMoreAirAndEveryOtherLanguageIsNot() {
        assertEquals(1.15f, TextFit.lineSpacingFor(Lang.AR), 0.001f)
        assertEquals(0.95f, TextFit.lineSpacingFor(Lang.EN), 0.001f)
        assertEquals(0.95f, TextFit.lineSpacingFor(Lang.JA), 0.001f)
        assertEquals(0.95f, TextFit.lineSpacingFor(Lang.KO), 0.001f)
    }

    /** The same text at the same size and width: the Arabic spacing is taller, and it is the spacing that made it so. */
    @Test
    fun theArabicSpacingIsTallerAtTheSameSizeAndWidth() {
        val text = "مرحبا بالعالم مرحبا بالعالم"
        val arabic = TextFit.layout(text, 200, paint(), rtl = true, spacing = TextFit.lineSpacingFor(Lang.AR))
        val latin = TextFit.layout(text, 200, paint(), rtl = true, spacing = TextFit.lineSpacingFor(Lang.EN))

        assertTrue("the text wraps: ${arabic.lineCount} line(s)", arabic.lineCount >= 2)
        assertEquals("the same text, the same width", latin.lineCount, arabic.lineCount)
        assertTrue(
            "1.15 is taller than 0.95: ${arabic.height} against ${latin.height}",
            arabic.height > latin.height,
        )
    }

    /**
     * A floor the box cannot hold gives way, and the line stays inside the shape it was given.
     *
     * The readable floor is a preference: a unit on a 940 px page asks for 23 px, and a balloon whose half holds fourteen
     * rows cannot take it. Lettered at the floor anyway, the Arabic ran over the balloon's outline and onto the page
     * beside it - pages 29 and 30 of chapter 377 - which is the case this pins. The fit goes below the floor until the
     * line fits, and the box wins.
     */
    @Test
    fun aFloorTheBoxCannotHoldGivesWayInsteadOfOverflowing() {
        val tp = paint()
        val w = 60
        val h = 18
        val text = "a line that needs far more room than this box has"
        val layout = TextFit.fit(text, w, h, tp, maxSize = 24f, minSize = 23f)
        assertTrue("the line fits the box it was given: ${layout.height} of $h", layout.height <= h)
        assertTrue("and no word is wider than the box: ${TextFit.longestWord(text, tp)} of $w", TextFit.longestWord(text, tp) <= w)
        assertTrue("the floor was given up, not enforced: ${tp.textSize}", tp.textSize < 23f)
    }
}
