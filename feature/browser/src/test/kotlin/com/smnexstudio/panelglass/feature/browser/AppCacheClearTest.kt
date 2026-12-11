package com.smnexstudio.panelglass.feature.browser

import android.app.Application
import android.content.Context
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The WebView a close builds only to empty the cache, and whether it is destroyed afterwards.
 *
 * A close with no window left (a parked session closed from the Sites window, a kill settled at the next start) has no
 * instance to ask, so one is built for the call. Built and dropped is not the same as built and destroyed: the view keeps
 * its native side until the collector runs, and on a phone with one reader that is a WebView's worth of memory held for
 * a call that already finished.
 */
@RunWith(RobolectricTestRunner::class)
class AppCacheClearTest {
    private val context: Application = ApplicationProvider.getApplicationContext()

    /** The real factory, put back after each test so a failure here cannot change another test's WebView. */
    private val originalFactory = newWebView

    private class RecordingWebView(context: Context) : WebView(context) {
        var destroyed: Boolean = false
            private set

        override fun destroy() {
            destroyed = true
            super.destroy()
        }
    }

    @After
    fun restoreTheFactory() {
        newWebView = originalFactory
    }

    @Test
    fun theThrowawayWebViewIsDestroyedOnceTheCacheIsCleared() {
        var built: RecordingWebView? = null
        newWebView = { c -> RecordingWebView(c).also { built = it } }
        clearCacheWithAThrowawayWebView(context)
        assertTrue("no WebView was built for the cache clear", built != null)
        assertTrue("the throwaway WebView was left alive after the clear", built?.destroyed == true)
    }
}
