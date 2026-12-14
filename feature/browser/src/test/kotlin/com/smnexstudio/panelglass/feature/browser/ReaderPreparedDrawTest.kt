package com.smnexstudio.panelglass.feature.browser

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Patch
import com.smnexstudio.panelglass.core.model.TranslateConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.atomic.AtomicInteger

/**
 * A prepared page the reader draws nothing on is not a page the reader translated.
 *
 * prepare-ahead keeps the patches a page produced, and the viewport draws them instead of paying for the same page
 * again. Those patches are encoded images: one that cannot be decoded draws nothing at all. The capture that drew
 * nothing must therefore not come back as a translation the reader can report as finished, which is the status disc's
 * tick over art that is still in the source language.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReaderPreparedDrawTest {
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
    fun aPreparedPageThatDrawsNothingIsNotReportedAsTranslated() {
        val vm = rig.vm()
        // The page he is on, as the reader holds it once a page has attached: the config every viewport translation
        // runs with. This test never opens a WebView, so it gives the reader that state directly.
        val page = "https://comics.example/series/1"
        openPage(vm, page)

        // The page on screen was prepared ahead, and the only patch the queue kept for it is bytes no decoder can turn
        // into pixels: the screen has nothing to draw from it.
        preparePage(vm, PAGE_KEY, listOf(Patch(10f, 10f, 50f, 20f, byteArrayOf(0, 0, 0))))

        rig.detector.text = "" // The fallback reads this viewport but cannot draw a replacement.
        val captures = AtomicInteger()
        val bitmap = Bitmap.createBitmap(400, 800, Bitmap.Config.ARGB_8888)
        vm.startScreen {
            captures.incrementAndGet()
            ViewportCapture(
                bitmap = bitmap, scrollX = 0, scrollY = 0, scale = 1f,
                images = listOf(IntRect(0, 0, 400, 800)),
                imageKeys = listOf(PAGE_KEY),
            )
        }
        await("the viewport translation to finish") { captures.get() > 0 && !vm.screen.value.working }

        // The status disc's tick is exactly this state: nothing working and nothing failed. It may not be shown over a
        // page nothing was drawn on, which is a page left in the source language.
        val shown = vm.screen.value
        assertEquals("the fallback really ran", 1, rig.detector.calls)
        assertEquals("the fallback did not draw a replacement", 0, shown.patches.size)
        assertEquals(
            "the reader lost the corrupt prepared patch error after reading the empty fallback",
            EngineFailure.Malformed(EngineId.QWEN15_LOCAL),
            shown.failure,
        )
        assertNotNull("the reader would show a clean tick", shown.error)
    }

    /**
     * A prepared page with nothing to letter is prepared, and costs nothing again.
     *
     * PreparedPages keeps an empty list on purpose for a page translated whole with no bubbles - a splash page, an
     * action page - and an empty list is still an answer. Reading it as "not prepared" sent the page back through the
     * whole pipeline every time he scrolled onto it: a detection pass, an OCR pass and a cache write for a page that
     * had already been dealt with. The detection count is what says so, because that is the first thing the pipeline
     * would do again.
     */
    @Test
    fun aPreparedPageWithNothingToLetterIsNotReadAgain() {
        val vm = rig.vm()
        openPage(vm, "https://comics.example/series/2")
        preparePage(vm, PAGE_KEY, emptyList())

        val captures = AtomicInteger()
        val bitmap = Bitmap.createBitmap(400, 800, Bitmap.Config.ARGB_8888)
        vm.startScreen {
            captures.incrementAndGet()
            ViewportCapture(
                bitmap = bitmap, scrollX = 0, scrollY = 0, scale = 1f,
                images = listOf(IntRect(0, 0, 400, 800)),
                imageKeys = listOf(PAGE_KEY),
            )
        }
        await("the viewport translation to finish") { captures.get() > 0 && !vm.screen.value.working }

        assertEquals(
            "the prepared page was read again: ${rig.detector.calls} detection(s) for a page already translated",
            0, rig.detector.calls,
        )
    }

    @Test
    fun aPartialPreparedEntryDoesNotSkipVisibleDetection() {
        val vm = rig.vm()
        openPage(vm, "https://comics.example/series/3")
        preparePage(vm, PAGE_KEY, emptyList(), complete = false)
        var captured = false
        vm.startScreen {
            captured = true
            ViewportCapture(
                bitmap = Bitmap.createBitmap(400, 800, Bitmap.Config.ARGB_8888),
                scrollX = 0, scrollY = 0, scale = 1f,
                images = listOf(IntRect(0, 0, 400, 800)), imageKeys = listOf(PAGE_KEY),
            )
        }
        await("visible detection to finish") { captured && !vm.screen.value.working }
        assertEquals("only complete entries may skip the visible read", 1, rig.detector.calls)
    }

    /** The page [url] open in the reader, with the config its translations run with, as a page load leaves it. */
    @Suppress("UNCHECKED_CAST")
    private fun openPage(vm: ReaderViewModel, url: String) {
        val field = ReaderViewModel::class.java.getDeclaredField("_ui")
        field.isAccessible = true
        val state = field.get(vm) as MutableStateFlow<ReaderUiState>
        state.update { it.copy(url = url, config = TranslateConfig(Lang.JA, Lang.EN, EngineId.QWEN15_LOCAL)) }
    }

    /**
     * The page [key] prepared ahead, with the patches the queue kept for it.
     *
     * The reader keeps those in a private field that only prepare-ahead writes, and this test needs the one thing that
     * path cannot produce on its own: a prepared page whose patches decode to nothing.
     */
    @Suppress("UNCHECKED_CAST")
    private fun preparePage(vm: ReaderViewModel, key: String, patches: List<Patch>, complete: Boolean = true) {
        val field = ReaderViewModel::class.java.getDeclaredField("preparedPatches")
        field.isAccessible = true
        (field.get(vm) as PreparedPages).put(key, patches)
        if (complete) {
            val completeKeys = ReaderViewModel::class.java.getDeclaredField("preparedPages")
            completeKeys.isAccessible = true
            (completeKeys.get(vm) as MutableSet<String>).add(key)
        }
    }

    /** Waits for [condition], running what the test dispatcher has queued, and fails the test rather than hanging. */
    private fun await(what: String, timeoutMs: Long = 30_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            main.scheduler.runCurrent()
            if (condition()) return
            Thread.sleep(10)
        }
        fail("timed out after ${timeoutMs}ms waiting for $what")
    }

    private companion object {
        /** The key the page gives its image, which is also the identity prepare-ahead files the page under. */
        const val PAGE_KEY = "https://comics.example/pages/1.jpg"
    }
}
