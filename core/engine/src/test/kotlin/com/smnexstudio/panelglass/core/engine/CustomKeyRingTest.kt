package com.smnexstudio.panelglass.core.engine

import com.smnexstudio.panelglass.core.engine.llm.CustomKeyRing
import com.smnexstudio.panelglass.core.engine.llm.CustomOpenAiEngine
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.EngineException
import com.smnexstudio.panelglass.core.model.EngineFailure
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
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * The walk over his own Custom AI keys, at the wire: a real engine, a real key store, and a server that answers.
 *
 * What each test pins down is a decision, not an implementation: a key the provider refuses hands over and the same
 * page is translated once; with auto-switch off nothing moves; a busy server or a status nobody classified never walks
 * his keys; when every key has been tried the failure carries each one; and the walk never writes the key he selected,
 * so a restart still reads his own answer while his order is exactly as he arranged it.
 */
class CustomKeyRingTest {
    private lateinit var server: MockWebServer
    private val ds = MemoryDataStore()
    private val keys = testKeyStore(ds)
    private val settings = testSettings(ds)
    private val items = listOf(
        RegionItem(0, "img", RegionKind.ENCLOSED, "こんにちは"),
        RegionItem(1, "img", RegionKind.ENCLOSED, "ありがとう"),
    )
    private val req = TranslateRequest(items, Lang.JA, Lang.EN)

    private val ok = """{"choices":[{"message":{"content":"[{\"i\":0,\"text\":\"Hello\"},{\"i\":1,\"text\":\"Thanks\"}]"}}]}"""

    /**
     * A rate limit that outlived its waits hands over: the engine layer waited the provider's number and tried that key
     * again, so the refusal arriving here is the end of that key's attempts, not the first 429 of the call. With
     * auto-switch on the next key in his order translates the page, and his order is untouched.
     */
    @Test
    fun aRateLimitThatOutlivedItsWaitsHandsOverToTheNextKey() = runBlocking {
        val engine = threeKeys()
        settings.setAutoSwitchCustomKeys(true)
        server.enqueue(MockResponse().setResponseCode(429).setBody("""{"error":{"message":"Rate limit reached for requests"}}"""))
        server.enqueue(MockResponse().setBody(ok))

        val out = engine.translate(req)

        assertEquals(listOf("Hello", "Thanks"), out.sortedBy { it.i }.map { it.text })
        assertEquals(2, server.requestCount, "the page was not asked twice")
        // The second key answered, and the walk left his pointer where it was: the ring reads the selection and never
        // writes it. In the reader that keeps the key he chose; in a batch the ladder is what moves it.
        assertEquals("c1", settings.current().customKeyInUse()?.id, "the walk moved his selection")
        // Nothing was rearranged: his order is exactly as he set it.
        assertEquals(listOf("c1", "c2", "c3"), settings.current().customKeys.map { it.id })
        assertEquals(listOf("m-one", "m-two", "m-three"), settings.current().customKeys.map { it.model })
    }

    /** The same refusal with auto-switch off: it stops on that key and nothing moves. */
    @Test
    fun aRateLimitWithAutoSwitchOffStopsWithoutMoving() = runBlocking {
        val engine = threeKeys()
        settings.setAutoSwitchCustomKeys(false)
        // A selection he made himself, so "nothing moved" is about his pointer and not about the head of the order.
        settings.setCustomSelectedKey("c2")
        server.enqueue(MockResponse().setResponseCode(429).setBody("""{"error":{"message":"Rate limit reached for requests"}}"""))

        val e = assertThrows(EngineException::class.java) { runBlocking { engine.translate(req) } }
        assertTrue(e.failure is EngineFailure.RateLimited, "got ${e.failure}")
        assertEquals(1, server.requestCount)
        assertEquals("c2", settings.current().customKeyInUse()?.id, "the selection moved with auto-switch off")
        assertEquals(listOf("c1", "c2", "c3"), settings.current().customKeys.map { it.id })
    }

