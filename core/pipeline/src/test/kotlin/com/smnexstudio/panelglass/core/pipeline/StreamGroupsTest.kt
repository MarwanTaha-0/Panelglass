package com.smnexstudio.panelglass.core.pipeline

import com.smnexstudio.panelglass.core.model.EngineId
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * How one image's bubbles are sent to the engine: in small groups on the device, where a call is free and the first
 * patches can be drawn early, and in one call on a paid engine, where every call is billed.
 */
class StreamGroupsTest {

    @Test fun theOnDeviceEngineSendsTheFirstBubblesFirst() {
        assertEquals(listOf(listOf(0, 1, 2, 3), listOf(4, 5, 6, 7), listOf(8)), TranslationPipeline.regionGroups(EngineId.GOOGLE, 9))
    }

    @Test fun theOnDeviceModelKeepsItsGroups() {
        assertEquals(listOf(listOf(0, 1, 2, 3), listOf(4, 5)), TranslationPipeline.regionGroups(EngineId.QWEN15_LOCAL, 6))
    }

    @Test fun aPaidEngineGetsOneCallForTheWholeImage() {
        assertEquals(listOf((0 until 9).toList()), TranslationPipeline.regionGroups(EngineId.GEMINI, 9))
        assertEquals(listOf((0 until 9).toList()), TranslationPipeline.regionGroups(EngineId.CUSTOM, 9))
    }

    @Test fun aPageThatFitsInOneGroupIsOneCall() {
        assertEquals(listOf(listOf(0, 1, 2)), TranslationPipeline.regionGroups(EngineId.GOOGLE, 3))
        assertEquals(listOf(listOf(0)), TranslationPipeline.regionGroups(EngineId.GEMINI, 1))
    }
}
