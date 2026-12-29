package com.smnexstudio.panelglass.feature.browser

import android.app.Presentation
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.Surface
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import com.smnexstudio.panelglass.feature.browser.block.BlockList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * One page rendered in a second WebView that he cannot see, with what that page said about itself.
 *
 * [visibility] is the page's own `document.visibilityState`, which decides whether the render can be trusted at all: a
 * hidden page is not drawn by Chromium (it stops calling requestAnimationFrame), so a scrambled-tile reader can come
 * back blank. [text] is the page's own text, for the same comparison the identity path uses.
 */
class OffscreenRender(val bitmap: Bitmap, val visibility: String, val text: String)

/**
 * Renders a page in a second WebView on a virtual display, so a page below the screen can be prepared without moving
 * anything he is looking at.
 *
 * This is the route Chromium documents for getting an image of a WebView offscreen: a VirtualDisplay, a Presentation
 * attached to it, the WebView inside that Presentation, and the display's surface read back. It is not a promise: the
 * whole option is off by default, nothing trusts its output until [offscreenRenderTrustworthy] agrees, and if a real
 * phone says the page reports itself hidden here, the option comes out rather than shipping a switch that does nothing.
 *
 * Memory and battery are real costs: a second WebView's view and page, on top of the one he is reading, and a render
 * that keeps the GPU busy. That is why the setting says so in his words.
 */
class OffscreenRenderer(private val context: Context) {

    /**
     * Loads [url] in a second WebView on a virtual display of [width] x [height] pixels and returns what it drew, or
     * null when it did not finish in [timeoutMs], in which case the caller keeps today's spinner.
     */
    suspend fun render(
        url: String,
        width: Int,
        height: Int,
        timeoutMs: Long = RENDER_TIMEOUT_MS,
        /**
         * The same ad rules the visible page runs under. A render that fetched what the page he is looking at had
         * blocked drew a different page, and the proof then compared two different pages and called the difference the
         * site's answer - which is what a webtoons chapter with ten blocked requests looked like.
         */
        adBlockEnabled: Boolean = false,
        blockList: BlockList = BlockList.EMPTY,
        /** Whether this render may write a line. A private window's render writes none: the log outlives the window. */
        log: Boolean = true,
        /**
         * The private window's own profile, while one is open.
         *
         * A render in a private window used to draw on the app's ordinary profile: the page it loaded was the session
         * the window exists to keep apart, and what it left there outlived the window. Adopted before the view reports a
         * setting, because the platform refuses the choice after that.
         */
        store: PrivateBrowserStore? = null,
    ): OffscreenRender? =
        withContext(Dispatchers.Main) {
            val texture = SurfaceTexture(false)
            val surface = Surface(texture)
            val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val display = displayManager.createVirtualDisplay(
                "panelglass-prepare-ahead", width, height, context.resources.displayMetrics.densityDpi,
                surface, DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC,
            ) ?: run { surface.release(); texture.release(); return@withContext null }
            var presentation: Presentation? = null
            var web: WebView? = null
            try {
                val shown = suspendCancellableCoroutine<Presentation?> { cont ->
                    Handler(Looper.getMainLooper()).post {
                        val p = runCatching { Presentation(context, display.display) }.getOrNull()
                        if (p == null) { cont.resume(null); return@post }
                        val view = WebView(p.context)
                        // Before anything else: the profile is chosen before the view loads or reports a setting.
                        store?.adopt(view)
                        view.settings.javaScriptEnabled = true
                        web = view
                        p.setContentView(view, ViewGroup.LayoutParams(width, height))
                        // A window that never reached the display draws nothing, and its page reports itself hidden. Read
                        // as a render of the site that would be a verdict about the site for something this phone did,
                        // so a show that failed is reported as a renderer fault and nothing is filed against the host.
                        val shown = runCatching { p.show() }
                        if (shown.isFailure) {
                            if (log) android.util.Log.w(
                                "PanelglassPrefetch",
                                "offscreen render failed=show ${shown.exceptionOrNull()?.javaClass?.simpleName}",
                            )
                            runCatching { p.dismiss() }
                            web = null
                            cont.resume(null)
                            return@post
                        }
                        cont.resume(p)
                    }
                } ?: return@withContext null
                presentation = shown
                // A page that never finishes used to hold the WebView, the Presentation and the VirtualDisplay until the
                // caller's job was cancelled: the wait had no clock of its own, so [timeoutMs] was read by nobody.
                val loaded: Boolean = withTimeoutOrNull(timeoutMs) {
                    suspendCancellableCoroutine<Boolean> { cont ->
                        val view = web ?: run { cont.resume(false); return@suspendCancellableCoroutine }
                        view.webViewClient = object : WebViewClient() {
                            override fun onPageFinished(v: WebView, u: String) {
                                // A redirect finishes more than one page, and a late one may arrive after the timeout.
                                if (cont.isActive) cont.resume(true)
                            }

                            // The visible page's own rule, so both sides of the proof see one page: the same block list
                            // and the same switch, answered the same way - an empty body of the type the caller wanted.
                            override fun shouldInterceptRequest(
                                v: WebView,
                                request: android.webkit.WebResourceRequest,
                            ): android.webkit.WebResourceResponse? {
                                if (!adBlockEnabled || !blockList.blocks(request.url)) return null
                                return android.webkit.WebResourceResponse(
                                    "text/plain", "utf-8", java.io.ByteArrayInputStream(ByteArray(0)),
                                )
                            }
                        }
                        view.loadUrl(url)
                    }
                } ?: false
                if (!loaded) return@withContext null
                // The page's own answers first: whether it is visible decides whether its pixels mean anything.
                val visibility = evaluate(web, "document.visibilityState") ?: ""
                // Chromium's standalone image document has no body text. A decoded image is evidence
                // the document painted something; the reader still checks the actual translated pixels before trust.
                val text = evaluate(web, "(document.body && document.body.innerText) || " +
                    "(Array.from(document.images).some(i => i.complete && i.naturalWidth > 0) ? 'image' : '')") ?: ""
                val bitmap = capture(surface, width, height) ?: return@withContext null
                OffscreenRender(bitmap, visibility, text)
            } finally {
                // Dismissed before it is destroyed: a Presentation still on the display drawing a destroyed WebView is
                // the order that crashes the renderer.
                runCatching { presentation?.dismiss() }
                runCatching { web?.destroy() }
                runCatching { display.release() }
                runCatching { surface.release() }
                runCatching { texture.release() }
            }
        }