    /** Every key rate limited: the walk ends carrying each key's own reason, and the order is still his. */
    @Test
    fun everyKeyRateLimitedEndsTheWalkWithEachReason() = runBlocking {
        val engine = threeKeys()
        settings.setAutoSwitchCustomKeys(true)
        repeat(3) {
            server.enqueue(MockResponse().setResponseCode(429).setBody("""{"error":{"message":"Rate limit reached for requests"}}"""))
        }

        val e = assertThrows(EngineException::class.java) { runBlocking { engine.translate(req) } }
        val failure = e.failure
        assertTrue(failure is EngineFailure.CustomKeysExhausted, "got $failure")
        val keys = (failure as EngineFailure.CustomKeysExhausted).keys
        assertEquals(3, keys.size)
        assertTrue(keys.all { it.failure is EngineFailure.RateLimited }, "not every reason was the rate limit: $keys")
        assertEquals(listOf("c1", "c2", "c3"), settings.current().customKeys.map { it.id })
    }

    /** A 429 whose body says the quota is spent is still a quota: it switches at once, without waiting anything. */
    @Test
    fun aQuotaWorded429SwitchesAtOnce() = runBlocking {
        val engine = threeKeys()
        settings.setAutoSwitchCustomKeys(true)
        server.enqueue(
            MockResponse().setResponseCode(429)
                .setBody("""{"error":{"message":"You exceeded your current quota, please check your plan and billing details"}}"""),
        )
        server.enqueue(MockResponse().setBody(ok))

        val out = engine.translate(req)

        assertEquals(listOf("Hello", "Thanks"), out.sortedBy { it.i }.map { it.text })
        assertEquals(2, server.requestCount, "the page was not asked twice")
        assertEquals("c1", settings.current().customKeyInUse()?.id, "the walk moved his selection")
        assertEquals(listOf("c1", "c2", "c3"), settings.current().customKeys.map { it.id })
    }

    /**
     * A key that answers is the only key asked: no walk, no second request, and his pointer stays on it.
     *
     * The other half of the walk's rule, and the one that costs him nothing: a healthy key is asked once, and the ring
     * never reaches for another one behind it.
     */
    @Test
    fun aHealthySelectedKeyIsTheOnlyKeyAsked() = runBlocking {
        val engine = threeKeys()
        settings.setAutoSwitchCustomKeys(true)
        settings.setCustomSelectedKey("c2")
        server.enqueue(MockResponse().setBody(ok))

        val out = engine.translate(req)

        assertEquals(listOf("Hello", "Thanks"), out.sortedBy { it.i }.map { it.text })
        assertEquals(1, server.requestCount, "a key that answered was not the only one asked")
        assertEquals("Bearer k-two", server.takeRequest().getHeader("Authorization"), "the page was not asked at his key")
        assertEquals("c2", settings.current().customKeyInUse()?.id, "a healthy key moved his selection")
    }

    /**
     * The walk starts at his selected key and wraps: the ones after it in his order, then the ones before it, each once.
     *
     * Nothing is rearranged to do it - the walk reads the order and rotates over it in memory - so a key that answers
     * second is second in the list for good.
     */
    @Test
    fun theWalkStartsAtTheSelectedKeyAndWrapsAroundHisOrder() = runBlocking {
        val engine = threeKeys()
        settings.setAutoSwitchCustomKeys(true)
        settings.setCustomSelectedKey("c3")
        repeat(3) {
            server.enqueue(MockResponse().setResponseCode(429).setBody("""{"error":{"message":"Rate limit reached for requests"}}"""))
        }

        val e = assertThrows(EngineException::class.java) { runBlocking { engine.translate(req) } }
        val keys = ((e.failure as? EngineFailure.CustomKeysExhausted)?.keys).orEmpty()

        // c3 is where he is, so it is tried first, then the order wraps to the head and stops before him.
        assertEquals(listOf("Custom AI 3", "Custom AI 1", "Custom AI 2"), keys.map { it.label })
        assertEquals(
            listOf("Bearer k-three", "Bearer k-one", "Bearer k-two"),
            List(3) { server.takeRequest().getHeader("Authorization") },
        )
        assertEquals("c3", settings.current().customKeyInUse()?.id, "the walk moved his selection")
        assertEquals(listOf("c1", "c2", "c3"), settings.current().customKeys.map { it.id }, "the walk rewrote his order")
    }

