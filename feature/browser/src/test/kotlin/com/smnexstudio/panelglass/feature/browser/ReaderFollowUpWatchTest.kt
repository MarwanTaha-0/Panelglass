package com.smnexstudio.panelglass.feature.browser

import android.content.Context
import android.graphics.Bitmap
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.IntRect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.atomic.AtomicInteger

/**
 * The watch a capture starts over images that are still downloading, and what it does once the reader is off screen.
 *
 * A capture taken while the page was still fetching its images is followed by a watch that asks the page for its
 * pending count: every second for the first fifteen, then every four, until ninety seconds are up (the reader's
 * LOAD_POLL_MS, LOAD_POLL_CLOSE_MS, LOAD_POLL_LATE_MS and LOAD_FOLLOW_UP_MS). With the app in the background there is
 * nobody to show the follow-up capture to, and every round is still a script evaluation in the WebView and a wake-up
 * for the phone - the reason "Translate page" stops its own poll when the reader leaves the screen
 * ([PageTextTranslation.onHidden]).
 *
 * The reader is told the screen is gone the one way it is told today: ON_STOP, which the reader's own lifecycle
 * observer hands to the view model as [PageTextTranslation.onHidden] (ReaderScreen.kt:263). The watch belongs behind
 * that same signal.
 *
 * Counted, not timed by a real clock: the page is counted as it is asked and the cadence is the test dispatcher's, so
 * the assertion is about how many times the watch asked, not how long anything took. The first half is its own
 * control - the count has to follow the dispatcher's clock before "it stopped counting" means anything.
 *
 * The rig ([ReaderRig]) builds the reader, its scripted on-device model and its scripted detector; native graphics
 * because the renderer draws real text.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReaderFollowUpWatchTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val main = UnconfinedTestDispatcher()
    private lateinit var rig: ReaderRig
    private lateinit var vm: ReaderViewModel

    /** How many times the watch asked the page for its pending count. */
    private val asks = AtomicInteger()

    @Before
    fun setUp() {
        Dispatchers.setMain(main)
        rig = ReaderRig(context)
        // The engine the rig can answer (its on-device model is scripted), and no prepare-ahead: this test is about one
        // watch, and the queue below the screen would fetch pages of its own.
        runBlocking {
            rig.settings.setReaderEngine(EngineId.QWEN15_LOCAL)
            rig.settings.setReaderPrefetch(0)
        }
        vm = rig.vm()
    }

    @After
    fun tearDown() {
        // The order LibraryViewModelTest uses: the view model's scope ends before the database closes, and a
        // continuation already queued on the test dispatcher runs before Main is swapped back.
        rig.close()
        main.scheduler.runCurrent()
        main.scheduler.advanceUntilIdle()
        Dispatchers.resetMain()
    }

    @Test
    fun theFollowUpWatchStopsAskingThePageWhenTheScreenGoesAway() {
        // The reader attached to a page, which is what builds its page client and resolves the engine and languages it
        // translates with. The page start is reported here because a JVM test has no WebView that would report it.
        // The attach is wrapped because androidx.webkit's document-start check wants a WebView provider this JVM does
        // not have; everything the page start below needs is built before that check.
        val web = WebView(context)
        runCatching { vm.attach(web, PAGE) }
        vm.onPageStarted(PAGE)
        awaitConfig()

        // One on-screen image that never finishes downloading: every ask says one is still pending, and nothing has
        // been drawn over it, so the capture is worth following up.
        val capture: suspend () -> ViewportCapture = {
            ViewportCapture(
                bitmap = Bitmap.createBitmap(800, 1200, Bitmap.Config.ARGB_8888),
                scrollX = 0,
                scrollY = 0,
                scale = 1f,
                images = listOf(IntRect(0, 0, 800, 1200)),
                imageKeys = listOf(SLOW_IMAGE),
                pending = 1,
                pendingNow = { asks.incrementAndGet(); 1 },
                unpatched = 1,
            )
        }
        vm.startScreen(capture)

        // The capture runs the pipeline off the test dispatcher: wait for the watch it starts to ask once.
        assertTrue(
            "the follow-up watch never asked the page whether its images had finished, so there was nothing to stop" +
                " (the capture ended with ${vm.screen.value.error ?: "no error"})",
            awaitAsks(1),
        )

        // The control: the count follows the clock this test moves. Without it, "the count did not move" would say
        // nothing about the watch.
        val beforeVisible = asks.get()
        main.scheduler.advanceTimeBy(10_000)
        val onScreen = asks.get() - beforeVisible
        assertTrue(
            "the watch asked the page $onScreen time(s) over ten seconds on screen, so its cadence is not the test" +
                " dispatcher's clock and the count below would prove nothing",
            onScreen >= 2,
        )

        // The app goes to the background: ON_STOP, which the reader hands to the view model.
        val before = asks.get()
        vm.pageText.onHidden()

        // Well past the close-poll window: a watch that kept going would have asked about thirty times.
        main.scheduler.advanceTimeBy(30_000)

        assertEquals(
            "the follow-up watch kept asking the page for its pending images with the screen gone:" +
                " $before ask(s) up to the hide, ${asks.get()} after it",
            before,
            asks.get(),
        )
    }

    /** Waits for the reader's own resolution of the engine and languages; the page start asks for it too. */
    private fun awaitConfig() {
        val end = System.currentTimeMillis() + CONFIG_WAIT_MS
        while (vm.ui.value.config == null && System.currentTimeMillis() < end) Thread.sleep(5)
        assertNotNull("the reader never resolved the engine and languages it translates with", vm.ui.value.config)
        assertEquals(
            "the reader did not resolve the on-device engine this test drives",
            EngineId.QWEN15_LOCAL,
            vm.ui.value.config?.engineId,
        )
    }

    /** Moves the test dispatcher's clock until the watch has asked [target] times, or the capture failed. */
    private fun awaitAsks(target: Int, limitMs: Long = ASK_WAIT_MS): Boolean {
        val end = System.currentTimeMillis() + limitMs
        while (asks.get() < target && System.currentTimeMillis() < end) {
            if (vm.screen.value.failure != null) return false
            main.scheduler.advanceTimeBy(1_000)
            Thread.sleep(5)
        }
        return asks.get() >= target
    }

    private companion object {
        const val PAGE = "https://comics.example/series/1"
        const val SLOW_IMAGE = "https://cdn.example/slow-page.jpg"
        const val CONFIG_WAIT_MS = 10_000L

        /** A machine busy running every module's tests: the pipeline is real work on other threads. */
        const val ASK_WAIT_MS = 45_000L
    }
}
