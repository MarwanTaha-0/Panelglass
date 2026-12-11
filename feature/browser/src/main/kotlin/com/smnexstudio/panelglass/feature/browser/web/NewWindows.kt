package com.smnexstudio.panelglass.feature.browser.web

import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.smnexstudio.panelglass.core.model.WebUrl

/**
 * Answers `WebChromeClient.onCreateWindow`. The reader has one window, so every `window.open` and `target=_blank`
 * link comes here instead of silently replacing the page (which is what a single-window WebView does with them,
 * and how popunders take over the reader on the first tap).
 *
 * The new window's URL is only known once it starts loading, so a throwaway WebView is handed out to catch it;
 * [MangaWebViewClient.allowsNewWindow] then decides: a tapped same-site link opens in the reader, anything else is
 * dropped. The throwaway never shows and is destroyed after its first navigation, or after [TIMEOUT_MS] when the
 * opener never navigates it.
 */
object NewWindows {
    private const val TIMEOUT_MS = 10_000L

    /**
     * [store] is the private window's store when the opener is a private window, and null for an ordinary reader. A
     * popup the reader decides to open must land in the same profile as the window that opened it, or it would be the
     * one hole through which a private page reached the app's own jar.
     */
    fun onCreateWindow(
        parent: WebView,
        isUserGesture: Boolean,
        resultMsg: Message?,
        client: MangaWebViewClient,
        store: com.smnexstudio.panelglass.feature.browser.PrivateBrowserStore? = null,
    ): Boolean {
        val msg = resultMsg ?: return false
        if (!isUserGesture) { client.allowsNewWindow(Uri.EMPTY, false); return false }
        val transport = msg.obj as? WebView.WebViewTransport ?: return false
        val probe = WebView(parent.context).apply {
            // The same profile as the window that opened it, before anything is loaded or set on it.
            store?.adopt(this)
            // It only has to see the first URL: no scripts and no local files.
            settings.javaScriptEnabled = false
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        // A main-looper handler, not the probe's own post: a view that was never attached keeps its posts in a queue
        // that only runs when it attaches, so `probe.post { destroy() }` was a destroy that never happened - and every
        // popup kept its WebView, the client that captured the reader, and the reader's patch bitmaps with it.
        val main = Handler(Looper.getMainLooper())
        var done = false
        fun finish() {
            if (done) return
            done = true
            // The wait below is not owed any more; nothing else is posted to this handler.
            main.removeCallbacksAndMessages(null)
            // Posted rather than called: this runs from the probe's own client callbacks, which must not tear the page
            // down under themselves.
            main.post { probe.stopLoading(); probe.destroy() }
        }
        fun decide(url: String?) {
            if (done || url.isNullOrBlank() || url == "about:blank") return
            // https only: an http target is judged, and opened, as its https upgrade.
            val target = WebUrl.https(url) ?: url
            if (client.allowsNewWindow(Uri.parse(target), userGesture = true)) parent.loadUrl(target)
            finish()
        }
        probe.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                decide(request.url.toString()); return true
            }
            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) = decide(url)
        }
        main.postDelayed({ finish() }, TIMEOUT_MS)
        transport.webView = probe
        msg.sendToTarget()
        return true
    }
}