    /**
     * The reader's next page goes straight to the key that answered the one before it.
     *
     * The walk never writes the selection, so without this a key that stopped answering would be asked first on every
     * page of a long read and cost a request each time. The memory is the reader's own: nothing is stored, and the
     * selection the app keeps is still his.
     */
    @Test
    fun theReaderGoesStraightToTheKeyThatAnsweredLast() = runBlocking {
        val engine = threeKeys()
        settings.setAutoSwitchCustomKeys(true)
        settings.setCustomSelectedKey("c1")
        server.enqueue(MockResponse().setResponseCode(429).setBody("""{"error":{"message":"Rate limit reached for requests"}}"""))
        server.enqueue(MockResponse().setBody(ok))

        engine.translate(req)

        // The second page is asked at the key that answered, not at the one that refused.
        server.enqueue(MockResponse().setBody(ok))
        engine.translate(req)

        assertEquals(3, server.requestCount, "the second page asked the dead key again")
        assertEquals("Bearer k-one", server.takeRequest().getHeader("Authorization"))
        assertEquals("Bearer k-two", server.takeRequest().getHeader("Authorization"))
        assertEquals("Bearer k-two", server.takeRequest().getHeader("Authorization"), "the second page did not go to the key that answered")
        assertEquals("c1", settings.current().customKeyInUse()?.id, "the walk wrote the selection")
    }

    /** A key he picks himself replaces the remembered one: his pick is newer than the page that answered. */
    @Test
    fun aPickHeMakesDropsTheKeyTheReaderRemembered() = runBlocking {
        val engine = threeKeys()
        settings.setAutoSwitchCustomKeys(true)
        settings.setCustomSelectedKey("c1")
        server.enqueue(MockResponse().setResponseCode(429).setBody("""{"error":{"message":"Rate limit reached for requests"}}"""))
        server.enqueue(MockResponse().setBody(ok))
        engine.translate(req)

        settings.setCustomSelectedKey("c3")
        server.enqueue(MockResponse().setBody(ok))
        engine.translate(req)

        assertEquals("Bearer k-one", server.takeRequest().getHeader("Authorization"))
        assertEquals("Bearer k-two", server.takeRequest().getHeader("Authorization"))
        assertEquals("Bearer k-three", server.takeRequest().getHeader("Authorization"), "the page did not go to the key he picked")
    }

    /** Nothing about the reader's memory is stored: a process that starts again begins at the key he selected. */
    @Test
    fun aNewProcessStartsWithTheKeyHeSelected() = runBlocking {
        val first = threeKeys()
        settings.setAutoSwitchCustomKeys(true)
        settings.setCustomSelectedKey("c1")
        server.enqueue(MockResponse().setResponseCode(429).setBody("""{"error":{"message":"Rate limit reached for requests"}}"""))
        server.enqueue(MockResponse().setBody(ok))
        first.translate(req)

        // A new process builds a new ring over the same settings.
        val again = threeKeys()
        server.enqueue(MockResponse().setResponseCode(429).setBody("""{"error":{"message":"Rate limit reached for requests"}}"""))
        server.enqueue(MockResponse().setBody(ok))
        again.translate(req)

        assertEquals("Bearer k-one", server.takeRequest().getHeader("Authorization"))
        assertEquals("Bearer k-two", server.takeRequest().getHeader("Authorization"))
        assertEquals("Bearer k-one", server.takeRequest().getHeader("Authorization"), "the restarted process remembered a key")
        assertEquals("Bearer k-two", server.takeRequest().getHeader("Authorization"))
    }

