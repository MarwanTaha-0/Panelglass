package com.smnexstudio.panelglass.core.engine

import com.smnexstudio.panelglass.core.engine.llm.CustomOpenAiEngine
import com.smnexstudio.panelglass.core.engine.llm.REASON_SHAPE_LOCKED
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.ContextPair
import com.smnexstudio.panelglass.core.model.EngineException
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.PairSeparator
import com.smnexstudio.panelglass.core.model.RegionItem
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TranslateRequest
import com.smnexstudio.panelglass.core.model.TranslationContract
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * The three shapes a model that cannot hold a JSON schema is asked in, and the guard that refuses an answer which did
 * not translate anything.
 */
class ContractShapesTest {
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

    private fun reply(text: String) =
        MockResponse().setBody("""{"choices":[{"message":{"content":"${text.replace("\n", "\\n")}"},"finish_reason":"stop"}]}""")

    private suspend fun engine(
        contract: TranslationContract?,
        model: String = "nvidia/riva-translate-4b-instruct-v2",
        locked: Boolean = false,
    ): CustomOpenAiEngine {
        val base = server.url("/v1").toString()
        settings.setCustomBaseUrl(base)
        settings.setModel(EngineId.CUSTOM, model)
        settings.setCustomKeys(
            listOf(
                // His own pick, so the shape under test is the only one asked: the ladder that walks the other shapes
                // has its own tests in CustomOpenAiEngineTest, and these are about one shape's mechanics.
                CustomAiEntry(
                    "c1", base, model, 1,
                    contract = contract?.name,
                    // A pick is a pick only when he made one: a locked shape is the same promise made with the switch,
                    // and the ladder's own tests are what keep the two apart.
                    contractManual = contract != null && !locked,
                    contractLocked = locked,
                ),
            ),
        )
        settings.setCustomSelectedKey("c1")
        keys.setCustom("c1", "k")
        return CustomOpenAiEngine(testSupport(), keys, settings).apply { allowHttpForTests = true }
    }

    /**
     * A reply carrying [content] as the assistant's text, escaped so the body is JSON.
     *
     * The class's own [reply] is for answers with no quotes in them; a JSON array sent through it makes a body the
     * engine cannot parse, which is a different failure from the one these tests are about.
     */
    private fun quotedReply(content: String): MockResponse {
        val escaped = content.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
        return MockResponse().setBody("""{"choices":[{"message":{"content":"$escaped"},"finish_reason":"stop"}]}""")
    }

    private fun bodies(): List<String> = buildList {
        while (true) {
            val r = server.takeRequest(50, java.util.concurrent.TimeUnit.MILLISECONDS) ?: break
            add(r.body.readUtf8())
        }
    }

    @Test
    fun thePairContractSendsThePageInOneCallWithTheMeasuredSeparator() = runBlocking {
        // The probe starts at (##): the one candidate measured on both models he uses, on the same twelve-line page.
        server.enqueue(reply("أهلاً (##) أراك"))
        val out = engine(TranslationContract.NMT_PAIR).translate(req)
        assertEquals(listOf("أهلاً", "أراك"), out.map { it.text })
        val sent = bodies()
        assertEquals(1, sent.size, "the page was asked line by line")
        val messages = Json.parseToJsonElement(sent[0]).jsonObject["messages"]!!.jsonArray
        assertEquals("en-ar", messages[0].jsonObject["content"]!!.jsonPrimitive.content)
        assertEquals("Hello there(##)See you", messages[1].jsonObject["content"]!!.jsonPrimitive.content)
    }

