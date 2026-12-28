package com.smnexstudio.panelglass.core.engine.http

import android.util.Log
import com.smnexstudio.panelglass.core.data.di.HttpsOnly
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.engine.CallThrottle
import com.smnexstudio.panelglass.core.model.EngineException
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.ServerReply
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.NetworkKind
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.HeaderMap
import retrofit2.http.POST
import retrofit2.http.Url
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** One Retrofit surface for every provider: absolute URLs, per-call headers, JSON in and out. */
interface JsonApi {
    @POST
    suspend fun post(@Url url: String, @HeaderMap headers: Map<String, String>, @Body body: JsonObject): Response<JsonElement>

    @GET
    suspend fun get(@Url url: String, @HeaderMap headers: Map<String, String>): Response<JsonElement>
}

/**
 * Shared HTTP plumbing for the paid engines: performs the call and maps status codes onto the
 * typed [EngineFailure] set. Response bodies are never logged; they may echo the key.
 *
 * Engine calls get their own client, derived from the app's shared one:
 * - **No redirects.** A 307/308 would re-send the whole request (page text, notes, glossary) to another host, and
 *   OkHttp drops only `Authorization` across hosts, not Gemini's `x-goog-api-key`. An API has no reason to redirect a
 *   call, so a 3xx is a typed failure that names the problem instead.
 * - **HTTPS only** on every hop ([HttpsOnly] as a network interceptor), on top of Android's cleartext policy.
 * - **Replies capped** at [maxReplyBytes] ([ReplyCap]): the user's own server is not one we vouch for.
 *
 * [httpsOnly] is off only in JVM tests, whose MockWebServer speaks plain HTTP.
 */
