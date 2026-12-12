package com.smnexstudio.panelglass.feature.browser

import android.content.Context
import android.graphics.Color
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
        page.layout(0, 0, VIEWPORT_W, VIEWPORT_H)
        val vm = rig.vm()
        runBlocking {
            rig.settings.setLanguages(Lang.JA, Lang.EN)
            // The rig's scripted on-device model, so every bubble is translated without a network or ML Kit.
            rig.settings.setEngine(EngineTarget.BROWSING, EngineId.QWEN15_LOCAL)
        }
        vm.attach(page, "https://comics.example/series/one")
        pump { vm.ui.value.config != null }

        var stops = 0
        val made = mutableListOf<Long>()
        fun recordLatest() {
            val previous = stops - 1
            vm.screen.value.patches.lastOrNull { it.anchor?.key == "https://comics.example/scan/$previous.png" }
                ?.let { made += it.image.width.toLong() * it.image.height * 4L }
        }
        // One viewport snapshot per stop, as the reader's own capture is: the page scrolled to where the scan put it.
        val capture: suspend () -> ViewportCapture? = {
            val y = page.scrollY
            if (stops > 0) recordLatest()
            val stop = stops++
            // Distinct pixels defeat the viewport cache, while the balloon and text match TranslationPipelineTest.
            ViewportCapture(
                bitmap = readerBubblePage(VIEWPORT_W, VIEWPORT_H, Color.rgb(stop, 90, 140)),
                scrollX = 0, scrollY = y, scale = 1f,
                images = listOf(IntRect(0, 0, VIEWPORT_W, VIEWPORT_H)),
                imageKeys = listOf("https://comics.example/scan/$stop.png"),
            )
        }

        vm.startFullPage(capture)
        pump { stops > 0 }
        pump { vm.screen.value.scan == null }

        recordLatest()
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
        assertTrue("the scan lettered nothing: ${patches.size} patches kept", patches.isNotEmpty())
        // Check the real crop pixels. The renderer does not produce one full-viewport bitmap per stop.
        assertEquals("one patch was drawn at each stop before eviction", stops, made.size)
        val generated = made.sum()
        assertTrue("the scan generated only $generated bytes, so it never exercised eviction", generated > BOUND_BYTES)
        assertTrue(
            "the scan kept every patch (${patches.size} of ${made.size}), so the bound was not applied",
            patches.size < made.size,
        )

        val held = patches.sumOf { p -> p.image.width.toLong() * p.image.height * 4L }
        assertTrue(
            "bytes of patch bitmaps the held page kept after $stops stops (${patches.size} patches, " +
                "${held / (1024 * 1024)} MB) are over the ${BOUND_BYTES / (1024 * 1024)} MB bound",
            held <= BOUND_BYTES,
        )
    }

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