    @Test
    fun theSeparatorLadderKeepsTheFirstCandidateWhoseCountSurvives() = runBlocking {
        // A model that drops the first two candidates and keeps the third: the page is still one call, and the one that
        // worked is remembered on the entry instead of being probed for again on every page.
        server.enqueue(reply("أهلاً أراك"))
        server.enqueue(reply("أهلاً أراك"))
        server.enqueue(reply("أهلاً (#_?) أراك"))
        val out = engine(TranslationContract.NMT_PAIR).translate(req)
        assertEquals(listOf("أهلاً", "أراك"), out.map { it.text })
        assertEquals(3, bodies().size, "the probe did not walk the candidates")
        assertEquals(PairSeparator.encode(PairSeparator.HASH_Q), settings.current().customKeys.single().pairSeparator)
    }

    @Test
    fun aRememberedSeparatorCostsOneCallAndIsNotProbedAgain() = runBlocking {
        val e = engine(TranslationContract.NMT_PAIR)
        // The first page: (##) is dropped, the bracket pair from his list survives, and that is what is kept.
        server.enqueue(reply("أهلاً أراك"))
        server.enqueue(reply("أهلاً [==] أراك"))
        e.translate(req)
        assertEquals(2, bodies().size)
        assertEquals(PairSeparator.encode(PairSeparator.BRACKET_EQ), settings.current().customKeys.single().pairSeparator)

        // The next page: one call, with the remembered marker, and nothing else tried.
        server.enqueue(reply("صباحاً [==] وداعاً"))
        val next = TranslateRequest(
            listOf(
                RegionItem(0, "img", RegionKind.ENCLOSED, "Morning"),
                RegionItem(1, "img", RegionKind.ENCLOSED, "Goodbye"),
            ),
            Lang.EN, Lang.AR,
        )
        val out = e.translate(next)
        assertEquals(listOf("صباحاً", "وداعاً"), out.map { it.text })
        val sent = bodies()
        assertEquals(1, sent.size, "the remembered marker was probed again")
        val user = Json.parseToJsonElement(sent[0]).jsonObject["messages"]!!.jsonArray[1].jsonObject["content"]!!.jsonPrimitive.content
        assertEquals("Morning[==]Goodbye", user)
    }

    @Test
    fun aPageNoCandidateSurvivesFallsBackToOneTextPerCallAndRemembersNothing() = runBlocking {
        // Every candidate dropped: four page calls, then the page is asked line by line.
        repeat(PairSeparator.candidatesFor("nvidia/riva-translate-4b-instruct-v2", false).size) { server.enqueue(reply("أهلاً أراك")) }
        server.enqueue(reply("أهلاً"))
        server.enqueue(reply("أراك"))
        val out = engine(TranslationContract.NMT_PAIR).translate(req)
        assertEquals(listOf("أهلاً", "أراك"), out.map { it.text })
        assertEquals(PairSeparator.candidatesFor("nvidia/riva-translate-4b-instruct-v2", false).size + 2, bodies().size, "the fallback did not ask line by line")
        assertEquals(null, settings.current().customKeys.single().pairSeparator, "a single page decided the marker")
    }

    @Test
    fun aLineThatAlreadyCarriesTheMarkerSkipsItAndTheTextIsSentExactly() = runBlocking {
        val marked = TranslateRequest(
            listOf(
                RegionItem(0, "img", RegionKind.ENCLOSED, "He said (##) twice, | and more"),
                RegionItem(1, "img", RegionKind.ENCLOSED, "See you"),
            ),
            Lang.EN, Lang.AR,
        )
        server.enqueue(reply("أهلاً [==] أراك"))
        engine(TranslationContract.NMT_PAIR).translate(marked)
        val sent = Json.parseToJsonElement(bodies()[0]).jsonObject["messages"]!!.jsonArray
        val user = sent[1].jsonObject["content"]!!.jsonPrimitive.content
        // The candidate the first line already carries is skipped, so the page goes out with the next one.
        assertEquals("He said (##) twice, | and more[==]See you", user)
        assertEquals(1, Regex(Regex.escape("[==]")).findAll(user).count(), "the page did not go out on one marker: $user")
    }

