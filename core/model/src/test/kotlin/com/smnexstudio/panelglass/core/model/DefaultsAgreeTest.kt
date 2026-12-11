package com.smnexstudio.panelglass.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * The two defaults, written down so a change to either is a decision and not a tidy-up.
 *
 * They disagree on purpose: a [TranslateConfig] built without a [Settings] leaves sound effects as drawn and overlays
 * free text, while a [Settings] letters effects and erases free text. Tidying them into agreement changes what the app
 * draws, which is why the comment above each says which one it is and why they differ.
 */
class DefaultsAgreeTest {
    @Test
    fun theSettingsDefaultLettersSoundEffectsAndErasesFreeText() {
        val settings = Settings()
        assertEquals(SfxMode.REPLACE, settings.sfxMode)
        assertEquals(FreeTextMode.ERASE, settings.freeTextMode)
    }

    @Test
    fun theBareRequestLeavesSoundEffectsDrawnAndOverlaysFreeText() {
        val config = TranslateConfig(src = Lang.JA, tgt = Lang.EN, engineId = EngineId.GOOGLE)
        assertEquals(SfxMode.SKIP, config.sfxMode)
        assertEquals(FreeTextMode.OVERLAY, config.freeTextMode)
    }
}
