package com.smnexstudio.panelglass.feature.browser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.webkit.ValueCallback
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Lang
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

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
 * the site so the run cannot finish before the reader is told. Then the exact call the screen makes on ON_STOP, and the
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
    private val main = UnconfinedTestDispatcher()
    private lateinit var rig: ReaderRig
    private lateinit var site: MockWebServer

    /** Which page image the site is answering, in order: the second one is held until this test lets it go. */
    private val answered = AtomicInteger()
    private val secondPageAsked = CountDownLatch(1)
    private val letTheSecondPageGo = CountDownLatch(1)

    @Before fun setUp() {
        Dispatchers.setMain(main)
        rig = ReaderRig(context)
        site = MockWebServer()
        site.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (answered.incrementAndGet() == 2) {
                    secondPageAsked.countDown()
                    // Parked here until the reader has been told the screen went away. Without the hold the run could
                    // finish every page before this test could look at it, and a run that had already ended would say
                    // nothing about what ON_STOP does to one that has not.
                    letTheSecondPageGo.await(60, TimeUnit.SECONDS)
                }
                return MockResponse().setBody(okio.Buffer().write(pagePng())).addHeader("Content-Type", "image/png")
            }
        }
        site.start()
    }

    @After fun tearDown() {
        // A held page must never outlive the test: the server's own shutdown waits for the answer it is in the middle of.
        letTheSecondPageGo.countDown()
        site.shutdown()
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
        val pages = (1..6).map { site.url("/page-$it.png").toString() }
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
        val view = ChapterPagesWebView(context, pages)
        vm.attach(view, pageUrl)
        pumpUntil("the reader to take its settings and resolve the engine") {
            vm.ui.value.config?.engineId == EngineId.QWEN15_LOCAL && vm.settings.value.prefetchChecks.isNotEmpty()
        }

        // The reader on the page, looking at the first image: the same viewport capture the screen hands it.
        vm.startScreen { capture(pages[0]) }
        pumpUntil("the page on screen to be translated") { rig.runner.calls >= 1 && rig.detector.calls >= 1 }
        pumpUntil("prepare-ahead to prepare the page below the one on screen") { rig.runner.calls >= 2 }
        pumpUntil("prepare-ahead to ask the site for the page after that") { secondPageAsked.count == 0L }

        val engineCalls = rig.runner.calls
        val pageReads = rig.detector.calls

        // The screen went away: the one call ReaderScreen makes on ON_STOP (ReaderScreen.kt:263).
        vm.pageText.onHidden()

        // The page the run was waiting for arrives, and the run is given the time it would need to carry on with it and
        // with the page after it. A reader that had stopped has nothing left to do here and asks for nothing.
        letTheSecondPageGo.countDown()
        val until = System.currentTimeMillis() + 6_000
        while (System.currentTimeMillis() < until) {
            main.scheduler.advanceUntilIdle()
            Thread.sleep(20)
        }

        assertEquals(
            "prepare-ahead kept working after the reader was told the screen went away: it fetched and read the pages " +
                "below the screen with the app in the background, on a run that ON_STOP did not stop",
            "engine calls $engineCalls, page reads $pageReads",
            "engine calls ${rig.runner.calls}, page reads ${rig.detector.calls}",
        )
    }

    /** The screen's snapshot of the viewport: one page image filling it, and the address that image has on the page. */
    private fun capture(identity: String) = ViewportCapture(
        bitmap = page(600, 900),
        scrollX = 0,
        scrollY = 0,
        scale = 1f,
        images = listOf(IntRect(0, 0, 600, 900)),
        imageKeys = listOf(identity),
    )

    /** A grey page with one white balloon on it: what a page image is, for the detector the rig scripts. */
    private fun page(w: Int, h: Int): Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
        eraseColor(Color.rgb(170, 170, 170))
        Canvas(this).drawOval(
            w * 0.25f, h * 0.4f, w * 0.75f, h * 0.6f,
            Paint().apply { color = Color.WHITE; isAntiAlias = true },
        )
    }

    private var png: ByteArray? = null

    /** The bytes the site serves for every page image: the same page, encoded once. */
    private fun pagePng(): ByteArray {
        png?.let { return it }
        val out = ByteArrayOutputStream()
        page(600, 900).compress(Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray().also { png = it }
    }

    /**
     * Runs the reader's coroutines until [condition] holds, with real time passing between them.
     *
     * Two clocks are in play: the test dispatcher's virtual one, which the reader's own delays sit on, and the real one
     * the image fetch and the pipeline run on. Neither alone moves the reader on, so the loop alternates.
     */
    private fun pumpUntil(what: String, timeoutMs: Long = 30_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            main.scheduler.advanceUntilIdle()
            if (condition()) return
            Thread.sleep(20)
        }
        throw AssertionError("waited ${timeoutMs}ms for $what, and it never happened")
    }

    /**
     * The page's own bridge, scripted at its one answer this test needs.
     *
     * The queue asks the page for the chapter's image addresses (`__mt.chapterPages()`) and reads the reply as the JSON
     * string literal of a JSON array, which is what a WebView hands back; this answers the same way.
     */
    private class ChapterPagesWebView(context: Context, private val pages: List<String>) : WebView(context) {
        override fun evaluateJavascript(script: String, callback: ValueCallback<String>?) {
            if (script.contains("chapterPages")) {
                callback?.onReceiveValue(JSONObject.quote(JSONArray(pages).toString()))
                return
            }
            super.evaluateJavascript(script, callback)
        }
    }
}