    /**
     * A remembered marker is not the only candidate a colliding page may use.
     *
     * The behaviour he was given is that a colliding delimiter is skipped and the next eligible one is tried before the
     * page is asked line by line. A stored marker used to short-circuit that: the ladder became a single element, so a
     * page carrying it fell straight through to one call per line even on a route with another measured marker.
     */
    @Test
    fun aRememberedMarkerThatThePageCarriesGivesWayToTheRoutesNextOne() = runBlocking {
        val e = engine(TranslationContract.NMT_PAIR)
        settings.setCustomPairSeparator("c1", PairSeparator.encode(PairSeparator.HASH))
        val marked = TranslateRequest(
            listOf(
                RegionItem(0, "img", RegionKind.ENCLOSED, "He said (##) twice"),
                RegionItem(1, "img", RegionKind.ENCLOSED, "See you"),
            ),
            Lang.EN, Lang.AR,
        )
        server.enqueue(reply("أهلاً [==] أراك"))
        val out = e.translate(marked)
        assertEquals(listOf("أهلاً", "أراك"), out.map { it.text })
        val sent = bodies()
        assertEquals(1, sent.size, "the page was asked line by line instead of with the route's next marker")
        val user = Json.parseToJsonElement(sent[0]).jsonObject["messages"]!!.jsonArray[1].jsonObject["content"]!!.jsonPrimitive.content
        assertEquals("He said (##) twice[==]See you", user)
        assertEquals(PairSeparator.encode(PairSeparator.HASH), settings.current().customKeys.single().pairSeparator)
    }

    /** A route with no other measured marker has nothing to offer, so the safe line-by-line fallback is the answer. */
    @Test
    fun aRouteWithNoSecondMarkerStillFallsBackToOneTextPerCall() = runBlocking {
        val e = engine(TranslationContract.NMT_PAIR, model = "some-chat-model")
        settings.setCustomPairSeparator("c1", PairSeparator.encode(PairSeparator.HASH))
        val marked = TranslateRequest(
            listOf(
                RegionItem(0, "img", RegionKind.ENCLOSED, "He said (##) twice"),
                RegionItem(1, "img", RegionKind.ENCLOSED, "See you"),
            ),
            Lang.EN, Lang.AR,
        )
        server.enqueue(reply("أهلاً"))
        server.enqueue(reply("أراك"))
        val out = e.translate(marked)
        assertEquals(listOf("أهلاً", "أراك"), out.map { it.text })
        val sent = bodies()
        assertEquals(2, sent.size, "a route with one marker asked something other than one text per call")
        val first = Json.parseToJsonElement(sent[0]).jsonObject["messages"]!!.jsonArray[1].jsonObject["content"]!!.jsonPrimitive.content
        assertEquals("He said (##) twice", first)
    }

    /** An ordinary page still costs one call with the remembered marker, and nothing is probed. */
    @Test
    fun anOrdinaryPageStillCostsOneCallWithTheRememberedMarker() = runBlocking {
        val e = engine(TranslationContract.NMT_PAIR)
        settings.setCustomPairSeparator("c1", PairSeparator.encode(PairSeparator.HASH))
        server.enqueue(reply("أهلاً (##) أراك"))
        val out = e.translate(req)
        assertEquals(listOf("أهلاً", "أراك"), out.map { it.text })
        assertEquals(1, bodies().size, "an ordinary page cost more than one call")
        assertEquals(PairSeparator.encode(PairSeparator.HASH), settings.current().customKeys.single().pairSeparator)
    }

    @Test
    fun aReplyTheModelNumberedComesBackWithoutItsNumbers() = runBlocking {
        server.enqueue(reply("1. أهلاً (##) 2. أراك"))
        val out = engine(TranslationContract.NMT_PAIR).translate(req)
        assertEquals(listOf("أهلاً", "أراك"), out.map { it.text })
        assertEquals(1, bodies().size, "a numbered page is still one call")
    }

