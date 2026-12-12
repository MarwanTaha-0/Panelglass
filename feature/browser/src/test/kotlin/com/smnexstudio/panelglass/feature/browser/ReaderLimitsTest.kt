package com.smnexstudio.panelglass.feature.browser

import com.smnexstudio.panelglass.core.model.EngineId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** How long the reader lets one engine call run: shorter on a paid engine, whose stalls are the provider's. */
class ReaderLimitsTest {

    @Test
    fun aCloudEngineGivesUpAtTwentyFiveSeconds() {
        assertEquals(25_000L, readerEngineTimeoutMs(EngineId.GEMINI))
        assertEquals(25_000L, readerEngineTimeoutMs(EngineId.CUSTOM))
    }

    @Test
    fun theOnDeviceEnginesKeepThePipelinesOwnCap() {
        assertNull(readerEngineTimeoutMs(EngineId.GOOGLE))
        assertNull(readerEngineTimeoutMs(EngineId.QWEN15_LOCAL))
        assertNull(readerEngineTimeoutMs(EngineId.GEMMA4_LOCAL))
    }
}
