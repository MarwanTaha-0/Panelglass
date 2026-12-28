package com.smnexstudio.panelglass.core.engine

import com.smnexstudio.panelglass.core.engine.llm.CustomOpenAiEngine
import com.smnexstudio.panelglass.core.model.EngineException
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.PAGE_REQUEST_CAP
import com.smnexstudio.panelglass.core.model.RegionItem
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TranslateRequest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/** Wire-level checks for the "Custom AI" engine against a MockWebServer. */
class CustomOpenAiEngineTest {
    private lateinit var server: MockWebServer
    private val ds = MemoryDataStore()
    private val keys = testKeyStore(ds)
    private val settings = testSettings(ds)
    /**
     * Two lines of the page, each more than one word.
     *
     * The guard leaves a page whose every line is one word with no spaces as the page drew it instead of refusing it
     * ([PerItemRefusalTest] is where that behaviour is pinned), so a fixture of one-word lines would never reach the
     * refusals and the shape ladder this class is about. Keep the lines multi-word.
     */
    private val items = listOf(
        RegionItem(0, "img", RegionKind.ENCLOSED, "こんにちは、元気ですか"),
        RegionItem(1, "img", RegionKind.ENCLOSED, "ありがとう、助かりました"),
    )
    private val req = TranslateRequest(items, Lang.JA, Lang.EN)

    @BeforeEach fun start() { server = MockWebServer(); server.start() }
    @AfterEach fun stop() { server.shutdown() }

    /** The engine pointed at the test server; the address is what the user would type. */
    private suspend fun engine(base: String = server.url("/v1").toString()): CustomOpenAiEngine {
        settings.setCustomBaseUrl(base)
        settings.setModel(EngineId.CUSTOM, "my-model")
        return CustomOpenAiEngine(testSupport(), keys, settings).apply { allowHttpForTests = true }
    }

    private val ok = """{"choices":[{"message":{"content":"[{\"i\":0,\"text\":\"Hello\"},{\"i\":1,\"text\":\"Thanks\"}]"}}]}"""

    @Test
    fun theUsersModelAndKeyAreSentToTheConfiguredServer() = runBlocking {
        keys.set(EngineId.CUSTOM, "sk-custom")
        server.enqueue(MockResponse().setBody(ok))
        val engine = engine()

        val out = engine.translate(req)

        assertEquals(listOf("Hello", "Thanks"), out.sortedBy { it.i }.map { it.text })
        val sent = server.takeRequest()
        assertEquals("Bearer sk-custom", sent.getHeader("Authorization"))
        assertEquals("/v1/chat/completions", sent.path)
        val body = Json.parseToJsonElement(sent.body.readUtf8()).jsonObject
        assertEquals("my-model", body["model"]!!.jsonPrimitive.content)
        assertEquals("system", body["messages"]!!.jsonArray[0].jsonObject["role"]!!.jsonPrimitive.content)
    }

    @Test
    fun theRequestCarriesTextOnlyAndNoImage() = runBlocking {
        keys.set(EngineId.CUSTOM, "sk-custom")
        server.enqueue(MockResponse().setBody(ok))
        val engine = engine()

        engine.translate(req)

        val raw = server.takeRequest().body.readUtf8()
        assertFalse(raw.contains("image_url"), raw)
        assertFalse(raw.contains("base64"), raw)
        // Every message is a plain string, never a content array with an image part.
        for (m in Json.parseToJsonElement(raw).jsonObject["messages"]!!.jsonArray) {
            assertTrue(m.jsonObject["content"] is kotlinx.serialization.json.JsonPrimitive)
        }
    }

