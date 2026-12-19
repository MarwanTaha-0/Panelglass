package com.smnexstudio.panelglass.feature.browser

import android.content.Context
import android.graphics.Color
import android.webkit.ValueCallback
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.engine.local.ChatPrompt
import com.smnexstudio.panelglass.core.engine.local.LlmRunner
import com.smnexstudio.panelglass.core.engine.local.LocalModel
import com.smnexstudio.panelglass.core.model.EngineException
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.EngineTarget
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.ui.R as UiR
import com.smnexstudio.panelglass.core.ui.uiName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A rate limit during a whole-page scan: the provider said "not now", not "never".
 *
 * The scan waits the number the provider asked for, says so in the bar while it waits, and tries that same stop again
 * instead of moving on and spending the next stop's request on the same refusal. A stop that is recovered this way is
 * not a gap. A rate limit that outlives its tries stops the scan where it is and says why, with Resume in the bar.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReaderRateLimitScanTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val main = UnconfinedTestDispatcher()
    private lateinit var rig: ReaderRig

    @Before fun setUp() {
        Dispatchers.setMain(main)
        rig = ReaderRig(context)
    }

    @After fun tearDown() {
        rig.close()
        main.scheduler.runCurrent()
        main.scheduler.advanceUntilIdle()
        Dispatchers.resetMain()
    }

    @Test
    fun aRateLimitIsWaitedOutAndTheSameStopIsTriedAgainWithoutAGap() {
        val page = ScriptedPage(context, PAGE_HEIGHT_PX)
        val runner = RefusingRunner(refusals = 1, waitMs = 60_000)
        rig.locals[LocalModel.QWEN15].runnerFactory = { runner }
        val vm = reader(page)

        // One capture for the whole test. The view model keeps the capture its session started with, so a second start
        // on the same page is handed the first one's: a fresh lambda here would record nothing, and a Resume that walked
        // correctly would look like one that never started.
        var captures = 0
        val seen = mutableListOf<Int>()
        val cap: suspend () -> ViewportCapture? = capture(page) { captures++; seen += page.requestedScrollY }
        vm.startFullPage(cap)
        // The wait is the provider's own number, and the bar says it: 60 s, not the two-second backoff this used to
        // take. The clock is advanced by hand so the state is read while it is being waited, not after.
        val shown = waitUntilShown(vm)
        assertEquals("the bar does not say how long is left", 60, shown)
        pump { vm.screen.value.scan == null && !vm.screen.value.working }

        assertEquals("the scan stopped at the refusal instead of carrying on", null, vm.screen.value.failure)
        assertNull("the scan finished with a complaint", vm.screen.value.error)
        assertNull("the wait outlived the scan", vm.screen.value.wait)
        assertTrue("the refused stop was not tried again: ${runner.calls} model call(s)", runner.calls >= 2)
        assertTrue("nothing was lettered after the wait: ${vm.screen.value.patches.size} patch(es)", vm.screen.value.patches.isNotEmpty())
        assertTrue("the scan did not carry on past the refused stop: $captures capture(s)", captures >= 2)
    }

    /**
     * The app's own per-minute limit holding a request back: the bar is told, and told when it lets go. It is not the
     * provider's line, and it is not a failure.
     */
    @Test
    fun theBudgetWaitIsShownAndThenCleared() {
        val vm = reader(ScriptedPage(context, PAGE_HEIGHT_PX))
        // The screen's own hook, the one the bar reads: the view model installed it when it was built.
        rig.pipeline.onBudgetWait?.invoke(true)
        assertTrue("the bar was not told the budget is holding a request", vm.screen.value.budgetWait)
        assertNull("a budget wait raised the provider's rate-limit line", vm.screen.value.wait)
        assertNull("a budget wait was recorded as a failure", vm.screen.value.failure)
        rig.pipeline.onBudgetWait?.invoke(false)
        assertFalse("the wait outlived the request it was holding", vm.screen.value.budgetWait)
    }

    /** Stop during a budget wait: the session ends and nothing is left behind saying it is still waiting. */
    @Test
    fun stopDuringABudgetWaitLeavesNothingStuck() {
        val page = ScriptedPage(context, PAGE_HEIGHT_PX)
        val vm = reader(page)
        vm.startFullPage(capture(page) {})
        rig.pipeline.onBudgetWait?.invoke(true)
        assertTrue(vm.screen.value.budgetWait)
        vm.stopScreen()
        assertFalse("the screen is still active after Stop", vm.screen.value.active)
        assertFalse("a wait outlived the Stop", vm.screen.value.budgetWait)
        assertNull("a wait outlived the Stop as the provider's line", vm.screen.value.wait)
    }

    @Test
    fun aRateLimitThatKeepsRefusingStopsTheScanAndSaysSo() {
        val page = ScriptedPage(context, PAGE_HEIGHT_PX)
        // Nothing to read at the top of the page, so the first call the scan makes is at the first stop below it: the
        // stop it gives up at is a real offset, not the top, and the refusal lands on the very first call rather than
        // after a translation that the next stop would then dedupe.
        // The refusals start below the top, by position rather than by call count. Counting calls does not work here:
        // the prepare-ahead queue reads stops the scan has not reached yet, so a refusal counted by number is swallowed
        // by the queue and the scan never sees it - the walk then runs to the end of the page with no failure at all.
        // Refusing every call made below the top reaches the scan's own call at the first stop, whatever the queue does.
        // A stop at the very top would prove nothing either: the top is where a Resume starts anyway, and the blank top
        // frame does not make the top call-free - an empty region list means "the whole screen".
        val runner = RefusingRunner(refusals = 0, waitMs = 1_000, at = { page.requestedScrollY }, from = 1)
        rig.locals[LocalModel.QWEN15].runnerFactory = { runner }
        val vm = reader(page)

        // One capture for the whole test. The view model keeps the capture its session started with, so a second start
        // on the same page is handed the first one's: a fresh lambda here would record nothing, and a Resume that walked
        // correctly would look like one that never started.
        var captures = 0
        val seen = mutableListOf<Int>()
        val cap: suspend () -> ViewportCapture? = capture(page) { captures++; seen += page.requestedScrollY }
        vm.startFullPage(cap)
        // Named, not bare: if this stop never settles, the failure says which of the three conditions is missing and
        // what the screen held while it waited.
        val settledBy = System.currentTimeMillis() + 5 * 60_000
        while (!(vm.screen.value.scan == null && !vm.screen.value.working && vm.screen.value.failure != null)) {
            check(System.currentTimeMillis() < settledBy) {
                "the scan never settled on its stop: scan=${vm.screen.value.scan} working=${vm.screen.value.working} " +
                    "failure=${vm.screen.value.failure} wait=${vm.screen.value.wait} error=${vm.screen.value.error} " +
                    "calls=${runner.calls} captures=$captures"
            }
            main.scheduler.advanceUntilIdle()
            main.scheduler.advanceTimeBy(1_000)
            Thread.sleep(1)
        }

        val failure = vm.screen.value.failure
        assertTrue("the scan did not stop on the rate limit: $failure", failure is EngineFailure.RateLimited)
        assertEquals(
            "the bar does not say the scan stopped on a rate limit",
            context.getString(UiR.string.reader_rate_limited_stopped, EngineId.QWEN15_LOCAL.uiName(context)),
            vm.screen.value.error,
        )
        assertNull("the wait outlived the scan", vm.screen.value.wait)
        val stops = PageScanPlan.positions(PAGE_HEIGHT_PX, VIEWPORT_H).size
        assertTrue("the scan ran every stop anyway: $captures of $stops", captures < stops)
        // Where it gave up is remembered, so Resume can carry on there instead of walking the page again.
        val stoppedAt = vm.screen.value.scanStoppedAt
        assertTrue("the stop was not remembered: $stoppedAt", stoppedAt != null && stoppedAt > 0)

        // Resume with a model that answers: the walk starts at that stop, not at the top of the page.
        seen.clear()
        val offsets = seen
        runner.from = Int.MAX_VALUE
        // The stop sets the session before the scan's own coroutine finishes its finally block, and a Start that lands
        // in that window is refused. A person taps again; so does this, until the walk it asked for starts.
        val deadline = System.currentTimeMillis() + 20_000
        while (offsets.isEmpty() && System.currentTimeMillis() < deadline) {
            vm.startFullPage(cap)
            main.scheduler.advanceUntilIdle()
            Thread.sleep(20)
        }
        assertTrue("Resume never started a walk", offsets.isNotEmpty())
        assertEquals("Resume did not start at the stop it gave up at", stoppedAt, offsets.first())
        // The walk either goes on to another stop or finishes. What this test came to say is that it never walked back
        // over the stops above the one it gave up at, so the wait ends on either outcome rather than requiring the whole
        // page to be walked first. When it does not end, the failure names the state it was stuck in: a bare timeout
        // said nothing about whether the walk was waiting, finished, or never started.
        val resumedBy = System.currentTimeMillis() + 5 * 60_000
        while (!(offsets.size >= 2 || (vm.screen.value.scan == null && !vm.screen.value.working))) {
            check(System.currentTimeMillis() < resumedBy) {
                "the resumed walk did not go on or finish: offsets=$offsets stoppedAt=$stoppedAt " +
                    "scan=${vm.screen.value.scan} working=${vm.screen.value.working} wait=${vm.screen.value.wait} " +
                    "error=${vm.screen.value.error} calls=${runner.calls} failure=${vm.screen.value.failure}"
            }
            main.scheduler.advanceUntilIdle()
            Thread.sleep(1)
        }
        assertTrue("Resume walked the stops above the one it stopped at", offsets.none { it < stoppedAt!! })
        // The attempts are bounded: the engine layer's own tries on that key inside each call, times the scan's two
        // retries of the stop, and then it stops rather than walking on to the next stop.
        assertTrue("the scan did not stop after its tries: ${runner.calls} model call(s)", runner.calls >= 3)
    }

    private fun reader(page: WebView): ReaderViewModel {
        val vm = rig.vm()
        runBlocking {
            rig.settings.setLanguages(Lang.JA, Lang.EN)
            rig.settings.setEngine(EngineTarget.BROWSING, EngineId.QWEN15_LOCAL)
        }
        vm.attach(page, "https://comics.example/series/one")
        pump { vm.ui.value.config != null }
        return vm
    }

    /** The capture the scan asks for: one phone-sized frame with a balloon on it, at the scroll it asked for. */
    private fun capture(page: ScriptedPage, onCapture: () -> Unit): suspend () -> ViewportCapture? = {
        onCapture()
        val y = page.requestedScrollY
        // The top of the page is a frame with nothing to read on it, and every stop below carries the bubbles. A page
        // whose every stop looked the same would be translated once and then deduped, so a refusal below the top could
        // never be reached - which is what made this test impossible to satisfy before.
        ViewportCapture(
            // A blank frame at the top: the recogniser reads the bitmap, so an empty image list alone still found the
            // bubble and still made a call there.
            bitmap = if (y == 0) {
                android.graphics.Bitmap.createBitmap(VIEWPORT_W, VIEWPORT_H, android.graphics.Bitmap.Config.ARGB_8888)
                    .apply { eraseColor(Color.rgb(170, 170, 170)) }
            } else {
                readerBubblePage(VIEWPORT_W, VIEWPORT_H, Color.rgb(170, 170, 170))
            },
            scrollX = 0, scrollY = y, scale = 1f,
            images = if (y == 0) emptyList() else listOf(IntRect(0, 0, VIEWPORT_W, VIEWPORT_H)),
            imageKeys = if (y == 0) emptyList() else listOf("https://comics.example/scan/$y.png"),
        )
    }

    /**
     * Runs the reader's own coroutines, a step of virtual time at a time, until the bar says it is waiting, and answers
     * how many seconds it said. Fails the test rather than hanging when the wait never comes.
     */
    private fun waitUntilShown(vm: ReaderViewModel): Int {
        val deadline = System.currentTimeMillis() + 60_000
        while (true) {
            main.scheduler.runCurrent()
            vm.screen.value.wait?.let { return it.seconds }
            check(System.currentTimeMillis() < deadline) { "the bar never said it was waiting" }
            main.scheduler.advanceTimeBy(250)
            Thread.sleep(1)
        }
    }

    /**
     * Runs the reader's own coroutines until [until] holds.
     *
     * The clock is moved as well as drained: a scan that is waiting out a rate limit sits on a delay, and draining the
     * scheduler alone leaves it sitting there for the whole deadline. This is the same hand-advance the test above uses
     * to read the bar while it is waiting.
     */
    private fun pump(until: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5 * 60_000
        while (!until()) {
            check(System.currentTimeMillis() < deadline) { "the reader did not get there in five minutes" }
            main.scheduler.advanceUntilIdle()
            main.scheduler.advanceTimeBy(1_000)
            Thread.sleep(1)
        }
    }

    /**
     * The on-device model, refusing [refusals] times with a rate limit and then answering as the rig's echo does: the
     * failure the scan has to handle is the one the engine layer really produces, not a stub of the scan's own.
     */
    private class RefusingRunner(
        @Volatile var refusals: Int,
        private val waitMs: Long,
        /** How many calls answer before the refusals begin: one lets a stop be translated first. */
        private val skip: Int = 0,
        /** Where the page is, so a refusal can be tied to a place rather than to a count. */
        private val at: () -> Int = { 0 },
        /** The place the refusals start at: every call made at or below it is refused. Above [Int.MAX_VALUE] none is. */
        @Volatile var from: Int = Int.MAX_VALUE,
    ) : LlmRunner {
        @Volatile var calls = 0
        private val item = Regex("(?m)^(\\d+): (?:\\(SFX\\) )?(.*)$")

        override suspend fun complete(prompt: ChatPrompt): String {
            if (prompt.user == WARM_UP) return "OK"
            val n = synchronized(this) { ++calls }
            if (at() >= from) throw EngineException(EngineFailure.RateLimited(EngineId.QWEN15_LOCAL, waitMs))
            if (n > skip && n - skip <= refusals) throw EngineException(EngineFailure.RateLimited(EngineId.QWEN15_LOCAL, waitMs))
            return item.findAll(prompt.user).joinToString("\n") { m -> "${m.groupValues[1]}: T:${m.groupValues[2]}" }
        }

        private companion object { const val WARM_UP = "OK" }
    }

    private class ScriptedPage(context: Context, private val pageHeight: Int) : WebView(context) {
        var requestedScrollY: Int = 0
            private set

        override fun scrollTo(x: Int, y: Int) {
            super.scrollTo(x, y)
            requestedScrollY = y
        }

        override fun evaluateJavascript(script: String, callback: ValueCallback<String>?) {
            val answer = if (script.contains("scrollHeight")) JSONObject.quote("{\"h\":$pageHeight}") else "null"
            callback?.onReceiveValue(answer)
        }

        override fun getScale(): Float = 1f
    }

    private companion object {
        const val VIEWPORT_W = 1080
        const val VIEWPORT_H = 1920
        /** A page of four stops: long enough to have a next stop, short enough to walk in a test. */
        const val PAGE_HEIGHT_PX = 4 * VIEWPORT_H
    }
}
