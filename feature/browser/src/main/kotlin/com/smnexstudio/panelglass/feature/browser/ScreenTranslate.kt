package com.smnexstudio.panelglass.feature.browser

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.webkit.WebView
import androidx.compose.foundation.Canvas as DrawCanvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.smnexstudio.panelglass.core.ui.R as UiR
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Patch
import org.json.JSONObject
import org.json.JSONTokener
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import org.json.JSONArray

/**
 * Snapshot of the WebView's on-screen pixels together with the scroll offset and zoom they were taken at.
 * `PixelCopy` reads the composited surface (what the user sees, hardware-accelerated content included); a
 * software `draw()` is the fallback for windows it cannot read. Never a page fetch: whatever a reader site does
 * with its images (canvas, blobs, scrambled tiles), these are the pixels the user sees.
 */
@Suppress("DEPRECATION")
suspend fun captureViewport(webView: WebView, patched: List<IntRect> = emptyList()): ViewportCapture? {
    val w = webView.width; val h = webView.height
    if (w <= 0 || h <= 0) return null
    // A page that will not answer cannot be judged: without its map every detection counts as comic text, so the
    // capture fails and the reader says so instead of lettering the page's own chrome.
    //
    // The map is read first, before any wait, because it is what says whether waiting is worth anything: pages still
    // downloading are painted partly or not at all, and a capture taken over one reads half a caption - but only for an
    // image the screen has not already patched.
    var map = viewportMap(webView, webView.scale) ?: return null
    if (map.pending > 0 && waitsForImages(map.images, patched)) {
        // Brief on purpose: a stalled image must not hold the translation back, and a page still loading is picked up
        // again by recaptureWhenLoaded once its images land.
        val waitUntil = System.currentTimeMillis() + IMAGE_WAIT_MS
        var pending = map.pending
        while (pending > 0 && System.currentTimeMillis() < waitUntil) {
            delay(IMAGE_POLL_MS)
            pending = pendingCount(webView)
        }
        if (pending > 0) android.util.Log.d("ScreenCapture", "capturing with $pending image(s) still loading")
        // The pixels were taken after the wait, so the rects that name them are read again: an image that finished
        // loading, or a page that moved while it did, must not be described by the map from before it. A re-read that
        // fails fails the capture: the map from before the wait is the stale one this is here to avoid.
        map = viewportMap(webView, webView.scale) ?: return null
    }
    val scrollX = webView.scrollX; val scrollY = webView.scrollY; val scale = webView.scale
    val images = map.images; val overlays = map.overlays
    // Asked again later (main thread, as here): where each page image is by then, at the zoom by then, so patches
    // can follow it.
    val layoutNow: suspend () -> ImageLayout? = {
        val s = webView.scale
        if (webView.width <= 0) null
        else viewportMap(webView, s)?.let {
            ImageLayout(it.images + it.nearby.map { pair -> pair.first }, it.keys + it.nearby.map { pair -> pair.second },
                webView.scrollX, webView.scrollY, s)
        }
    }
    val pendingNow: suspend () -> Int = { pendingCount(webView) }
    // What the viewport looks like now, small (patches included: the comparison masks them).
    val thumbNow: suspend () -> Thumb? = {
        val tw = Thumb.WIDTH; val th = (Thumb.WIDTH * webView.height / webView.width.coerceAtLeast(1)).coerceAtLeast(1)
        val small = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
        try { if (pixelCopy(webView, small)) Thumb.of(small).let { Thumb(it.luma, it.gw, it.gh, webView.width, webView.height) } else null }
        finally { small.recycle() }
    }
    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val unpatched = unpatchedImages(images, patched)
    fun capture() = ViewportCapture(
        bitmap, scrollX, scrollY, scale, images, overlays, map.keys, layoutNow, map.pending, pendingNow, thumbNow, unpatched,
        nearbyImages = map.nearby,
    )
    if (pixelCopy(webView, bitmap)) return capture()
    return runCatching { webView.draw(Canvas(bitmap)); capture() }.getOrElse { bitmap.recycle(); null }
}