    /**
     * A limit window that passes mid-walk does not send the walk round the same keys again.
     *
     * The window is the provider's own and can be short - two seconds when it names none - so a walk that only asked
     * "is it blocked now?" would come back to the key it started on and spend the page's whole budget on the same keys.
     * Each call asks each of his keys once, whatever the clock does.
     */
    @Test
    fun aLimitThatExpiresMidWalkDoesNotSendTheWalkRoundAgain() = runBlocking {
        val base = server.url("/v1").toString()
        settings.setCustomKeys(
            listOf(
                CustomAiEntry("c1", base, "m-one", 1),
                CustomAiEntry("c2", base, "m-two", 2),
                CustomAiEntry("c3", base, "m-three", 3),
            ),
        )
        keys.setCustom("c1", "k-one")
        keys.setCustom("c2", "k-two")
        keys.setCustom("c3", "k-three")
        settings.setAutoSwitchCustomKeys(true)
        var clock = 0L
        val ring = CustomKeyRing(settings, keys, KeyBlocks(now = { clock }))
        var asked = 0

        val e = assertThrows(EngineException::class.java) {
            runBlocking {
                ring.withKey(EngineId.CUSTOM) { _, _ ->
                    asked++
                    // The attempt outlives the window it is given, so every block made here has expired by the next move.
                    clock += 5_000
                    throw EngineException(EngineFailure.RateLimited(EngineId.CUSTOM, 1_000))
                }
            }
        }

        assertTrue(e.failure is EngineFailure.CustomKeysExhausted, "the walk did not end on his keys: ${e.failure}")
        assertEquals(3, asked, "the walk asked the same key more than once")
    }

    /**
     * A key he picks himself is asked, whatever an earlier page said about it.
     *
     * A pick of his own is his newest word: it starts the blocks over and drops the reader's memory of which key
     * answered last, so a key that refused earlier in the session is not skipped past while an alternative exists. It
     * has to be both: the block alone left the reader's memory routing the page to the key that answered before his
     * press, and the page was never asked at the key he chose.
     */
    @Test
    fun aKeyHePicksHimselfIsAskedEvenIfItRefusedBefore() = runBlocking {
        val engine = threeKeys()
        settings.setAutoSwitchCustomKeys(true)
        settings.setCustomSelectedKey("c1")
        // c1 refuses, so the walk bans it and c2 answers the page.
        server.enqueue(refused())
        server.enqueue(MockResponse().setBody(ok))
        engine.translate(req)

        // He picks the key that refused, himself.
        settings.setCustomSelectedKey("c1", hisOwn = true)
        server.enqueue(MockResponse().setBody(ok))
        engine.translate(req)

        assertEquals("Bearer k-one", server.takeRequest().getHeader("Authorization"))
        assertEquals("Bearer k-two", server.takeRequest().getHeader("Authorization"))
        assertEquals("Bearer k-one", server.takeRequest().getHeader("Authorization"), "his own pick was skipped past")
    }

    @BeforeEach fun start() { server = MockWebServer(); server.start() }
    @AfterEach fun stop() { server.shutdown() }

    /** Three of his entries on the test server, each with its own key, in his order. */
    private suspend fun threeKeys(): CustomOpenAiEngine {
        val base = server.url("/v1").toString()
        settings.setCustomKeys(
            listOf(
                CustomAiEntry("c1", base, "m-one"),
                CustomAiEntry("c2", base, "m-two"),
                CustomAiEntry("c3", base, "m-three"),
            ),
        )
        keys.setCustom("c1", "k-one")
        keys.setCustom("c2", "k-two")
        keys.setCustom("c3", "k-three")
        return CustomOpenAiEngine(testSupport(), keys, settings).apply { allowHttpForTests = true }
    }

