package com.smnexstudio.panelglass.feature.browser.web

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.smnexstudio.panelglass.core.data.prefs.NavigationAllowList
import com.smnexstudio.panelglass.core.model.WebUrl
import com.smnexstudio.panelglass.feature.browser.block.BlockList
import com.smnexstudio.panelglass.feature.browser.block.CosmeticRules
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicInteger

/**
 * Owns request interception for ad/popup blocking and the navigation policy. Everything in
 * [shouldInterceptRequest] runs on a background thread for every subresource, so it reads only
 * the `@Volatile` fields set at page load and never touches Room, DataStore or the block-list repo.
 */
class MangaWebViewClient(
    private val context: Context,
    private val bridgeScript: String,
    private val listener: Listener,
) : WebViewClient() {

    interface Listener {
        fun onPageStarted(url: String)
        fun onPageFinished(url: String, title: String?)
        fun onBlockedCountChanged(count: Int)
        fun onProgressUrl(url: String)
        /**
         * The page tried to send him somewhere else by itself, with no tap: the screen asks first, and the host is what
         * it names. Never called for a sub-frame, for `window.open`, or for a host he already allowed.
         */
        fun onNavigationNeedsPermission(url: String, host: String) {}
        /** The page zoom changed (`WebView.scale` units). */
        fun onScaleChanged(scale: Float) {}
    }

    @Volatile var adBlockEnabled: Boolean = true
    @Volatile var blockList: BlockList = BlockList.EMPTY
    /** The boxes a page draws itself, hidden by a stylesheet: its own switch, apart from request blocking. */
    @Volatile var hideAdBoxes: Boolean = true
    @Volatile var cosmeticRules: CosmeticRules = CosmeticRules.EMPTY
    @Volatile private var pageHost: String = ""

    /** The hosts he has allowed to move the page by themselves: on disk for an ordinary window, in memory for a private one. */
    @Volatile var allowedHosts: NavigationAllowList = NavigationAllowList.none()

    private val blocked = AtomicInteger(0)
    // Unused in the app: the screen is fed the throttled count. A test reads this one.
    val blockedCount: Int get() = blocked.get()

    private val mainThread = Handler(Looper.getMainLooper())

    /**
     * The count the screen hears about: at most one update per [BLOCKED_UPDATE_WINDOW_MS] while requests keep coming,
     * and never short of the real total.
     */
    private val blockedUpdates = BlockedCountThrottle(
        deliver = listener::onBlockedCountChanged,
        timer = object : CountTimer {
            override fun postDelayed(delayMs: Long, task: Runnable) { mainThread.postDelayed(task, delayMs) }
            override fun cancel(task: Runnable) { mainThread.removeCallbacks(task) }
        },
    )

    // ---- navigation policy ---------------------------------------------------------------

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val url = request.url
        val scheme = url.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") {
            // Other apps only for a tap on a mail/phone/SMS link. Everything else (market://, custom app schemes,
            // intent://) is how ads jump out of the page into the Play Store or an installed app.
            if (request.hasGesture() && scheme in EXTERNAL_SCHEMES) {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            } else countBlocked()
            return true
        }
        if (!request.isForMainFrame) return false
        val crossSite = !sameSite(url.host, pageHost)
        // A known ad host never gets the whole reader, tap or not: pages hang "click anywhere" handlers on the art
        // that send the first tap to an ad network.
        if (crossSite && adBlockEnabled && blockList.blocks(url)) { countBlocked(); return true }
        // Script-driven cross-site navigation without a tap is how a popup or redirect ad moves the reader. It is not
        // refused in silence: the main frame asks him, naming the host, and a host he has allowed goes straight through
        // from then on. A sub-frame never asks, because a bar per ad iframe would be noise he cannot act on.
        if (crossSite && !request.hasGesture() && !request.isRedirect) {
            val host = Uri.parse(url.toString()).host.orEmpty()
            if (allowedHosts.allows(host)) return false
            countBlocked()
            listener.onNavigationNeedsPermission(url.toString(), host)
            return true
        }
        // https only: an http link is followed as its https upgrade (cleartext is off app-wide, so it would only fail).
        // A server redirect down to http is left to fail: upgrading it would loop against that redirect.
        if (scheme == "http" && !request.isRedirect) { WebUrl.https(url.toString())?.let { view.loadUrl(it) }; return true }
        return false
    }

    /**
     * What to do with a page's request for a new window (`window.open`, `target=_blank`), once its URL is known:
     * true to open it in the reader. Only a tapped link to the same site is kept; everything else is a pop-up or a
     * popunder, and is dropped.
     */
    fun allowsNewWindow(url: Uri, userGesture: Boolean): Boolean {
        val scheme = url.scheme?.lowercase()
        val ok = userGesture && scheme == "https" && sameSite(url.host, pageHost) &&
            !(adBlockEnabled && blockList.blocks(url))
        if (!ok) countBlocked()
        return ok
    }

    private fun countBlocked() = blockedUpdates.report(blocked.incrementAndGet())

    /** Same registrable domain (`a.example.co.jp` and `b.example.co.jp`, not `a.co.jp` and `b.co.jp`). */
    private fun sameSite(a: String?, b: String?): Boolean {
        if (a.isNullOrEmpty() || b.isNullOrEmpty()) return false
        return siteOf(a) == siteOf(b)
    }

    // ---- interception -------------------------------------------------------------------

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        val url = request.url
        if (adBlockEnabled && blockList.blocks(url)) {
            countBlocked()
            return empty(request)
        }
        return null
    }

    /** An empty body whose MIME type matches what the caller expected, so nothing errors loudly. */
    private fun empty(request: WebResourceRequest): WebResourceResponse {
        val accept = request.requestHeaders["Accept"] ?: ""
        val mime = when {
            accept.startsWith("image/") -> "image/png"
            accept.contains("javascript") || request.url.path?.endsWith(".js") == true -> "application/javascript"
            accept.contains("text/css") -> "text/css"
            accept.contains("text/html") -> "text/html"
            else -> "text/plain"
        }
        return WebResourceResponse(mime, "utf-8", 200, "OK", emptyMap(), ByteArrayInputStream(ByteArray(0)))
    }

    // ---- page lifecycle -----------------------------------------------------------------

    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
        pageHost = Uri.parse(url).host ?: ""
        blocked.set(0)
        blockedUpdates.showNow(0)
        listener.onPageStarted(url)
        // The built-in sheet hides ad iframes and overlay containers, which is what the boxes switch is about, so it
        // follows the switch exactly like the lists' own rules below it. Injected unconditionally, turning the switch off
        // left the page's layers hidden anyway - the one thing the switch exists to stop - and the only way to get them
        // back was turning request blocking off as well.
        if (hideAdBoxes) view.evaluateJavascript(COSMETIC_CSS, null)
        view.evaluateJavascript(bridgeScript, null)
        // The lists' own element-hiding rules, last so a page is never left without the bridge if this is slow. Its own
        // switch: off sends nothing at all, and request blocking is untouched either way.
        if (hideAdBoxes) {
            val css = cosmeticRules.cssFor(pageHost)
            if (css.isNotEmpty()) view.evaluateJavascript(CosmeticRules.scriptFor(css), null)
        }
    }

    override fun onPageFinished(view: WebView, url: String) {
        view.evaluateJavascript(bridgeScript, null)
        // The overlay pass follows the boxes switch: off means this page keeps the layers it drew, which is what turning
        // the switch off is for. The switch is read here on every page, and the reader reloads when he changes it.
        view.evaluateJavascript("window.__mt && __mt.start($hideAdBoxes);", null)
        listener.onPageFinished(url, view.title)
    }

    override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
        // A single-page app changes chapter with pushState and no page load, so this is the only place the page he is
        // actually on can change. Left at the first load, "the same site" kept meaning the site he had already left,
        // and every window or navigation after that was judged against it.
        val host = Uri.parse(url).host
        if (!host.isNullOrEmpty()) pageHost = host
        listener.onProgressUrl(url)
    }

    override fun onScaleChanged(view: WebView, oldScale: Float, newScale: Float) {
        listener.onScaleChanged(newScale)
    }

    companion object {
        /** The only non-web links a tap may hand to another app. */
        private val EXTERNAL_SCHEMES = setOf("mailto", "tel", "sms")

        /**
         * The registrable domain (eTLD+1) from the public-suffix list OkHttp ships, so `co.jp`, `com.br` and the like
         * are not mistaken for one site. The list loads on first use; [warmUp] does that off the main thread.
         */
        fun siteOf(host: String): String {
            val h = host.lowercase().trimEnd('.')
            return ("https://$h/").toHttpUrlOrNull()?.topPrivateDomain() ?: h
        }

        fun warmUp() { siteOf("www.example.co.jp") }

        /** Ad iframes and the usual overlay containers. Fixed-position covers are handled in mt.js by size. */
        val COSMETIC_CSS = """
            (function(){var s=document.createElement('style');s.id='__mt_css';s.textContent=
            'iframe[src*="ads"],iframe[src*="doubleclick"],iframe[id^="google_ads"],ins.adsbygoogle,[id^="google_ads"],[class*="adsbygoogle"],' +
            'iframe[src*="googlesyndication"],iframe[src*="adserver"],[id^="div-gpt-ad"],amp-ad,amp-embed,[data-ad-slot],[data-adunit],' +
            '[id*="popup-overlay"],[class*="popup-overlay"],[class*="modal-backdrop"],[id*="interstitial"],[class*="interstitial"]' +
            '{display:none!important;visibility:hidden!important}';
            var root=document.head||document.documentElement;if(root){root.appendChild(s);}else{document.addEventListener('DOMContentLoaded',function(){(document.head||document.documentElement).appendChild(s);});}})();
        """.trimIndent()
    }
}

