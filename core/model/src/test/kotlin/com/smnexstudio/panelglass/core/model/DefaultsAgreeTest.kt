package com.smnexstudio.panelglass.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * The two places a default is written down have to say the same thing.
 *
 * A run reads [Settings], and [TranslateConfig] is what the pipeline is handed; the two carried different defaults for
 * the same two fields, so a page's sound effects could be drawn one way by a run built from Settings and another way by
 * one built without it. This pins the agreement rather than either value, so changing the default in one place cannot
 * quietly leave the other behind.
 */
class DefaultsAgreeTest {

    @Test fun aTranslateConfigBuiltWithNoSettingsSaysWhatSettingsSays() {
        val s = Settings()
        val config = TranslateConfig(src = s.defaultSourceLang, tgt = s.defaultTargetLang, engineId = s.engineId)
        assertEquals(s.sfxMode, config.sfxMode, "sound effects")
        assertEquals(s.freeTextMode, config.freeTextMode, "free text")
        assertEquals(s.patchQuality, config.patchQuality, "patch quality")
        assertEquals(s.pagePixelBudget, config.pagePixelBudget, "page pixel budget")
        assertEquals(s.contextMode, config.contextMode, "context mode")
    }

    @Test fun resolveCarriesBothModesFromSettings() {
        val s = Settings(sfxMode = SfxMode.SKIP, freeTextMode = FreeTextMode.OFF)
        val resolved = s.resolve(null)
        assertEquals(SfxMode.SKIP, resolved.sfxMode)
        assertEquals(FreeTextMode.OFF, resolved.freeTextMode)
    }

    @Test fun theShippedDefaultsAreTheOnesTheAppRunsOn() {
        // Not a preference: a statement of what the code does today, so a change to it has to be a change here too.
        assertEquals(SfxMode.REPLACE, Settings().sfxMode)
        assertEquals(FreeTextMode.ERASE, Settings().freeTextMode)
    }
}