    /**
     * Inside a batch nothing but the ladder switches: a page that names its entry is asked at that entry once.
     *
     * With auto-switch on, the ring used to walk his keys under the page before the batch saw the failure: the page was
     * paid for at every key, the model that answered was invisible to the ladder, and every page after it started again
     * at the entry the batch had already left. One entry, one call, and the refusal goes back to the ladder.
     */
    @Test
    fun withAutoSwitchOnABatchPageIsAskedAtItsEntryOnly() = runBlocking {
        val engine = threeKeys()
        settings.setAutoSwitchCustomKeys(true)
        server.enqueue(MockResponse().setResponseCode(429).setBody("""{"error":{"message":"Rate limit reached for requests"}}"""))

        val e = assertThrows(EngineException::class.java) {
            runBlocking { engine.translate(TranslateRequest(items, Lang.JA, Lang.EN, customEntryId = "c1")) }
        }
        assertTrue(e.failure is EngineFailure.RateLimited, "the batch's own failure did not reach the ladder: ${e.failure}")
        assertEquals(1, server.requestCount, "the batch's page walked his keys under itself")
        assertNull(settings.current().customSelectedId, "a batch page moved the reader's pointer")
    }

    /**
     * A page that names its entry is asked at that entry in every shape, not only the JSON one.
     *
     * The pair contract and the plain and PLaMo calls took their key, address and model straight from the selection, so a
     * batch that moved off a model went on asking the one it left, page after page, and the move changed nothing for
     * those pages.
     */
    @Test
    fun aContractPageIsAskedAtTheEntryTheRequestNames() = runBlocking {
        val base = server.url("/v1").toString()
        settings.setCustomKeys(
            listOf(
                CustomAiEntry("c1", base, "m-one", 1, contract = "PLAMO_TRANSLATE", contractManual = true),
                CustomAiEntry("c2", base, "m-two", 2, contract = "PLAMO_TRANSLATE", contractManual = true),
            ),
        )
        keys.setCustom("c1", "k-one")
        keys.setCustom("c2", "k-two")
        // What the app keeps for reading is the head of his order: the page names the second entry.
        settings.setCustomSelectedKey("c1")
        val engine = CustomOpenAiEngine(testSupport(), keys, settings).apply { allowHttpForTests = true }
        // PLaMo answers one line per line of the page, in order, with no separator of its own.
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"Hello\nThanks"}}]}"""))

        engine.translate(TranslateRequest(items, Lang.JA, Lang.EN, customEntryId = "c2"))

        val sent = server.takeRequest()
        val body = sent.body.readUtf8()
        assertEquals(
            "Bearer k-two", sent.getHeader("Authorization"),
            "the page was asked with the selected entry's key, not the named one's",
        )
        assertTrue(body.contains("\"m-two\""), "the page did not name the entry's own model: $body")
    }

    private fun refused() = MockResponse().setResponseCode(401).setBody("""{"error":{"message":"bad key"}}""")

    @Test
    fun aRefusedKeyHandsOverAndTheSamePageIsTranslatedOnce() = runBlocking {
        val engine = threeKeys()
        settings.setAutoSwitchCustomKeys(true)
        settings.setCustomSelectedKey("c2")
        server.enqueue(refused())
        server.enqueue(MockResponse().setBody(ok))

        val out = engine.translate(req)

        // Both bubbles came back from the second key: the page was not split, and the run did not start over.
        assertEquals(listOf("Hello", "Thanks"), out.sortedBy { it.i }.map { it.text })
        assertEquals(2, server.requestCount)
        assertEquals("Bearer k-two", server.takeRequest().getHeader("Authorization"))
        assertEquals("Bearer k-three", server.takeRequest().getHeader("Authorization"))
        // The key that answered finished the page; the selection he made did not move, and neither did his order.
        assertEquals("c2", settings.current().customSelectedId)
        assertEquals(listOf("c1", "c2", "c3"), settings.current().customKeys.map { it.id })
    }

    @Test
    fun withAutoSwitchOffARefusedKeyChangesNothing() = runBlocking {
        val engine = threeKeys()
        settings.setCustomSelectedKey("c2")
        server.enqueue(refused())

        val e = assertThrows(EngineException::class.java) { runBlocking { engine.translate(req) } }

        assertTrue(e.failure is EngineFailure.MissingKey, "${e.failure}")
        assertEquals(1, server.requestCount)
        assertEquals("c2", settings.current().customSelectedId)
        assertEquals(listOf("c1", "c2", "c3"), settings.current().customKeys.map { it.id })
    }

    @Test
    fun everyKeyFailingCostsExactlyOneCallPerKeyAndNamesThem() = runBlocking {
        val engine = threeKeys()
        settings.setAutoSwitchCustomKeys(true)
        settings.setCustomSelectedKey("c1")
        repeat(3) { server.enqueue(refused()) }

        val e = assertThrows(EngineException::class.java) { runBlocking { engine.translate(req) } }

        val failure = e.failure
        assertTrue(failure is EngineFailure.CustomKeysExhausted, "$failure")
        val troubles = (failure as EngineFailure.CustomKeysExhausted).keys
        assertEquals(listOf("Custom AI 1", "Custom AI 2", "Custom AI 3"), troubles.map { it.label })
        assertTrue(troubles.all { it.failure is EngineFailure.MissingKey })
        // Three keys, three calls: no key is tried twice and none is skipped.
        assertEquals(3, server.requestCount)
        // Every key refused, so the pointer stays where it was.
        assertEquals("c1", settings.current().customSelectedId)
    }

    @Test
    fun aBusyServerDoesNotWalkHisKeys() = runBlocking {
        val engine = threeKeys()
        settings.setAutoSwitchCustomKeys(true)
        server.enqueue(MockResponse().setResponseCode(503).setBody("""{"error":"overloaded"}"""))

        val e = assertThrows(EngineException::class.java) { runBlocking { engine.translate(req) } }

        assertTrue(e.failure is EngineFailure.Overloaded, "${e.failure}")
        assertEquals(1, server.requestCount)
        // Auto-switch on stores no selection: the head of his order is what is used, and a failure did not move it.
        assertEquals("c1", settings.current().customKeyInUse()?.id)
    }

    @Test
    fun aStatusNobodyClassifiedSwitchesNothing() = runBlocking {
        val engine = threeKeys()
        settings.setAutoSwitchCustomKeys(true)
        // A code no rule mentions: it must not be read as a key problem and spend the rest of his keys.
        server.enqueue(MockResponse().setResponseCode(418).setBody("""{"error":"teapot"}"""))

        val e = assertThrows(EngineException::class.java) { runBlocking { engine.translate(req) } }

        assertTrue(e.failure is EngineFailure.Unavailable, "${e.failure}")
        assertEquals(1, server.requestCount)
        assertEquals("c1", settings.current().customKeyInUse()?.id)
    }

    @Test
    fun aRetiredModelDoesNotWalkHisKeys() = runBlocking {
        val engine = threeKeys()
        settings.setAutoSwitchCustomKeys(true)
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":"no such model"}"""))

        val e = assertThrows(EngineException::class.java) { runBlocking { engine.translate(req) } }

        assertTrue((e.failure as? EngineFailure.Unavailable)?.isModelNotFound == true, "${e.failure}")
        assertEquals(1, server.requestCount)
    }

    @Test
    fun anEntryWithNoKeyIsSkippedAndNamedWhenTheKeysRunOut() = runBlocking {
        val base = server.url("/v1").toString()
        settings.setCustomKeys(listOf(CustomAiEntry("c1", base, "m-one"), CustomAiEntry("c2", base, "m-two")))
        keys.setCustom("c2", "k-two")
        settings.setAutoSwitchCustomKeys(true)
        settings.setCustomSelectedKey("c1")
        val engine = CustomOpenAiEngine(testSupport(), keys, settings).apply { allowHttpForTests = true }

        server.enqueue(MockResponse().setBody(ok))
        val out = engine.translate(req)

        // The empty entry is not a call at all: it hands over without spending a request.
        assertEquals(listOf("Hello", "Thanks"), out.sortedBy { it.i }.map { it.text })
        assertEquals(1, server.requestCount)
        assertEquals("c1", settings.current().customSelectedId, "the walk moved his selection")
        assertNull(keys.getCustom("c1"))
    }

    /**
     * A request that names its entry is sent through that entry, not through the selection the reader is on.
     *
     * The Studio's batches pick their own key, and a page of theirs belongs to that key: the reader's last pick is not
     * what a batch's pages are translated with, and a batch must not move the reader's pick either.
     */
    @Test
    fun aRequestThatNamesItsEntryGoesThroughIt() = runBlocking {
        val one = server.url("/one/v1").toString()
        val two = server.url("/two/v1").toString()
        settings.setCustomKeys(listOf(CustomAiEntry("c1", one, "m-one"), CustomAiEntry("c2", two, "m-two")))
        keys.setCustom("c1", "k-one")
        keys.setCustom("c2", "k-two")
        settings.setCustomSelectedKey("c1")
        val engine = CustomOpenAiEngine(testSupport(), keys, settings).apply { allowHttpForTests = true }

        server.enqueue(MockResponse().setBody(ok))
        val out = engine.translate(TranslateRequest(items, Lang.JA, Lang.EN, customEntryId = "c2"))

        assertEquals(listOf("Hello", "Thanks"), out.sortedBy { it.i }.map { it.text })
        assertEquals("/two/v1/chat/completions", server.takeRequest().path, "the batch's own entry answered")
    }

    /** An entry that has since been deleted is not a wall: the request falls back to the selection the app keeps. */
    @Test
    fun anEntryThatIsGoneFallsBackToTheSelection() = runBlocking {
        val one = server.url("/one/v1").toString()
        settings.setCustomKeys(listOf(CustomAiEntry("c1", one, "m-one")))
        keys.setCustom("c1", "k-one")
        settings.setCustomSelectedKey("c1")
        val engine = CustomOpenAiEngine(testSupport(), keys, settings).apply { allowHttpForTests = true }

        server.enqueue(MockResponse().setBody(ok))
        engine.translate(TranslateRequest(items, Lang.JA, Lang.EN, customEntryId = "deleted"))

        assertEquals("/one/v1/chat/completions", server.takeRequest().path)
    }

    /**
     * The key he selected survives the walk and a restart.
     *
     * The walk used to write the key that answered, so a page that failed once changed the key every screen named. A
     * second repository over the same store is what a restart reads: it reads his own answer, not the last key that
     * happened to work.
     */
    @Test
    fun theSelectionHeMadeIsStillThereAfterARestart() = runBlocking {
        val engine = threeKeys()
        settings.setAutoSwitchCustomKeys(true)
        settings.setCustomSelectedKey("c1")
        server.enqueue(refused())
        server.enqueue(MockResponse().setBody(ok))
        engine.translate(req)

        assertEquals("c1", testSettings(ds).current().customSelectedId)
    }

    @Test
    fun aSingleKeyOfAnOlderVersionStillWorksBeforeTheListIsWritten() = runBlocking {
        // The state a phone is in before its first start has migrated: one address, one model, one key.
        settings.setCustomBaseUrl(server.url("/v1").toString())
        settings.setModel(EngineId.CUSTOM, "m-one")
        keys.set(EngineId.CUSTOM, "k-old")
        server.enqueue(MockResponse().setBody(ok))
        val engine = CustomOpenAiEngine(testSupport(), keys, settings).apply { allowHttpForTests = true }

        val out = engine.translate(req)

        assertEquals(listOf("Hello", "Thanks"), out.sortedBy { it.i }.map { it.text })
        assertEquals("Bearer k-old", server.takeRequest().getHeader("Authorization"))
    }
}
