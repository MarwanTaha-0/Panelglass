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

/**
 * What one route offers one model: the state, and the fields to send for it, in the order they are tried.
 *
 * [judged] says where the answer came from. A route or a model list naming a control for *this* model is taken at its
 * word: it is sent once and nothing is learned from the reply. A table row names a *family*, which is a guess about a
 * model nobody verified - so the reply is read (a degree that claims to stop the thinking and did not is that degree not
 * working), the next degree is tried, and the winner is remembered for that model.
 */
data class ThinkingAsk(
    val state: ThinkingState,
    val fields: List<Pair<String, JsonElement>>,
    val judged: Boolean = false,
)

/**
 * The one place a route's thinking controls are decided: provider, wire shape, and - where the provider documents it per
 * model - the model id.
 *
 * Rows are added only from a first-party document that names the route and the model, never from a family name or a
 * guess about what a relay serving that name will accept. A provider with no verified per-model table is [UNKNOWN]: its
 * ladder is the measured probe list, which is what it always was, and nothing about it is reported as off.
 */
internal object ThinkingPolicy {
    /**
     * The Gemini ids whose own thinking page lists `minimal` among the levels they support, by exact id:
     * "gemini-3.6-flash | On (medium) | minimal, low, medium, high", "gemini-3.5-flash-lite", "gemini-3.1-flash-lite",
     * "gemini-3-flash-preview" and helium, which the same page gives all five levels. The page also names the models
     * `minimal` is *not* supported on - every other Gemini 4 model and gemini-3.8-flash - which is why those rows ask
     * for `low` instead. An id the page does not list is asked for `low`, the one level every Gemini 3 row it does list
     * supports. https://ai.google.dev/gemini-api/docs/thinking
     */
    private val GEMINI_MINIMAL = setOf(
        "gemini-helium", "gemini-3.6-flash", "gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-3-flash-preview",
        // The compatibility page's own name for the same model ("Gemini 3 Flash").
        "gemini-3-flash",
    )

    /** The aliases Google documents by name on its compatibility page; anything else unnumbered is unknown. */
    private val GEMINI_ALIASES = setOf("gemini-flash-latest", "gemini-flash-lite-latest", "gemini-pro-latest")

    /**
     * Claude's per-model table, from the native Messages documentation: which models accept `"disabled"`, which one
     * accepts only `"between_tools"` (its lowest setting, which turns off up-front thinking alone), and which reject
     * every setting so thinking is always on. A model that rejects `"disabled"` is never sent it: the documented answer
     * is a 400, and asking anyway spends a call to learn what the page already says.
     * https://platform.claude.com/docs/en/build-with-claude/thinking
     */
    private val CLAUDE_NO_OFF = setOf("claude-opus-5-5", "claude-fable-5-2", "claude-fable-5-1", "claude-fable-5")
    private val CLAUDE_BETWEEN_TOOLS = setOf("claude-sonnet-5-5")
    private val CLAUDE_CONDITIONAL_OFF = setOf("claude-opus-5", "claude-haiku-5-5")

