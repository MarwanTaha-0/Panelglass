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
        client.onPageFinished(page, "https://read.example/series/1/chapter-2")
        assertTrue(
            "the page was not asked for the overlay pass: ${shadowOf(page).lastEvaluatedJavascript}",
            shadowOf(page).lastEvaluatedJavascript.contains("__mt.start(true)"),
        )
    }

    @Test fun aSwitchThatIsOffLeavesThePagesOwnLayersAlone() {
        val page = view()
        client.hideAdBoxes = false
        client.onPageFinished(page, "https://read.example/series/1/chapter-2")
        assertTrue(
            "the switch being off still asked for the overlay pass: ${shadowOf(page).lastEvaluatedJavascript}",
            shadowOf(page).lastEvaluatedJavascript.contains("__mt.start(false)"),
        )
        assertFalse(shadowOf(page).lastEvaluatedJavascript.contains("__mt.start(true)"))
    }

    /**
     * The app's own built-in sheet, which hides ad iframes and overlay containers, is the boxes switch's too.
     *
     * It was injected on every page start whatever the switch said: the overlay pass was put behind the switch and this
     * was left in front of it, so turning the switch off still hid the page's layers and the switch only did half its
     * job.
     */
    @Test fun theBuiltInSheetFollowsTheSwitchToo() {
        val off = Recording(app)
        client.hideAdBoxes = false
        client.onPageStarted(off, "https://read.example/series/1/chapter-2", null)
        assertFalse(
            "the switch was off and the page's own layers were still hidden: ${off.scripts}",
            off.scripts.any { it.contains("__mt_css") },
        )

        val on = Recording(app)
        client.hideAdBoxes = true
        client.onPageStarted(on, "https://read.example/series/1/chapter-2", null)
        assertTrue(
            "the switch was on and the built-in sheet never reached the page: ${on.scripts}",
            on.scripts.any { it.contains("__mt_css") },
        )
    }

    /** Every script this page was handed, in order: the shadow keeps only the last one. */
    private class Recording(context: android.content.Context) : WebView(context) {
        val scripts = mutableListOf<String>()
        override fun evaluateJavascript(script: String, callback: android.webkit.ValueCallback<String>?) {
            scripts += script
            super.evaluateJavascript(script, callback)
        }
    }
}
