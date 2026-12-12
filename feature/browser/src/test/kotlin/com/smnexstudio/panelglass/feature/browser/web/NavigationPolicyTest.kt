package com.smnexstudio.panelglass.feature.browser.web

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.webkit.WebResourceRequest
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.prefs.NavigationAllowList
import com.smnexstudio.panelglass.feature.browser.block.BlockList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/**
 * The reader's navigation policy (CLAUDE.md › Rules: https only, pop-ups, blocked hosts): which page navigations,
 * new windows and sub-requests the WebView may make. Robolectric (JUnit 4 via vintage) for WebView and Uri.
 */
@RunWith(RobolectricTestRunner::class)
class NavigationPolicyTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val counts = mutableListOf<Int>()
    private val prompts = mutableListOf<Pair<String, String>>()
    private val listener = object : MangaWebViewClient.Listener {
        override fun onPageStarted(url: String) = Unit
        override fun onPageFinished(url: String, title: String?) = Unit
        override fun onBlockedCountChanged(count: Int) { counts += count }
        override fun onProgressUrl(url: String) = Unit
        override fun onNavigationNeedsPermission(url: String, host: String) { prompts += host to url }
    }
    private lateinit var client: MangaWebViewClient
    private lateinit var view: WebView

    @Before fun setUp() {
        client = MangaWebViewClient(app, "", listener)
        client.blockList = BlockList.parse("||ads.example.net^\n||popunder.example.org^\n||banner.comics.example.com^")
        view = WebView(app)
        client.onPageStarted(view, "https://read.comics.example.com/series/1", null)
        counts.clear()
    }

    private class Req(
        url: String, private val main: Boolean = true, private val gesture: Boolean = true,
        private val redirect: Boolean = false, private val headers: Map<String, String> = emptyMap(),
    ) : WebResourceRequest {
        private val uri = Uri.parse(url)
        override fun getUrl(): Uri = uri
        override fun isForMainFrame() = main
        override fun isRedirect() = redirect
        override fun hasGesture() = gesture
        override fun getMethod() = "GET"
        override fun getRequestHeaders() = headers
    }

    private fun navigate(r: Req) = client.shouldOverrideUrlLoading(view, r)
    private fun loaded(): String? = shadowOf(view).lastLoadedUrl

    // ---- schemes -------------------------------------------------------------------------------------------

    /** How ads jump out of the page: never followed, tap or not, and counted as blocked. */
    @Test fun nonWebSchemesNeverLoadOrLeaveTheApp() {
        for (url in listOf("javascript:alert(1)", "intent://scan/#Intent;scheme=zxing;end", "market://details?id=x",
            "file:///sdcard/a.html", "data:text/html,hi", "content://x/y", "customapp://open")) {
            assertTrue(url, navigate(Req(url)))
        }
        assertNull("no other app was opened", shadowOf(app).nextStartedActivity)
        assertEquals(7, client.blockedCount)
    }

    @Test fun onlyATappedMailPhoneOrSmsLinkOpensAnotherApp() {
        assertTrue(navigate(Req("mailto:someone@example.com", gesture = true)))
        val started = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, started.action)
        assertEquals("mailto", started.data!!.scheme)
        assertTrue(navigate(Req("tel:123", gesture = false)))
        assertNull("a scripted tel: link opens nothing", shadowOf(app).nextStartedActivity)
        assertEquals(1, client.blockedCount)
    }

    // ---- https only ----------------------------------------------------------------------------------------

    @Test fun anHttpLinkIsFollowedAsItsHttpsUpgrade() {
        assertTrue(navigate(Req("http://read.comics.example.com/series/2")))
        assertEquals("https://read.comics.example.com/series/2", loaded())
    }

    /** A server redirect down to http is left to fail (cleartext is off); upgrading it would loop. */
    @Test fun aRedirectDownToHttpIsNotUpgraded() {
        assertFalse(navigate(Req("http://read.comics.example.com/series/2", gesture = false, redirect = true)))
        assertNull(loaded())
    }

    @Test fun httpsSameSiteNavigationLoadsNormally() {
        assertFalse(navigate(Req("https://read.comics.example.com/series/1/ch2")))
        assertFalse("another subdomain of the same site", navigate(Req("https://img.comics.example.com/p", gesture = false)))
        assertEquals(0, client.blockedCount)
    }

    // ---- cross-site and blocked hosts ----------------------------------------------------------------------

    /**
     * A main-frame navigation is the reader going somewhere, not an ad: a script's own cross-site jump, a tapped link and
     * a server redirect all load, and none of them is counted as something that was blocked.
     */
    @Test fun onlyAScriptedCrossSiteJumpIsHeldATapAndARedirectLoad() {
        assertTrue("a script's own cross-site jump", navigate(Req("https://elsewhere.example.org/landing", gesture = false)))
        assertEquals("the block is reported to him", 1, client.blockedCount)
        assertFalse("a tapped link to another site", navigate(Req("https://elsewhere.example.org/landing", gesture = true)))
        assertFalse("a server redirect", navigate(Req("https://elsewhere.example.org/landing", gesture = false, redirect = true)))
    }

    /**
     * The return leg of a sign-in: the provider sends him back with a script of its own, which has no tap and is no server
     * redirect. It used to be refused as a pop-up, so the sign-in never finished and the strip claimed an ad was blocked.
     */
    @Test fun theReturnLegOfASignInIsRefusedByTheSameRule() {
        navigate(Req("https://accounts.example.org/o/oauth2/auth?client_id=reader", gesture = true))
        client.onPageStarted(view, "https://accounts.example.org/o/oauth2/auth?client_id=reader", null)
        counts.clear()
        assertTrue(navigate(Req("https://read.comics.example.com/callback?code=1", gesture = false)))
        assertEquals("the block is reported to him", 1, client.blockedCount)
    }

    /** A site that moved to a new domain sends him there by itself, with no tap of his own. */
    @Test fun aSiteThatMovedToANewDomainIsRefusedByTheSameRule() {
        assertTrue(navigate(Req("https://read-comics.example.net/series/1", gesture = false)))
        assertEquals("the block is reported to him", 1, client.blockedCount)
    }

    /**
     * A script's own cross-site jump is not refused in silence any more: the main frame is stopped and the screen is
     * told which host wants to move him, so it can ask. The block is still counted.
     */
    @Test fun aScriptedCrossSiteJumpAsksBeforeItLoads() {
        assertTrue("the jump is held until he answers", navigate(Req("https://elsewhere.example.org/landing", gesture = false)))
        assertEquals(listOf("elsewhere.example.org" to "https://elsewhere.example.org/landing"), prompts)
        assertEquals("the block is still reported", 1, client.blockedCount)
    }

    /** Allowing once is a yes for this URL, not for the host: the next jump from the same host asks again. */
    @Test fun allowingOnceDoesNotRememberTheHost() {
        navigate(Req("https://elsewhere.example.org/landing", gesture = false))
        assertTrue(navigate(Req("https://elsewhere.example.org/other", gesture = false)))
        assertEquals(2, prompts.size)
        assertEquals("elsewhere.example.org", prompts.last().first)
    }

    /** A host he allowed for good goes straight through: no bar, and nothing reported as an ad. */
    @Test fun anAllowedHostLoadsWithoutAsking() {
        client.allowedHosts.allow("elsewhere.example.org")
        assertFalse("an allowed host is not held", navigate(Req("https://elsewhere.example.org/landing", gesture = false)))
        assertTrue("nothing to ask: $prompts", prompts.isEmpty())
        assertEquals("an allowed navigation is not an ad", 0, client.blockedCount)
    }

    /**
     * The private window's list is its own and in memory only. A second private window starts from nothing, so the
     * host he allowed in the first one asks again: "always" cannot outlive the window it was given in.
     */
    @Test fun aSecondPrivateWindowForgetsTheAllowedHost() {
        val first = NavigationAllowList.none()
        first.allow("elsewhere.example.org")
        client.allowedHosts = first
        assertFalse(navigate(Req("https://elsewhere.example.org/landing", gesture = false)))
        client.allowedHosts = NavigationAllowList.none()
        assertTrue("a new window asks again", navigate(Req("https://elsewhere.example.org/landing", gesture = false)))
        assertEquals(1, prompts.size)
    }

    /**
     * A sub-frame never raises the bar, and is not held either: the policy returns before any of that for a request
     * that is not the main frame, so an ad iframe neither asks him nor counts as a blocked navigation.
     */
    @Test fun aSubFrameIsLeftAloneAndAsksNothing() {
        assertFalse(navigate(Req("https://elsewhere.example.org/landing", main = false, gesture = false)))
        assertTrue("a sub-frame asked him: $prompts", prompts.isEmpty())
        assertEquals(0, client.blockedCount)
    }

    /** "Click anywhere" handlers send the first tap to an ad network: a blocked host never gets the reader. */
    @Test fun aBlockedHostNeverGetsTheMainFrameEvenOnATap() {
        assertTrue(navigate(Req("https://ads.example.net/click", gesture = true)))
        assertEquals(1, client.blockedCount)
        client.adBlockEnabled = false
        assertFalse(navigate(Req("https://ads.example.net/click", gesture = true)))
    }

    /**
     * A single-page app changes chapter with pushState and no page load, so the history update is the only place the page
     * he is actually on can change. Left at the first load, "the same site" meant the site he had already left.
     */
    @Test fun aSinglePageAppChapterChangeMovesWhatCountsAsTheSameSite() {
        client.doUpdateVisitedHistory(view, "https://www.other.example.org/ch/5", false)
        assertTrue(
            "a window to the site he is actually reading",
            client.allowsNewWindow(Uri.parse("https://www.other.example.org/ch/6"), userGesture = true),
        )
        assertFalse(
            "a window back to the site he left",
            client.allowsNewWindow(Uri.parse("https://read.comics.example.com/ch/6"), userGesture = true),
        )
    }

    /** The same stale host let an ad host through: it was only cross-site against the page he had already left. */
    @Test fun aBlockedHostIsStillAnAdAfterASinglePageAppChapterChange() {
        client.doUpdateVisitedHistory(view, "https://www.other.example.org/ch/5", false)
        assertTrue(navigate(Req("https://banner.comics.example.com/x")))
        assertEquals(1, client.blockedCount)
    }

    @Test fun subFrameNavigationsAreLeftToTheWebView() {
        assertFalse(navigate(Req("https://elsewhere.example.org/frame", main = false, gesture = false)))
    }

    // ---- new windows ---------------------------------------------------------------------------------------

    @Test fun onlyATappedSameSiteHttpsWindowOpens() {
        assertTrue(client.allowsNewWindow(Uri.parse("https://read.comics.example.com/ch3"), userGesture = true))
        assertFalse("no tap", client.allowsNewWindow(Uri.parse("https://read.comics.example.com/ch3"), userGesture = false))
        assertFalse("cleartext", client.allowsNewWindow(Uri.parse("http://read.comics.example.com/ch3"), userGesture = true))
        assertFalse("another site", client.allowsNewWindow(Uri.parse("https://elsewhere.example.org/"), userGesture = true))
        assertFalse("a blocked host on the same site", client.allowsNewWindow(Uri.parse("https://banner.comics.example.com/x"), userGesture = true))
        assertFalse("a public suffix is no site", client.allowsNewWindow(Uri.parse("https://other.example.co.jp/"), userGesture = true))
        assertEquals(5, client.blockedCount)
    }

    // ---- sub-requests --------------------------------------------------------------------------------------

    @Test fun blockedSubRequestsGetAnEmptyBodyOfTheExpectedType() {
        val img = client.shouldInterceptRequest(view, Req("https://ads.example.net/b.gif", main = false, headers = mapOf("Accept" to "image/webp")))!!
        assertEquals("image/png", img.mimeType)
        assertEquals(0, img.data.readBytes().size)
        val js = client.shouldInterceptRequest(view, Req("https://popunder.example.org/p.js", main = false))!!
        assertEquals("application/javascript", js.mimeType)
        assertNull(client.shouldInterceptRequest(view, Req("https://img.comics.example.com/page1.jpg", main = false)))
        client.adBlockEnabled = false
        assertNull(client.shouldInterceptRequest(view, Req("https://ads.example.net/b.gif", main = false)))
        // The second block lands inside the count's window, so it reaches the screen on the window's own update.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(BLOCKED_UPDATE_WINDOW_MS * 4))
        assertEquals(listOf(1, 2), counts)
    }

    /**
     * A page with hundreds of ad requests must not push one screen update per request: the count is folded into a few
     * updates, and the last one is the real total, so what he reads is still how many requests were blocked.
     */
    @Test fun aPageFullOfAdRequestsDoesNotUpdateTheScreenOncePerRequest() {
        repeat(200) { client.shouldInterceptRequest(view, Req("https://ads.example.net/$it.gif", main = false)) }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(BLOCKED_UPDATE_WINDOW_MS * 8))
        assertEquals(200, client.blockedCount)
        assertEquals("the number on screen is the number that was blocked", 200, counts.last())
        assertTrue("200 blocked requests told the screen ${counts.size} times", counts.size <= 10)
    }

    @Test fun aNewPageResetsTheBlockedCount() {
        navigate(Req("javascript:void(0)"))
        assertEquals(1, client.blockedCount)
        client.onPageStarted(view, "https://read.comics.example.com/series/2", null)
        assertEquals(0, client.blockedCount)
        assertEquals(0, counts.last())
    }
}

