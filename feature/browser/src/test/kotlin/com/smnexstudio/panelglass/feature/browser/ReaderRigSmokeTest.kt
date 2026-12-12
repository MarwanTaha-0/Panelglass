package com.smnexstudio.panelglass.feature.browser

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The rig builds the reader, and its state answers what a test does to it: the smallest proof that a test can be
 * written on top. Nothing here is about the reader's behaviour beyond that.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReaderRigSmokeTest {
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
    fun theReaderIsConstructedAndItsStateAnswersAnAction() {
        val vm = rig.vm()

        // Constructed: the reader starts at its defaults, with no page and nothing claiming the on-device model.
        assertEquals("no page has been opened yet", "", vm.ui.value.url)
        assertEquals(100, vm.ui.value.progress)
        assertFalse(rig.localModelUse.reader.value)

        // Driven: one page-load progress report, which only the reader's own state can answer.
        vm.onProgress(37)
        assertEquals(37, vm.ui.value.progress)

        // And it holds the report to 0..100 instead of passing it through.
        vm.onProgress(140)
        assertEquals(100, vm.ui.value.progress)
        vm.onProgress(-5)
        assertEquals(0, vm.ui.value.progress)
    }
}
