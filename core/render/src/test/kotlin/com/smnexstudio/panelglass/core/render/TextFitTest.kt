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
}
