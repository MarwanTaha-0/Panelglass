package com.smnexstudio.panelglass.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

/**
 * The render flags in the patch-cache key. Changing the sound-effect mode, the free-text mode or the patch quality
 * changes the pixels a patch holds, so it must change the key: without this a page already in the cache kept the
 * rendering made under the old setting and the setting looked like it did nothing.
 */
class RenderKeyTest {
    private fun cfg(
        sfx: SfxMode = SfxMode.SKIP,
        free: FreeTextMode = FreeTextMode.OVERLAY,
        quality: Int = 100,
    ) = TranslateConfig(
        src = Lang.JA, tgt = Lang.AR, engineId = EngineId.GEMINI,
        sfxMode = sfx, freeTextMode = free, patchQuality = quality,
    )

    @Test fun theSameSettingsGiveTheSameKey() {
        assertEquals(RenderKey.of(cfg()), RenderKey.of(cfg()))
    }

    @Test fun theSoundEffectModeChangesTheKey() {
        assertNotEquals(RenderKey.of(cfg()), RenderKey.of(cfg(sfx = SfxMode.REPLACE)))
    }

    @Test fun theFreeTextModeChangesTheKey() {
        val base = RenderKey.of(cfg())
        assertNotEquals(base, RenderKey.of(cfg(free = FreeTextMode.OFF)))
        assertNotEquals(base, RenderKey.of(cfg(free = FreeTextMode.ERASE)))
    }

    @Test fun thePatchQualityChangesTheKey() {
        assertNotEquals(RenderKey.of(cfg(quality = 100)), RenderKey.of(cfg(quality = 60)))
    }
}