/**
 * Where the blocked count's trailing update is sent from: the main thread in the app, a queue of its own in a test.
 */
internal interface CountTimer {
    fun postDelayed(delayMs: Long, task: Runnable)
    fun cancel(task: Runnable)
}

/** How long the blocked count holds before telling the screen again while requests keep being blocked. */
internal const val BLOCKED_UPDATE_WINDOW_MS = 250L

/**
 * Turns a burst of blocked requests into a handful of updates for the screen, and always ends on the real total.
 *
 * [MangaWebViewClient.shouldInterceptRequest] runs on a background thread for every subresource a page asks for, and
 * every blocked request used to go straight into the reader's whole UI state: a page with hundreds of ad requests
 * produced hundreds of state emissions, each recomposing the screen while he scrolled. The first count of a burst still
 * goes out at once, then at most one update per [windowMs], and the last one carries the exact total - so the number he
 * reads is still the number of requests that were blocked, just told to the screen a few times instead of hundreds.
 *
 * [showNow] is a page load: the count starts over, and nothing queued for the page he left can land after it.
 */
internal class BlockedCountThrottle(
    private val deliver: (Int) -> Unit,
    private val timer: CountTimer,
    private val windowMs: Long = BLOCKED_UPDATE_WINDOW_MS,
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
) {
    private val lock = Any()

    /** When the screen last heard a count, or null when the next one is due at once. */
    private var deliveredAt: Long? = null

    /** The newest count the screen has not heard yet. */
    private var pending: Int? = null

    private val flush = Runnable { flushPending() }

    /** A blocked request: shown now if the last update is older than [windowMs], else folded into the next one. */
    fun report(count: Int) {
        var show: Int? = null
        synchronized(lock) {
            val last = deliveredAt
            val at = clock()
            if (last == null || at - last >= windowMs) {
                timer.cancel(flush)
                pending = null
                deliveredAt = at
                show = count
            } else {
                pending = count
                timer.cancel(flush)
                timer.postDelayed(windowMs - (at - last), flush)
            }
        }
        show?.let(deliver)
    }

    /** A new page: the count starts over and anything still queued belongs to the page he left. */
    fun showNow(count: Int) {
        synchronized(lock) {
            timer.cancel(flush)
            pending = null
            deliveredAt = null
        }
        deliver(count)
    }

    private fun flushPending() {
        var show: Int? = null
        synchronized(lock) {
            val count = pending
            if (count != null) {
                pending = null
                deliveredAt = clock()
                show = count
            }
        }
        show?.let(deliver)
    }
}
