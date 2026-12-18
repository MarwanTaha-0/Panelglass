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
        for (provider in listOf(CustomProvider.GPT, CustomProvider.CUSTOM, CustomProvider.OPENROUTER, CustomProvider.DEEPSEEK)) {
            assertEquals(ThinkingState.UNKNOWN, ThinkingPolicy.ask(provider, anthropic = false, model = "any-model").state, provider.name)
        }
        assertEquals(ThinkingState.UNKNOWN, ThinkingPolicy.ask(CustomProvider.CUSTOM, anthropic = true, model = "any").state)
        // The ladders themselves are unchanged: the generic route still starts on the effort field.
        assertEquals("reasoning_effort", ThinkingPolicy.ask(CustomProvider.CUSTOM, anthropic = false, model = "x").fields.first().first)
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
