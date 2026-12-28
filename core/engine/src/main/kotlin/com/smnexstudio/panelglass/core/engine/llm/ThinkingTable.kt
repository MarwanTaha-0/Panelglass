package com.smnexstudio.panelglass.core.engine.llm

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * What a model can be asked, in order, to stop thinking - as data.
 *
 * Adding or changing a model is a row here and nothing else: the walk that tries the rows, judges the reply and remembers
 * the winner lives in one place ([ThinkingPolicy.ladder] and the attempt loop every Custom AI call runs), and neither
 * names a model. An id no row claims takes the default row and learns from its own answers, so a model this app has
 * never heard of still gets a sensible field on its first page.
 */
internal object ThinkingTable {

    /**
     * One row: the ids it is documented for, and the degrees to try, cheapest first.
     *
     * [names] are fragments of the provider's own id, matched without case - `qwen` covers `qwen/qwen4-35b-a3b` and
     * `Qwen/Qwen3-235B-A22B` alike. An empty list is the row that answers for every id no other row claims, and it is
     * the only row allowed to be empty.
     */
    data class Row(val names: List<String>, val asks: List<ThinkingAsk>)

    /** `reasoning_effort: "none"`: the one degree the qwen, nemotron and glm servers document as turning thinking off. */
    private val EFFORT_NONE = ThinkingAsk(ThinkingState.DISABLE, listOf("reasoning_effort" to JsonPrimitive("none")), judged = true)

    /** `reasoning_effort: "minimal"`: the lowest effort of a family that takes a level and has no off. */
    private val EFFORT_MINIMAL = ThinkingAsk(ThinkingState.DISABLE, listOf("reasoning_effort" to JsonPrimitive("minimal")), judged = true)

    /** A Qwen template's own switch, and the plain field some compatible servers expose beside it. */
    private val TEMPLATE_SWITCH = ThinkingAsk(
        ThinkingState.UNKNOWN,
        listOf("chat_template_kwargs" to buildJsonObject { put("enable_thinking", false) }),
        judged = true,
    )
    private val PLAIN_SWITCH = ThinkingAsk(ThinkingState.UNKNOWN, listOf("enable_thinking" to JsonPrimitive(false)), judged = true)

    /**
     * Every row, the documented ones before the default one.
     *
     * Measured on NVIDIA's qwen4: `none` stopped the thinking in 3.9 s with zero thinking tokens, `minimal` came back
     * HTTP 400 "Invalid request", and the same request with neither thought for 14-38 s. So the families whose servers
     * document `none` are given that one degree and nothing else - not a ladder, because a second degree would be a
     * field their server already said it does not take.
     */
    val ROWS: List<Row> = listOf(
        Row(listOf("qwen", "nemotron", "glm"), listOf(EFFORT_NONE)),
        // Nothing documented for the id: the fields a compatible server may take, in the order that costs least when
        // refused. `none` first because it is the one an OpenAI-shaped server understands; the template switches next
        // because they are how a thinking model's own chat template is told to stop; `minimal` last because a server that
        // refused `none` usually refuses every effort value.
        Row(emptyList(), listOf(EFFORT_NONE, TEMPLATE_SWITCH, PLAIN_SWITCH, EFFORT_MINIMAL)),
    )

    private val DEFAULT_ROW = ROWS.last()

    /** The row that answers for [model]: the first whose names it carries, else the default row. */
    fun rowFor(model: String): Row {
        val id = model.trim().lowercase()
        return ROWS.firstOrNull { row -> row.names.any { it in id } } ?: DEFAULT_ROW
    }

    /** Whether a row other than the default one claims [model], which is to say the provider documents a degree for it. */
    fun documented(model: String): Boolean {
        val id = model.trim().lowercase()
        return ROWS.any { row -> row.names.isNotEmpty() && row.names.any { it in id } }
    }
}
