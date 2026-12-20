package com.smnexstudio.panelglass.core.engine.llm

import com.smnexstudio.panelglass.core.engine.MemoryDataStore
import com.smnexstudio.panelglass.core.engine.testKeyStore
import com.smnexstudio.panelglass.core.engine.testSettings
import com.smnexstudio.panelglass.core.engine.testSupport
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.EngineException
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.RegionItem
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TranslateRequest
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * One bubble the model answered badly costs that bubble, never the page it came with.
 *
 * The pipeline's contract for a refused item is to leave it as the page drew it, so a page whose other bubbles
 * translated is not a page whose shape was wrong: re-asking it in three other shapes spent a page of requests to end
 * with no translation at all, and in a Studio batch it stopped the run.
 */
class PerItemRefusalTest {

    private lateinit var server: MockWebServer
    private val ds = MemoryDataStore()
    private val keys = testKeyStore(ds)
    private val settings = testSettings(ds)
    private val items = listOf(
        RegionItem(0, "img", RegionKind.ENCLOSED, "Hello there"),
        RegionItem(1, "img", RegionKind.ENCLOSED, "See you"),
    )
    private val req = TranslateRequest(items, Lang.EN, Lang.AR)

    @BeforeEach fun start() { server = MockWebServer(); server.start() }
    @AfterEach fun stop() { server.shutdown() }

    /** A reply carrying [content] as the assistant's text, escaped as JSON. */
    private fun reply(content: String): MockResponse {
        val escaped = content.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
        return MockResponse().setBody("""{"choices":[{"message":{"content":"$escaped"}}]}""")
    }

    private suspend fun engine(): CustomOpenAiEngine {
        val base = server.url("/v1").toString()
        settings.setCustomBaseUrl(base)
        settings.setModel(EngineId.CUSTOM, "some-model-nobody-listed")
        settings.setCustomKeys(listOf(CustomAiEntry("c1", base, "some-model-nobody-listed", 1)))
        settings.setCustomSelectedKey("c1")
        keys.setCustom("c1", "k")
        return CustomOpenAiEngine(testSupport(), keys, settings).apply { allowHttpForTests = true }
    }

    @Test
    fun oneEchoedBubbleCostsThatBubbleAndNotThePage() = runBlocking {
        // Bubble 0 comes back as the source it was given (not a translation into Arabic); bubble 1 is a real answer.
        server.enqueue(reply("""[{"i":0,"text":"Hello there"},{"i":1,"text":"إلى اللقاء"}]"""))

        val out = engine().translate(req)

        assertEquals(listOf(1), out.map { it.i }, "the page did not keep its translated bubble")
        assertEquals(1, server.requestCount, "the page was re-asked in another shape over one bad bubble")
    }

    /**
     * The three answers the review named as taking the whole page down: an empty answer, a line still in the source
     * language, and an echo. Each costs its own bubble; the page keeps the rest and is not asked again in another shape.
     */
    @Test
    fun anEmptyAnswerOrAWrongLanguageLineCostsOnlyItsOwnBubble() = runBlocking {
        server.enqueue(reply("""[{"i":0,"text":""},{"i":1,"text":"إلى اللقاء"}]"""))
        val empty = engine().translate(req)
        assertEquals(listOf(1), empty.map { it.i }, "an empty answer took the page with it")
        assertEquals(1, server.requestCount, "the page was re-asked over an empty answer")

        server.enqueue(reply("""[{"i":0,"text":"See you"},{"i":1,"text":"إلى اللقاء"}]"""))
        val wrongScript = engine().translate(req)
        assertEquals(listOf(1), wrongScript.map { it.i }, "a line left in English took the page with it")
        assertEquals(2, server.requestCount, "the page was re-asked over one untranslated line")
    }

    /** And the same for a page of one bubble, where "keep the rest" has nothing to keep: that page fails, as it must. */
    @Test
    fun aSingleBubblePageThatWasNotTranslatedFails() = runBlocking {
        val one = TranslateRequest(listOf(RegionItem(0, "img", RegionKind.ENCLOSED, "Hello there")), Lang.EN, Lang.AR)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = reply("""[{"i":0,"text":"Hello there"}]""")
        }
        val failure = runCatching { engine().translate(one) }.exceptionOrNull()
        assertTrue(failure is EngineException, "a page that translated nothing was returned as translated")
    }

    @Test
    fun aPageThatTranslatedNothingStillMovesTheLadder() = runBlocking {
        // Every shape answers with the two sources again, so nothing survives in any of them.
        val echoed = """[{"i":0,"text":"Hello there"},{"i":1,"text":"See you"}]"""
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = reply(echoed)
        }

        val failure = runCatching { engine().translate(req) }.exceptionOrNull()

        assertTrue(failure is EngineException, "a page that translated nothing was returned as translated")
        assertTrue(server.requestCount > 1, "the ladder never stepped past the first shape")
    }
}
