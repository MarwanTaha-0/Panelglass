package com.smnexstudio.panelglass.feature.browser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.webkit.ValueCallback
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.EngineTarget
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
 * for several prepared pages costs. `ReaderViewModel.PAGE_PATCH_BUDGET_BYTES` is 96 MB, and this test fails on it: a
 * strip page long enough for every stop the scan is allowed leaves roughly 96 MB of patch bitmaps retained.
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
            rig.settings.setLanguages(Lang.JA, Lang.AR)
            // The rig's scripted on-device model, so every bubble is translated without a network or ML Kit.
            rig.settings.setEngine(EngineTarget.BROWSING, EngineId.QWEN15_LOCAL)
        }
        vm.attach(page, "https://comics.example/series/one")
        pump { vm.ui.value.config != null }

        var stops = 0
        // One viewport snapshot per stop, as the reader's own capture is: the page scrolled to where the scan put it.
        val capture: suspend () -> ViewportCapture? = {
            val y = page.scrollY
            stops++
            // A different shade at every stop: the pipeline caches by pixels, and every stop here is new art.
            val bmp = Bitmap.createBitmap(VIEWPORT_W, VIEWPORT_H, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.rgb(y % 251, 90, 140))
            // The page's image, covering the viewport: the pipeline translates what the capture says is on the page, and a
            // capture that names no image gives it nothing to translate - which is why the model was never asked, with the
            // detector running 120 times over pixels nobody had claimed.
            ViewportCapture(
                bitmap = bmp, scrollX = 0, scrollY = y, scale = 1f,
                images = listOf(IntRect(0, 0, VIEWPORT_W, VIEWPORT_H)),
                imageKeys = listOf("https://comics.example/scan/$y.png"),
            )
        }

        vm.startFullPage(capture)
        pump { stops > 0 }
        pump { vm.screen.value.scan == null }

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
                " resolve=$resolved",
            rig.detector.calls > 0 && rig.runner.calls > 0,
        )
        assertTrue("the scan lettered nothing: ${patches.size} patches kept", patches.isNotEmpty())
        // The bound has to have done something: with ninety-six megabytes every stop's patch is kept, so the kept count
        // equals the stop count and this fails there. Three 7.9 MB patches fit under twenty-four megabytes and a fourth
        // does not, so a scan of more stops than that keeps fewer patches than it lettered.
        assertTrue(
            "the scan kept one patch per stop (${patches.size} of $stops), so nothing was evicted and the bound was not" +
                " applied",
            patches.size < stops,
        )

        // The reader's own accounting, the one PAGE_PATCH_BUDGET_BYTES is spent in: a patch bitmap is ARGB_8888.
        val held = patches.sumOf { p -> p.image.width.toLong() * p.image.height * 4L }
        // No more than the bound, not exactly it: eviction drops whole patch bitmaps, and at 1080 × 1920 one is 7.9 MB,
        // so three fit under twenty-four megabytes and a fourth does not - the kept set lands under the bound, never on
        // it. Asking for equality would be asking the reader to keep a fraction of a bitmap.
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