/** The WebView's on-screen pixels, scaled into [dest]; false when the window cannot be read. */
private suspend fun pixelCopy(webView: WebView, dest: Bitmap): Boolean {
    val activity = webView.context.activity() ?: return false
    val loc = IntArray(2).also { webView.getLocationInWindow(it) }
    val rect = Rect(loc[0], loc[1], loc[0] + webView.width, loc[1] + webView.height)
    return suspendCancellableCoroutine { cont ->
        try {
            PixelCopy.request(activity.window, rect, dest, { result -> if (cont.isActive) cont.resume(result == PixelCopy.SUCCESS) }, Handler(Looper.getMainLooper()))
        } catch (_: Exception) { if (cont.isActive) cont.resume(false) }
    }
}

/**
 * Asks the page where its images are and which fixed/sticky controls float over them (`__mt.viewportMap`), in
 * view pixels. Detections outside the images or under the controls are not comic text. Empty when the bridge is
 * not there (page still loading): then nothing is excluded.
 */
/**
 * Longest reply taken from the page bridge (`__mt`/`__pt`), in characters. Real replies are a few KB (mt.js shortens
 * data: image keys); a larger one is a page feeding the app junk and is dropped before it is parsed.
 */
internal const val MAX_BRIDGE_REPLY = 1_000_000

/**
 * How many page images on screen are still downloading (`__mt.pendingCount`): the same test [viewportMap] counts its
 * `pending` with, over the page's images alone. A capture waits on this number, and a follow-up capture polls it, so
 * it is asked repeatedly; the whole map is not.
 */
private suspend fun pendingCount(webView: WebView): Int {
    val raw = evaluateInPage(webView, "window.__mt ? __mt.pendingCount() : 0") ?: return 0
    // A number comes back as its own text; anything else (a page that replaced the bridge, junk) reads as none.
    return raw.trim().toIntOrNull() ?: 0
}

private class ViewportMap(
    val images: List<IntRect>, val keys: List<String>, val overlays: List<IntRect>, val pending: Int,
    val nearby: List<Pair<IntRect, String>> = emptyList(),
)

private suspend fun viewportMap(webView: WebView, scale: Float): ViewportMap? {
    val none = ViewportMap(emptyList(), emptyList(), emptyList(), 0)
    // Null is "the page did not answer", which is a capture that cannot be judged; the empty map is "the page has no map
    // to give", which is an ordinary page whose bridge has not run yet. The two must not read the same.
    val raw = evaluateInPage(webView, "window.__mt ? __mt.viewportMap() : null") ?: return null
    if (raw.length > MAX_BRIDGE_REPLY) return none
    // evaluateJavascript returns a JSON string literal of the JSON text.
    val text = runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull() ?: return none
    val obj = runCatching { JSONObject(text) }.getOrNull() ?: return none
    fun rects(key: String): List<Pair<IntRect, String>> {
        val arr = obj.optJSONArray(key) ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val r = arr.optJSONObject(i) ?: return@mapNotNull null
            val x = (r.optDouble("x") * scale).toInt(); val y = (r.optDouble("y") * scale).toInt()
            val rw = (r.optDouble("w") * scale).toInt(); val rh = (r.optDouble("h") * scale).toInt()
            if (rw <= 0 || rh <= 0) null else Pair(IntRect(x, y, x + rw, y + rh), r.optString("k"))
        }
    }
    val images = rects("images"); val overlays = rects("overlays").map { it.first }; val pending = obj.optInt("pending", 0)
    android.util.Log.d("ScreenCapture", "viewport map: images=${images.size} overlays=${overlays.size} pending=$pending scale=$scale")
    return ViewportMap(images.map { it.first }, images.map { it.second }, overlays, pending, rects("nearby"))
}

/**
 * Every page image in the chapter, in document order, so the queue knows what is below the screen.
 *
 * The reply is the same key the viewport map gives each image, so a prepared page and the page on screen are named the
 * same way and can never be confused. A page that cannot say, or that answers with junk, gives an empty list: then
 * there is nothing to prepare and the reader behaves as it does today.
 */
/**
 * What the extractor saw when it found no page images: every candidate with its sizes and its reject reason, and how
 * many frames it could not read into and how many shadow roots it could not see through. One report line, so the cause
 * is named instead of guessed.
 */
internal suspend fun chapterPagesVerbose(webView: WebView): String? {
    val raw = evaluateInPage(webView, "window.__mt ? JSON.stringify(__mt.chapterPagesVerbose()) : null")
        ?.takeIf { it.length <= MAX_BRIDGE_REPLY } ?: return null
    return runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull()
}

