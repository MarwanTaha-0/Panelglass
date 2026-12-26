package com.smnexstudio.panelglass.core.model

import kotlinx.serialization.Serializable

/**
 * Translation providers. The on-device model is the default and needs nothing; every other engine is
 * bring-your-own-key and is only used when the user selects it explicitly.
 *
 * [defaultModel] is non-null for providers that host several models: the user names one in Settings
 * (prefilled with this default; `""` means there is no sensible default and the user must type one).
 */
@Serializable
enum class EngineId(
    val displayName: String,
    val keyRequirement: KeyRequirement,
    val defaultModel: String? = null,
    /**
     * Shown in the engine picker and selectable. `false` = a planned engine: its implementation is kept (and unit
     * tested) as a temporary placeholder, marked `@PlannedEngine`, but it is not offered — see README "Planned engines".
     */
    val offered: Boolean = true,
) {
    GEMINI("Gemini", KeyRequirement.USER_KEY, "gemini-flash-latest"),
    /**
     * A user-supplied OpenAI-compatible server: the user names the base address and the model in Settings. Text only:
     * the on-device OCR feeds it, no image is ever sent.
     */
    CUSTOM("Custom AI", KeyRequirement.USER_KEY, ""),
    DEEPL("DeepL", KeyRequirement.USER_KEY, offered = false),
    /**
     * Google's ML Kit on-device translation: free, no key, language packs downloaded on first use. Named with
     * "(ML Kit)" so it is never taken for the Google Translate app or its cloud service.
     */
    GOOGLE("Google Translate (ML Kit)", KeyRequirement.NONE),
    OPENROUTER("OpenRouter", KeyRequirement.USER_KEY, "", offered = false),
    /** On-device models on LiteRT-LM, translating the on-device OCR text (see `LocalModel` for the files). */
    QWEN15_LOCAL("Qwen 2.5 1.5B (on-device)", KeyRequirement.NONE),
    GEMMA4_LOCAL("Gemma 4 E2B (on-device)", KeyRequirement.NONE),
    ;

    /** An on-device LLM: one generation at a time on this device, fed in small groups of bubbles. */
    val isLocalLlm: Boolean get() = this == QWEN15_LOCAL || this == GEMMA4_LOCAL

    val needsKey: Boolean get() = keyRequirement == KeyRequirement.USER_KEY

    /** Whether the user picks a model name for this provider. */
    val hasModel: Boolean get() = defaultModel != null

    /**
     * Reads the lettering from each bubble's crop itself, in the same call that translates it: the pipeline skips
     * on-device OCR (manga-ocr, ML Kit) for this engine and sends the crops instead. Only a vision model qualifies.
     */
    val readsCrops: Boolean get() = this == GEMINI
}

@Serializable
enum class KeyRequirement { NONE, USER_KEY }

/**
 * Marks an engine implementation that is a **temporary placeholder** for a planned engine: the code is kept and its
 * wire format is unit tested, but the engine is hidden from the UI ([EngineId.offered] = false) and refuses to
 * resolve until it is finished and verified on a device. See README "Planned engines".
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.SOURCE)
annotation class PlannedEngine(val todo: String)

/**
 * The reason a page is failed for asking too many times.
 *
 * One page has a fixed ceiling on the requests it may make across every shape the ladder tries: a page that keeps being
 * refused was being re-asked in shape after shape, and the page it belonged to is what pays. It is the page's failure,
 * never the batch's - the next page may answer on the first call.
 */
const val PAGE_REQUEST_CAP = "page:request-cap"

/** Typed engine failures the UI can act on. Never surface a bare exception string. */
@Serializable
sealed class EngineFailure {
    abstract val engine: EngineId
    /**
     * The server's own answer, when one answered: the status and the message it sent, kept as it came so a screen can
     * show what the server said rather than our name for it. Null when nothing answered - a local refusal, a dead
     * connection, a reply that could not be read.
     */
    open val serverReply: ServerReply? get() = null
    @Serializable data class MissingKey(
        override val engine: EngineId,
        override val serverReply: ServerReply? = null,
    ) : EngineFailure()
    @Serializable data class QuotaExceeded(override val engine: EngineId) : EngineFailure()
    @Serializable data class RateLimited(override val engine: EngineId, val retryAfterMs: Long = 2_000) : EngineFailure()
    /**
     * The provider is up but shedding load (HTTP 500/502/503/504/529 — Gemini's "model is currently experiencing high
     * demand"). Transient: retried on the same engine and model, never swapped for another. [reason] is the provider's
     * own message.
     */
    @Serializable data class Overloaded(override val engine: EngineId, val retryAfterMs: Long = 1_000, val reason: String = "") : EngineFailure()
    @Serializable data class Malformed(override val engine: EngineId) : EngineFailure()
    /** The call never produced a reply. [kind] says why, so the message can be "took too long" and not "network error". */
    @Serializable data class Network(override val engine: EngineId, val kind: NetworkKind = NetworkKind.UNREACHABLE) : EngineFailure()
    /** The on-device model file is not present yet. */
    @Serializable data class ModelMissing(override val engine: EngineId) : EngineFailure()
    /**
     * A Google Translate (ML Kit) language pack the pair needs is not on the phone, and it is not one fetched
     * automatically: the user downloads it (one tap) before it is used. [tags] are ML Kit language tags.
     */
    @Serializable data class PackMissing(override val engine: EngineId, val tags: List<String>) : EngineFailure()
    /**
     * Every one of the user's own Custom AI keys refused this request. Carries each key's own reason, so the screen can
     * say what happened to each of them instead of showing one provider's error as if it were the whole story.
     */
    @Serializable data class CustomKeysExhausted(
        override val engine: EngineId,
        val keys: List<KeyTrouble> = emptyList(),
    ) : EngineFailure()
    @Serializable data class Unavailable(
        override val engine: EngineId,
        val reason: String = "",
        override val serverReply: ServerReply? = null,
    ) : EngineFailure() {
        /** HTTP 404: the provider does not know the model (retired, renamed, or not open to this key). */
        val isModelNotFound: Boolean get() = reason.startsWith("HTTP 404")
    }
}

