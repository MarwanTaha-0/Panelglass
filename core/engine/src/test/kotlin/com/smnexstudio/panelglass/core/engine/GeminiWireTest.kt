package com.smnexstudio.panelglass.core.engine

import com.smnexstudio.panelglass.core.engine.http.HttpEngineSupport
import com.smnexstudio.panelglass.core.engine.llm.CustomOpenAiEngine
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.RegionItem
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TranslateRequest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The request an entry on Google's own compatibility address actually puts on the wire, with no network.
 *
 * The route is decided by the address, and a MockWebServer serves localhost, so a captured request there would be the
 * generic route and not Google's. This injects an HTTP client whose interceptor answers instead of connecting, which
 * leaves the address - and so the route - exactly what a real entry has, and reads the assembled body.
 */
class GeminiWireTest {
    private val google = "https://generativelanguage.googleapis.com/v1beta/openai"

    private suspend fun firstBody(model: String): String {
        val ds = MemoryDataStore()
        val keys = testKeyStore(ds)
        val settings = testSettings(ds)
        val reply = """{"choices":[{"message":{"content":"[{\"i\":0,\"text\":\"مرحبا\"}]"},"finish_reason":"stop"}]}"""
        var body = ""
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val buffer = Buffer()
            chain.request().body?.writeTo(buffer)
            body = buffer.readUtf8()
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(reply.toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
        settings.setCustomKeys(listOf(CustomAiEntry("c1", google, model, 1)))
        settings.setCustomSelectedKey("c1")
        keys.setCustom("c1", "k")
        val engine = CustomOpenAiEngine(
            HttpEngineSupport(client, Json { ignoreUnknownKeys = true; isLenient = true }, httpsOnly = false),
            keys,
            settings,
        )
        engine.translate(
            TranslateRequest(listOf(RegionItem(0, "img", RegionKind.ENCLOSED, "こんにちは")), Lang.JA, Lang.AR),
        )
        return body
    }

    /** gemini-3.5-flash: the id Google's own compatibility guide uses, whose model guide lists MINIMAL. */
    @Test
    fun a35FlashAsksForTheOneLevelEveryFamilyAccepts() = runBlocking {
        // The compatibility table names `minimal` only for "Gemini 3 Flash" and "Gemini 3.1 Flash-Lite"; an id it does
        // not name is asked for `low`, which it lists for every family. One field, and never `none`.
        val body = firstBody("gemini-3.5-flash")
        assertTrue(body.contains("\"reasoning_effort\":\"low\""), body)
        assertFalse(body.contains("\"reasoning_effort\":\"minimal\""), body)
        assertFalse(body.contains("\"reasoning_effort\":\"none\""), body)
    }

    /** A 2.5 Flash-Lite is the documented true disable: its first request is none. */
    @Test
    fun a25FlashLiteAsksForNoneFirst() = runBlocking {
        val body = firstBody("gemini-2.5-flash-lite")
        assertTrue(body.contains("\"reasoning_effort\":\"none\""), body)
    }

    /** The deprecated 2.5 Flash routes to a model that cannot be turned off: its body carries low, never none. */
    @Test
    fun theDeprecated25FlashAsksForLowAndNeverForNone() = runBlocking {
        val body = firstBody("gemini-2.5-flash")
        assertTrue(body.contains("\"reasoning_effort\":\"low\""), body)
        assertFalse(body.contains("\"reasoning_effort\":\"none\""), body)
    }

    /** An id the route has no documented answer for carries no thinking field at all. */
    @Test
    fun anUnknownIdCarriesNoThinkingField() = runBlocking {
        val body = firstBody("gemini-experimental-xyz")
        assertFalse(body.contains("reasoning_effort"), body)
        assertEquals(false, body.contains("enable_thinking"), body)
    }
}