/** The page's own natural sizes for its images, as JSON text, for the report's DOM-versus-fetch line. */
internal suspend fun imageSizesJson(webView: WebView): String? {
    val raw = evaluateInPage(webView, "window.__mt ? __mt.imageSizes() : null")
        ?.takeIf { it.length <= MAX_BRIDGE_REPLY } ?: return null
    return runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull()
}

internal suspend fun chapterPageKeys(webView: WebView): List<String> {
    // Stringified like its two siblings (viewportMap and chapterPagesVerbose), so the bridge hands back the same shape
    // for all three: a JSON string literal. Without this the reply was a bare array, JSONTokener read a JSONArray where
    // the parser expected a String, and every chapter's page list came back empty.
    val raw = evaluateInPage(webView, "window.__mt ? JSON.stringify(__mt.chapterPages()) : null")
        ?.takeIf { it.length <= MAX_BRIDGE_REPLY }
        ?: return emptyList()
    return parseChapterPages(raw)
}

/** Longest a prepare-ahead pass waits for a chapter whose images have not arrived yet, and how often it looks. */
internal const val CHAPTER_WAIT_MS = 4_000L
internal const val CHAPTER_POLL_MS = 400L

/**
 * The chapter's page keys, waiting for the images when the first look finds none.
 *
 * The extractor reported 35 images, 28 of them large enough to be pages, while the gate said the chapter had none: the
 * page list is read once, early, and a site that draws its pages after the first paint answered with an empty list that
 * nothing ever re-read. A verdict taken before the images arrive is not a measurement of the chapter, so a pass that
 * finds nothing looks again for a few seconds before it says so, and the extractor's account is taken after that wait
 * rather than before it.
 */
internal suspend fun chapterPageKeysWaiting(
    webView: WebView,
    waitMs: Long = CHAPTER_WAIT_MS,
    pollMs: Long = CHAPTER_POLL_MS,
): List<String> {
    val first = chapterPageKeys(webView)
    if (first.isNotEmpty()) return first
    val deadline = System.currentTimeMillis() + waitMs
    while (System.currentTimeMillis() < deadline) {
        delay(pollMs)
        val again = chapterPageKeys(webView)
        if (again.isNotEmpty()) return again
    }
    return emptyList()
}

/** The keys out of the bridge's reply to `chapterPages`, which arrives as a JSON string literal of a JSON array. */
internal fun parseChapterPages(raw: String): List<String> {
    // Two shapes are the same answer: the quoted form the stringifying call produces, and the bare array a call that
    // forgot to stringify hands back. Reading only the first is how a chapter full of images became a chapter with none.
    val value = runCatching { JSONTokener(raw).nextValue() }.getOrNull()
    val arr = when (value) {
        is JSONArray -> value
        is String -> runCatching { JSONArray(value) }.getOrNull()
        else -> null
    } ?: return emptyList()
    return (0 until arr.length()).mapNotNull { i -> arr.optString(i).takeIf { it.isNotBlank() } }
}

/** [js]'s reply, or null when the page did not answer in time or the view refused the call. */
private suspend fun evaluateInPage(webView: WebView, js: String): String? =
    awaitBridgeReply { reply -> webView.evaluateJavascript(js) { value -> reply(value) } }

/** Longest a capture waits for on-screen images still downloading, and how often it asks. */
private const val IMAGE_WAIT_MS = 600L
private const val IMAGE_POLL_MS = 250L

/**
 * Whether a capture should wait for the images still downloading.
 *
 * Only when one of them has nothing drawn over it yet: then its pixels are what this capture has to read. An image the
 * screen already patched has been read once, and waiting on the rest of its bytes buys nothing - it held the whole
 * translation back for up to three seconds.
 */
internal fun waitsForImages(images: List<IntRect>, patched: List<IntRect>): Boolean =
    images.any { image -> patched.none { it.covers(image) } }

/**
 * How many of [images] have nothing drawn over them at all.
 *
 * This is the follow-up's question, and it is not the wait's: the wait asks whether an image has been read, which needs a
 * patch covering it, while the follow-up asks whether anything on screen is still untouched. With the wait's rule here,
 * no page with more than one bubble would ever answer "nothing left to read", and the early exit that stops the watch
 * would never fire.
 */
internal fun unpatchedImages(images: List<IntRect>, patched: List<IntRect>): Int =
    images.count { image -> patched.none { it.intersects(image) } }

/**
 * Whether [patch] covers [image] whole.
 *
 * A webtoon page is one image taller than the screen, and one bubble lettered on it has read almost none of it: what it
 * still has to download is the rest of the strip, which is exactly the pixels nobody has read. Touching the image is not
 * reading it.
 */
