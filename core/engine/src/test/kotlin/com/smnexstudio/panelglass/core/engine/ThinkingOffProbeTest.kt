package com.smnexstudio.panelglass.core.engine

import com.smnexstudio.panelglass.core.engine.llm.CustomOpenAiEngine
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.RegionItem
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TranslateRequest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * Turning a model's thinking off: the mechanisms are tried once per entry, and success is judged by the reply.
 *
 * A field the server accepts is not a field that worked - a model can take "reasoning_effort: none" and think anyway -
 * so the reply's own usage decides, and only the mechanism that really stopped the reasoning is remembered on the entry.
 */
class ThinkingOffProbeTest {
    private lateinit var server: MockWebServer
    private val ds = MemoryDataStore()
    private val keys = testKeyStore(ds)
    private val settings = testSettings(ds)
    private val items = listOf(RegionItem(0, "img", RegionKind.ENCLOSED, "こんにちは"))
    private val req = TranslateRequest(items, Lang.JA, Lang.EN)
    private val ok = """{"choices":[{"message":{"content":"[{\"i\":0,\"text\":\"Hello\"}]"},"finish_reason":"stop"}]}"""
    private val thought = """{"choices":[{"message":{"content":"[{\"i\":0,\"text\":\"Hello\"}]"},"finish_reason":"stop"}],""" +
        """"usage":{"prompt_tokens":10,"completion_tokens":90,"completion_tokens_details":{"reasoning_tokens":80}}}"""

    @BeforeEach fun start() { server = MockWebServer(); server.start() }
    @AfterEach fun stop() { server.shutdown() }

    private suspend fun engine(entry: CustomAiEntry? = null): CustomOpenAiEngine {
        val base = server.url("/v1").toString()
        settings.setCustomBaseUrl(base)
        settings.setModel(EngineId.CUSTOM, "nvidia/some-model")
        settings.setCustomKeys(listOf(entry ?: CustomAiEntry("c1", base, "nvidia/some-model", 1)))
        keys.setCustom("c1", "k")
        return CustomOpenAiEngine(testSupport(), keys, settings).apply { allowHttpForTests = true }
    }

    /** The thinking mechanism a request body carries, or null when it carries none. */
    private fun mechanismOf(body: String): String? =
        listOf("reasoning_effort", "chat_template_kwargs", "\"reasoning\"", "\"thinking\"", "enable_thinking")
            .firstOrNull { body.contains(it) }

    private fun sentBodies(): List<String> = buildList {
        while (true) {
            val r = server.takeRequest(50, java.util.concurrent.TimeUnit.MILLISECONDS) ?: break
            add(r.body.readUtf8())
        }
    }

