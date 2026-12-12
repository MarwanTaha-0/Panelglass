package com.smnexstudio.panelglass.feature.browser

import android.app.Activity
import android.app.Application
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import java.time.Duration
import javax.inject.Provider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * How long the reader's spare WebView is allowed to exist.
 *
 * The warm-up makes a spare on the first idle frame after launch so the site tap does not pay Chromium's start-up. A
 * WebView is a Chromium renderer process of its own - tens of megabytes resident - and the spare was held until the
 * activity was destroyed: made on every launch, for a reader he may never open. `obtain()` then armed another one on
 * the idle after the take, so while he read there were two alive, and a third with the hidden window on.
 *
 * Marwan's rule, which outranks the speed the spare buys: nothing is kept for ever without a ceiling or a way to clear
 * it. These hold the ceiling in time, the ceiling in use, and the device's own signal.
 */
@RunWith(RobolectricTestRunner::class)
class ReaderWarmupTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private lateinit var activity: Activity
    private lateinit var warmup: ReaderWarmup

    @Before fun setUp() {
        activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        warmup = ReaderWarmup(app, unused(), unused(), unused(), unused())
    }

    /** The graph behind the reader is warmed on its own thread and is not what these tests are about. */
    private fun <T> unused(): Provider<T> = Provider { error("the graph warm-up is not under test") }

    /** The spare as it stands. Read the field rather than a test-only accessor: the spare must not exist for tests. */
    private fun spare(): WebView? {
        val field = ReaderWarmup::class.java.getDeclaredField("spare")
        field.isAccessible = true
        return field.get(warmup) as WebView?
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /**
     * The launch as the activity runs it: the warm-up is scheduled from a message, and the spare is made on the idle
     * frame after it. Idling an empty queue dispatches nothing and runs no idle handler, so the schedule has to be
     * posted the way `window.decorView.post` posts it.
     */
    private fun afterTheFirstFrame() {
        Handler(Looper.getMainLooper()).post { warmup.schedule(activity) }
        idle()
    }

    /** One more turn of the main thread, the way the app keeps drawing after the reader opens. */
    private fun anotherFrame() {
        Handler(Looper.getMainLooper()).post { }
        idle()
    }

    @Test fun aSpareNobodyTakesIsReleasedInsteadOfHeldForTheActivitysLife() {
        afterTheFirstFrame()
        val spare = spare()
        assertNotNull("the warm-up made no spare at all, so this test would prove nothing", spare)
        assertFalse("the spare was released before the reader could have taken it", shadowOf(spare!!).wasDestroyCalled())

        // He opened the app and never tapped a site: long past any ceiling a spare could sensibly have.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(5))

        assertTrue(
            "a spare nobody took was still alive five minutes after launch: a Chromium renderer process held for a " +
                "reader he never opened",
            shadowOf(spare).wasDestroyCalled(),
        )
        assertNull("the released spare is still the one obtain() would hand out", spare())
    }

    @Test fun theReaderTakesTheOneSpareAndNoSecondOneIsMade() {
        afterTheFirstFrame()
        val spare = spare()
        assertNotNull("the warm-up made no spare at all, so this test would prove nothing", spare)

        val given = warmup.obtain(activity)
        assertSame("the reader was not handed the spare that was warmed for it", spare, given)

        // The old code armed a second spare on the idle right after the take: two renderer processes for one reader.
        anotherFrame()

        assertNull(
            "a second WebView was made the moment the reader took the first: two renderer processes for one reader, " +
                "and a third once the hidden window has its own",
            spare(),
        )
    }
}
