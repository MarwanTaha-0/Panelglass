package com.smnexstudio.panelglass.feature.browser

import android.content.Context
import android.graphics.Color
import android.webkit.ValueCallback
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Lang
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Prepare-ahead stops when the reader is told the screen went away.
 *
 * The queue is started on `viewModelScope` (ReaderViewModel.kt:513-530), which outlives ON_STOP, and the only stop
 * condition it carries is the connection check it makes before every page (ReaderViewModel.kt:434-435, used as the
 * queue's `allowed` at :403-425). Nothing about the reader being on screen is in it. So with the app in the background
 * the run keeps going: it fetches the next page image, decodes it, runs the detector and the on-device model over it,
 * and letters it - for a page nobody is looking at, on a phone in a pocket. The screen's own lifecycle observer
 * (ReaderScreen.kt:259-270) tells `pageText` about ON_STOP and says nothing else to the reader.
 *
 * This is what the test drives, on the real reader through the rig: the reader on a page whose site has already passed
 * its prepare-ahead check, one page below it prepared (so the run is provably working), and the page after that held at
 * the fixture's fetch boundary so the run cannot finish before the reader is told. Then the exact call the screen makes on ON_STOP, and the
 * held page released: a reader that had stopped asks the engine for nothing more and reads nothing more.
 *
 * The engine calls and the page reads are the rig's own counters, `runner.calls` and `detector.calls`: the two stages
 * that cost the phone its battery and its heat when they run for a page with nobody in front of it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReaderPrepareAheadStopsOnStopTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val main = StandardTestDispatcher()
    private lateinit var rig: ReaderRig
    @Before fun setUp() {
        Dispatchers.setMain(main)
        rig = ReaderRig(context)
    }

    @After fun tearDown() {
        // The order ReaderRig documents: the view model's scope ends before the database closes, and a continuation
        // already queued on the test dispatcher runs before Main is swapped back.
        rig.close()
        main.scheduler.runCurrent()
        main.scheduler.advanceUntilIdle()
        Dispatchers.resetMain()
    }

    @Test
    fun prepareAheadStopsWhenTheScreenGoesAway() {
        val pageUrl = "https://comics.example/series/one/chapter-2"
        // The chapter's image addresses, as the page's own bridge reports them: the one on screen first, then the pages
        // below it that prepare-ahead works through.
        val pages = (1..6).map { "https://comics.example/page-$it.png" }
        runBlocking {
            rig.settings.setLanguages(Lang.JA, Lang.EN)
            rig.settings.setReaderEngine(EngineId.QWEN15_LOCAL)
            rig.settings.setReaderPrefetch(3)
            // Not the connection that decides this test: prepare-ahead is allowed on whatever the runner reports.
            rig.settings.setPrefetchWifiOnly(false)
            // The site already passed its one-time prepare-ahead check, so the run starts on the first translation
            // instead of spending a page proving itself. This test is about the stop, not the check.
            rig.settings.setPrefetchVerdict("comics.example", EngineId.QWEN15_LOCAL.name, 1f, agrees = true)
        }

        val vm = rig.vm()
        vm.now = { main.scheduler.currentTime }
        val fetched = mutableListOf<String>()
        val releaseThirdFetch = CompletableDeferred<Unit>()
        var thirdFetchPending = false
        var thirdFetchExited = false
        vm.setPreparedBitmapFetcherForTest { identity ->
            fetched += identity
            if (identity == pages[2]) {
                thirdFetchPending = true
                try {
                    releaseThirdFetch.await()
                } finally {
                    thirdFetchExited = true
                }
            }
            // Different from the visible capture, so the first prefetched image cannot hit its patch cache entry.
            readerBubblePage(600, 900, Color.rgb(160, 160, 160))
        }
        val view = ChapterPagesWebView(context, pages)
        vm.attach(view, pageUrl)
        pumpUntil("the reader to take its settings and resolve the engine") {
            vm.ui.value.config?.engineId == EngineId.QWEN15_LOCAL && vm.settings.value.prefetchChecks.isNotEmpty()
        }

        // The reader on the page, looking at the first image: the same viewport capture the screen hands it.
        vm.startScreen { capture(pages[0]) }
        pumpUntil("the page on screen to be translated (fresh 600×900 capture, in-image boxed line away from the " +
            "scroll edges and status disc, nonblank letters in a white balloon, QWEN15_LOCAL ready)") {
            rig.runner.calls >= 1 && rig.detector.calls >= 1 && vm.screen.value.patches.isNotEmpty()
        }
        pumpUntil("the third fetch to suspend after the current page and the next were prepared") { thirdFetchPending }
        assertEquals("the queue fetched the current page and the next two in order", pages.take(3), fetched)
        assertTrue("the first prefetched page actually ran the model", rig.runner.calls >= 2)

        val engineCalls = rig.runner.calls
        val pageReads = rig.detector.calls

        // The screen went away: the one call ReaderScreen makes on ON_STOP (ReaderScreen.kt:263).
        vm.pageText.onHidden()
        main.scheduler.runCurrent()
        assertTrue("ON_STOP must cancel the suspended prefetch before any image arrives", thirdFetchExited)

        releaseThirdFetch.complete(Unit)
        main.scheduler.advanceUntilIdle()
        assertEquals("ON_STOP must not start any more fetches", pages.take(3), fetched)
        assertEquals(
            "prepare-ahead kept working after the reader was told the screen went away: it fetched and read the pages " +
                "below the screen with the app in the background, on a run that ON_STOP did not stop",
            "engine calls $engineCalls, page reads $pageReads",
            "engine calls ${rig.runner.calls}, page reads ${rig.detector.calls}",
        )
    }

    @Test
    fun aMovedViewportLetsOneFetchFinishBeforeItTakesOver() {
        val pages = (1..3).map { "https://comics.example/page-$it.png" }
        runBlocking {
            rig.settings.setLanguages(Lang.JA, Lang.EN)
            rig.settings.setReaderEngine(EngineId.QWEN15_LOCAL)
            rig.settings.setReaderPrefetch(3)
            rig.settings.setPrefetchWifiOnly(false)
            rig.settings.setPrefetchVerdict("comics.example", EngineId.QWEN15_LOCAL.name, 1f, agrees = true)
        }
        val vm = rig.vm()
        vm.now = { main.scheduler.currentTime }
        val release = CompletableDeferred<Unit>()
        var ended = false
        val fetched = mutableListOf<String>()
        vm.setPreparedBitmapFetcherForTest { id ->
            fetched += id
            if (fetched.size == 1) try { release.await() } finally { ended = true }
            readerBubblePage(600, 900, Color.rgb(160, 160, 160))
        }
        vm.attach(ChapterPagesWebView(context, pages), "https://comics.example/chapter")
        pumpUntil("reader configuration") { vm.ui.value.config?.engineId == EngineId.QWEN15_LOCAL }
        var captures = 0
        vm.startScreen {
            captures++
            capture(if (captures == 1) pages[0] else pages[1], scrollY = if (captures == 1) 0 else 900)
        }
        pumpUntil("the first preparation request") { fetched.isNotEmpty() }
        vm.onScroll(0, 900, 1f)
        main.scheduler.advanceTimeBy(600); main.scheduler.runCurrent()
        assertTrue("the in-flight request was not cancelled by scrolling", !ended)
        assertEquals("visible OCR waits for that unit", 1, captures)
        assertEquals(listOf(pages[0]), fetched)
        release.complete(Unit)
        pumpUntil("the new viewport to take over") { captures >= 2 }
        assertEquals("the old queue had no chance to start a second request", listOf(pages[0]), fetched)
    }

    @Test
    fun theLiveImageRefreshesAChapterListCachedBeforeItLoaded() {
        val pages = (1..3).map { "https://comics.example/page-$it.png" }
        runBlocking {
            rig.settings.setLanguages(Lang.JA, Lang.EN)
            rig.settings.setReaderEngine(EngineId.QWEN15_LOCAL)
            rig.settings.setReaderPrefetch(1)
            rig.settings.setPrefetchWifiOnly(false)
            rig.settings.setPrefetchVerdict("comics.example", EngineId.QWEN15_LOCAL.name, 1f, agrees = true)
        }
        val vm = rig.vm()
        vm.now = { main.scheduler.currentTime }
        val fetched = mutableListOf<String>()
        vm.setPreparedBitmapFetcherForTest { id ->
            fetched += id
            readerBubblePage(600, 900, Color.rgb(160, 160, 160))
        }
        val view = ChapterPagesWebView(context, listOf(pages[0]))
        vm.attach(view, "https://comics.example/lazy-chapter")
        pumpUntil("reader configuration") { vm.ui.value.config?.engineId == EngineId.QWEN15_LOCAL }
        var current = 0
        vm.startScreen { capture(pages[current], scrollY = 900 * current) }
        pumpUntil("the only known image to be prepared") { vm.prefetchWhy.value == PrefetchWhy.NO_PAGES_LEFT }
        view.pages = pages
        current = 1
        vm.onScroll(0, 900, 1f)
        pumpUntil("the live image to refresh the stale chapter list") { pages[1] in fetched }
        assertEquals(listOf(pages[0], pages[1]), fetched)
    }

    @Test
    fun aNoFetchSiteCanProveTheRequestedHiddenRendererAndPrepareItsNextPage() {
        val url = "https://comics.example/series/chapter"
        val pages = listOf("https://comics.example/one.png", "https://comics.example/two.png")
        runBlocking {
            rig.settings.setLanguages(Lang.JA, Lang.EN)
            rig.settings.setReaderEngine(EngineId.QWEN15_LOCAL)
            rig.settings.setPrefetchWifiOnly(false)
            rig.settings.setReaderPrefetch(2)
            rig.settings.setNoFetchVerdict("comics.example", EngineId.QWEN15_LOCAL.name, 1f)
        }
        val vm = rig.vm()
        vm.now = { main.scheduler.currentTime }
        val rendered = mutableListOf<String>()
        var directFetches = 0
        val letProofFinish = CompletableDeferred<Unit>()
        val letNextFinish = CompletableDeferred<Unit>()
        vm.setPreparedBitmapFetcherForTest { directFetches++; null }
        vm.setPreparedRendererForTest { address, _, _ ->
            rendered += address
            if (address == pages[0]) letProofFinish.await() else letNextFinish.await()
            OffscreenRender(readerBubblePage(600, 900, Color.rgb(160, 160, 160)), "visible", "image")
        }
        val view = ChapterPagesWebView(context, pages).apply { layout(0, 0, 600, 900) }
        vm.attach(view, url)
        pumpUntil("reader configuration") { vm.ui.value.config?.engineId == EngineId.QWEN15_LOCAL }
        vm.startScreen {
            capture(pages[0], nearby = listOf(IntRect(0, 900, 600, 1800) to pages[1]))
        }
        pumpUntil("the offer for the no-fetch site") { vm.prefetchWhy.value == PrefetchWhy.CANNOT_FETCH }
        vm.askHiddenWindow()
        pumpUntil("hidden proof to start or report failure") {
            rendered.isNotEmpty() || vm.prefetchWhy.value in setOf(PrefetchWhy.HIDDEN_FAILED, PrefetchWhy.UNCHECKED,
                PrefetchWhy.NO_CURRENT_IMAGE, PrefetchWhy.PAGE_FAILED, PrefetchWhy.CANNOT_FETCH)
        }
        assertEquals("first proof: status=${vm.prefetchWhy.value}, verdicts=${vm.settings.value.prefetchChecks}, " +
            "offers=${vm.hiddenWindowOffer()}, engineCalls=${rig.runner.calls}", listOf(pages[0]), rendered)
        assertEquals(PrefetchWhy.CHECK_PENDING, vm.prefetchWhy.value)
        letProofFinish.complete(Unit)
        pumpUntil("the next image to start while the current image is already prepared") { rendered.size == 3 }
        assertTrue("current image alone must not announce ready", vm.prefetchWhy.value != PrefetchWhy.READY)
        assertTrue(vm.screen.value.patches.none { it.anchor?.key == pages[1] })
        letNextFinish.complete(Unit)
        pumpUntil("the next page to be staged without scrolling again") {
            rendered == listOf(pages[0], pages[0], pages[1]) && vm.screen.value.patches.any { it.anchor?.key == pages[1] }
        }
        main.scheduler.runCurrent()
        assertTrue("offscreen staging alone must not announce Ready", vm.prefetchWhy.value != PrefetchWhy.READY)
        val placed = vm.screen.value.patches.filter { it.prepared && it.anchor?.key == pages[1] }
        assertTrue("a real next-page bubble must be in the overlay", placed.isNotEmpty())
        assertTrue("the next-page patch is drawn within that image", placed.all {
            val r = it.rectAt(1f)
            r.left >= 0 && r.right <= 600 && r.top >= 900 && r.bottom <= 1800
        })
        // One direct fetch, and it is the live check the reader owes a site that carries a stored "nothing to fetch":
        // that record no longer stands in for a measurement. The preparation itself uses none, which is what this test
        // is about: the page after this one is drawn in the hidden window, not fetched.
        assertEquals(1, directFetches)
        assertTrue(vm.settings.value.prefetchChecks.any { it.endsWith("|offscreen-pass") })
    }

    @Test
    fun chapterImagesMissingAndLastPageGetDifferentStatus() {
        runBlocking {
            rig.settings.setLanguages(Lang.JA, Lang.EN)
            rig.settings.setReaderEngine(EngineId.QWEN15_LOCAL)
            rig.settings.setPrefetchWifiOnly(false)
            rig.settings.setPrefetchVerdict("comics.example", EngineId.QWEN15_LOCAL.name, 1f, agrees = true)
        }
        val vm = rig.vm()
        val last = "https://comics.example/last.png"
        val view = ChapterPagesWebView(context, emptyList())
        vm.attach(view, "https://comics.example/chapter")
        pumpUntil("reader configuration") { vm.ui.value.config?.engineId == EngineId.QWEN15_LOCAL }
        vm.startScreen { capture(last) }
        pumpUntil("the no-images explanation") { vm.prefetchWhy.value == PrefetchWhy.NO_CHAPTER_IMAGES }
        val finishLastPage = CompletableDeferred<Unit>()
        val fetched = mutableListOf<String>()
        vm.setPreparedBitmapFetcherForTest { identity ->
            fetched += identity
            finishLastPage.await()
            readerBubblePage(600, 900, Color.rgb(160, 160, 160))
        }
        view.pages = listOf(last)
        vm.startScreen { capture(last) }
        pumpUntil("preparation of the last image") { fetched.isNotEmpty() }
        assertEquals(listOf(last), fetched)
        assertEquals(PrefetchWhy.PREPARING, vm.prefetchWhy.value)
        finishLastPage.complete(Unit)
        pumpUntil("the last-page explanation") { vm.prefetchWhy.value == PrefetchWhy.NO_PAGES_LEFT }
    }

    /** The screen's snapshot of the viewport: one page image filling it, and the address that image has on the page. */
    private fun capture(identity: String, nearby: List<Pair<IntRect, String>> = emptyList(), scrollY: Int = 0) = ViewportCapture(
        bitmap = readerBubblePage(600, 900),
        scrollX = 0,
        scrollY = scrollY,
        scale = 1f,
        images = listOf(IntRect(0, 0, 600, 900)),
        imageKeys = listOf(identity),
        nearbyImages = nearby,
    )

    /**
     * Runs the reader's coroutines until [condition] holds, with real time passing between them.
     *
     * Only the real rendering worker needs a watchdog. Step Main and the reader clock together, without draining an
     * unbounded series of quiet checks while that worker is still finishing. The fetch itself is controlled here.
     */
    private fun pumpUntil(what: String, timeoutMs: Long = 30_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            main.scheduler.advanceTimeBy(100)
            main.scheduler.runCurrent()
            if (condition()) return
            Thread.sleep(1)
        }
        throw AssertionError("waited ${timeoutMs}ms for $what, and it never happened")
    }

    /**
     * The page's own bridge, scripted at its one answer this test needs.
     *
     * The queue asks the page for the chapter's image addresses (`__mt.chapterPages()`) and reads the reply as the JSON
     * string literal of a JSON array, which is what a WebView hands back; this answers the same way.
     */
    private class ChapterPagesWebView(context: Context, var pages: List<String>) : WebView(context) {
        override fun evaluateJavascript(script: String, callback: ValueCallback<String>?) {
            if (script.contains("chapterPages")) {
                callback?.onReceiveValue(JSONObject.quote(JSONArray(pages).toString()))
                return
            }
            super.evaluateJavascript(script, callback)
        }
    }
}
