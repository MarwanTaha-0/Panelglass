package com.smnexstudio.panelglass.feature.browser.web

import android.app.Application
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * The "hide the boxes a page draws" switch decides the app's own overlay pass too.
 *
 * It used to decide only the cosmetic CSS the block lists carry, while `__mt.start()` ran the overlay pass on every
 * page whatever the switch said. So a reader who turned the switch off because a site broke kept having its layers
 * hidden, and the only way to stop it was to turn ad blocking off altogether - losing the blocking he wanted. The pass
 * is the switch's now, and this holds both sides of it: on asks for it, off does not.
 */
@RunWith(RobolectricTestRunner::class)
class OverlayPassTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private lateinit var client: MangaWebViewClient

    private val listener = object : MangaWebViewClient.Listener {
        override fun onPageStarted(url: String) = Unit
        override fun onPageFinished(url: String, title: String?) = Unit
        override fun onBlockedCountChanged(count: Int) = Unit
        override fun onProgressUrl(url: String) = Unit
    }

    private fun view() = WebView(app).apply { settings.javaScriptEnabled = true }

    @Before fun setUp() {
        client = MangaWebViewClient(app, "", listener)
    }

    @Test fun theOverlayPassRunsWhenTheSwitchIsOn() {
        val page = view()
        client.hideAdBoxes = true
        client.onPageFinished(page, "https://read.example/series/1/chapter-2", null)
        assertTrue(
            "the page was not asked for the overlay pass: ${shadowOf(page).lastEvaluatedJavascript}",
            shadowOf(page).lastEvaluatedJavascript.contains("__mt.start(true)"),
        )
    }

    @Test fun aSwitchThatIsOffLeavesThePagesOwnLayersAlone() {
        val page = view()
        client.hideAdBoxes = false
        client.onPageFinished(page, "https://read.example/series/1/chapter-2", null)
        assertTrue(
            "the switch being off still asked for the overlay pass: ${shadowOf(page).lastEvaluatedJavascript}",
            shadowOf(page).lastEvaluatedJavascript.contains("__mt.start(false)"),
        )
        assertFalse(shadowOf(page).lastEvaluatedJavascript.contains("__mt.start(true)"))
    }
}
