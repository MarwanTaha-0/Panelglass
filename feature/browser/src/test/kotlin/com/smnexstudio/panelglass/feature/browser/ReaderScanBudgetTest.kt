package com.smnexstudio.panelglass.feature.browser

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.webkit.ValueCallback
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.EngineTarget
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Lang
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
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
 * A whole-page scan keeps every patch it letters for the page it is on, and this holds that kept set to an accounting
 * bound - the bytes the reader itself budgets with, width x height x 4 for each patch bitmap - not to a measurement of
 * what a phone did with them. It proves the accounting and not the phone's temperature.
 *
 * The accounting: during a scan all of those bitmaps are live at once, beside the viewport snapshot being read (the
 * same 4 bytes a pixel), the pipeline's working copies of that snapshot, [PreparedPages]' 24 MB of patches from the
 * pages prepared ahead, and the WebView. The app already reads at 400-700 MB of PSS with the WebView in the picture
 * (docs/MEMORY_USAGE.md), and since Android 8 bitmap pixels are native allocations registered against the app's heap
 * limit, not a pool the reader may spend twice over.
 *
 * The bound is 24 MB: the figure the app already gives the patches it keeps for prepared pages
 * ([PreparedPages.BUDGET_BYTES]). A scan holds one page's bubbles, and one page may not cost four times what the store
 * for several prepared pages costs. A 96 MB cap fails this test because the scan produces and holds more than 24 MB of real cropped patches.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReaderScanBudgetTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val main = UnconfinedTestDispatcher()
    private lateinit var rig: ReaderRig

    @Before fun setUp() {
        Dispatchers.setMain(main)
        rig = ReaderRig(context)
    }

    @After fun tearDown() {
        // The order LibraryViewModelTest uses: the view model's scope ends before the database closes, and a
        // continuation already queued on the test dispatcher runs before Main is swapped back.
        rig.close()
        main.scheduler.runCurrent()
        main.scheduler.advanceUntilIdle()
        Dispatchers.resetMain()
    }

    @Test
    fun aWholePageScanKeepsNoMorePatchBytesThanTheAppCanAfford() {
        val page = ScriptedPage(context, PAGE_HEIGHT_PX)
        // Robolectric's WebView frame delegate does not set the inherited View bounds when layout() runs.
        // measurePage reads WebView.height, not the dimensions of the bitmap the capture will return later.
        page.setRight(VIEWPORT_W)
        page.setBottom(VIEWPORT_H)
        assertEquals("scanner must see a phone-sized WebView", VIEWPORT_H, page.height)
        val vm = rig.vm()
        runBlocking {
            rig.settings.setLanguages(Lang.JA, Lang.EN)
            // The rig's scripted on-device model, so every bubble is translated without a network or ML Kit.
            rig.settings.setEngine(EngineTarget.BROWSING, EngineId.QWEN15_LOCAL)
        }
        vm.attach(page, "https://comics.example/series/one")
        pump { vm.ui.value.config != null }

        val expectedStops = PageScanPlan.positions(PAGE_HEIGHT_PX, VIEWPORT_H)
        val captureOffsets = mutableListOf<Int>()
        val keptAfterStop = mutableListOf<Long>()
        val newBytesByStop = mutableListOf<Long>()
        var previousPatches = emptyList<ScreenPatch>()
        fun recordStop() {
            val kept = vm.screen.value.patches
            // Use bitmap identity, not the anchor or total list length: a new patch may replace an evicted one.
            newBytesByStop += kept.filter { patch -> previousPatches.none { it.image === patch.image } }
                .sumOf(::patchBytes)
            keptAfterStop += kept.sumOf(::patchBytes)
            previousPatches = kept
        }
        val capture: suspend () -> ViewportCapture? = {
            if (captureOffsets.isNotEmpty()) recordStop()
            val stop = captureOffsets.size
            val y = page.requestedScrollY
            captureOffsets += y
            // A bright marker outside the balloon and the disc crosses sampled hash rows on every stop.
            val bitmap = readerBubblePage(VIEWPORT_W, VIEWPORT_H, Color.rgb(stop % 256, 90, 140))
            val marker = Paint().apply { color = Color.rgb(stop % 256, 230, 30) }
            Canvas(bitmap).drawRect(24f, 24f, 120f, 240f, marker)
            ViewportCapture(
                bitmap = bitmap, scrollX = 0, scrollY = y, scale = 1f,
                images = listOf(IntRect(0, 0, VIEWPORT_W, VIEWPORT_H)),
                imageKeys = listOf("https://comics.example/scan/$y.png"),
            )
        }

        vm.startFullPage(capture)
        pump { captureOffsets.isNotEmpty() }
        pump { vm.screen.value.scan == null }

        recordStop()
        assertEquals("every capture uses the scroll requested by the scan", expectedStops, captureOffsets)
        val stops = captureOffsets.size
        val patches = vm.screen.value.patches
        assertEquals(
            "the scan stopped early: the page is long enough for every stop it is allowed",
            PageScanPlan.MAX_STEPS, stops,
        )
        // Everything that could stop the lettering before the model, in one message: a scan that reads the page and never
        // asks the model fails here with the engine's own answer, so one run says which of them it was.
        val (model, resolved) = runBlocking {
            rig.settings.current().modelFor(EngineId.QWEN15_LOCAL) to rig.registry.resolve(EngineId.QWEN15_LOCAL)
        }
        assertTrue(
            "the scan never reached the pipeline: ${rig.detector.calls} detection(s), ${rig.runner.calls} model call(s)," +
                " ${stops} stop(s); model name for QWEN15_LOCAL=\"$model\" (blank=${model.isBlank()})," +
                " resolve=$resolved; capture=${VIEWPORT_W}x$VIEWPORT_H (min 96 each axis)," +
                " unique background per stop, image ROI covers the centered text box," +
                " no overlay at the box or overlap with earlier patches, BUBBLE + TEXT_BUBBLE clear the scroll edges," +
                " nonblank multi-letter text has area >= 16, white balloon avoids SFX skip/cache, " +
                " active engine=${vm.ui.value.config?.engineId}, regions=${vm.screen.value.regions}," +
                " failure=${vm.screen.value.failure}, error=${vm.screen.value.error}",
            rig.detector.calls > 0 && rig.runner.calls > 0,
        )
        val generated = newBytesByStop.sum()
        val held = patches.sumOf(::patchBytes)
        val diagnostic = "$stops stops, ${rig.detector.calls} reads, ${rig.runner.calls} model calls, " +
            "${vm.screen.value.regions} regions; new patch bytes by stop=$newBytesByStop; " +
            "typed failure=${vm.screen.value.failure}, error=${vm.screen.value.error}"
        assertTrue("the scan lettered nothing: $diagnostic", held > 0)
        // If the viewport wandered or did not draw, a small retained total alone would pass without exercising the cap.
        assertTrue("generated=$generated did not exceed the budget of $BOUND_BYTES: $diagnostic", generated > BOUND_BYTES)
        assertTrue("generated=$generated, held=$held; no eviction was observed: $diagnostic", generated > held)
        assertTrue(
            "kept up to ${keptAfterStop.maxOrNull()} bytes with a budget of $BOUND_BYTES: $diagnostic",
            keptAfterStop.all { it <= BOUND_BYTES },
        )
    }

    private fun patchBytes(patch: ScreenPatch): Long = patch.image.width.toLong() * patch.image.height * 4L

    /**
     * Runs the reader's own coroutines until [until]. The scan's clock is virtual and its pipeline is not: the test
     * advances the dispatcher, then waits a moment for the work it started on another one.
     */
    private fun pump(until: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5 * 60_000
        while (!until()) {
            check(System.currentTimeMillis() < deadline) { "the reader did not get there in five minutes" }
            main.scheduler.advanceUntilIdle()
            Thread.sleep(1)
        }
    }

    /**
     * The WebView the reader measures the page through: no DOM, only the one answer the scan asks it for.
     *
     * [getScale] is the zoom the metrics are read at (100%), and the script reply is the page's own scroll height, as
     * the JSON text the reader parses out of the string result.
     */
    private class ScriptedPage(context: Context, private val pageHeight: Int) : WebView(context) {
        var requestedScrollY: Int = 0
            private set

        override fun scrollTo(x: Int, y: Int) {
            // The app still reads the regular WebView offset to check that scrolling is possible.
            super.scrollTo(x, y)
            // The capture is fake, so its pixels and origin must both come from the same scripted scroll.
            requestedScrollY = y
        }

        override fun evaluateJavascript(script: String, callback: ValueCallback<String>?) {
            val answer = if (script.contains("scrollHeight")) JSONObject.quote("{\"h\":$pageHeight}") else "null"
            callback?.onReceiveValue(answer)
        }

        override fun getScale(): Float = 1f
    }

    private companion object {
        /** A phone-sized viewport: what one capture of the reader's screen is, and what the scan steps by. */
        const val VIEWPORT_W = 1080
        const val VIEWPORT_H = 1920

        /** A strip page far longer than the scan's step cap, so every stop it is allowed is used. */
        const val PAGE_HEIGHT_PX = 200_000

        /** The patches a held page may keep: the app's own budget for the patches it keeps (PreparedPages). */
        const val BOUND_BYTES = 24L * 1024 * 1024
    }
}
