package com.smnexstudio.panelglass.core.engine

import com.smnexstudio.panelglass.core.engine.llm.CustomOpenAiEngine
import com.smnexstudio.panelglass.core.model.CustomProvider
import kotlinx.serialization.json.JsonElement
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

/**
 * What a Gemini entry is asked for on the OpenAI-compatible route, by model, from Google's own compatibility page.
 *
 * The page maps `reasoning_effort` onto each family's control and says plainly that thinking can be turned off on the
 * 2.5 models only: "you can set reasoning_effort to \"none\" for 2.5 models. Reasoning cannot be turned off for Gemini 3
 * or Gemini 4 models." So `none` is offered exactly where it disables, and a model that cannot be turned off is asked
 * for the lowest effort the same page lists for it - which is a reduction and is never recorded as off.
 *
 * https://ai.google.dev/gemini-api/docs/openai
 */
class GeminiCompatibleThinkingTest {
    private fun engine() = CustomOpenAiEngine(testSupport(), testKeyStore(), testSettings())

    private fun efforts(pairs: List<Pair<String, JsonElement>>): List<String> =
        pairs.map { (key, value) -> "$key=${value.toString().trim('"')}" }

    @Test
    fun a25FlashOrLiteIsAskedForATrueDisableAndNothingElse() {
        // gemini-2.5-flash is not here: it is deprecated and routes to a model that cannot be turned off, and is asked
        // for `low` alone (see ThinkingPolicyTest). The page documents `none` for the 2.5 models, so it is sent as the
        // one control - a second rung would be a format being tried, which is what the catalogue exists to stop.
        for (id in listOf("gemini-2.5-flash-lite", "gemini-2.5-flash-preview-09-2025")) {
            assertEquals(listOf("reasoning_effort=none"), efforts(engine().geminiThinking(id)), id)
        }
    }

    @Test
    fun a25ProIsAskedForTheLowestEffortItsPageListsAndNeverForOff() {
        for (id in listOf("gemini-2.5-pro", "gemini-2.5-pro-preview")) {
            val asked = efforts(engine().geminiThinking(id))
            assertEquals(listOf("reasoning_effort=low"), asked, id)
            assertNotEquals("reasoning_effort=none", asked.first(), "$id cannot be turned off")
        }
    }

    @Test
    fun aGemini3FlashIsAskedForTheOneLevelItsPageNamesAndNeverForOff() {
        // The table gives a `minimal` level to "Gemini 3 Flash" and "Gemini 3.1 Flash-Lite" by name; an id it does not
        // name is asked for `low`, which it lists for every family. `none` is never sent: Gemini 3 cannot be turned off.
        for (id in listOf("gemini-3-flash", "gemini-3-flash-preview", "gemini-3.1-flash-lite", "gemini-3.5-flash-lite", "gemini-3.6-flash")) {
            assertEquals(listOf("reasoning_effort=minimal"), efforts(engine().geminiThinking(id)), id)
        }
        // Its own thinking page names `gemini-3.8-flash` among the models `minimal` is not supported on, and does not
        // list `gemini-3.5-flash` at all, so both are asked for `low`.
        for (id in listOf("gemini-3.8-flash", "gemini-3.5-flash")) {
            assertEquals(listOf("reasoning_effort=low"), efforts(engine().geminiThinking(id)), id)
        }
        for (id in listOf("gemini-3-flash", "gemini-3.1-flash-lite", "gemini-3.5-flash", "gemini-3.6-flash", "gemini-3.8-flash")) {
            assertEquals(false, efforts(engine().geminiThinking(id)).contains("reasoning_effort=none"), "$id cannot be turned off")
        }
    }

    @Test
    fun theModelsWhoseLowestEffortIsLowAreAskedForLowAndNothingLower() {
        for (id in listOf("gemini-3.8-flash", "gemini-3.1-pro", "gemini-3.7-flash")) {
            assertEquals(listOf("reasoning_effort=low"), efforts(engine().geminiThinking(id)), id)
        }
    }

    @Test
    fun everyGemini4IsAskedForLowBecauseMinimalIsHeliumOnly() {
        // The page: minimal "is supported on gemini-helium ... and returns a 400 INVALID_ARGUMENT error on other Gemini 4
        // models", so no Gemini 4 id here is offered it; helium is the one exception, asserted on its own below.
        for (id in listOf("gemini-4-carbon", "gemini-4-neon", "gemini-4-hydrogen")) {
            val asked = efforts(engine().geminiThinking(id))
            assertEquals(listOf("reasoning_effort=low"), asked, id)
            assertEquals(false, asked.contains("reasoning_effort=minimal"), "$id would 400 on minimal")
        }
    }

    @Test
    fun anAliasIsAskedForTheOneLevelEveryFamilyAccepts() {
        // An alias resolves to whatever model is current, so it cannot be given a level only some families take. `low`
        // is the one the page lists in every column, and `none` is not offered because an alias may resolve to a model
        // that cannot be turned off.
        assertEquals(listOf("reasoning_effort=low"), efforts(engine().geminiThinking("gemini-flash-latest")))
        assertEquals(listOf("reasoning_effort=low"), efforts(engine().geminiThinking("gemini-pro-latest")))
    }

    @Test
    fun anIdTheRouteHasNoDocumentedAnswerForIsSentNoThinkingField() {
        // Not an alias Google names, and no number to read: unknown, so the provider default stands and no field is
        // guessed at. This is the state an arbitrary id on Google's host lands in.
        assertEquals(emptyList<String>(), efforts(engine().geminiThinking("gemini-experimental-xyz")))
        assertEquals(emptyList<String>(), efforts(engine().geminiThinking("")))
    }

    @Test
    fun gemini35FlashIsAskedForOneLevelAndNoneIsNeverTried() {
        val asked = efforts(engine().geminiThinking("gemini-3.5-flash"))
        assertEquals(listOf("reasoning_effort=low"), asked)
        assertEquals(false, asked.contains("reasoning_effort=none"), "a Gemini 3 model cannot be turned off: $asked")
    }

    @Test
    fun gemmaIsSentNoThinkingFieldAtAll() {
        // Neither route treats Gemma as a thinking model: the native engine sends it a plain request and the
        // compatibility page's effort table does not list it.
        assertEquals(emptyList<String>(), efforts(engine().geminiThinking("gemma-3-27b-it")))
    }

    @Test
    fun heliumGetsMinimalBecauseItIsTheOnlyGemini4ModelMinimalWorksOn() {
        // The page names it as the Gemini 4 model that takes `minimal` ("near-off"); it is the one row asked for it.
        assertEquals(listOf("reasoning_effort=minimal"), efforts(engine().geminiThinking("gemini-helium")))
    }

    @Test
    fun a25FlashIsAskedForOneControlAndARejectionIsNotMetWithAnother() {
        // What a refused `none` meets is the ordinary retry without the field, not a second effort value: the page
        // documents `none` for these models, and a documented control is sent as it stands.
        assertEquals(listOf("reasoning_effort=none"), efforts(engine().geminiThinking("gemini-2.5-flash-lite")))
    }

    @Test
    fun theDeprecated25FlashIsAskedForLowAloneAndNeverForNone() {
        val asked = efforts(engine().geminiThinking("gemini-2.5-flash"))
        assertEquals(listOf("reasoning_effort=low"), asked)
    }

    @Test
    fun aGeminiNamedModelOnAnotherRelayIsNotAskedInGeminisGrammar() {
        // The route decides the grammar, not the model's name: a relay that happens to serve a Gemini id is asked the
        // generic list, whose second rung is the chat template's switch - a field Gemini's own endpoint never documents.
        val generic = efforts(engine().thinkingCandidates(CustomProvider.CUSTOM, anthropic = false, model = "gemini-2.5-flash"))
        assertEquals(listOf("reasoning_effort=none", "chat_template_kwargs={\"enable_thinking\":false}", "enable_thinking=false", "reasoning_effort=minimal"), generic)
        // And the same id on Google's own route gets the one rung its deprecation leaves valid.
        assertEquals(listOf("reasoning_effort=low"), efforts(engine().geminiThinking("gemini-2.5-flash")))
    }
}
