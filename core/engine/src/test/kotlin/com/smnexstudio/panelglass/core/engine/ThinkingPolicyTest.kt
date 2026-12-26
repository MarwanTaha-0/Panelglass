package com.smnexstudio.panelglass.core.engine

import com.smnexstudio.panelglass.core.engine.llm.ThinkingPolicy
import com.smnexstudio.panelglass.core.engine.llm.ThinkingState
import com.smnexstudio.panelglass.core.model.CustomProvider
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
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
    fun onlyTheModelStillServedAsItselfIsADocumentedDisable() {
        // gemini-2.5-flash-lite is still served; gemini-2.5-flash is deprecated and its requests route to
        // gemini-3.5-flash-lite, which cannot be turned off, so it is not called a disable any more.
        assertEquals(ThinkingState.DISABLE, ThinkingPolicy.gemini("gemini-2.5-flash-lite").state)
        // The deprecated id routes to a model that cannot be turned off, so it is asked for the one value documented on
        // both sides of that route - never for `none`, which the replacement rejects.
        assertEquals(ThinkingState.REDUCE, ThinkingPolicy.gemini("gemini-2.5-flash").state)
        assertEquals(listOf("low"), ThinkingPolicy.gemini("gemini-2.5-flash").fields.map { it.second.toString().trim('"') })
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
        for (provider in listOf(CustomProvider.GPT, CustomProvider.CUSTOM, CustomProvider.OPENROUTER, CustomProvider.GROK)) {
            assertEquals(ThinkingState.UNKNOWN, ThinkingPolicy.ask(provider, anthropic = false, model = "any-model").state, provider.name)
        }
        // A relay keeps its bounded ladder; a first-party route with no documented control sends nothing.
        assertEquals("reasoning_effort", ThinkingPolicy.ask(CustomProvider.CUSTOM, false, "any-model").fields.first().first)
        assertEquals(emptyList<Any>(), ThinkingPolicy.ask(CustomProvider.GPT, false, "any-model").fields)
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
        // An id nobody verified gets no effort value at all: the provider default stands.
        assertEquals(ThinkingState.UNKNOWN, ThinkingPolicy.ask(CustomProvider.GPT, false, "gpt-4o-mini").state)
        assertEquals(emptyList<Any>(), ThinkingPolicy.ask(CustomProvider.GPT, false, "gpt-4o-mini").fields)
    }

    @Test
    fun openAisDatedSnapshotsAreTheirOwnRowsOnlyWhereTheirPagePrintsThem() {
        // Both pages print the id beside "Copy model ID" and the same effort line as the undated name, so both are sent
        // `none` once. A dated id nobody printed is not treated as its undated model.
        for (id in listOf("gpt-5.5-2026-04-23", "gpt-5.4-mini-2026-03-17")) {
            val ask = ThinkingPolicy.ask(CustomProvider.GPT, anthropic = false, model = id)
            assertEquals(ThinkingState.DISABLE, ask.state, id)
            assertEquals("reasoning_effort=none", ask.fields.single().let { "${it.first}=${it.second.toString().trim('"')}" }, id)
        }
        assertEquals(ThinkingState.UNKNOWN, ThinkingPolicy.ask(CustomProvider.GPT, anthropic = false, model = "gpt-5.5-2026-01-01").state)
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
    fun deepSeeksOwnModelsGetItsDocumentedToggleWithoutAProbe() {
        // Its Chat Completions reference gives `thinking.type` exactly two values, `enabled` and `disabled`, and names
        // its models: for those ids the toggle is documented, so it is the row and nothing is probed.
        for (id in listOf("deepseek-flash", "deepseek-v4-flash", "deepseek-v4-pro", "deepseek-v4-flash-vision-exp")) {
            val ask = ThinkingPolicy.ask(CustomProvider.DEEPSEEK, anthropic = false, model = id)
            assertEquals(ThinkingState.DISABLE, ask.state, id)
            assertEquals("""{"type":"disabled"}""", ask.fields.single().second.toString(), id)
        }
        // An id its reference does not name keeps the route's control but is still probed.
        assertEquals(ThinkingState.UNKNOWN, ThinkingPolicy.ask(CustomProvider.DEEPSEEK, anthropic = false, model = "deepseek-other").state)
    }

    @Test
    fun deepSeeksOwnAddressIsADocumentedToggle() {
        // Documented for the route, not confirmed per model: the field is sent and the state says so.
        assertEquals(ThinkingState.UNKNOWN, ThinkingPolicy.ask(CustomProvider.DEEPSEEK, false, "deepseek-chat").state)
        assertEquals("thinking", ThinkingPolicy.ask(CustomProvider.DEEPSEEK, false, "deepseek-chat").fields.first().first)
        // The same model name on a relay is not DeepSeek's route: it is asked the relay ladder, never DeepSeek's toggle.
        val relay = ThinkingPolicy.ask(CustomProvider.CUSTOM, false, "deepseek-chat")
        assertEquals(ThinkingState.UNKNOWN, relay.state)
        assertEquals("reasoning_effort", relay.fields.first().first)
    }

    @Test
    fun claudeModelsAreSentOnlyWhatTheirOwnTableAllows() {
        // Every setting is a documented 400 on these, so nothing is sent at all.
        for (id in listOf("claude-opus-5-5", "claude-fable-5-2", "claude-fable-5-1", "claude-fable-5")) {
            val ask = ThinkingPolicy.ask(CustomProvider.CLAUDE, anthropic = true, model = id)
            // Documented, not unknown: the page says every setting is refused, so this is the provider default.
            assertEquals(ThinkingState.DEFAULT, ask.state, id)
            assertEquals(emptyList<Any>(), ask.fields, id)
        }
        // Sonnet 5.5 accepts only between_tools, its lowest setting - a reduction, not an off.
        val sonnet = ThinkingPolicy.ask(CustomProvider.CLAUDE, anthropic = true, model = "claude-sonnet-5-5")
        assertEquals(ThinkingState.REDUCE, sonnet.state)
        assertEquals("""{"type":"between_tools"}""", sonnet.fields.single().second.toString())
        // Opus 5 and Haiku 5.5 take disabled, but only at high effort or below.
        for (id in listOf("claude-opus-5", "claude-haiku-5-5")) {
            val ask = ThinkingPolicy.ask(CustomProvider.CLAUDE, anthropic = true, model = id)
            assertEquals(ThinkingState.REDUCE, ask.state, id)
            assertEquals("""{"type":"disabled"}""", ask.fields.single().second.toString(), id)
        }
        // An unverified Claude id still gets the route's documented field.
        assertEquals(
            """{"type":"disabled"}""",
            ThinkingPolicy.ask(CustomProvider.CLAUDE, anthropic = true, model = "claude-other").fields.single().second.toString(),
        )
    }

    @Test
    fun everyVerifiedRowSendsOneControlAndNeverASecondFormatToTry() {
        // The catalogue's whole use is that the app sends the documented control instead of working through formats.
        val rows = buildList {
            for (id in listOf(
                "gemini-2.5-flash-lite", "gemini-2.5-flash", "gemini-2.5-pro", "gemini-3-flash", "gemini-3.1-flash-lite",
                "gemini-3.6-flash", "gemini-3.8-flash", "gemini-3.1-pro", "gemini-4-carbon", "gemini-4-neon",
                "gemini-helium", "gemini-flash-latest", "gemini-pro-latest", "gemma-3-27b-it",
            )) add(ThinkingPolicy.gemini(id))
            for (id in listOf("gpt-5.4", "gpt-6.1-terra", "gpt-6.1-sol", "gpt-6.3-astra", "gpt-4o-mini")) {
                add(ThinkingPolicy.ask(CustomProvider.GPT, anthropic = false, model = id))
            }
            for (id in listOf("grok-4.3", "grok-4.5", "grok-4.7", "grok-2")) {
                add(ThinkingPolicy.ask(CustomProvider.GROK, anthropic = false, model = id))
            }
            for (id in listOf("claude-opus-5-5", "claude-sonnet-5-5", "claude-opus-5", "claude-haiku-5-5", "claude-other")) {
                add(ThinkingPolicy.ask(CustomProvider.CLAUDE, anthropic = true, model = id))
            }
            for (token in listOf("off", "default", "reduce:low", "reduce:between_tools")) {
                add(ThinkingPolicy.ask(CustomProvider.OPENROUTER, anthropic = false, model = "vendor/model", cap = token))
                add(ThinkingPolicy.ask(CustomProvider.CLAUDE, anthropic = true, model = "claude-x", cap = token))
            }
        }
        for (ask in rows) {
            assertTrue(ask.fields.size <= 1, "${ask.state} carries ${ask.fields.map { it.first }}")
        }
    }

    @Test
    fun theGeminiRowsNameTheLowestLevelTheirOwnPageGives() {
        // `none` turns 2.5 thinking off; the page says nothing else can be.
        assertEquals(listOf("none"), ThinkingPolicy.gemini("gemini-2.5-flash-lite").fields.map { it.second.toString().trim('"') })
        // Gemini 3 and 4 cannot be turned off: `minimal` where the table names the model, `low` - listed for every
        // family - where it does not, and never `minimal` on a Gemini 4 id, which answers it with 400.
        for (id in listOf(
            "gemini-3-flash", "gemini-3-flash-preview", "gemini-3.1-flash-lite", "gemini-3.5-flash-lite",
            "gemini-3.6-flash", "gemini-helium",
        )) {
            assertEquals(listOf("minimal"), ThinkingPolicy.gemini(id).fields.map { it.second.toString().trim('"') }, id)
        }
        // The thinking page names the models `minimal` is not supported on - every other Gemini 4 model and 3.8 Flash -
        // and an id it does not list at all is asked for `low`, which every Gemini 3 row it lists supports.
        for (id in listOf(
            "gemini-3.8-flash", "gemini-3.5-flash", "gemini-3.1-pro", "gemini-4-carbon", "gemini-4-neon",
            "gemini-4-hydrogen", "gemini-flash-latest", "gemini-2.5-pro",
        )) {
            assertEquals(listOf("low"), ThinkingPolicy.gemini(id).fields.map { it.second.toString().trim('"') }, id)
        }
    }

    @Test
    fun theSheetIsToldWhichOfTheFourThingsIsTrue() {
        // The sheet's four answers, from the same rows the request is built from: a documented off, a documented
        // reduction, a documented no-control, and a model nobody verified. A refusal the server actually gave wins.
        assertEquals(
            com.smnexstudio.panelglass.core.model.ThinkingControl.OFF,
            com.smnexstudio.panelglass.core.engine.llm.ThinkingControls.of(CustomProvider.GEMINI, false, "gemini-2.5-flash-lite", null, false),
        )
        assertEquals(
            com.smnexstudio.panelglass.core.model.ThinkingControl.REDUCED,
            com.smnexstudio.panelglass.core.engine.llm.ThinkingControls.of(CustomProvider.GEMINI, false, "gemini-3.8-flash", null, false),
        )
        assertEquals(
            com.smnexstudio.panelglass.core.model.ThinkingControl.NO_CONTROL,
            com.smnexstudio.panelglass.core.engine.llm.ThinkingControls.of(CustomProvider.CLAUDE, true, "claude-opus-5-5", null, false),
        )
        assertEquals(
            com.smnexstudio.panelglass.core.model.ThinkingControl.UNVERIFIED,
            com.smnexstudio.panelglass.core.engine.llm.ThinkingControls.of(CustomProvider.CUSTOM, false, "any-model", null, false),
        )
        assertEquals(
            com.smnexstudio.panelglass.core.model.ThinkingControl.REFUSED,
            com.smnexstudio.panelglass.core.engine.llm.ThinkingControls.of(CustomProvider.GEMINI, false, "gemini-2.5-flash-lite", null, true),
        )
        // A refreshed list that says the model cannot be turned off wins over the static row.
        assertEquals(
            com.smnexstudio.panelglass.core.model.ThinkingControl.NO_CONTROL,
            com.smnexstudio.panelglass.core.engine.llm.ThinkingControls.of(CustomProvider.CUSTOM, false, "any-model", "default", false),
        )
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
