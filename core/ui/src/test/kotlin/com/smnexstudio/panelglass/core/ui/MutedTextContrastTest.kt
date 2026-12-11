package com.smnexstudio.panelglass.core.ui

import com.smnexstudio.panelglass.core.model.AppTheme
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The quiet text has to be readable, in all eight themes.
 *
 * It used to be [PanelglassColors.inkFaint], which is a hairline colour: 2.6:1 on a white card, where a sentence needs
 * 4.5:1. The token is walked from it until it clears the line on both surfaces it can land on; this holds it there, so a
 * palette cannot be added with a muted line nobody can read.
 */
class MutedTextContrastTest {

    @Test fun everyThemeCanReadItsMutedTextOnACard() {
        for (theme in AppTheme.entries) {
            val c = colorsFor(theme)
            assertTrue(contrastRatio(c.mutedText, c.card) >= TEXT_CONTRAST, "$theme: muted text on its card")
        }
    }

    @Test fun everyThemeCanReadItsMutedTextOnTheGround() {
        for (theme in AppTheme.entries) {
            val c = colorsFor(theme)
            assertTrue(contrastRatio(c.mutedText, c.bg) >= TEXT_CONTRAST, "$theme: muted text on its ground")
        }
    }

    @Test fun theTokenIsNotJustTheHairlineItReplaced() {
        val c = colorsFor(AppTheme.DEFAULT)
        assertTrue(contrastRatio(c.inkFaint, c.card) < TEXT_CONTRAST, "inkFaint is the reason the token exists")
        assertTrue(contrastRatio(c.mutedText, c.card) >= TEXT_CONTRAST)
    }
}
