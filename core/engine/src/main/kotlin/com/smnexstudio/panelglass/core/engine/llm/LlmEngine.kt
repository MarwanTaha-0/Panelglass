package com.smnexstudio.panelglass.core.engine.llm

import android.util.Base64
import com.smnexstudio.panelglass.core.data.secure.SecureKeyStore
import com.smnexstudio.panelglass.core.engine.TextCheck
import com.smnexstudio.panelglass.core.engine.TranslationEngine
import com.smnexstudio.panelglass.core.engine.http.HttpEngineSupport
import com.smnexstudio.panelglass.core.model.EngineException
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.TranslateRequest
import com.smnexstudio.panelglass.core.model.TranslatedItem
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
/**
 * A conversation turn. [image] is JPEG bytes attached to a user turn (the SFX montage); [images] are labelled JPEG
 * crops ("Item 3") the engine reads itself, sent only by providers that take several images per turn (Gemini).
 */
class Turn(val role: String, val text: String, val image: ByteArray? = null, val images: List<Pair<String, ByteArray>> = emptyList())

/**
 * Base for chat-completion style providers. Owns the contract handling: build prompt, call,
 * strict-parse, and on a malformed reply retry exactly once with the repair prompt.
 */
abstract class LlmEngine(
    protected val support: HttpEngineSupport,
    protected val keys: SecureKeyStore,
) : TranslationEngine {
    override val acceptsImages: Boolean get() = true
    override val usesContext: Boolean get() = true

    /** Provider host used for the pre-warm TLS handshake. */
    protected abstract val warmUrl: String

    /**
     * What one attempt needs from the settings and the key store: the key, and - for a provider whose address and model
     * the user names himself - the address and model that go with that key.
     */
    data class Credential(
        val key: String,
        val baseUrl: String = "",
        val model: String = "",
        /** The entry's own "allow the model to think" switch; false asks the provider to skip its thinking. */
        val allowThinking: Boolean = false,
        /** The Custom AI entry this call belongs to, so what a server refuses can be remembered on it. */
        val entryId: String = "",
        /** The field that turns this entry's thinking off, once it has been found; null until then. */
        val thinkingMode: String? = null,
        /** The shape this entry's model is asked in, when the entry has settled on one; null means the table decides. */
        val contract: String? = null,
        /** The header this entry's server takes the key in, as learned from its own answer. */
        val auth: com.smnexstudio.panelglass.core.model.CustomAuth =
            com.smnexstudio.panelglass.core.model.CustomAuth.BEARER,
    )

    /** The credential to try next, or null when this provider has nothing to try with. */
    protected open suspend fun credential(): Credential? = keys.get(id)?.let { Credential(it) }

    /** One call. [maxOutputTokens] caps the reply ([LlmContract.outputBudget]): the provider bills what it writes. */
    protected abstract suspend fun complete(c: Credential, system: String, turns: List<Turn>, maxOutputTokens: Int): String

    /**
     * One plain turn, for a caller that needs words rather than a page's translations: the automatic glossary asks the
     * model to name the terms a series keeps repeating. No contract and no repair - the reply is read by the caller -
     * and a provider without a key says so the way a translation does.
     */
    open suspend fun askText(system: String, user: String, maxOutputTokens: Int = ASK_TOKENS): String {
        val c = credential() ?: throw EngineException(EngineFailure.MissingKey(id))
        return complete(c, system, listOf(Turn("user", user)), maxOutputTokens)
    }

    override suspend fun translate(req: TranslateRequest): List<TranslatedItem> {
        if (req.items.isEmpty()) return emptyList()
        val c = credential() ?: throw EngineException(EngineFailure.MissingKey(id))
        return translateOnce(req, c)
    }

    /**
     * One attempt with one credential, from the prompt to the checked reply.
     *
     * A provider that walks several of the user's keys repeats this for the same [req], which is what makes a key that
     * dies mid-run cost the page's next key and not the page itself.
     */
    /**
     * One attempt in the JSON contract.
     *
     * [onRequest] runs before every request this attempt makes, the repair call included: a page's request ceiling has to
     * count what is really sent, and the repair is a request like any other.
     */
    protected suspend fun translateOnce(req: TranslateRequest, c: Credential, onRequest: () -> Unit = {}): List<TranslatedItem> {
        // Every reply passes the same check the on-device prompt makes: a line that repeats the source, or holds a
        // writing system the target cannot use, is not lettered into a bubble.
        return TextCheck.tidy(ask(req, c, onRequest), req)
    }

    /** The reply as the provider wrote it: one call, and at most one repair when it does not match the contract. */
    private suspend fun ask(req: TranslateRequest, c: Credential, onRequest: () -> Unit): List<TranslatedItem> {
        val system = LlmContract.systemPrompt(req)
        val montage = if (acceptsImages) req.sfxMontage else null
        val crops = if (acceptsImages) req.readImages.entries.sortedBy { it.key }.map { "Item ${it.key}" to it.value } else emptyList()
        val payload = LlmContract.userPayload(
            req.items, req.readImages.keys, req.priorContext, req.glossary, req.sfxMontageIndices,
            contextLines = req.contextLines,
        )
        val turns = mutableListOf(Turn("user", payload, montage, crops))
        val budget = LlmContract.outputBudget(req.items.map { it.text })
        onRequest()
        val first = complete(c, system, turns, budget)
        return try {
            LlmContract.parse(id, first, req.items, req.optionalItems)
        } catch (e: EngineException) {
            if (e.failure !is EngineFailure.Malformed) throw e
            // Keep what the reply got right and ask only for the rest: one fresh request carrying just those items,
            // with no assistant turn, so a partly bad reply costs a small second call instead of the page again. This
            // used to be the local engines' path only; a hosted provider re-sent the system prompt, the whole payload,
            // its own bad reply and the repair note, paying about twice the page's input to be told what it missed.
            val kept = LlmContract.salvage(first, req.items)
            // An optional item is never asked for again: the page's own items are what the repair call is for.
            val missing = req.items.filter { it.i !in kept && it.i !in req.optionalItems }
            // Every item was there, only wrapped in junk the strict parse refuses: no second call at all.
            if (missing.isEmpty()) return req.items.mapNotNull { kept[it.i] }
            val missingIds = missing.map { it.i }.toSet()
            val read = req.readImages.keys.filter { it in missingIds }.toSet()
            val again = listOf(Turn(
                "user",
                LlmContract.retryUserMessage(
                    LlmContract.userPayload(
                        missing, read, req.priorContext, req.glossary,
                        req.sfxMontageIndices.filter { it in missingIds }, contextLines = req.contextLines,
                    ),
                    read.isNotEmpty(),
                ),
                // The montage rides only when a missing item is one of its cells. The repair note no longer names the
                // cells, so a montage attached to a page whose missing items are ordinary bubbles is a picture the call
                // pays for and nothing in it ever refers to.
                if (req.sfxMontageIndices.any { it in missingIds }) montage else null,
                crops.filter { (label, _) -> label.removePrefix("Item ").toIntOrNull() in missingIds },
            ))
            // The repair call is never given less room than the first one had: a smaller ceiling is how a left-over
            // item ended up with 420 tokens and was cut again in the same place.
            val repairBudget = maxOf(budget, LlmContract.outputBudget(missing.map { it.text }))
            onRequest()
            val rest = LlmContract.parse(id, complete(c, system, again, repairBudget), missing)
                .associateBy { it.i }
            req.items.mapNotNull { kept[it.i] ?: rest[it.i] }
        }
    }

    override suspend fun warmUp(src: Lang, tgt: Lang) = support.warm(warmUrl)

    protected fun b64(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)

    /**
     * Fails the call when [finishReason] says the provider stopped writing because the reply hit the output cap.
     *
     * A reply cut at the cap is not a reply to read: what came back is the beginning of a JSON array, so the strict
     * parse would refuse it as [EngineFailure.Malformed] - a per-page failure - and the run would ask for a repair
     * that is cut in the same place. The failure raised here says the page holds more text than one call may write,
     * which is what [com.smnexstudio.panelglass.core.model.EngineFailure] callers stop on, and it is raised before the
     * parse so a cut costs one call instead of two. The sentence is the one Gemini's own cap failure uses, so the UI
     * already words it in every language.
     */
    protected fun stopAtCap(finishReason: String?, model: String, cap: Int, reasoningTokens: Int? = null) {
        if (finishReason !in CUT_AT_CAP) return
        // The provider says how much of the ceiling the model spent thinking. When it is a real share of it, the cut is
        // the model's own reasoning and not the page's length, and the sentence has to say so: blaming the page sent
        // him looking for text that was not there.
        val thought = reasoningTokens?.takeIf { it > 0 && it * 2 >= cap }
        val reason = if (thought != null) {
            "$model stopped at the reply cap of $cap tokens ($finishReason) after using $thought of them to think"
        } else {
            "$model stopped at the reply cap of $cap tokens ($finishReason): the page holds more text than one call may write"
        }
        throw EngineException(EngineFailure.Unavailable(id, reason))
    }

    protected fun JsonElement.str(vararg path: String): String? {
        var cur: JsonElement = this
        for (p in path) {
            cur = when (cur) {
                is JsonObject -> cur[p] ?: return null
                is JsonArray -> cur.getOrNull(p.toIntOrNull() ?: return null) ?: return null
                else -> return null
            }
        }
        return (cur as? JsonPrimitive)?.content
    }

    protected fun obj(vararg pairs: Pair<String, JsonElement>): JsonObject = buildJsonObject { for ((k, v) in pairs) put(k, v) }
    protected fun arr(vararg items: JsonElement): JsonArray = buildJsonArray { for (i in items) add(i) }
    protected fun s(v: String) = JsonPrimitive(v)
    protected fun n(v: Number) = JsonPrimitive(v)
    protected fun b(v: Boolean) = JsonPrimitive(v)

    companion object {
        /** Room for a reply that is a list of terms rather than a page: a few dozen entries of three short fields. */
        const val ASK_TOKENS = 2048

        /**
         * The `finish_reason` values that mean "cut at the output cap": `length` is the OpenAI spelling, and some
         * compatible servers write `max_tokens` instead.
         */
        private val CUT_AT_CAP = setOf("length", "max_tokens")
    }
}
