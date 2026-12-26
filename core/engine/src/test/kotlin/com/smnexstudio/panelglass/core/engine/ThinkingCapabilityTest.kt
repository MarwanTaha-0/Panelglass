package com.smnexstudio.panelglass.core.engine

import com.smnexstudio.panelglass.core.engine.llm.CustomOpenAiEngine
import com.smnexstudio.panelglass.core.engine.llm.ThinkingPolicy
import com.smnexstudio.panelglass.core.engine.llm.ThinkingState
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.CustomProvider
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
 * What a model list says about thinking, and what happens when it says nothing.
 *
 * The capability is read only from the reply to the user's own refresh, only for the exact model ids in it, and only in
 * the shape its provider documents. Everything else - a missing field, an unknown shape, a provider that says nothing -
 * leaves the settings untouched, so the rules that were verified in the code still answer.
 */
class ThinkingCapabilityTest {
    private lateinit var server: MockWebServer
    private val ds = MemoryDataStore()
    private val keys = testKeyStore(ds)
    private val settings = testSettings(ds)

    @BeforeEach fun start() { server = MockWebServer(); server.start() }
    @AfterEach fun stop() { server.shutdown() }

    private fun engine() = CustomOpenAiEngine(testSupport(), keys, settings).apply { allowHttpForTests = true }

    private fun row(json: String) = Json.parseToJsonElement(json).jsonObject

    @Test
    fun claudesOwnCapabilitiesAreReadInItsOwnShape() {
        val e = engine()
        // types.disabled supported: the documented disable.
        assertEquals(
            "off",
            e.capabilityOf(row("""{"capabilities":{"thinking":{"supported":true,"types":{"disabled":{"supported":true}}}}}"""), anthropic = true),
        )
        // only between_tools: its lowest setting, not an off.
        assertEquals(
            "reduce:between_tools",
            e.capabilityOf(row("""{"capabilities":{"thinking":{"supported":true,"types":{"between_tools":{"supported":true}}}}}"""), anthropic = true),
        )
        // a shape it does not recognise, and no capabilities at all: nothing is claimed.
        assertNull(e.capabilityOf(row("""{"capabilities":{"thinking":{"supported":true,"types":{}}}}"""), anthropic = true))
        assertNull(e.capabilityOf(row("""{"id":"claude-x"}"""), anthropic = true))
    }

    @Test
    fun openRoutersListIsReadInItsOwnShape() {
        val e = engine()
        assertEquals("default", e.capabilityOf(row("""{"reasoning":{"mandatory":true,"supported_efforts":["high","low"]}}"""), anthropic = false))
        assertEquals("off", e.capabilityOf(row("""{"reasoning":{"mandatory":false,"supported_efforts":["none","low"]}}"""), anthropic = false))
        assertEquals("reduce:minimal", e.capabilityOf(row("""{"reasoning":{"supported_efforts":["high","minimal","medium"]}}"""), anthropic = false))
        assertNull(e.capabilityOf(row("""{"reasoning":{}}"""), anthropic = false))
        assertNull(e.capabilityOf(row("""{"id":"vendor/model"}"""), anthropic = false))
        // A value this app has no order for is not guessed at.
        assertNull(e.capabilityOf(row("""{"reasoning":{"supported_efforts":["turbo"]}}"""), anthropic = false))
    }

    @Test
    fun theRefreshStoresWhatItReadAndReturnsTheSameList() = runBlocking {
        val base = server.url("/v1").toString()
        settings.setCustomKeys(listOf(CustomAiEntry("c1", base, "vendor/one", 1)))
        settings.setCustomSelectedKey("c1")
        keys.setCustom("c1", "k")
        server.enqueue(
            MockResponse().setBody(
                """{"data":[{"id":"vendor/one","reasoning":{"mandatory":true,"supported_efforts":["high"]}},
                   {"id":"vendor/two","reasoning":{"supported_efforts":["none","low"]}}]}""",
            ),
        )
        val list = engine().listModels(CustomAiEntry("c1", base, "vendor/one", 1), "k")
        assertEquals(listOf("vendor/one", "vendor/two"), list.map { it.id })
        assertEquals(1, server.requestCount, "the list is one request, as before")
        assertEquals("default", settings.customThinkingCap("c1", "vendor/one"))
        assertEquals("off", settings.customThinkingCap("c1", "vendor/two"))
    }

