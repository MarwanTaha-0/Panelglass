package com.smnexstudio.panelglass.core.ui

import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.model.PrivateWindowTint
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

    /** A chip or a badge draws its line on [PanelglassColors.yellowTint], which is not the card under it. */
    @Test fun everyThemeCanReadItsMutedTextOnATint() {
        for (theme in AppTheme.entries) {
            val c = colorsFor(theme)
            assertTrue(contrastRatio(c.mutedText, c.yellowTint) >= TEXT_CONTRAST, "$theme: muted text on its tint")
        }
    }

    /**
     * The accent and the error are fills, and a fill used as a word is the same failure the hairline was: the link teal
     * read at 3.2:1 and the red at 1.3:1 on a light card. Both tokens walk the colour into a readable one, and the walk
     * has to hold on the ground as well as on the card, because a section label or a page's own text sits on the ground.
     */
    @Test fun everyThemeCanReadItsAccentAndItsErrorAsWords() {
        for (theme in AppTheme.entries) {
            val c = colorsFor(theme)
            assertTrue(contrastRatio(c.accentText, c.card) >= TEXT_CONTRAST, "$theme: accent text on its card")
            assertTrue(contrastRatio(c.accentText, c.bg) >= TEXT_CONTRAST, "$theme: accent text on its ground")
            assertTrue(contrastRatio(c.accentTextOnYellow, c.card) >= TEXT_CONTRAST, "$theme: the accent as a word on its card")
            assertTrue(contrastRatio(c.accentTextOnYellow, c.bg) >= TEXT_CONTRAST, "$theme: the accent as a word on its ground")
            assertTrue(contrastRatio(c.errorText, c.card) >= TEXT_CONTRAST, "$theme: error text on its card")
            assertTrue(contrastRatio(c.errorText, c.bg) >= TEXT_CONTRAST, "$theme: error text on its ground")
        }
    }

    /**
     * The private window runs its palette the other way round - its [PanelglassColors.ink] is the ground the chrome is
     * drawn on and its [PanelglassColors.bg] is the type that sits on it - so the quiet line there is the hairline
     * itself, and it has to be set for a night rather than for a pale card.
     */
    @Test fun everyNightCanReadItsQuietLine() {
        for (tint in PrivateWindowTint.entries) {
            val c = privateWindowColors(tint)
            assertTrue(contrastRatio(c.inkFaint, c.ink) >= TEXT_CONTRAST, "$tint: the quiet line on its night")
            assertTrue(contrastRatio(c.inkFaint, c.card) >= TEXT_CONTRAST, "$tint: the quiet line on its raised surface")
        }
    }

    @Test fun theTokenIsNotJustTheHairlineItReplaced() {
        val c = colorsFor(AppTheme.DEFAULT)
        assertTrue(contrastRatio(c.inkFaint, c.card) < TEXT_CONTRAST, "inkFaint is the reason the token exists")
        assertTrue(contrastRatio(c.mutedText, c.card) >= TEXT_CONTRAST)
    }
}