private fun IntRect.covers(image: IntRect): Boolean =
    left <= image.left && top <= image.top && right >= image.right && bottom >= image.bottom

/**
 * Whether a capture taken over images still downloading is worth taking again once they land.
 *
 * Only when something on screen was still unread: if every image on screen already has a patch over it, the pixels that
 * arrive can only repeat a bubble that was already lettered, and a capture of them would be a capture of nothing.
 */
internal fun followUpWanted(pending: Int, unpatched: Int): Boolean = pending > 0 && unpatched > 0

/**
 * The chapter's page keys, kept for a page instead of walked on every viewport translation.
 *
 * `chapterPages()` walks the whole document (a layout read per element), and it ran after every successful translation
 * only to re-aim the queue at the same list of pages. A chapter's pages do not change while he reads it, so the list is
 * kept; the short life is there for a reader that appends the next page to the document as he reaches the end.
 */
internal class ChapterKeysCache(private val ttlMs: Long = TTL_MS) {
    private var url: String? = null
    private var at = 0L
    private var keys: List<String> = emptyList()

    /** The keys read for [url], or null when none were read for it yet or the last read is older than [ttlMs]. */
    @Synchronized
    fun get(url: String, now: Long): List<String>? =
        keys.takeIf { this.url == url && now - at < ttlMs }

    @Synchronized
    fun put(url: String, keys: List<String>, now: Long) {
        this.url = url
        this.keys = keys
        this.at = now
    }

    /** Forgets the list, for a page that changed under the reader. */
    @Synchronized
    fun clear() {
        url = null
        keys = emptyList()
        at = 0
    }

    companion object {
        /** How long one read stands for: long enough to cover a chapter's reading, short enough to see a lazy page. */
        const val TTL_MS = 60_000L
    }
}

private fun Context.activity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) { if (c is Activity) return c; c = c.baseContext }
    return null
}

/**
 * The patch layer, taking the scroll offset and zoom as the flows that carry them.
 *
 * A WebView sends a scroll step per frame while a page is flung, and the reader used to collect both of these at the
 * top of the screen: every step then recomposed the whole reader - the bars, the sheets, the WebView's own container -
 * for a pair of numbers only this layer reads. Collected here, a step recomposes this layer alone.
 */
@Composable
fun ScreenOverlayLayer(
    state: ScreenSession, scroll: StateFlow<Pair<Int, Int>>, zoom: StateFlow<Float>,
    /** The offset to draw at from the view itself, or null to use [scroll]: see the overload below. */
    liveScroll: (() -> Pair<Int, Int>?)? = null,
    modifier: Modifier = Modifier,
) {
    // The offset is taken as the state it lives in, not as a value: read as a value it would recompose this layer on
    // every scroll step, and a fling sends one per frame.
    val offset = scroll.collectAsStateWithLifecycle()
    val scale by zoom.collectAsStateWithLifecycle()
    ScreenOverlayLayer(state, offset, scale, liveScroll = liveScroll, modifier = modifier)
}

/**
 * [ScreenOverlayLayer], taking the session as the flow it lives in: the reader collects it here rather than at the top
 * of the screen, where every patch re-emitted the state and recomposed the bars, the WebView's container and the sheets
 * with it.
 */
@Composable
fun ScreenOverlayLayer(
    screen: StateFlow<ScreenSession>, scroll: StateFlow<Pair<Int, Int>>, zoom: StateFlow<Float>,
    /**
     * The offset to draw at, read from the view itself at draw time when the caller can, or null to use [scroll].
     *
     * The page reports its scroll to the app through the bridge, and that report arrives after the WebView has already
     * drawn the scrolled frame: the patches then move a frame or more behind the image and catch up when the scrolling
     * stops. Reading the view's own offset in the layer's draw block removes that gap.
     */
    liveScroll: (() -> Pair<Int, Int>?)? = null,
    modifier: Modifier = Modifier,
) {
    val state by screen.collectAsStateWithLifecycle()
    ScreenOverlayLayer(state, scroll, zoom, liveScroll = liveScroll, modifier = modifier)
}

/**
 * Patches over the viewport: their CSS rects times the live zoom, on the page, with the layer moved by the scroll
 * offset so they ride with the content and grow or shrink with it when the page is zoomed. The layer takes no touches.
 * A small status disc in the corner shows working / done / failed.
 *
 * [scroll] is the state itself and is read in the layer's own block, so a scroll step moves the patches on the GPU
 * instead of redrawing and resampling every one of them: a fling sends one step per frame.
 */
