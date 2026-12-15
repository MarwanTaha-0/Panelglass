package com.smnexstudio.panelglass.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Which model id a provider is called with, and what a stored id that is no longer offered reads as. */
class SettingsModelTest {

    @Test
    fun aRetiredGeminiModelFallsBackToTheCurrentDefault() {
        val settings = Settings(models = mapOf(EngineId.GEMINI to "gemini-2.5-flash"))
        assertEquals("gemini-flash-latest", settings.modelFor(EngineId.GEMINI))
    }

    /** Another server may serve a model Gemini retired under the same name; its own address is not Gemini's list. */
    @Test
    fun anotherServerKeepsAModelIdGeminiRetired() {
        val settings = Settings(models = mapOf(EngineId.CUSTOM to "gemini-2.5-flash"))
        assertEquals("gemini-2.5-flash", settings.modelFor(EngineId.CUSTOM))
    }

    @Test
    fun aModelTheUserTypedIsKeptTrimmed() {
        assertEquals("my-model", Settings(models = mapOf(EngineId.CUSTOM to "  my-model  ")).modelFor(EngineId.CUSTOM))
    }

    @Test
    fun nothingStoredReadsAsTheProvidersOwnDefault() {
        assertEquals("gemini-flash-latest", Settings().modelFor(EngineId.GEMINI))
        assertEquals("", Settings().modelFor(EngineId.CUSTOM))
    }

    /**
     * The images-or-text switch reaches both paths through the same setting, and only an engine that can read a crop
     * acts on it.
     */
    @Test
    fun theImagesSwitchReachesTheRequestAndOnlyAVisionEngineUsesIt() {
        // Off is the default: the on-device OCR reads the lettering and the engine is sent words.
        assertFalse(Settings(readerEngineId = EngineId.GEMINI).resolve(null).readsCrops)
        // On, with Gemini, the request reads its lettering from the crops.
        assertTrue(Settings(readerEngineId = EngineId.GEMINI, sendImagesToEngine = true).resolve(null).readsCrops)
        // On with an engine that cannot read a picture changes nothing: there is no crop to send.
        assertFalse(Settings(readerEngineId = EngineId.GOOGLE, sendImagesToEngine = true).resolve(null).readsCrops)
        assertFalse(Settings(readerEngineId = EngineId.CUSTOM, sendImagesToEngine = true).resolve(null).readsCrops)
    }
}
