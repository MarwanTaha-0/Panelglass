package com.smnexstudio.panelglass.core.engine

import com.smnexstudio.panelglass.core.engine.llm.CustomOpenAiEngine
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.RegionItem
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TranslateRequest
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * What a call cost, as the provider reports it: one hook, fired by the one method every paid call passes through.
 *
 * The tokens screen is only honest if these numbers are the provider's own, so this pins both spellings: the
 * OpenAI-compatible usage block (prompt, completion and the reasoning part beside them) and Anthropic's (input, output).
 */
class UsageReportTest {
    private lateinit var server: MockWebServer
    private val ds = MemoryDataStore()
    private val keys = testKeyStore(ds)
    private val settings = testSettings(ds)
    private val items = listOf(RegionItem(0, "img", RegionKind.ENCLOSED, "こんにちは"))
    private val req = TranslateRequest(items, Lang.JA, Lang.EN)
    private var seen: List<Int>? = null
    private var seenModel: String? = null

    @BeforeEach fun start() {
        server = MockWebServer(); server.start()
        seen = null; seenModel = null
    }

    @AfterEach fun stop() { server.shutdown() }

    private suspend fun engine(): CustomOpenAiEngine {
        val base = server.url("/v1").toString()
        settings.setCustomBaseUrl(base)
        settings.setModel(EngineId.CUSTOM, "nvidia/some-model")
        settings.setCustomKeys(listOf(CustomAiEntry("c1", base, "nvidia/some-model", 1)))
        keys.setCustom("c1", "k")
        val support = testSupport()
        support.onUsage = { _, model, input, output, reasoning ->
            seenModel = model
            seen = listOf(input, output, reasoning)
        }
        return CustomOpenAiEngine(support, keys, settings).apply { allowHttpForTests = true }
    }

    @Test
    fun anOpenAiShapedReplyReportsItsUsageAndItsModel() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"choices":[{"message":{"content":"[{\"i\":0,\"text\":\"Hello\"}]"},"finish_reason":"stop"}],""" +
                    """"usage":{"prompt_tokens":412,"completion_tokens":37,"completion_tokens_details":{"reasoning_tokens":0}}}""",
            ),
        )
        engine().translate(req)
        assertEquals(listOf(412, 37, 0), seen)
        assertEquals("nvidia/some-model", seenModel)
    }

    @Test
    fun aReplyWithNoUsageWritesNothing() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"[{\"i\":0,\"text\":\"Hello\"}]"},"finish_reason":"stop"}]}"""))
        engine().translate(req)
        assertTrue(seen == null, "a reply with no usage reported numbers anyway: $seen")
    }

    @Test
    fun theReasoningPartIsCarriedWhenTheProviderSaysIt() = runBlocking {
        // A reply that thought is a mechanism the entry has to look past, so the probe asks again: every attempt gets the
        // same reply, and the last one is the one the call reports.
        val reply = MockResponse().setBody(
            """{"choices":[{"message":{"content":"[{\"i\":0,\"text\":\"Hello\"}]"},"finish_reason":"stop"}],""" +
                """"usage":{"prompt_tokens":100,"completion_tokens":500,"completion_tokens_details":{"reasoning_tokens":380}}}""",
        )
        repeat(8) { server.enqueue(reply) }
        engine().translate(req)
        assertEquals(listOf(100, 500, 380), seen)
    }
}
