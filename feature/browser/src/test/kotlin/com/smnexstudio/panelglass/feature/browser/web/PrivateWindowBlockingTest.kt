package com.smnexstudio.panelglass.feature.browser.web

import android.app.Application
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.feature.browser.block.BlockList
import com.smnexstudio.panelglass.feature.browser.block.CosmeticRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * The private window blocks ads exactly as an ordinary one does.
 *
 * The private window builds its WebView with storage, the database and the HTTP cache turned off (ReaderScreen), and
 * asks the same [MangaWebViewClient] for every request. "The client is shared" is an assumption, not a test: the
 * interceptor is the one seam where a per-window setting could quietly change what a page is allowed to load, so this
 * fails if a blocked host ever gets through in a private window.
 */
@RunWith(RobolectricTestRunner::class)
class PrivateWindowBlockingTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private lateinit var view: WebView
    private lateinit var client: MangaWebViewClient

    private val listener = object : MangaWebViewClient.Listener {
        override fun onPageStarted(url: String) = Unit
        override fun onPageFinished(url: String, title: String?) = Unit
        override fun onBlockedCountChanged(count: Int) = Unit
        override fun onProgressUrl(url: String) = Unit
    }

    private class Req(url: String) : WebResourceRequest {
        private val uri = Uri.parse(url)
        override fun getUrl(): Uri = uri
        override fun isForMainFrame() = false
        override fun isRedirect() = false
        override fun hasGesture() = false
        override fun getMethod() = "GET"
        override fun getRequestHeaders(): Map<String, String> = emptyMap()
    }

    /** The private window's WebView, built the way ReaderScreen builds it: nothing the page writes survives. */
    private fun privateWindow(): WebView = WebView(app).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = false
        settings.databaseEnabled = false
        settings.cacheMode = WebSettings.LOAD_NO_CACHE
    }

    @Before fun setUp() {
        view = privateWindow()
        client = MangaWebViewClient(app, "", listener).apply {
            blockList = BlockList.parse("||ads.example.net^\n||popunder.example.org^")
            adBlockEnabled = true
            cosmeticRules = CosmeticRules.parse("##.ad-box\n##.promo")
        }
        client.onPageStarted(view, "https://read.example/series/1", null)
    }

    @Test fun thisIsThePrivateWindowAndNotAnOrdinaryOne() {
        assertFalse(view.settings.domStorageEnabled)
        assertFalse(view.settings.databaseEnabled)
        assertEquals(WebSettings.LOAD_NO_CACHE, view.settings.cacheMode)
    }

    @Test fun aBlockedHostIsBlockedInThePrivateWindow() {
        assertNotNull("an ad request is answered with an empty body", client.shouldInterceptRequest(view, Req("https://ads.example.net/banner.js")))
        assertNotNull(client.shouldInterceptRequest(view, Req("https://cdn.popunder.example.org/pop.js")))
        assertNull("the page itself still loads", client.shouldInterceptRequest(view, Req("https://read.example/series/1/chapter-2")))
        assertEquals(2, client.blockedCount)
    }

    @Test fun theAdBoxesAPageDrawsAreHiddenInThePrivateWindowToo() {
        assertTrue(
            "the sheet the lists name never reached the private window's page",
            shadowOf(view).lastEvaluatedJavascript.contains("ad-box"),
        )
    }

    @Test fun theSwitchThatHidesBoxesIsItsOwnAndOffMeansNothingIsInjected() {
        val plain = privateWindow()
        client.hideAdBoxes = false
        client.onPageStarted(plain, "https://read.example/series/1", null)
        assertFalse(shadowOf(plain).lastEvaluatedJavascript.contains("ad-box"))
        assertNotNull("turning the boxes off never turns request blocking off", client.shouldInterceptRequest(plain, Req("https://ads.example.net/x.js")))
    }
}