    @Test
    fun aMarkerTheModelRewroteIsNotAccepted() = runBlocking {
        // His rule: the marker has to come back as the same characters. A model that turns ⟦ into ⦋ has not answered in
        // the shape that was sent, so that count is not a split - the next candidate is tried instead of reading a
        // near-miss as if it were the marker.
        server.enqueue(reply("أهلاً ⦋⦋ أراك"))
        server.enqueue(reply("أهلاً [==] أراك"))
        val out = engine(TranslationContract.NMT_PAIR).translate(req)
        assertEquals(listOf("أهلاً", "أراك"), out.map { it.text })
        assertEquals(2, bodies().size, "the rewritten marker was accepted as the one that was sent")
    }

    @Test
    fun theNumberedContractIsOneCallAndTheLinesAreMatchedInOrder() = runBlocking {
        server.enqueue(reply("أهلاً\nأراك"))
        val out = engine(TranslationContract.NUMBERED_LINES).translate(req)
        assertEquals(listOf("أهلاً", "أراك"), out.map { it.text })
        assertEquals(1, bodies().size, "a page is one call in this shape")
    }

    /**
     * The numbered shape carries the page's terms, its continuity lines and the reader's notes in its system line, so
     * the user turn stays exactly the lines the reply is counted against.
     */
    @Test
    fun theNumberedShapeCarriesTheTermsTheContextAndTheNotes() = runBlocking {
        server.enqueue(reply("أهلاً\nأراك"))
        val request = TranslateRequest(
            items, Lang.EN, Lang.AR,
            glossary = linkedMapOf("Hello" to "أهلاً", "Dragon" to "تنين"),
            priorContext = listOf(ContextPair("Goodbye", "وداعاً")),
            notes = "Mina is a girl.",
        )

        engine(TranslationContract.NUMBERED_LINES).translate(request)

        val bodies = bodies()
        assertEquals(1, bodies.size, "a page is one call in this shape")
        val messages = Json.parseToJsonElement(bodies[0]).jsonObject["messages"]!!.jsonArray
        val system = messages[0].jsonObject["content"]!!.jsonPrimitive.content
        assertTrue(system.contains("Glossary (always use these renderings):\n- Hello => أهلاً"), system)
        assertFalse(system.contains("Dragon"), "a term the page does not say is not sent: $system")
        assertTrue(system.contains("- Goodbye => وداعاً"), system)
        assertTrue(system.contains("Mina is a girl."), system)
        assertEquals(
            "1. Hello there\n2. See you",
            messages[1].jsonObject["content"]!!.jsonPrimitive.content,
            "the user turn is the lines and nothing else: it is what the reply is counted against",
        )
    }