    private fun claude(type: String) = "thinking" to buildJsonObject { put("type", type) }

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
            // Helium is the one Gemini 4 model whose own page lists `minimal`; every other Gemini 4 id answers it with
            // 400 INVALID_ARGUMENT, so no other Gemini 4 row is asked for it.
            "helium" in id -> ThinkingAsk(ThinkingState.REDUCE, listOf(minimal()))
            // An alias resolves to whatever model is current, so it is asked for the one effort every family column in
            // the page lists - `low` - and never for a value only some of them accept.
            //
            // `gemini-3.5-flash` is the same case and the one worth spelling out, because the two Google surfaces do not
            // say the same thing. The Cloud native guide (models/guides/gemini-3-5-flash) gives it `MINIMAL`, `LOW`,
            // `MEDIUM`, `HIGH`, default `MEDIUM` - a native `thinking_level`, on the Vertex API. The compatibility page
            // this app actually calls has no column for that model at all, so nothing it prints maps `reasoning_effort`
            // to a level for this exact id. What is missing is that mapping, not the native level. Until it exists the
            // row asks for `low`, the one value every family column the compatibility page does print accepts, and it
            // is not recorded as a disable. The Cloud guide also gives `gemini-3.1-pro-preview` `LOW`-`HIGH` with no
            // `MINIMAL`, which is why the 3.1 Pro row asks for `low` too.
            v == null && id in GEMINI_ALIASES -> ThinkingAsk(ThinkingState.REDUCE, listOf(low()))
            v == null -> ThinkingAsk(ThinkingState.DEFAULT, emptyList())
            // gemini-2.5-flash is deprecated and its requests are routed to gemini-3.5-flash-lite, which cannot be turned
            // off. `none` is not sent for it: a value that is known-invalid on the model the request now reaches is not
            // a probe worth spending, and on the old model it would have been a disable this id can no longer promise.
            // `low` is the one rung the compatibility page documents for both - the 2.5 family maps it to a 1,024-token
            // budget, and Gemini 3 takes it as a level - so it is the whole ladder, and the state says reduce.
            id == "gemini-2.5-flash" -> ThinkingAsk(ThinkingState.REDUCE, listOf(low()))
            v.first <= 2 && !pro -> ThinkingAsk(ThinkingState.DISABLE, listOf(off()))
            v.first <= 2 && pro -> ThinkingAsk(ThinkingState.REDUCE, listOf(low()))
            // Gemini 3 and 4 cannot be turned off, and the page gives the lowest level each family takes: `minimal` where
            // it names the model, `low` - listed for every family - everywhere else. One value per row: a second rung is
            // a format being tried, and a documented control is sent as it stands.
            v.first >= 4 -> ThinkingAsk(ThinkingState.REDUCE, listOf(low()))
            id in GEMINI_MINIMAL -> ThinkingAsk(ThinkingState.REDUCE, listOf(minimal()))
            else -> ThinkingAsk(ThinkingState.REDUCE, listOf(low()))
        }
    }

    /**
     * OpenAI's own models, by the exact id its model pages name, with the state that page documents.
     *
     * `none` turns reasoning off on the models listed here; the ones whose lowest documented effort is `low` are asked
     * for that and never for `none`, because their pages say `none` is rejected. A dated snapshot is listed only where
     * its own model page prints that exact id and the same effort line as its undated name; an id that is not listed is
     * not assumed to be the same model. Anything else on OpenAI's address is [UNKNOWN] and is probed.
     * https://platform.openai.com/docs/guides/reasoning
     */
    private val OPENAI_DISABLE = setOf(
        "gpt-5.4", "gpt-5.4-mini", "gpt-5.5", "gpt-5.6", "gpt-5.6-sol", "gpt-5.6-terra", "gpt-5.6-luna",
        "gpt-6.1-terra", "gpt-6-luna",
        // The dated snapshots their own model pages print beside "Copy model ID", with the same line as the undated
        // name: "gpt-5.5-2026-04-23" - "Reasoning.effort supports: none, low, medium (default), high and xhigh", and
        // "gpt-5.4-mini-2026-03-17" - "none (default), low, medium, high and xhigh". Named one by one; no suffix rule.
        "gpt-5.5-2026-04-23", "gpt-5.4-mini-2026-03-17",
    )
    private val OPENAI_REDUCE = setOf("gpt-6.1-sol", "gpt-6.2-sol", "gpt-6.2-astra", "gpt-6.3-astra")

    /**
     * The model ids DeepSeek's own Chat Completions reference and its first-call page name, spelled as they spell them.
     */
    private val DEEPSEEK_NAMED = setOf(
        "deepseek-flash", "deepseek-v4-flash", "deepseek-v4-pro", "deepseek-v4-flash-vision-exp",
    )

    /** Grok's own models: `none` on 4.3, and `low` as the lowest effort on 4.5, 4.6 and 4.7. */
    private val GROK_DISABLE = setOf("grok-4.3")
    private val GROK_REDUCE = setOf("grok-4.5", "grok-4.6", "grok-4.7")

    /** An exact id and nothing else: an id that merely starts the same way is not evidence about a different model. */
    private fun named(id: String, names: Set<String>): Boolean = id in names

    /**
     * A capability the provider documented for this model, as the route's own request: "off" is a documented disable,
     * "reduce:<effort>" is the lowest effort it lists, "default" is a model that cannot be turned off at all. Anything
     * else returns null, and the static rows answer as they always did.
     */
    private fun fromCap(provider: CustomProvider, anthropic: Boolean, token: String): ThinkingAsk? = when {
        token == "default" -> ThinkingAsk(ThinkingState.DEFAULT, emptyList())
        token == "off" -> when {
            anthropic -> ThinkingAsk(ThinkingState.DISABLE, listOf(claude("disabled")))
            provider == CustomProvider.OPENROUTER -> ThinkingAsk(
                ThinkingState.DISABLE,
                listOf("reasoning" to buildJsonObject { put("enabled", false) }),
            )
            else -> ThinkingAsk(ThinkingState.DISABLE, listOf(off()))
        }
        token.startsWith("reduce:") -> {
            val effort = token.removePrefix("reduce:")
            when {
                effort == "between_tools" && anthropic -> ThinkingAsk(ThinkingState.REDUCE, listOf(claude("between_tools")))
                anthropic -> ThinkingAsk(ThinkingState.REDUCE, listOf(claude("disabled")))
                provider == CustomProvider.OPENROUTER -> ThinkingAsk(
                    ThinkingState.REDUCE,
                    listOf("reasoning" to buildJsonObject { put("effort", effort) }),
                )
                else -> ThinkingAsk(ThinkingState.REDUCE, listOf("reasoning_effort" to JsonPrimitive(effort)))
            }
        }
        else -> null
    }

    /**
     * The degrees any OpenAI-compatible server may take, in the order that costs least when refused, as the fields the
     * protocol itself defines. Nothing here names a model: which of them a given server accepts is decided by its own
     * answers, and the winner is remembered for the model the entry actually uses.
     */
    private val GENERIC_LADDER = listOf(
        ThinkingAsk(ThinkingState.DISABLE, listOf(off()), judged = true),
        // Both switches promise the same thing the effort field does, so both are judged by the reply: a degree that
        // came back with reasoning tokens did not turn the thinking off, and the walk goes on. Marked as a claim that
        // says nothing, they were accepted on their first reply - a model that thought under them was recorded as
        // settled, and every page after it thought.
        ThinkingAsk(
            ThinkingState.DISABLE,
            listOf("chat_template_kwargs" to buildJsonObject { put("enable_thinking", false) }),
            judged = true,
        ),
        ThinkingAsk(ThinkingState.DISABLE, listOf("enable_thinking" to JsonPrimitive(false)), judged = true),
        // The effort field's own lowest value, last: Marwan's call is that it stays in the app. A server that refuses it
        // answers 400 or 422, and the field is dropped and the walk goes on, so it costs one request and nothing else.
        ThinkingAsk(ThinkingState.DISABLE, listOf(minimal()), judged = true),
    )

    /**
     * The degrees to try for one route and model, cheapest first.
     *
     * One list for every model, and the same walk for all of them: a route whose own page names a control for this model
     * answers once with it; a model the table documents answers with its row; an id nothing claims gets the default row,
     * which is where the fields a compatible server takes live. The caller tries them in order, judges each answer (a
     * 400 is that field refused, thinking tokens under a degree that claims to stop them is that degree not working) and
     * remembers the winner, so a model this app has never heard of is asked something sensible on its first page.
     */
    fun ladder(provider: CustomProvider, anthropic: Boolean, model: String, cap: String? = null): List<ThinkingAsk> {
        val asked = ask(provider, anthropic, model, cap)
        // A route that documents one control for this model is not walked past it: its own page says what to send.
        if (asked.state != ThinkingState.UNKNOWN) return listOf(asked)
        // A route that documents no control at all is sent nothing: there is no degree to walk.
        if (asked.fields.isEmpty()) return emptyList()
        return GENERIC_LADDER
    }

    /**
     * What to send for a route and a model: a verified row where one exists, and the measured probe ladder everywhere
     * else. A route without a verified row is [UNKNOWN] - not a claim that the model cannot be turned off, and not a
     * reason to send nothing: the ladder is tried and the reply decides.
     */
    fun ask(provider: CustomProvider, anthropic: Boolean, model: String, cap: String? = null): ThinkingAsk {
        val id = model.lowercase()
        // What the provider itself said about this exact model, read from the model list the user refreshed. It wins over
        // the static rows, and a value this app does not understand falls through to them rather than being guessed at.
        if (cap != null) {
            val documented = fromCap(provider, anthropic, cap)
            if (documented != null) return documented
        }
        return when {
            anthropic -> when {
                // Every documented setting is a 400 on these: thinking is always on, so nothing is sent and the provider
                // default stands. The page documents that, so the state says so - it is not a model nobody verified.
                id in CLAUDE_NO_OFF -> ThinkingAsk(ThinkingState.DEFAULT, emptyList())
                // Its lowest setting, and not a full disable: it turns off up-front thinking only.
                id in CLAUDE_BETWEEN_TOOLS -> ThinkingAsk(ThinkingState.REDUCE, listOf(claude("between_tools")))
                // Accepted, but only at high effort or below - a reduction, never recorded as a disable.
                id in CLAUDE_CONDITIONAL_OFF -> ThinkingAsk(ThinkingState.REDUCE, listOf(claude("disabled")))
                // The route documents the field; which models accept it is not verified for this id.
                else -> ThinkingAsk(ThinkingState.UNKNOWN, listOf(claude("disabled")))
            }
            provider == CustomProvider.GEMINI -> gemini(model)
            // DeepSeek's Chat Completions reference documents `thinking.type` with exactly two values, `enabled` and
            // `disabled`, and names its models. For those exact ids the toggle is documented, so it is sent once and not
            // probed; an id its reference does not name keeps the probe, because the route-level control is not evidence
            // about a model nobody listed. https://api-docs.deepseek.com/api/create-chat-completion/
            provider == CustomProvider.DEEPSEEK && named(id, DEEPSEEK_NAMED) -> ThinkingAsk(
                ThinkingState.DISABLE,
                listOf("thinking" to buildJsonObject { put("type", "disabled") }),
            )
            provider == CustomProvider.DEEPSEEK -> ThinkingAsk(
                ThinkingState.UNKNOWN,
                listOf("thinking" to buildJsonObject { put("type", "disabled") }),
            )
            // No `minimal` behind `none` here: the pages of these ids do not list it among the values they accept, and a
            // documented-invalid fallback is not a fallback. A refusal drops the field through the ordinary path.
            provider == CustomProvider.GPT && named(id, OPENAI_DISABLE) -> ThinkingAsk(ThinkingState.DISABLE, listOf(off()))
            provider == CustomProvider.GPT && named(id, OPENAI_REDUCE) -> ThinkingAsk(ThinkingState.REDUCE, listOf(low()))
            provider == CustomProvider.GROK && named(id, GROK_DISABLE) -> ThinkingAsk(ThinkingState.DISABLE, listOf(off()))
            provider == CustomProvider.GROK && named(id, GROK_REDUCE) -> ThinkingAsk(ThinkingState.REDUCE, listOf(low()))
            // No provider names a control for this id: the route's own generic degrees answer, and the reply decides.
            else -> unknown(provider)
        }
    }

    /**
     * What a route with no verified row for this model is sent.
     *
     * A first-party route sends only what its own documentation says is generally valid for the route - Claude's Messages
     * toggle, OpenRouter's reasoning object - and nothing at all where no such control exists, because guessing an effort
     * value for a model nobody verified is how a request that was never documented gets sent. A relay the user typed is
     * different: nothing is documented for it, so it keeps the measured probe ladder, which is bounded and judged on the
     * reply.
     */
    private fun unknown(provider: CustomProvider): ThinkingAsk = when (provider) {
        CustomProvider.OPENROUTER -> ThinkingAsk(
            ThinkingState.UNKNOWN,
            listOf(
                "reasoning" to buildJsonObject { put("enabled", false) },
                "reasoning" to buildJsonObject { put("effort", "none") },
            ),
        )
        CustomProvider.CUSTOM -> ThinkingAsk(
            ThinkingState.UNKNOWN,
            listOf(
                off(),
                "chat_template_kwargs" to buildJsonObject { put("enable_thinking", false) },
                "enable_thinking" to JsonPrimitive(false),
                // Marwan's call: the lowest effort value stays in the app, last, so a server that refuses it pays one
                // dropped field and nothing else.
                minimal(),
            ),
        )
        // A first-party route whose model nobody verified, and which documents no general route-level control: nothing
        // is sent, and the provider's own default stands.
        else -> ThinkingAsk(ThinkingState.UNKNOWN, emptyList())
    }
}
