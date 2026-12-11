package com.smnexstudio.panelglass.feature.browser.web

import android.app.Application
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * The throwaway window a popup is caught in before it is judged.
 *
 * It is never attached to a window - that is the whole point of it - and a view that was never attached keeps `post`ed
 * work in a queue that only runs when it attaches. So the destroy every popup owes was posted to a queue that never ran:
 * each popup kept a WebView, the client that captured the reader, and the reader's patch bitmaps for the life of the
 * process. These hold both ways a popup ends, the way it must not end, and what the probe is allowed to do meanwhile.
 */
@RunWith(RobolectricTestRunner::class)
class NewWindowsTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private lateinit var client: MangaWebViewClient

    private val listener = object : MangaWebViewClient.Listener {
        override fun onPageStarted(url: String) = Unit
        override fun onPageFinished(url: String, title: String?) = Unit
        override fun onBlockedCountChanged(count: Int) = Unit
        override fun onProgressUrl(url: String) = Unit
    }

    @Before fun setUp() { client = MangaWebViewClient(app, "", listener) }

    /** What `onCreateWindow` was given, and what it filled the transport with. */
    private class Popup(val parent: WebView, val transport: WebView.WebViewTransport, val created: Boolean) {
        /** The throwaway window the transport was filled with, or null when none was made. */
        val probe: WebView? get() = transport.webView
    }

    private fun open(gesture: Boolean = true): Popup {
        val parent = WebView(app)
        val message: Message = Handler(Looper.getMainLooper()).obtainMessage()
        val transport = parent.WebViewTransport()
        message.obj = transport
        val created = NewWindows.onCreateWindow(parent, gesture, message, client)
        return Popup(parent, transport, created)
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test fun aPopupNobodyTappedIsDroppedBeforeAWindowIsMade() {
        val popup = open(gesture = false)
        assertFalse(popup.created)
        assertNull("a window was made for a popup no one tapped", popup.probe)
    }

    @Test fun theProbeCannotRunScriptsOrReachLocalFiles() {
        val probe = open().probe!!
        assertFalse("the probe would run the popup's own scripts", probe.settings.javaScriptEnabled)
        assertFalse("the probe could read the app's files", probe.settings.allowFileAccess)
        assertFalse("the probe could read a content:// uri", probe.settings.allowContentAccess)
    }

    @Test fun theProbeIsDestroyedOnceItsFirstPageHasBeenJudged() {
        val popup = open()
        val probe = popup.probe!!
        assertFalse("the probe was attached, which is not the case this broke on", probe.isAttachedToWindow)
        // The page the popup was opened for starts loading: the probe has done its job and must go.
        probe.webViewClient.onPageStarted(probe, "https://ads.example/pop", null)
        idle()
        assertTrue("the probe outlived its first page: the popup's WebView and the reader it captured leaked",
            shadowOf(probe).wasDestroyCalled())
    }

    @Test fun aProbeTheOpenerNeverNavigatesIsDestroyedWhenTheWaitIsOver() {
        val probe = open().probe!!
        assertFalse("destroyed before it was given its chance", shadowOf(probe).wasDestroyCalled())
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(11))
        assertTrue("a popup that never navigated held its WebView and the reader for good",
            shadowOf(probe).wasDestroyCalled())
    }

    @Test fun aLatePageAfterTheProbeIsGoneIsIgnored() {
        val probe = open().probe!!
        probe.webViewClient.onPageStarted(probe, "https://ads.example/first", null)
        idle()
        probe.webViewClient.onPageStarted(probe, "https://ads.example/second", null)
        idle()
        assertTrue(shadowOf(probe).wasDestroyCalled())
    }

    @Test fun aTappedSameSiteLinkOpensInTheReaderAndTheProbeGoesWithIt() {
        client.onPageStarted(WebView(app), "https://read.example/series/1", null)
        val popup = open()
        val probe = popup.probe!!
        probe.webViewClient.onPageStarted(probe, "https://read.example/series/2", null)
        idle()
        assertEquals("https://read.example/series/2", shadowOf(popup.parent).lastLoadedUrl)
        assertTrue(shadowOf(probe).wasDestroyCalled())
    }
}