/**
 * The blocked count on its way to the screen: a handful of updates per burst of blocked requests, and the real total at
 * the end, so what the reader reads is still how many requests were blocked.
 */
class BlockedCountThrottleTest {
    /** The main thread's queue, driven by hand so the timing is checked instead of waited for. */
    private class ManualTimer : CountTimer {
        private val queue = mutableListOf<Pair<Long, Runnable>>()

        override fun postDelayed(delayMs: Long, task: Runnable) { queue += delayMs to task }

        override fun cancel(task: Runnable) { queue.removeAll { it.second === task } }

        fun waiting(): Int = queue.size

        fun run() {
            val due = queue.toList()
            queue.clear()
            due.forEach { it.second.run() }
        }
    }

    private val shown = mutableListOf<Int>()
    private val timer = ManualTimer()
    private var now = 0L
    private val throttle = BlockedCountThrottle(
        deliver = { shown += it },
        timer = timer,
        windowMs = 250L,
        clock = { now },
    )

    @Test fun theFirstBlockOfAPageIsShownAtOnce() {
        throttle.report(1)
        assertEquals(listOf(1), shown)
        assertEquals("nothing left waiting", 0, timer.waiting())
    }

    @Test fun aBurstOfBlocksIsOneMoreUpdateAndTheRealTotal() {
        repeat(300) { throttle.report(it + 1) }
        assertEquals("one update for the whole burst", listOf(1), shown)
        assertEquals("one update waiting", 1, timer.waiting())
        now = 250L
        timer.run()
        assertEquals(listOf(1, 300), shown)
        assertEquals(0, timer.waiting())
    }

    @Test fun aNewPageStartsOverAndDropsWhatTheOldPageQueued() {
        throttle.report(1)
        throttle.report(2)
        throttle.showNow(0)
        now = 1_000L
        timer.run()
        assertEquals("the old page's queued count never lands on the new one", listOf(1, 0), shown)
        throttle.report(1)
        assertEquals("the new page's first block is shown at once again", listOf(1, 0, 1), shown)
    }

    @Test fun aCountThatWaitedOutTheWindowIsShownAtOnce() {
        throttle.report(1)
        now = 1_000L
        throttle.report(2)
        assertEquals(listOf(1, 2), shown)
        assertEquals(0, timer.waiting())
    }
}