    @Test
    fun aMechanismTheServerRefusesIsSkippedAndTheNextIsTried() = runBlocking {
        // "reasoning_effort: none" is refused with a 400; "minimal" is accepted and the reply thought nothing.
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"unknown field reasoning_effort"}}"""))
        server.enqueue(MockResponse().setBody(ok))
        engine().translate(req)
        val bodies = sentBodies()
        assertEquals(2, bodies.size, "the refused field was not followed by a second attempt")
        // Which mechanism comes first depends on the provider the address names; what matters is that the refused one
        // is followed by a different one, not that a particular field is tried first.
        assertTrue(mechanismOf(bodies[0]) != null, "the first attempt carried no thinking mechanism: $bodies")
        assertTrue(mechanismOf(bodies[1]) != mechanismOf(bodies[0]), "the same mechanism was tried twice: $bodies")
    }

    @Test
    fun aMechanismThatLeavesReasoningInTheReplyIsAFailure() = runBlocking {
        // Accepted, but the model thought anyway: that is not a working mechanism, so the next one is tried.
        server.enqueue(MockResponse().setBody(thought))
        server.enqueue(MockResponse().setBody(ok))
        engine().translate(req)
        val bodies = sentBodies()
        assertTrue(bodies.size >= 2, "a reply that still thought was taken as success")
        assertTrue(mechanismOf(bodies[1]) != mechanismOf(bodies[0]), "a reply that thought was not followed by the next mechanism: $bodies")
    }

    @Test
    fun aReplyThatCarriesItsThinkingAsTextIsNotAMechanismThatWorked() = runBlocking {
        // Several compatible routes write the reasoning into the message and say nothing about it in usage. That is the
        // only evidence there is, and it says the model thought, so the mechanism did not work and the next is tried.
        val textThought = """{"choices":[{"message":{"content":"[{\"i\":0,\"text\":\"Hello\"}]",""" +
            """"reasoning_content":"the user wants a greeting in English"},"finish_reason":"stop"}]}"""
        server.enqueue(MockResponse().setBody(textThought))
        server.enqueue(MockResponse().setBody(ok))
        engine().translate(req)
        val bodies = sentBodies()
        assertTrue(bodies.size >= 2, "a reply that carried its thinking as text was taken as success")
        assertTrue(
            mechanismOf(bodies[1]) != mechanismOf(bodies[0]),
            "the next mechanism was not tried after a reply that thought: $bodies",
        )
    }

    @Test
    fun aProviderThatReportsZeroReasoningConfirmsItAndOneThatSaysNothingDoesNot() = runBlocking {
        // The provider's own number: zero. That answers the question, so the mechanism is recorded as confirmed.
        val zero = """{"choices":[{"message":{"content":"[{\"i\":0,\"text\":\"Hello\"}]"},"finish_reason":"stop"}],""" +
            """"usage":{"prompt_tokens":10,"completion_tokens":5,"completion_tokens_details":{"reasoning_tokens":0}}}"""
        server.enqueue(MockResponse().setBody(zero))
        engine().translate(req)
        val confirmed = settings.current().customKeys.single()
        assertEquals(CustomAiEntry.THINKING_CONFIRMED, confirmed.thinkingEvidence)
        assertTrue(confirmed.thinkingMode != null, "no mechanism was remembered")
    }

    @Test
    fun aReplyThatSaysNothingAboutReasoningLeavesTheMechanismUnconfirmed() = runBlocking {
        // No usage at all: the field was accepted and nothing more is known, which is not the same as off.
        server.enqueue(MockResponse().setBody(ok))
        engine().translate(req)
        assertEquals(CustomAiEntry.THINKING_UNVERIFIED, settings.current().customKeys.single().thinkingEvidence)
    }

    @Test
    fun aCustomServerIsAskedForNoReasoningEffortFirst() = runBlocking {
        // Measured on the live endpoint: reasoning_effort none gave a clean short answer on both models that think, and
        // the chat template's own switch was clean on one and left the other writing several answers at once.
        server.enqueue(MockResponse().setBody(ok))
        engine().translate(req)
        val bodies = sentBodies()
        assertEquals(1, bodies.size)
        assertTrue(
            bodies[0].contains("\"reasoning_effort\":\"none\""),
            "a custom server was not asked for no reasoning effort first: ${bodies[0]}",
        )
    }

    @Test
    fun theMechanismThatWorkedIsRememberedAndLaterCallsProbeNothing() = runBlocking {
        val entry = CustomAiEntry("c1", server.url("/v1").toString(), "nvidia/some-model", 1, thinkingMode = "reasoning_effort=\"minimal\"")
        server.enqueue(MockResponse().setBody(ok))
        engine(entry).translate(req)
        val bodies = sentBodies()
        assertEquals(1, bodies.size, "an entry with a remembered mechanism probed again")
        assertTrue(bodies[0].contains("minimal"))
        assertTrue(bodies[0].contains("reasoning_effort"))
    }

    @Test
    /**
     * An entry-wide refusal is not a verdict on a model this version has not tried.
     *
     * The flag was written when one answer covered a whole entry; read as a gate it would leave a model that has a field
     * of its own with none. So the first page asks the degrees, and only what this model's own answers say is kept.
     */
    @Test
    fun anEntryWideRefusalIsNotAVerdictOnAModelThatWasNeverTried() = runBlocking {
        val entry = CustomAiEntry(
            "c1", server.url("/v1").toString(), "nvidia/some-model", 1,
            thinkingMode = CustomAiEntry.THINKING_REFUSED,
        )
        server.enqueue(MockResponse().setBody(ok))
        engine(entry).translate(req)
        val bodies = sentBodies()
        assertEquals(1, bodies.size)
        assertTrue(
            listOf("reasoning_effort", "chat_template_kwargs", "enable_thinking").any { bodies[0].contains(it) },
            "a model that was never tried was sent no degree at all: ${bodies[0]}",
        )
    }
}
