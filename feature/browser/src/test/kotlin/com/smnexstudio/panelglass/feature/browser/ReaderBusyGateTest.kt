package com.smnexstudio.panelglass.feature.browser

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The reader's own two facts reach the busy gate: is the page on screen, and has its text gone to the background.
 *
 * The gate takes them as arguments, so a test of the table alone would keep passing if the reader handed it the wrong
 * ones - the copy of the inputs, not the reader's answer. This asks the reader, on the real view model: a reader with no
 * page up waits and says nothing, a page that is up says the chapter is being read, and a page whose text went to the
 * background is the same wait whether or not it is on screen.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReaderBusyGateTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val main = StandardTestDispatcher()
    private lateinit var rig: ReaderRig

    @Before fun setUp() {
        Dispatchers.setMain(main)
        rig = ReaderRig(context)
    }

    @After fun tearDown() {
        rig.close()
        main.scheduler.runCurrent()
        Dispatchers.resetMain()
    }

    @Test
    fun theReadersOwnScreenAndPageAreWhatTheGateIsGiven() {
        val vm = rig.vm()

        // No page in front of him: prepare-ahead still waits, and the bar claims no scan of a screen he has left.
        val noPage = vm.busyGateNow(scanRunning = true)
        assertTrue("a scan with no page up stopped being a wait", noPage.waits)
        assertNull("the bar claimed a scan of a page off screen", noPage.why)

        // The page is up: the same wait, and now the line is true.
        vm.startScreen { null }
        val onPage = vm.busyGateNow(scanRunning = true)
        assertTrue(onPage.waits)
        assertEquals(PrefetchWhy.SCANNING, onPage.why)

        // The page's own translation went to the background: that is the other half of the same wait, and on screen it
        // is still said.
        vm.pageText.onHidden()
        val hidden = vm.busyGateNow(scanRunning = false)
        assertTrue("a page whose text is hidden stopped being a wait", hidden.waits)
        assertEquals(PrefetchWhy.SCANNING, hidden.why)

        // And with the page gone, the wait holds while the line goes quiet.
        vm.stopScreen()
        val left = vm.busyGateNow(scanRunning = false)
        assertTrue("a hidden page off screen stopped being a wait", left.waits)
        assertNull("the bar claimed a reading of a page he had left", left.why)
    }
}
