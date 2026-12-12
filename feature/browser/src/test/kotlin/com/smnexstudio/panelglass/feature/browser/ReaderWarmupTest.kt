package com.smnexstudio.panelglass.feature.browser

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@LooperMode(LooperMode.Mode.PAUSED)
class ReaderWarmupTest {
    @Test fun theStartupSpareTransfersWithoutAReplacementAtIdle() {
        val controller = Robolectric.buildActivity(Activity::class.java).create()
        val activity = controller.get()
        val warmup = ReaderWarmup(
            activity.applicationContext,
            { error("translation graph is outside this test") },
            { error("sites are outside this test") },
            { error("history is outside this test") },
            { error("block lists are outside this test") },
        )
        var active: WebView? = null
        try {
            warmup.schedule(activity)
            nextIdle()
            val prewarmed = spare(warmup)
            assertNotNull("startup must create a spare before the reader opens", prewarmed)

            active = warmup.obtain(activity)
            assertSame("the reader must take the startup view", prewarmed, active)
            nextIdle()
            assertNull("the idle queue must not build a second WebView beside the active reader", spare(warmup))

            active.destroy()
            active = null
            val second = warmup.obtain(activity)
            try {
                assertNotSame("the next open gets a new WebView, not the previous reader's view", prewarmed, second)
            } finally {
                second.destroy()
            }
        } finally {
            active?.destroy()
            warmup.release(activity)
            controller.destroy()
        }
    }

    /** Let the real production idle handlers run, and prove the queue got to idle. */
    private fun nextIdle() {
        var reachedIdle = false
        val main = Looper.getMainLooper()
        main.queue.addIdleHandler { reachedIdle = true; false }
        Handler(main).post { }
        shadowOf(main).idle()
        assertTrue("fixture did not reach main queue idle", reachedIdle)
    }

    private fun spare(warmup: ReaderWarmup): WebView? = ReaderWarmup::class.java.getDeclaredField("spare").let {
        it.isAccessible = true
        it.get(warmup) as WebView?
    }
}