/** What a server answered when a call failed: the status, and its own message with anything key-shaped taken out. */
@Serializable
data class ServerReply(val status: Int, val message: String = "")

/** One of the user's own keys and why it did not answer, for [EngineFailure.CustomKeysExhausted]. */
@Serializable
data class KeyTrouble(val label: String, val failure: EngineFailure)

/**
 * Whether the next Custom AI key may be tried after this failure.
 *
 * Only when the failure is about the key itself: a key the provider refuses, a quota that is spent, or a rate limit
 * that outlived its waits. A rate limit arrives here only after the engine layer has waited what the provider asked for
 * and tried again on that same key (EngineRetry), so the first 429 of a call never reaches this rule: the retry does.
 * Everything else fails closed - a busy provider, a connection that dropped, a request of ours the provider would not
 * take, a retired model, a reply that could not be read - because the next key would fail in exactly the same way, and
 * walking his keys would spend all of them on one bad day. A failure this list does not name switches nothing, so a
 * status code added later cannot quietly start burning them.
 */
val EngineFailure.maySwitchKey: Boolean
    get() = when (this) {
        is EngineFailure.MissingKey, is EngineFailure.QuotaExceeded, is EngineFailure.RateLimited -> true
        else -> false
    }

/** Why a call produced no reply. */
@Serializable
enum class NetworkKind {
    /** No connection, or the host could not be reached. */
    UNREACHABLE,
    /** Connected, but no answer in time: a slow or stuck model. */
    TIMEOUT,
    /** The TLS handshake failed (a proxy or antivirus re-signing the connection, or a wrong clock). */
    SECURE,
}

/**
 * Whether another model of the same provider could succeed where this call failed: it was busy, too slow, or does not
 * know the model. A refused key, no connection, a failed TLS handshake or a spent quota are not the model's fault, and
 * suggesting another one would only add a request that fails the same way.
 */
val EngineFailure.modelMayBeTheCause: Boolean
    get() = when (this) {
        is EngineFailure.Overloaded -> true
        is EngineFailure.Network -> kind == NetworkKind.TIMEOUT
        is EngineFailure.Unavailable -> isModelNotFound
        else -> false
    }

class EngineException(val failure: EngineFailure, cause: Throwable? = null) :
    Exception(failure::class.simpleName, cause)

@Serializable
/**
 * What happens to a page's sound effects: left as drawn, or erased and redrawn in the target language. Gloss (a small
 * label under the effect) and Overlay (the translation drawn over the original) were removed on 2026-10-18; a saved
 * GLOSS or OVERLAY reads back as the default, [SKIP].
 */
enum class SfxMode(val label: String) {
    SKIP("Skip"),
    REPLACE("Replace"),
}

@Serializable
enum class FreeTextMode(val label: String) {
    OFF("Off"),
    OVERLAY("Cover with a panel"),
    ERASE("Erase and replace"),
}

@Serializable
enum class BubbleFont(val label: String) {
    PLUS_JAKARTA_SANS("Plus Jakarta Sans"),
    /** Comic dialogue: friendly, legible hand lettering (Apache-2.0). */
    COMING_SOON("Coming Soon"),
    /** Bold comic capitals for loud text (Apache-2.0). */
    LUCKIEST_GUY("Luckiest Guy"),
    ;

    /**
     * The same font in the Studio's catalogue (`cat:coming_soon`, …), where the reader now takes its fonts from: a
     * choice saved before the catalogue reads back as this id.
     */
    val fontId: String get() = "cat:" + name.lowercase()

    companion object {
        /**
         * The saved name read back: fonts that were replaced map to their successor so the user keeps the same style
         * (Komika Hand and Copilme had no redistribution licence). Null for anything unknown.
         */
        fun fromName(name: String): BubbleFont? = when (name) {
            "KOMIKA" -> COMING_SOON
            "COPILME" -> LUCKIEST_GUY
            else -> entries.firstOrNull { it.name == name }
        }
    }
}

@Serializable
enum class ContextMode(val label: String) {
    BATCHED("Batched (default)"),
    SEQUENTIAL("Sequential (strict 2-back)"),
}
