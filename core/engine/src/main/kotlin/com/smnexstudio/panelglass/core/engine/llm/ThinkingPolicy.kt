package com.smnexstudio.panelglass.core.engine.llm

import com.smnexstudio.panelglass.core.model.CustomProvider
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * What asking a route to stop a model thinking can actually achieve.
 *
 * The distinction is the whole point of this type: a request that was accepted is not a model that stopped reasoning, and
 * a model asked for less effort is not a model that was turned off. [DISABLE] is only ever recorded where the provider's
 * own documentation says the request turns thinking off; [REDUCE] is the lowest effort the documentation lists for a
 * model that cannot be turned off; [DEFAULT] is a route or model with no thinking control at all, which is sent no
 * thinking field; [UNKNOWN] is everything else - a route or id nobody has verified - and it is asked with the probe
 * ladder, whose answer is judged on the reply rather than believed from the request.
 */
enum class ThinkingState { DISABLE, REDUCE, DEFAULT, UNKNOWN }

/** What one route offers one model: the state, and the fields to send for it, in the order they are tried. */
data class ThinkingAsk(val state: ThinkingState, val fields: List<Pair<String, JsonElement>>)

/**
 * The one place a route's thinking controls are decided: provider, wire shape, and - where the provider documents it per
 * model - the model id.
 *
 * Rows are added only from a first-party document that names the route and the model, never from a family name or a
 * guess about what a relay serving that name will accept. A provider with no verified per-model table is [UNKNOWN]: its
 * ladder is the measured probe list, which is what it always was, and nothing about it is reported as off.
 */
internal object ThinkingPolicy {
    /** The aliases Google documents by name on its compatibility page; anything else unnumbered is unknown. */
    private val GEMINI_ALIASES = setOf("gemini-flash-latest", "gemini-flash-lite-latest", "gemini-pro-latest")

    private fun off() = "reasoning_effort" to JsonPrimitive("none")
    private fun minimal() = "reasoning_effort" to JsonPrimitive("minimal")
    private fun low() = "reasoning_effort" to JsonPrimitive("low")

    /**
     * Google's own compatibility page, per model family: `reasoning_effort` "none" turns thinking off on the 2.5 models
     * only ("Reasoning cannot be turned off for Gemini 3 or Gemini 4 models"), and the effort table gives the lowest
     * level each family accepts. Gemma is not a thinking model on either route, and an id the table cannot read is not
     * guessed at. https://ai.google.dev/gemini-api/docs/openai
     */
    fun gemini(model: String): ThinkingAsk {
        val id = model.lowercase()
        val v = Regex("""gemini-(\d+)(?:\.(\d+))?""").find(id)
            ?.let { it.groupValues[1].toInt() to (it.groupValues[2].toIntOrNull() ?: 0) }
        val pro = "pro" in id
        return when {
            "gemma" in id -> ThinkingAsk(ThinkingState.DEFAULT, emptyList())
            "helium" in id -> ThinkingAsk(ThinkingState.REDUCE, listOf(minimal(), low()))
            v == null && id in GEMINI_ALIASES ->
                if (pro) ThinkingAsk(ThinkingState.REDUCE, listOf(low())) else ThinkingAsk(ThinkingState.REDUCE, listOf(minimal(), low()))
            v == null -> ThinkingAsk(ThinkingState.DEFAULT, emptyList())
            v.first <= 2 && !pro -> ThinkingAsk(ThinkingState.DISABLE, listOf(off(), low()))
            v.first <= 2 && pro -> ThinkingAsk(ThinkingState.REDUCE, listOf(low()))
            v.first >= 4 -> ThinkingAsk(ThinkingState.REDUCE, listOf(low()))
            pro || v.second >= 7 -> ThinkingAsk(ThinkingState.REDUCE, listOf(low()))
            else -> ThinkingAsk(ThinkingState.REDUCE, listOf(minimal(), low()))
        }
    }

    /**
     * What to send for a route and a model. Only Gemini has a verified per-model table; every other route is [UNKNOWN]
     * and keeps its measured probe ladder, because no document names a model-level control for it yet.
     */
    fun ask(provider: CustomProvider, anthropic: Boolean, model: String): ThinkingAsk = when {
        anthropic -> ThinkingAsk(
            ThinkingState.UNKNOWN,
            listOf("thinking" to buildJsonObject { put("type", "disabled") }),
        )
        provider == CustomProvider.GEMINI -> gemini(model)
        provider == CustomProvider.DEEPSEEK -> ThinkingAsk(
            ThinkingState.UNKNOWN,
            listOf("thinking" to buildJsonObject { put("type", "disabled") }),
        )
        provider == CustomProvider.OPENROUTER -> ThinkingAsk(
            ThinkingState.UNKNOWN,
            listOf(
                "reasoning" to buildJsonObject { put("enabled", false) },
                "reasoning" to buildJsonObject { put("effort", "none") },
            ),
        )
        provider == CustomProvider.CUSTOM -> ThinkingAsk(
            ThinkingState.UNKNOWN,
            listOf(
                off(),
                "chat_template_kwargs" to buildJsonObject { put("enable_thinking", false) },
                "enable_thinking" to JsonPrimitive(false),
                minimal(),
            ),
        )
        else -> ThinkingAsk(ThinkingState.UNKNOWN, listOf(off(), minimal()))
    }
}