    /** The setting is what decides how much continuity the shape carries; zero is no block at all. */
    @Test
    fun theContextLinesSettingDecidesHowMuchContinuityTheNumberedShapeCarries() = runBlocking {
        val prior = listOf(ContextPair("一", "One."), ContextPair("二", "Two."), ContextPair("三", "Three."))
        server.enqueue(reply("أهلاً\nأراك"))
        engine(TranslationContract.NUMBERED_LINES)
            .translate(TranslateRequest(items, Lang.EN, Lang.AR, priorContext = prior, contextLines = 1))
        val one = Json.parseToJsonElement(bodies()[0]).jsonObject["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonPrimitive.content
        assertTrue(one.contains("- 三 => Three."), one)
        assertFalse(one.contains("Two."), "more lines than the setting asked for rode along: $one")

        server.enqueue(reply("أهلاً\nأراك"))
        engine(TranslationContract.NUMBERED_LINES)
            .translate(TranslateRequest(items, Lang.EN, Lang.AR, priorContext = prior, contextLines = 0))
        val none = Json.parseToJsonElement(bodies()[0]).jsonObject["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonPrimitive.content
        assertFalse(none.contains("Lines just before"), none)
        assertFalse(none.contains("Three."), "zero lines still carried a line: $none")
    }

    /** Nothing to add means no block at all: no heading, and no dangling line where one would have been. */
    @Test
    fun aPageWithNothingToAddCarriesNoEmptyBlocks() = runBlocking {
        server.enqueue(reply("أهلاً\nأراك"))

        engine(TranslationContract.NUMBERED_LINES).translate(req)

        val messages = Json.parseToJsonElement(bodies()[0]).jsonObject["messages"]!!.jsonArray
        val system = messages[0].jsonObject["content"]!!.jsonPrimitive.content
        assertFalse(system.contains("Glossary"), system)
        assertFalse(system.contains("Lines just before"), system)
        assertFalse(system.contains("Notes from the reader"), system)
        assertFalse(system.endsWith("\n"), "a block that has nothing left an empty line behind: $system")
    }

    /**
     * This shape asks one line at a time, so each call carries the terms of the line it is translating and no others.
     */
    @Test
    fun thePlainShapeCarriesOnlyTheTermsOfTheLineItIsTranslating() = runBlocking {
        server.enqueue(reply("أهلاً"))
        server.enqueue(reply("أراك"))
        val request = TranslateRequest(
            items, Lang.EN, Lang.AR,
            glossary = linkedMapOf("Hello" to "أهلاً", "See you" to "أراك"),
        )

        engine(TranslationContract.PLAIN_INSTRUCTION).translate(request)

        val bodies = bodies()
        assertEquals(2, bodies.size, "this shape asks one line at a time")
        val first = Json.parseToJsonElement(bodies[0]).jsonObject["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonPrimitive.content
        val second = Json.parseToJsonElement(bodies[1]).jsonObject["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonPrimitive.content
        assertTrue(first.contains("- Hello => أهلاً"), first)
        assertFalse(first.contains("See you"), "the second line's term rode on the first call: $first")
        assertTrue(second.contains("- See you => أراك"), second)
        assertFalse(second.contains("Hello"), "the first line's term rode on the second call: $second")
    }

    @Test
    fun aWrongLineCountIsRefusedWithWhatCameBack() {
        repeat(4) { server.enqueue(reply("أهلاً")) }
        val e = runCatching { runBlocking { engine(TranslationContract.NUMBERED_LINES).translate(req) } }.exceptionOrNull()
        assertTrue(e != null, "a short reply was accepted")
        // The reason lives on the failure as the token the UI reads, which is what the run log and the sheet use to say
        // what came back instead of "unavailable".
        val reason = ((e as? com.smnexstudio.panelglass.core.model.EngineException)?.failure
            as? com.smnexstudio.panelglass.core.model.EngineFailure.Unavailable)?.reason.orEmpty()
        assertEquals("contract:line-count", reason, "the refusal does not say what came back")
    }

    @Test
    fun anAnswerInTheWrongScriptIsRefusedRatherThanDrawn() {
        repeat(4) { server.enqueue(reply("That's never happened before")) }
        val e = runCatching { runBlocking { engine(TranslationContract.NMT_PAIR).translate(req) } }.exceptionOrNull()
        assertTrue(e != null, "an English answer was accepted as an Arabic translation")
    }

    /**
     * A model the table does not know, whose answer does not translate: the entry steps to the next shape once and
     * remembers the one that worked, so the next page goes straight there.
     */
    @Test
    fun aRefusedAnswerStepsToTheNextShapeOnceAndRemembersIt() = runBlocking {
        val base = server.url("/v1").toString()
        settings.setCustomBaseUrl(base)
        settings.setModel(EngineId.CUSTOM, "nvidia/some-chat-model")
        settings.setCustomKeys(listOf(CustomAiEntry("c1", base, "nvidia/some-chat-model", 1)))
        settings.setCustomSelectedKey("c1")
        keys.setCustom("c1", "k")
        val engine = CustomOpenAiEngine(testSupport(), keys, settings).apply { allowHttpForTests = true }

        // The JSON contract answers with the source text itself, which the guard refuses. The next shape is probed with
        // one short line of the app's own - and answers it - and then the page itself is asked in that shape and
        // answered properly, which is the shape the entry keeps.
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"{\"0\":\"Hello there\",\"1\":\"See you\"}"},"finish_reason":"stop"}]}"""))
        server.enqueue(reply("أهلاً"))
        server.enqueue(reply("أهلاً\nأراك"))
        val out = engine.translate(req)

        assertEquals(listOf("أهلاً", "أراك"), out.map { it.text })
        assertEquals(
            TranslationContract.NUMBERED_LINES.name,
            settings.current().customKeys.first { it.id == "c1" }.contract,
            "the shape that worked was not remembered on the entry",
        )
    }

    /**
     * The lock: the shape on the sheet is the shape the page is asked in, and nothing else is tried.
     *
     * Unlocked, a page that translated nothing walks the ladder to the next shape. Locked, the same page is one request,
     * and the failure names the lock so it can be opened - the app does not answer over his decision.
     */
    @Test
    fun aLockedShapeIsTheOnlyOneAskedAndItsFailureSaysSo() = runBlocking {
        val echoed = """[{"i":0,"text":"Hello there"},{"i":1,"text":"See you"}]"""
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse = quotedReply(echoed)
        }

        val failure = runCatching { engine(TranslationContract.NORMAL, locked = true).translate(req) }.exceptionOrNull()

        assertTrue(failure is EngineException, "a page that translated nothing was returned as translated")
        assertEquals(1, bodies().size, "the ladder stepped past the locked shape")
        val reason = (failure as EngineException).failure as EngineFailure.Unavailable
        assertEquals(REASON_SHAPE_LOCKED, reason.reason, "the failure did not say the shape is locked")
    }

    /**
     * A locked shape is asked even when the model's own name says another one: the table's answer is the app choosing,
     * and the lock is his answer that it must not.
     */
    @Test
    fun aLockedShapeIsAskedEvenWhenTheModelNameSaysAnother() = runBlocking {
        // A pair family by name, so an entry the app decides for would be asked in the pair shape first.
        server.enqueue(quotedReply("""[{"i":0,"text":"إلى اللقاء"},{"i":1,"text":"أهلاً"}]"""))

        val out = engine(TranslationContract.NORMAL, locked = true).translate(req)

        assertEquals(listOf("إلى اللقاء", "أهلاً"), out.map { it.text })
        val sent = bodies()
        assertEquals(1, sent.size, "the page was asked more than once")
        assertTrue("en-ar" !in sent[0], "the pair shape was asked although the sheet showed the JSON one: ${sent[0].take(200)}")
    }

    /** The same entry unlocked: the model's name decides, and the JSON answer is not what that shape takes. */
    @Test
    fun anUnlockedShapeStillFollowsTheModelName() = runBlocking {
        server.enqueue(quotedReply("""[{"i":0,"text":"إلى اللقاء"},{"i":1,"text":"أهلاً"}]"""))
        val e = engine(null)
        // A marker already measured, so the pair shape is one call: the probe's own ladder is another test's subject,
        // and an unenqueued probe would answer with an empty body that says nothing about the shape.
        settings.setCustomPairSeparator("c1", PairSeparator.encode(PairSeparator.HASH))

        // What the shape makes of this answer, and how many calls it takes to make it, is not this test's question:
        // which shape was asked first is. The pair shape reads the page one way and the JSON one another, and only the
        // request says which of them the model's name chose.
        runCatching { e.translate(req) }

        val sent = bodies()
        assertTrue(sent.isNotEmpty(), "nothing was asked")
        assertTrue("en-ar" in sent[0], "the model's name did not decide the shape: ${sent[0].take(200)}")
    }
}