@Composable
fun ScreenOverlayLayer(
    state: ScreenSession, scroll: State<Pair<Int, Int>>, zoom: Float,
    liveScroll: (() -> Pair<Int, Int>?)? = null,
    modifier: Modifier = Modifier,
) {
    if (!state.active) return
    Box(modifier.fillMaxSize().clipToBounds()) {
        DrawCanvas(
            Modifier.fillMaxSize().graphicsLayer {
                // Read inside the layer's block, not in the composition: a scroll step re-runs this and moves the layer.
                // The patches are drawn where they sit on the page, so this is the only thing a scroll has to change.
                // The view's own offset is preferred where the caller can give it: it is current at the moment the frame
                // is drawn, where the page's report of the same scroll arrives after the frame it describes.
                val live = liveScroll?.invoke()
                val offset = live ?: scroll.value
                translationX = -offset.first.toFloat()
                translationY = -offset.second.toFloat()
            },
        ) {
            for (p in state.patches) {
                // Page pixels at the live zoom. A patch made at another zoom is scaled, not re-rendered, and the
                // scaling only happens when the zoom changes, not once per frame of a fling.
                val r = p.rectAt(zoom)
                drawImage(
                    p.image, dstOffset = IntOffset(r.left, r.top),
                    dstSize = IntSize(r.width.coerceAtLeast(1), r.height.coerceAtLeast(1)),
                    filterQuality = FilterQuality.Medium,
                )
            }
        }
        StatusDisc(state, Modifier.align(Alignment.TopEnd).padding(top = StatusDiscSpec.PAD_DP.dp, end = StatusDiscSpec.PAD_DP.dp))
    }
}

/**
 * [ScreenOverlayLayer] for a caller that holds one offset rather than a flow: the same layer, with a state that never
 * changes under it.
 */
@Composable
fun ScreenOverlayLayer(state: ScreenSession, scroll: Pair<Int, Int>, zoom: Float, modifier: Modifier = Modifier) {
    ScreenOverlayLayer(state, rememberUpdatedState(scroll), zoom, liveScroll = null, modifier = modifier)
}

/** 28 dp disc: spinner while a viewport is being translated, a check when it is done, a warning after a failure. */
@Composable
private fun StatusDisc(state: ScreenSession, modifier: Modifier) = StatusDiscContent(state, modifier)

/**
 * Where the status disc sits over the page (top-right). Viewport snapshots include it, so a capture leaves that
 * corner out of its region of interest ([rectIn]): ML Kit read the yellow ✓ as ソ, and "So" was lettered under it.
 */
internal object StatusDiscSpec {
    const val SIZE_DP = 28
    const val PAD_DP = 8

    /** The disc in a viewport bitmap [width] pixels wide at [density], with a margin for its shadow. */
    fun rectIn(width: Int, density: Float): com.smnexstudio.panelglass.core.model.IntRect {
        val margin = (4 * density).toInt()
        val right = width - (PAD_DP * density).toInt() + margin
        val size = (SIZE_DP * density).toInt()
        val top = (PAD_DP * density).toInt() - margin
        return com.smnexstudio.panelglass.core.model.IntRect(right - size - 2 * margin, maxOf(0, top), minOf(width, right), top + size + 2 * margin)
    }
}

@Composable
private fun StatusDiscContent(state: ScreenSession, modifier: Modifier) {
    Box(
        modifier.size(StatusDiscSpec.SIZE_DP.dp).background(MaterialTheme.colorScheme.surface.copy(alpha = 0.9f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        when {
            state.working -> CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            state.error != null -> Icon(Icons.Filled.Warning, contentDescription = state.error, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
            else -> Icon(Icons.Filled.Check, contentDescription = stringResource(UiR.string.reader_screen_translated), tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
        }
    }
}

/**
 * The patch as an ImageBitmap: its rendered pixels as they are, or its WEBP decoded (a patch from the cache). Meant
 * for a worker thread.
 */
fun decodePatch(p: Patch): ImageBitmap? {
    (p.image as? Bitmap)?.let { return it.asImageBitmap() }
    return runCatching { BitmapFactory.decodeByteArray(p.webp, 0, p.webp.size)?.asImageBitmap() }.getOrNull()
}
