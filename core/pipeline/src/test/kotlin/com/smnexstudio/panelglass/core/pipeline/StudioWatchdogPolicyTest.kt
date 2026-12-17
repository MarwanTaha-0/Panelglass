package com.smnexstudio.panelglass.core.pipeline

import com.smnexstudio.panelglass.core.model.EngineId
import org.junit.Assert.assertEquals
import org.junit.Test

class StudioWatchdogPolicyTest {
    @Test fun onlyStudioLocalLanguageModelsGetSevenMinutesPerGroup() {
        for (engine in EngineId.entries) {
            val expected = when (engine) {
                EngineId.QWEN15_LOCAL, EngineId.GEMMA4_LOCAL -> 420_000L
                else -> 240_000L
            }
            assertEquals(engine.name, expected, TranslationPipeline.studioTranslationTimeoutMs(engine))
        }
        assertEquals("unchanged Reader default", 50_000L, TranslationPipeline.STAGE_TIMEOUT_MS)
    }
}
