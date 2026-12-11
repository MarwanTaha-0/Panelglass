package com.smnexstudio.panelglass.core.model

import org.junit.jupiter.api.Assertions.assertEquals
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
}