    @Test
    fun thePathIsNeverAppendedTwiceWhenTheUserPastesTheFullAddress() = runBlocking {
        keys.set(EngineId.CUSTOM, "sk-custom")
        server.enqueue(MockResponse().setBody(ok))
        val engine = engine(server.url("/v1/chat/completions").toString())

        engine.translate(req)

        assertEquals("/v1/chat/completions", server.takeRequest().path)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun aVersionPathTheUserWroteIsKeptAsItIs() = runBlocking {
        keys.set(EngineId.CUSTOM, "sk-custom")
        server.enqueue(MockResponse().setBody(ok))
        val engine = engine(server.url("/api/openai/v2").toString())

        engine.translate(req)

        assertEquals("/api/openai/v2/chat/completions", server.takeRequest().path)
    }

    @Test
    fun withoutAModelTheEngineIsUnavailableAndHitsNoNetwork() = runBlocking {
        keys.set(EngineId.CUSTOM, "sk-custom")
        settings.setCustomBaseUrl(server.url("/v1").toString())
        settings.setModel(EngineId.CUSTOM, "")
        val engine = CustomOpenAiEngine(testSupport(), keys, settings).apply { allowHttpForTests = true }

        val e = assertThrows(EngineException::class.java) { runBlocking { engine.translate(req) } }
        assertTrue(e.failure is EngineFailure.Unavailable)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun withoutAKeyTheEngineIsMissingKeyAndHitsNoNetwork() = runBlocking {
        val engine = engine()

        val e = assertThrows(EngineException::class.java) { runBlocking { engine.translate(req) } }
        assertTrue(e.failure is EngineFailure.MissingKey)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun withoutAServerAddressTheEngineIsUnavailableAndHitsNoNetwork() = runBlocking {
        keys.set(EngineId.CUSTOM, "sk-custom")
        settings.setModel(EngineId.CUSTOM, "my-model")
        settings.setCustomBaseUrl("")
        val engine = CustomOpenAiEngine(testSupport(), keys, settings).apply { allowHttpForTests = true }

        val e = assertThrows(EngineException::class.java) { runBlocking { engine.translate(req) } }
        assertTrue(e.failure is EngineFailure.Unavailable)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun aPlainHttpAddressIsRefusedInProduction() = runBlocking {
        keys.set(EngineId.CUSTOM, "sk-custom")
        settings.setCustomBaseUrl("http://192.168.1.5:1234/v1")
        settings.setModel(EngineId.CUSTOM, "my-model")
        // The test switch is off: production refuses a cleartext address.
        val engine = CustomOpenAiEngine(testSupport(), keys, settings)

        val e = assertThrows(EngineException::class.java) { runBlocking { engine.translate(req) } }
        assertTrue(e.failure is EngineFailure.Unavailable)
        assertEquals(0, server.requestCount)
    }

    /**
     * A 400 that names the request drops the thinking field first: it is the field only this app sends, so it is the
     * likeliest to be the one a server does not know. Temperature is kept on that attempt.
     */
    @Test
    fun aRefusedFieldIsDroppedBeforeTemperatureIs() = runBlocking {
        keys.set(EngineId.CUSTOM, "sk-custom")
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"Unknown field: reasoning_effort"}}"""))
        server.enqueue(MockResponse().setBody(ok))
        val engine = engine()

        val out = engine.translate(req)

        assertEquals(listOf("Hello", "Thanks"), out.sortedBy { it.i }.map { it.text })
        assertEquals(2, server.requestCount)
        val first = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        // The first thing a server he typed is asked for is no reasoning effort; that is the field this server refused.
        assertTrue("reasoning_effort" in first)
        val second = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertFalse("reasoning_effort" in second)
        assertTrue("temperature" in second, "temperature is dropped only after the field the server named")
        assertEquals("my-model", second["model"]!!.jsonPrimitive.content)
    }

    /** A server that refuses both is asked once more with neither: the field, then temperature. */
    @Test
    fun aServerThatRefusesBothIsAskedOnceMoreWithNeither() = runBlocking {
        keys.set(EngineId.CUSTOM, "sk-custom")
        // The thinking mechanisms are refused first (the entry probes them once), then the plain attempt with
        // temperature, and the last one with neither field goes through.
        repeat(4) {
            server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"Unsupported parameter"}}"""))
        }
        server.enqueue(MockResponse().setBody(ok))
        val engine = engine()