    /** One JavaScript expression's value as text, or null when the page could not answer. */
    private suspend fun evaluate(view: WebView?, js: String): String? {
        if (view == null) return null
        return withTimeoutOrNull(EVALUATE_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                runCatching {
                    view.evaluateJavascript(js) { value ->
                        if (cont.isActive) cont.resume(value?.trim('"'))
                    }
                }.onFailure { if (cont.isActive) cont.resume(null) }
            }
        }
    }

    /** The virtual display's pixels, copied out of its surface. */
    private suspend fun capture(surface: Surface, width: Int, height: Int): Bitmap? {
        if (!surface.isValid) return null
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val copied = withTimeoutOrNull(CAPTURE_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                runCatching {
                    PixelCopy.request(surface, Rect(0, 0, width, height), bitmap, { result ->
                        if (cont.isActive) cont.resume(result == PixelCopy.SUCCESS)
                    }, Handler(Looper.getMainLooper()))
                }.onFailure { if (cont.isActive) cont.resume(false) }
            }
        } ?: false
        if (!copied) { bitmap.recycle(); return null }
        return bitmap
    }

    private companion object {
        /** How long a page may take to finish before the option gives up and the reader keeps its spinner. */
        const val RENDER_TIMEOUT_MS = 8_000L
        const val EVALUATE_TIMEOUT_MS = 1_500L
        const val CAPTURE_TIMEOUT_MS = 2_000L
    }
}
