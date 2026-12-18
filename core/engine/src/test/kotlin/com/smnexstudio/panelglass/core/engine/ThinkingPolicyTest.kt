package com.smnexstudio.panelglass.core.engine

import com.smnexstudio.panelglass.core.engine.llm.ThinkingPolicy
import com.smnexstudio.panelglass.core.engine.llm.ThinkingState
import com.smnexstudio.panelglass.core.model.CustomProvider
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * The four states a route can be in, asserted where they are decided.
 *
 * This is the structure the providers beyond Gemini will be added to one verified row at a time: a state and the fields
 * to send for it, keyed on the route and - where a provider documents it - the model. Until such a row exists a provider
 * is UNKNOWN, which is not a claim about the model: it means the app probes and believes the reply, not the request.
 */
class ThinkingPolicyTest {
    @Test
    fun onlyThe25FlashModelsAreADocumentedDisable() {
        assertEquals(ThinkingState.DISABLE, ThinkingPolicy.gemini("gemini-2.5-flash").state)
        assertEquals(ThinkingState.DISABLE, ThinkingPolicy.gemini("gemini-2.5-flash-lite").state)
    }

    @Test
    fun everyModelThatCannotBeTurnedOffIsAReduceAndNeverADisable() {
        for (id in listOf("gemini-2.5-pro", "gemini-3-flash", "gemini-3.5-flash", "gemini-3.8-flash", "gemini-3.1-pro", "gemini-4-carbon", "gemini-helium")) {
            assertEquals(ThinkingState.REDUCE, ThinkingPolicy.gemini(id).state, id)
        }
    }

    @Test
    fun aModelWithNoThinkingControlIsTheProviderDefault() {
        assertEquals(ThinkingState.DEFAULT, ThinkingPolicy.gemini("gemma-3-27b-it").state)
        assertEquals(ThinkingState.DEFAULT, ThinkingPolicy.gemini("gemini-experimental-xyz").state)
        assertEquals(emptyList<Any>(), ThinkingPolicy.gemini("gemma-3-27b-it").fields)
    }

    @Test
    fun aProviderWithNoVerifiedTableIsUnknownAndKeepsItsProbeLadder() {
        // DeepSeek is not in this list: its own address has a verified route-level toggle, asserted below.
        for (provider in listOf(CustomProvider.GPT, CustomProvider.CUSTOM, CustomProvider.OPENROUTER)) {
            assertEquals(ThinkingState.UNKNOWN, ThinkingPolicy.ask(provider, anthropic = false, model = "any-model").state, provider.name)
        }
        assertEquals(ThinkingState.UNKNOWN, ThinkingPolicy.ask(CustomProvider.CUSTOM, anthropic = true, model = "any").state)
        // The ladders themselves are unchanged: the generic route still starts on the effort field.
        assertEquals("reasoning_effort", ThinkingPolicy.ask(CustomProvider.CUSTOM, anthropic = false, model = "x").fields.first().first)
    }

    @Test
    fun openaiModelsAreAskForWhatTheirOwnPagesDocument() {
        // `none` on the ids whose pages document it, including a dated variant of the same model.
        for (id in listOf("gpt-5.4", "gpt-5.4-mini", "gpt-5.5", "gpt-5.6", "gpt-5.6-terra", "gpt-5.6-luna", "gpt-6.1-terra", "gpt-6-luna")) {
            val ask = ThinkingPolicy.ask(CustomProvider.GPT, false, id)
            assertEquals(ThinkingState.DISABLE, ask.state, id)
            // Exactly one value: these pages do not list `minimal`, so it is not offered as a fallback.
            assertEquals(listOf("reasoning_effort=none"), ask.fields.map { "${it.first}=${it.second.toString().trim('"')}" }, id)
        }
        // An id that only starts like a documented one is not that model.
        assertEquals(ThinkingState.UNKNOWN, ThinkingPolicy.ask(CustomProvider.GPT, false, "gpt-5.4-2026-01-15").state)
        // The models whose pages say `none` is rejected are asked for the lowest effort they document, never for none.
        for (id in listOf("gpt-6.1-sol", "gpt-6.2-sol", "gpt-6.2-astra", "gpt-6.3-astra")) {
            val ask = ThinkingPolicy.ask(CustomProvider.GPT, false, id)
            assertEquals(ThinkingState.REDUCE, ask.state, id)
            assertEquals(listOf("low"), ask.fields.map { it.second.toString().trim('"') }, id)
        }
        // An id nobody verified is unknown, and its ladder still starts on the effort field.
        assertEquals(ThinkingState.UNKNOWN, ThinkingPolicy.ask(CustomProvider.GPT, false, "gpt-4o-mini").state)
        assertEquals("reasoning_effort", ThinkingPolicy.ask(CustomProvider.GPT, false, "gpt-4o-mini").fields.first().first)
    }

    @Test
    fun grokModelsAreAskedForWhatItsOwnPagesDocument() {
        assertEquals(ThinkingState.DISABLE, ThinkingPolicy.ask(CustomProvider.GROK, false, "grok-4.3").state)
        for (id in listOf("grok-4.5", "grok-4.6", "grok-4.7")) {
            val ask = ThinkingPolicy.ask(CustomProvider.GROK, false, id)
            assertEquals(ThinkingState.REDUCE, ask.state, id)
            assertEquals(listOf("low"), ask.fields.map { it.second.toString().trim('"') }, id)
        }
        // 4.20's reasoning variants expose no effort options, and nothing else is guessed at.
        assertEquals(ThinkingState.UNKNOWN, ThinkingPolicy.ask(CustomProvider.GROK, false, "grok-4.20-reasoning").state)
    }

    @Test
    fun deepSeeksOwnAddressIsADocumentedToggle() {
        assertEquals(ThinkingState.DISABLE, ThinkingPolicy.ask(CustomProvider.DEEPSEEK, false, "deepseek-chat").state)
        // The same model name on a relay is not DeepSeek's route, so it is unknown there.
        assertEquals(ThinkingState.UNKNOWN, ThinkingPolicy.ask(CustomProvider.CUSTOM, false, "deepseek-chat").state)
    }

    @Test
    fun theEngineAsksThePolicyForEveryRoute() {
        // The engine's own entry points are the policy's, so a row added there cannot be bypassed here.
        val engine = com.smnexstudio.panelglass.core.engine.llm.CustomOpenAiEngine(testSupport(), testKeyStore(), testSettings())
        assertEquals(ThinkingPolicy.gemini("gemini-3.6-flash").fields, engine.geminiThinking("gemini-3.6-flash"))
        assertEquals(
            ThinkingPolicy.ask(CustomProvider.CUSTOM, anthropic = false, model = "m").fields,
            engine.thinkingCandidates(CustomProvider.CUSTOM, anthropic = false, model = "m"),
        )
    }
}