        val out = engine.translate(req)

        assertEquals(listOf("Hello", "Thanks"), out.sortedBy { it.i }.map { it.text })
        var last: kotlinx.serialization.json.JsonObject? = null
        while (true) {
            val r = server.takeRequest(20, java.util.concurrent.TimeUnit.MILLISECONDS) ?: break
            last = Json.parseToJsonElement(r.body.readUtf8()).jsonObject
        }
        assertTrue(last != null, "no request was sent")
        assertFalse("chat_template_kwargs" in last!!, "the last attempt still carried a thinking field: $last")
        assertFalse("reasoning_effort" in last!!, "the last attempt still carried a thinking field: $last")
        assertFalse("temperature" in last!!, "the last attempt still carried temperature: $last")
    }

    /** Three refusals in a row: the provider's own 400 is what the user reads, and nothing is retried again. */
    @Test
    fun aServerThatRefusesTheRequestEveryTimeIsUnavailable() = runBlocking {
        keys.set(EngineId.CUSTOM, "sk-custom")
        // Every mechanism and both plain attempts are refused: the call ends with the provider's own 400 and stops.
        repeat(12) {
            server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"Unsupported parameter: 'temperature'"}}"""))
        }
        val engine = engine()

        val e = assertThrows(EngineException::class.java) { runBlocking { engine.translate(req) } }
        assertTrue(e.failure is EngineFailure.Unavailable)
        // Three degrees and the two field-less attempts: the ladder no longer carries the effort value NVIDIA refuses.
        assertEquals(5, server.requestCount)
    }

    @Test
    fun anUnauthorizedAnswerIsMissingKey() = runBlocking {
        keys.set(EngineId.CUSTOM, "bad")
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"message":"Incorrect API key provided"}}"""))
        val engine = engine()

        val e = assertThrows(EngineException::class.java) { runBlocking { engine.translate(req) } }
        assertTrue(e.failure is EngineFailure.MissingKey)
    }

    @Test
    fun theEngineIsTextOnlyAndDoesNotReadCrops() = runBlocking {
        assertFalse(EngineId.CUSTOM.readsCrops)
        assertFalse(engine().acceptsImages)
        assertTrue(EngineId.CUSTOM.needsKey)
        assertTrue(EngineId.CUSTOM.hasModel)
    }

    @Test
    fun aGarbledReplyIsRetriedWithTheInputAndNoHistory() = runBlocking {
        keys.set(EngineId.CUSTOM, "sk-custom")
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"I am sorry, I cannot do that."}}]}"""))
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"```json\n[{\"i\":0,\"text\":\"Hello\"},{\"i\":1,\"text\":\"Thanks\"}]\n```"}}]}"""))
        val engine = engine()

        val out = engine.translate(req)

        assertEquals(listOf("Hello", "Thanks"), out.sortedBy { it.i }.map { it.text })
        assertEquals(2, server.requestCount)

        // Both requests, in the order they were sent.
        val first = server.takeRequest()
        val secondRequest = server.takeRequest()
        // The second request stands on its own: a system message and one user message, no assistant turn.
        val second = Json.parseToJsonElement(secondRequest.body.readUtf8()).jsonObject
        val messages = second["messages"]!!.jsonArray
        assertEquals(2, messages.size)
        assertEquals("system", messages[0].jsonObject["role"]!!.jsonPrimitive.content)
        assertEquals("user", messages[1].jsonObject["role"]!!.jsonPrimitive.content)
        for (m in messages) assertFalse(m.jsonObject["role"]!!.jsonPrimitive.content == "assistant")

        // The user message carries the original input and the correction.
        val user = messages[1].jsonObject["content"]!!.jsonPrimitive.content
        assertTrue(user.contains("\"i\":0"), user)
        assertTrue(user.contains("\"i\":1"), user)
        assertTrue(user.contains("The first character of your reply must be {"), user)
    }

    @Test
    fun aPartlyGoodReplyKeepsWhatItGotAndAsksOnlyForTheRest() = runBlocking {
        keys.set(EngineId.CUSTOM, "sk-custom")
        // Item 1 is missing: the reply is refused, but item 0 is a good translation.
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"[{\"i\":0,\"text\":\"Hello\"}]"}}]}"""))
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"[{\"i\":1,\"text\":\"Thanks\"}]"}}]}"""))
        val engine = engine()

        val out = engine.translate(req)

        assertEquals(listOf("Hello", "Thanks"), out.map { it.text })
        assertEquals(2, server.requestCount)
        val first = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        val second = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        val user = second["messages"]!!.jsonArray[1].jsonObject["content"]!!.jsonPrimitive.content
        // Only the missing item goes out again; the one already translated is not paid for twice.
        assertTrue(user.contains("\"i\":1") && user.contains("ありがとう、助かりました"), user)
        assertFalse(user.contains("\"i\":0") || user.contains("こんにちは、元気ですか"), user)
        // The repair call is never given less room than the first one had: a smaller ceiling is how a left-over item
        // ended up cut at the cap again.
        val firstCap = first["max_tokens"]!!.jsonPrimitive.content.toInt()
        assertEquals(firstCap, second["max_tokens"]!!.jsonPrimitive.content.toInt())
    }

    @Test
    fun aReplyWithEveryItemAmongJunkNeedsNoSecondCall() = runBlocking {
        keys.set(EngineId.CUSTOM, "sk-custom")
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"[{\"i\":0,\"text\":\"Hello\"},\"oops\",{\"i\":1,\"text\":\"Thanks\"}]"}}]}"""))
        val engine = engine()

        assertEquals(listOf("Hello", "Thanks"), engine.translate(req).map { it.text })
        assertEquals(1, server.requestCount)
    }

    @Test
    fun aReplyThatNeverHoldsTheShapeEndsAsAShapeRefusalNotAsUnavailable() = runBlocking {
        entry()
        // The JSON path retries a garbled reply once, and then the shape itself is the problem: every other shape is
        // asked, each one answering with something that is not a translation either, and the failure names the reason.
        // Every shape answers with its own question back, which is not a translation in any of them: the JSON path
        // retries once and then the ladder walks the rest, and the failure names the reason rather than "unavailable".
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                val asked = body["messages"]!!.jsonArray.last().jsonObject["content"]!!.jsonPrimitive.content
                return reply(asked)
            }
        }
        val engine = engine()

        val e = assertThrows(EngineException::class.java) { runBlocking { engine.translate(req) } }
        val failure = e.failure as EngineFailure.Unavailable
        assertTrue(failure.reason.startsWith("contract:"), failure.reason)
    }

    @Test
    fun aReplyWithEmptyFieldsIsAccepted() = runBlocking {
        keys.set(EngineId.CUSTOM, "sk-custom")
        server.enqueue(
            MockResponse().setBody(
                """{"model":"","created":-1,"usage":{"prompt_tokens":0,"completion_tokens":0,"total_tokens":0},""" +
                    """"choices":[{"message":{"content":"[{\"i\":0,\"text\":\"Hello\"},{\"i\":1,\"text\":\"Thanks\"}]"}}]}""",
            ),
        )
        val engine = engine()

        val out = engine.translate(req)

        assertEquals(listOf("Hello", "Thanks"), out.sortedBy { it.i }.map { it.text })
    }

    @Test
    fun aReplyWhoseContentIsAListOfPartsIsAccepted() = runBlocking {
        keys.set(EngineId.CUSTOM, "sk-custom")
        server.enqueue(
            MockResponse().setBody(
                """{"choices":[{"message":{"content":[{"type":"text","text":"[{\"i\":0,\"text\":\"Hello\"},""" +
                    """{\"i\":1,\"text\":\"Thanks\"}]"}]}}]}""",
            ),
        )
        val engine = engine()

        val out = engine.translate(req)

        assertEquals(listOf("Hello", "Thanks"), out.sortedBy { it.i }.map { it.text })
    }

    @Test
    fun aReplyWithoutContentIsMalformed() = runBlocking {
        // The shape he picked, so the answer is judged on its own: with nothing decided the ladder would go on to the
        // next shape after this one, which is a different question from what a reply with no content means.
        entry(contract = "NORMAL", manual = true)
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{}}]}"""))
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{}}]}"""))
        val engine = engine()

        val e = assertThrows(EngineException::class.java) { runBlocking { engine.translate(req) } }
        assertTrue(e.failure is EngineFailure.Malformed)
    }

    /**
     * A server that stopped at `max_tokens` says so in `finish_reason`, and what it wrote is a truncated array. That is
     * not a page to try again: it is the page holding more text than one call may write, so the call fails as a
     * stopping failure and the repair call is not made at all.
     */
    @Test
    fun aReplyCutAtTheCapStopsTheRunInsteadOfAskingForARepair() = runBlocking {
        keys.set(EngineId.CUSTOM, "sk-custom")
        server.enqueue(
            MockResponse().setBody(
                """{"choices":[{"finish_reason":"length","message":{"content":"[{\"i\":0,\"text\":\"Hel"}}]}""",
            ),
        )
        val engine = engine()

        val e = assertThrows(EngineException::class.java) { runBlocking { engine.translate(req) } }

        val failure = e.failure as EngineFailure.Unavailable
        assertTrue(failure.reason.contains("my-model"), failure.reason)
        assertTrue(failure.reason.contains("reply cap"), failure.reason)
        assertEquals(1, server.requestCount, "one call, no repair behind it")
    }

    /** A server that spells the cap `max_tokens` is read the same way. */
    @Test
    fun theOtherSpellingOfTheCapIsReadTheSameWay() = runBlocking {
        keys.set(EngineId.CUSTOM, "sk-custom")
        server.enqueue(
            MockResponse().setBody(
                """{"choices":[{"finish_reason":"max_tokens","message":{"content":"[{\"i\":0,\"text\":\"Hel"}}]}""",
            ),
        )
        val engine = engine()

        val e = assertThrows(EngineException::class.java) { runBlocking { engine.translate(req) } }

        assertTrue((e.failure as EngineFailure.Unavailable).reason.contains("reply cap"))
        assertEquals(1, server.requestCount)
    }

    /** A reply that ended on its own is read and translated as before. */
    @Test
    fun aReplyThatStoppedOnItsOwnIsTranslated() = runBlocking {
        keys.set(EngineId.CUSTOM, "sk-custom")
        server.enqueue(MockResponse().setBody("""{"choices":[{"finish_reason":"stop","message":{"content":"[{\"i\":0,\"text\":\"Hello\"},{\"i\":1,\"text\":\"Thanks\"}]"}}]}"""))
        val engine = engine()

        val out = engine.translate(req)

        assertEquals(listOf("Hello", "Thanks"), out.sortedBy { it.i }.map { it.text })
    }

    /** An entry of his own, as the sheet saves one: its own id, address, model and key. */
    private suspend fun entry(model: String = "my-model", contract: String? = null, manual: Boolean = false) {
        settings.setCustomKeys(
            listOf(
                CustomAiEntry(
                    id = "c1", baseUrl = server.url("/v1").toString(), model = model, number = 1,
                    contract = contract, contractManual = manual,
                ),
            ),
        )
        keys.setCustom("c1", "sk-custom")
    }

    private fun reply(content: String) =
        MockResponse().setBody("""{"choices":[{"message":{"content":${Json.encodeToString(kotlinx.serialization.json.JsonPrimitive(content))}}}]}""")

    /**
     * The ladder is finished, not one step deep: the JSON answer came back as the source again, the next shape was
     * found with a probe of the app's own few words, and the page was then asked in it and answered properly.
     */
    @Test
    fun everyShapeIsTriedUntilOneTranslatesAndTheOneThatDidIsRemembered() = runBlocking {
        entry()
        // The JSON shape answers with the source itself: the guard refuses it.
        server.enqueue(reply("""[{"i":0,"text":"こんにちは、元気ですか"},{"i":1,"text":"ありがとう、助かりました"}]"""))
        // The probe of the next shape (numbered lines): one line in, one translation out.
        server.enqueue(reply("The lamp is on the table."))
        // The page itself, in that shape: two lines, in order.
        server.enqueue(reply("Hello\nThanks"))
        val engine = engine()

        val out = engine.translate(req)

        assertEquals(listOf("Hello", "Thanks"), out.sortedBy { it.i }.map { it.text })
        assertEquals(3, server.requestCount)
        val stored = settings.current().customKeys.single()
        assertEquals("NUMBERED_LINES", stored.contract, "the shape that translated is kept on the entry")
        assertFalse(stored.contractManual, "and it is the app's finding, not his pick")
    }

    /** A key refused during the probe is that failure, and no other shape is asked after it. */
    @Test
    fun aRefusedKeyDuringAProbeIsNotAnsweredByAnotherShape() = runBlocking {
        entry()
        server.enqueue(reply("""[{"i":0,"text":"こんにちは、元気ですか"},{"i":1,"text":"ありがとう、助かりました"}]"""))
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"message":"Incorrect API key provided"}}"""))
        val engine = engine()

        val e = assertThrows(EngineException::class.java) { runBlocking { engine.translate(req) } }
        assertTrue(e.failure is EngineFailure.MissingKey)
        assertEquals(2, server.requestCount)
    }

    /** A rate limit on the first shape is the answer: the page is not asked in another shape after it. */
    @Test
    fun aBusyServerStopsTheLadderAtTheFirstShape() = runBlocking {
        entry()
        server.enqueue(MockResponse().setResponseCode(429).setBody("""{"error":{"message":"rate limit"}}"""))
        val engine = engine()

        val e = assertThrows(EngineException::class.java) { runBlocking { engine.translate(req) } }
        assertTrue(e.failure is EngineFailure.RateLimited, e.failure.toString())
        assertEquals(1, server.requestCount)
    }

    /** The shape he picked is the only one asked, and its refusal says what came back rather than "unavailable". */
    @Test
    fun aShapeHePickedIsNotMovedOn() = runBlocking {
        entry(contract = "PLAIN_INSTRUCTION", manual = true)
        // One line per call in this shape, and each answer is the source again: nothing translated, so the page is
        // refused in the shape he picked rather than stepped past into another one.
        server.enqueue(reply("こんにちは、元気ですか"))
        server.enqueue(reply("ありがとう、助かりました"))
        val engine = engine()

        val e = assertThrows(EngineException::class.java) { runBlocking { engine.translate(req) } }
        assertEquals("contract:not-a-translation", (e.failure as EngineFailure.Unavailable).reason)
        assertEquals(2, server.requestCount)
    }

    /**
     * A page has a ceiling on the requests it may make, across every shape the ladder tries: past it the page is failed
     * rather than re-asked for ever, and the failure is the page's own.
     */
    @Test
    fun aPageStopsAtItsRequestCeiling() = runBlocking {
        entry(model = "some-model-nobody-listed")
        val page = (1..30).map { RegionItem(it, "img", RegionKind.ENCLOSED, "line $it") }
        // Every shape answers with a line that is not a translation of what it was given, so the ladder keeps walking.
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = reply("""[{"i":0,"text":"line 1"}]""")
        }

        val e = assertThrows(EngineException::class.java) {
            runBlocking { engine().translate(TranslateRequest(page, Lang.JA, Lang.EN)) }
        }
        assertEquals(PAGE_REQUEST_CAP, (e.failure as EngineFailure.Unavailable).reason)
        assertEquals(28, server.requestCount)
    }

    /** And an ordinary page, and a small line-mode page, stay far under it. */
    @Test
    fun anOrdinaryPageStaysUnderTheCeiling() = runBlocking {
        entry()
        server.enqueue(reply("""[{"i":0,"text":"Hello"},{"i":1,"text":"Thanks"}]"""))
        engine().translate(req)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun aSmallLinePageStaysUnderTheCeiling() = runBlocking {
        entry(contract = "NUMBERED_LINES", manual = true)
        server.enqueue(reply("Hello\nThanks"))
        engine().translate(req)
        assertEquals(1, server.requestCount)
    }

    /**
     * A long page gets room for its own answer. The ceiling used to be 1024 tokens for the whole page, so a page past
     * about 3600 characters was cut off, came back with fewer lines than it had, and was refused as a line-count
     * mismatch and asked again in another shape.
     */
    @Test
    fun aLongPageGetsRoomForItsOwnAnswer() = runBlocking {
        entry(contract = "NUMBERED_LINES", manual = true)
        // Sixty lines of forty characters: about 1200 tokens of source, past the old 1024 ceiling.
        val page = (1..60).map { RegionItem(it, "img", RegionKind.ENCLOSED, "あ".repeat(40)) }
        server.enqueue(reply(page.joinToString("\n") { "line ${it.i}" }))
        val engine = engine()

        engine.translate(TranslateRequest(page, Lang.JA, Lang.EN))

        val body = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        val cap = body["max_tokens"]!!.jsonPrimitive.content.toInt()
        assertTrue(cap > 1024, "the page is still cut at the old ceiling: $cap")
        assertTrue(cap >= 1200, "the reply ceiling does not cover the page's own answer: $cap")
    }

    /** The probe asks the app's own few words, names itself, and asks for less room than the page does. */
    @Test
    fun theProbeNamesItselfAndAsksForLessThanThePage() = runBlocking {
        entry()
        server.enqueue(reply("""[{"i":0,"text":"こんにちは、元気ですか"},{"i":1,"text":"ありがとう、助かりました"}]"""))
        server.enqueue(reply("The lamp is on the table."))
        server.enqueue(reply("Hello\nThanks"))
        val engine = engine()

        engine.translate(req)

        server.takeRequest()
        val probe = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        val probeText = probe["messages"]!!.jsonArray[1].jsonObject["content"]!!.jsonPrimitive.content
        assertTrue(probeText.contains("Panelglass shape probe"), probeText)
        val page = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        val probeCap = probe["max_tokens"]!!.jsonPrimitive.content.toInt()
        assertTrue(probeCap <= 512, "the probe asks for a few words' worth of reply, not a page: $probeCap")
        assertEquals(2, page["messages"]!!.jsonArray.size)
    }

    /**
     * A rate limit during the second step is that rate limit, not the first shape's refusal.
     *
     * The walk asks a second shape only after a shape refusal, so the interesting failure is the one that arrives there:
     * the provider's own 429, with the wait it asked for, thrown as it is and with nothing asked after it. Before the
     * ladder was finished this case was reported as "unavailable" carrying the first refusal's message.
     */
    @Test
    fun aRateLimitDuringTheSecondStepKeepsItsOwnWaitAndEndsTheWalk() = runBlocking {
        entry()
        // The first shape answers with the source itself: a shape refusal, so the next shape is probed.
        server.enqueue(reply("""[{"i":0,"text":"こんにちは、元気ですか"},{"i":1,"text":"ありがとう、助かりました"}]"""))
        server.enqueue(
            MockResponse().setResponseCode(429).setHeader("Retry-After", "7")
                .setBody("""{"error":{"message":"rate limit reached"}}"""),
        )
        val engine = engine()

        val e = assertThrows(EngineException::class.java) { runBlocking { engine.translate(req) } }
        val failure = e.failure as EngineFailure.RateLimited
        assertEquals(7_000L, failure.retryAfterMs, "the provider's own wait is the one that is kept")
        assertEquals(2, server.requestCount, "a rate limit is not answered by asking a third time")
    }
}