    @Test
    fun aListThatSaysNothingStoresNothingAndChangesNothing() = runBlocking {
        val base = server.url("/v1").toString()
        settings.setCustomKeys(listOf(CustomAiEntry("c1", base, "vendor/one", 1)))
        keys.setCustom("c1", "k")
        server.enqueue(MockResponse().setBody("""{"data":[{"id":"vendor/one"},{"id":"vendor/two"}]}"""))
        val list = engine().listModels(CustomAiEntry("c1", base, "vendor/one", 1), "k")
        assertEquals(listOf("vendor/one", "vendor/two"), list.map { it.id })
        assertTrue(settings.current().customThinkingCaps.isEmpty(), "nothing was stored for a reply that said nothing")
        assertNull(settings.customThinkingCap("c1", "vendor/one"))
    }

    @Test
    fun aChangedAddressTakesTheCapabilitiesWithIt() = runBlocking {
        val base = server.url("/v1").toString()
        settings.setCustomKeys(listOf(CustomAiEntry("c1", base, "vendor/one", 1)))
        settings.setCustomThinkingCaps("c1", mapOf("vendor/one" to "off"))
        assertEquals("off", settings.customThinkingCap("c1", "vendor/one"))
        settings.setCustomKeys(settings.current().customKeys.map { it.copy(baseUrl = "https://other.example.com/v1") })
        assertNull(settings.customThinkingCap("c1", "vendor/one"), "a fact read from one route does not describe another")
        assertTrue(settings.current().customThinkingCaps.isEmpty())
    }

    @Test
    fun aDeletedEntryTakesThemToo() = runBlocking {
        settings.setCustomKeys(listOf(CustomAiEntry("c1", "https://api.example.com/v1", "a", 1), CustomAiEntry("c2", "https://api.example.com/v1", "b", 2)))
        settings.setCustomThinkingCaps("c1", mapOf("a" to "off"))
        settings.setCustomThinkingCaps("c2", mapOf("b" to "default"))
        settings.setCustomKeys(settings.current().customKeys.filter { it.id == "c2" })
        assertNull(settings.customThinkingCap("c1", "a"))
        assertEquals("default", settings.customThinkingCap("c2", "b"))
    }

    @Test
    fun aDocumentedCapabilityDecidesTheRequest() {
        // A model the list says must think is sent no thinking field at all.
        val forced = ThinkingPolicy.ask(CustomProvider.OPENROUTER, false, "vendor/one", cap = "default")
        assertEquals(ThinkingState.DEFAULT, forced.state)
        assertTrue(forced.fields.isEmpty())
        // A documented disable is one.
        val off = ThinkingPolicy.ask(CustomProvider.OPENROUTER, false, "vendor/two", cap = "off")
        assertEquals(ThinkingState.DISABLE, off.state)
        assertEquals("""{"enabled":false}""", off.fields.single().second.toString())
        // A documented lowest effort is a reduction, and it is the effort the list named.
        val reduced = ThinkingPolicy.ask(CustomProvider.OPENROUTER, false, "vendor/three", cap = "reduce:minimal")
        assertEquals(ThinkingState.REDUCE, reduced.state)
        assertEquals("""{"effort":"minimal"}""", reduced.fields.single().second.toString())
        // Claude's between_tools stays its own shape.
        val between = ThinkingPolicy.ask(CustomProvider.CLAUDE, true, "claude-x", cap = "reduce:between_tools")
        assertEquals("""{"type":"between_tools"}""", between.fields.single().second.toString())
        // A token nobody wrote falls back to the static rules rather than being trusted.
        val unknown = ThinkingPolicy.ask(CustomProvider.OPENROUTER, false, "vendor/four", cap = "turbo")
        assertEquals(ThinkingState.UNKNOWN, unknown.state)
    }
}