@Singleton
class HttpEngineSupport(
    shared: OkHttpClient,
    val json: Json,
    httpsOnly: Boolean,
    maxReplyBytes: Long = MAX_REPLY_BYTES,
    /**
     * Taken before every request this class sends, so the per-minute budget counts requests and not calls: a probe, a
     * thinking mechanism, a contract step and a per-line call each cost one unit instead of hiding inside one call.
     *
     * The production constructor always supplies the real one. A test that drives the HTTP layer directly passes
     * nothing, and then no limit is in force, which is what those tests mean.
     */
    private val beforeRequest: suspend () -> Unit = {},
) {
    @Inject constructor(
        shared: OkHttpClient,
        json: Json,
        throttle: CallThrottle,
        settings: SettingsRepository,
    ) : this(
        shared, json, httpsOnly = true,
        beforeRequest = {
            val s = settings.current()
            throttle.acquire(if (s.rateLimitPerMinuteOn) s.rateLimitPerMinute else 0)
        },
    )

    val okHttp: OkHttpClient = shared.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .addInterceptor(ReplyCap(maxReplyBytes))
        .apply { if (httpsOnly) addNetworkInterceptor(HttpsOnly()) }
        .build()

    val api: JsonApi = Retrofit.Builder()
        .baseUrl("https://localhost/")
        .client(okHttp)
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()
        .create(JsonApi::class.java)

    /**
     * Told what a call cost, when the provider says: the engine, the model it was asked for, and the input, output and
     * reasoning tokens. One hook here rather than one per engine, because every paid call passes through this method -
     * the reader, a batch and a test call alike - and a provider that reports nothing simply never fires it.
     */
    @Volatile var onUsage: ((engine: EngineId, model: String, input: Int, output: Int, reasoning: Int) -> Unit)? = null

    suspend fun post(
        engine: EngineId, url: String, headers: Map<String, String>, body: JsonObject,
        /**
         * The model this request addresses when its body does not carry one: Google's native route puts the id in the
         * path, so its body has no `model` field, and a usage row would otherwise have no name to write.
         */
        model: String? = null,
    ): JsonElement {
        // Before the call, not inside it: the wait is the app's own and the request has not started, so no request
        // timeout is running while it waits. A cancellation here (Stop) simply ends the call.
        beforeRequest()
        val resp = try {
            api.post(url, headers, body)
        } catch (e: IOException) {
            // Class name only: the message can contain the URL, which for some providers carries the key.
            Log.w(TAG, "${engine.name}: ${e.javaClass.simpleName}")
            throw EngineException(ioFailure(engine, e), e)
        } catch (e: SerializationException) {
            // A 200 that is no JSON (a captive portal, a proxy's page): an unusable reply, typed like any other.
            Log.w(TAG, "${engine.name}: ${e.javaClass.simpleName}")
            throw EngineException(EngineFailure.Malformed(engine), e)
        }
        if (resp.isSuccessful) {
            val reply = resp.body() ?: throw EngineException(EngineFailure.Malformed(engine))
            reportUsage(engine, body, reply, model)
            return reply
        }
        val errBody = runCatching { resp.errorBody()?.string() }.getOrNull().orEmpty()
        throw EngineException(mapStatus(engine, resp.code(), errBody, resp.headers()["Retry-After"]))
    }

    /**
     * What the reply says the call cost, in any provider's spelling: OpenAI-compatible usage is prompt/completion tokens
     * (with the reasoning part beside them), Anthropic's is input/output tokens, and Google's native route counts the
     * answer and its thoughts apart in `usageMetadata`. The model is the one the request named - in its body, or in its
     * path for the native route - so a row names the model the provider was asked for.
     */
    private fun reportUsage(engine: EngineId, body: JsonObject, reply: JsonElement, asked: String?) {
        val hook = onUsage ?: return
        val root = reply as? JsonObject ?: return
        fun n(o: JsonObject?, key: String): Int? =
            (o?.get(key) as? JsonPrimitive)?.takeIf { !it.isString }?.contentOrNull?.toIntOrNull()
        val model = asked?.trim()?.takeIf { it.isNotEmpty() }
            ?: (root["model"] as? JsonPrimitive)?.contentOrNull
            ?: (body["model"] as? JsonPrimitive)?.contentOrNull
        val usage = root["usage"] as? JsonObject
        if (usage != null) {
            val input = n(usage, "prompt_tokens") ?: n(usage, "input_tokens") ?: return
            val output = n(usage, "completion_tokens") ?: n(usage, "output_tokens") ?: return
            val reasoning = n(usage["completion_tokens_details"] as? JsonObject, "reasoning_tokens")
                ?: n(usage["output_tokens_details"] as? JsonObject, "thinking_tokens") ?: 0
            runCatching { hook(engine, model.orEmpty(), input, output, reasoning) }
            return
        }
        // Google's native route: `totalTokenCount` is the prompt, the answer and the thoughts added together, and the
        // tokens screen adds input and output alone - so the thoughts are counted inside the output and named beside it,
        // and the total a row contributes is the one the provider billed.
        val native = root["usageMetadata"] as? JsonObject ?: return
        val input = n(native, "promptTokenCount") ?: return
        val answer = n(native, "candidatesTokenCount") ?: return
        val thoughts = n(native, "thoughtsTokenCount") ?: 0
        runCatching { hook(engine, model.orEmpty(), input, answer + thoughts, thoughts) }
    }

    suspend fun get(engine: EngineId, url: String, headers: Map<String, String>): JsonElement {
        val resp = try {
            api.get(url, headers)
        } catch (e: IOException) {
            Log.w(TAG, "${engine.name}: ${e.javaClass.simpleName}")
            throw EngineException(ioFailure(engine, e), e)
        } catch (e: SerializationException) {
            Log.w(TAG, "${engine.name}: ${e.javaClass.simpleName}")
            throw EngineException(EngineFailure.Malformed(engine), e)
        }
        if (resp.isSuccessful) return resp.body() ?: throw EngineException(EngineFailure.Malformed(engine))
        val errBody = runCatching { resp.errorBody()?.string() }.getOrNull().orEmpty()
        throw EngineException(mapStatus(engine, resp.code(), errBody, resp.headers()["Retry-After"]))
    }

    /** A cheap HEAD-like request so the pool holds a warm TLS connection to the provider. */
    fun warm(url: String) {
        try {
            okHttp.newCall(Request.Builder().url(url).head().build()).execute().close()
        } catch (_: Exception) { }
    }

    /** An oversized reply is an unusable one, not a network problem; anything else that failed to arrive is. */
    private fun ioFailure(engine: EngineId, e: IOException): EngineFailure = when (e) {
        is ReplyTooLarge -> EngineFailure.Malformed(engine)
        // SocketTimeoutException is an InterruptedIOException; so is OkHttp's own call timeout.
        is java.io.InterruptedIOException -> EngineFailure.Network(engine, NetworkKind.TIMEOUT)
        is javax.net.ssl.SSLException -> EngineFailure.Network(engine, NetworkKind.SECURE)
        else -> EngineFailure.Network(engine)
    }

    companion object {
        private const val TAG = "HttpEngine"

        /** Far above any real reply (8,192 output tokens is ~50 KB; Gemini's model list ~200 KB). */
        const val MAX_REPLY_BYTES = 4L * 1024 * 1024

        fun mapStatus(engine: EngineId, code: Int, body: String, retryAfter: String?): EngineFailure {
            val lower = body.lowercase()
            // The server's own sentence, and the status it came with: a screen that shows it does not have to guess why
            // the call was refused. Anything that looks like a credential is already stripped by [errorMessage].
            val reply = ServerReply(code, errorMessage(body) ?: body.trim().replace(Regex("\\s+"), " ").take(200))
            return when (code) {
                401 -> EngineFailure.MissingKey(engine, reply)
                // A 403 is usually the key, but Google also answers it for a project that needs verification or
                // billing: "add a key" would send the user round in a circle, so the provider's reason is shown.
                // Only Google's 403 is known to mean more than the key; every other provider keeps 403 = key.
                403 -> if (engine != EngineId.GEMINI || lower.isBlank() || KEY_WORDS.any { it in lower }) EngineFailure.MissingKey(engine, reply)
                else EngineFailure.Unavailable(engine, "HTTP 403" + (errorMessage(body)?.let { ": $it" } ?: ""), reply)
                402 -> EngineFailure.QuotaExceeded(engine)
                // The server gave up waiting for the request: transient, like a timeout.
                408 -> EngineFailure.Network(engine, NetworkKind.TIMEOUT)
                429 -> if ("quota" in lower || "billing" in lower || "insufficient" in lower || "exceeded your current" in lower) EngineFailure.QuotaExceeded(engine)
                else EngineFailure.RateLimited(engine, (retryAfter?.toLongOrNull()?.times(1000)) ?: 2_000)
                456 -> EngineFailure.QuotaExceeded(engine) // DeepL: character limit reached
                // Redirects are not followed (see the class): the address is not the API's own.
                301, 302, 303, 307, 308 -> EngineFailure.Unavailable(engine, "HTTP $code: the server redirects this address; use the address it redirects to")
                // Any other 400 is the provider refusing *our request* (an option the chosen model does not support, an
                // unknown field): the provider's reason is what the user needs, not "unusable reply".
                400 -> if ("api key" in lower || "api_key" in lower) EngineFailure.MissingKey(engine, reply)
                else EngineFailure.Unavailable(engine, "HTTP 400" + (errorMessage(body)?.let { ": $it" } ?: ""), reply)
                500, 502, 503, 504, 529 -> EngineFailure.Overloaded(
                    engine, (retryAfter?.toLongOrNull()?.times(1000)) ?: 1_000,
                    "HTTP $code" + (errorMessage(body)?.let { ": $it" } ?: ""),
                )
                else -> EngineFailure.Unavailable(engine, "HTTP $code" + (errorMessage(body)?.let { ": $it" } ?: ""), reply)
            }
        }

        /**
         * The provider's own explanation (`error.message`, or `error` when it is a string), for the failure row: a 404
         * reads very differently as "model not found for API version" than as a proxy's HTML page. Never logged;
         * anything that looks like a credential is stripped and the rest is cut short.
         */
        fun errorMessage(body: String): String? {
            val text = runCatching {
                val root = Json.parseToJsonElement(body) as? JsonObject ?: return@runCatching null
                val err = root["error"]
                (err as? JsonObject)?.get("message")?.let { (it as? JsonPrimitive)?.content }
                    ?: (err as? JsonPrimitive)?.content
                    // FastAPI-shaped refusals, which is how PreferredAI's own models answer: {"detail": "target_lang is
                    // required"}. The detail is the whole reason the server gives, so it is the reason kept.
                    ?: (root["detail"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            }.getOrNull()?.trim().orEmpty()
            if (text.isEmpty()) return null
            val clean = text.replace(SECRET_LIKE, "…").replace(Regex("\\s+"), " ")
            return if (clean.length > MAX_MESSAGE) clean.take(MAX_MESSAGE) + "…" else clean
        }

        /** What a 403 body says when the key itself is the problem. */
        private val KEY_WORDS = listOf("api key", "api_key", "leaked", "invalid key", "unauthorized", "unauthenticated", "incorrect")
        private val SECRET_LIKE =Regex("[A-Za-z0-9_\\-]{24,}")
        private const val MAX_MESSAGE = 140
    }
}
