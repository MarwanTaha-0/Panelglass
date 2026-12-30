package com.smnexstudio.panelglass.feature.browser

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.graphics.ImageDecoder
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/**
 * One page image, fetched by the identity the page itself gave it, so it can be translated whole instead of from a
 * screen capture.
 *
 * Only an identity that names a real http(s) image is fetchable. A `canvas#N` identity names a canvas the site draws
 * into, which has no bytes to fetch, and anything else is not a page image: both return null, and the caller falls back
 * to the viewport path rather than pretending.
 *
 * The fetch carries the site's own cookies, because a page image behind a login is the normal case on the sites he
 * reads; without them the request would be served a login page and the comparison would compare nonsense.
 *
 * Nothing here logs the address: the path of a page image names the series and the chapter he is reading, so a log
 * line that carried it would be the page he was on, written down. What is left says what happened, not where.
 */
class PageImageFetcher(
    client: OkHttpClient,
    /** The cookies this WebView session would send to [url], or null when there are none. */
    private val cookiesFor: (String) -> String?,
    /**
     * The URL of the document the image is on, as the WebView has it at the moment of the fetch.
     *
     * A browser sends it as `Referer`, and image hosts that hotlink-protect their art check it before serving a page.
     * Read from the renderer rather than from the address the app opened: a single-page reader changes chapter without a
     * page load, and the address the app typed is not the document the images belong to.
     */
    private val refererFor: () -> String? = { null },
    /** The WebView's own User-Agent: an image host that only serves a browser refuses OkHttp's own. */
    private val userAgent: () -> String? = { null },
    /** The largest side a page image may decode to, so a deliberately huge file cannot exhaust the phone. */
    private val maxSide: Int = MAX_SIDE,
    /** The most bytes one response may carry, so a page that never ends cannot fill the heap before it is decoded. */
    private val maxBytes: Long = MAX_BYTES,
) {
    /**
     * This fetcher follows redirects itself instead of letting the client do it.
     *
     * The request carries the site's session cookies, and a redirect is where that header can escape: the client's own
     * follow-up copies request headers onto the next hop, and a hop that lands on another origin would hand that site's
     * cookies to a host that never had them. Following the hops here is what makes it possible to drop the header the
     * moment the origin changes, and to refuse a hop down from https to plain http.
     */
    private val client = client.newBuilder().followRedirects(false).followSslRedirects(false).build()

    /**
     * Why the last fetch came back with nothing, in a word the status line can show: `HTTP 403` for a refusal, the
     * exception's name for a connection that never answered. The reader says "its pages have no image to fetch" for
     * every one of these, and that sentence cannot tell a site with no image from a site that refused ours.
     */
    @Volatile
    var refusal: String? = null
        private set

    /**
     * What the last fetch was and what it cost, for the page report: the address, the status, the type, the bytes, how
     * long the transfer took, how long the decode took, and the size it decoded to.
     *
     * No header, no cookie and no token goes in here. He shares the report over chat, so it carries the address and the
     * numbers and nothing that would let anyone else in.
     */
    data class FetchTrace(
        val url: String,
        val status: Int,
        val contentType: String,
        val bytes: Int,
        val fetchMs: Long,
        val decodeMs: Long,
        val width: Int,
        val height: Int,
        val refusal: String?,
        val naturalWidth: Int = 0,
        val naturalHeight: Int = 0,
        val sample: Int = 0,
        /**
         * The address that answered, which a redirect can make another host's.
         *
         * [url] is what the page asked for and what the fetch was aimed at; this is where the bytes actually came from.
         * They differ whenever a CDN moves a page's image, and a report that named the first for bytes the second sent
         * would be about the wrong page.
         */
        val finalUrl: String = url,
    )

    @Volatile
    var lastTrace: FetchTrace? = null
        private set

    /**
     * The names of the headers this fetch sends, in the order it sends them, with the cookie reduced to its presence.
     *
     * A report has to show what was asked for without ever carrying what it carried: the cookie is the site's session,
     * and he shares the report over chat. Names and presence only.
     */
    @Volatile
    var lastHeaders: List<String> = emptyList()
        private set

    /**
     * The bounded decode and encoded bytes from one response, owned by the caller, and the address that answered it.
     *
     * [from] is carried here rather than read off [lastTrace]: that trace is the fetcher's last fetch of any page, and the
     * prepare-ahead queue fetches other pages beside this one, so a trace read afterwards can name another page's address.
     */
    internal class FetchedImage(val bitmap: Bitmap, val encoded: ByteArray, val from: String)

    /**
     * What one fetch ended at: the image when it produced one, and the address it last asked either way.
     *
     * [from] is null only when the identity is not an http(s) page at all, so nothing was asked. A fetch that was refused
     * - a status, a decode that failed, a hop to plain http - still has an address, and that address is the fact a report
     * of a refused fetch needs: a page that read no text is still a page whose bytes were asked for somewhere.
     */
    internal class FetchAttempt(val from: String?, val image: FetchedImage?)

    suspend fun fetch(identity: String): Bitmap? = fetchImage(identity)?.bitmap

    internal suspend fun fetchImage(identity: String): FetchedImage? = fetchAttempt(identity)?.image

    /**
     * The address a fetch is on, moved as it follows redirects.
     *
     * A hop that fails has to name the address it was asking rather than the one the fetch began at: after a redirect
     * those are two different hosts, and a report of the one it left is a report about somebody else's page. Held per
     * call, never on the fetcher: the prepare-ahead queue fetches other pages beside this one.
     */
    private class Asked(var address: String)

    internal suspend fun fetchAttempt(identity: String): FetchAttempt? {
        refusal = null
        val url = pageImageUrl(identity) ?: return null
        return withContext(Dispatchers.IO) {
            val asked = Asked(url)
            // Cancellation is not evidence that a site refused the fetch.
            try {
                get(url, asked)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                refusal = e.javaClass.simpleName
                Log.i(PREFETCH_LOG_TAG, "prefetch image failed=${e.javaClass.simpleName}")
                FetchAttempt(asked.address, null)
            }
        }
    }

    /**
     * Fetches [url], following up to [MAX_REDIRECTS] hops and holding the Cookie header to the origin it was read for.
     *
     * A same-origin hop keeps the header, which is what ordinary image redirects on a site need. A hop to another origin
     * follows without it: the bytes are still worth having, and the cookies are not the target's to see. A hop from
     * https down to plain http is not followed at all, because everything after it would be readable on the wire.
     */
    private fun get(url: String, asked: Asked): FetchAttempt? {
        var target: HttpUrl = url.toHttpUrlOrNull() ?: return null
        var credentialed = true
        // The page this fetch is made for. Its own address is what a browser sends inside the site and cuts to the origin
        // for everyone else, and its host is what decides whether a hop is this site's.
        val page = refererFor()?.takeIf { it.isNotBlank() }?.toHttpUrlOrNull()
        repeat(MAX_REDIRECTS + 1) {
            val request = Request.Builder().url(target).apply {
                val sent = ArrayList<String>()
                // What a browser sends on an image request, on every hop. Only the cookie belongs to an origin; the rest
                // describe the request, and a CDN on another origin that hotlink-protects its art still checks them -
                // dropped there, the hop is refused as somebody else's request and the page image is lost.
                if (page != null) {
                    // Strict-origin-when-cross-origin, which is what a browser sends: the whole address inside the
                    // site, the origin alone across origins. The full address went to whatever host a redirect landed
                    // on, which put the chapter he was reading in a third party's log.
                    header("Referer", if (redirectHop(page, target) == RedirectHop.SAME_ORIGIN) page.toString() else originOf(page))
                    sent += "referer"
                }
                userAgent()?.takeIf { it.isNotBlank() }?.let {
                    header("User-Agent", it)
                    sent += "user-agent"
                }
                header("Accept", IMAGE_ACCEPT)
                sent += "accept"
                header("Accept-Language", "en-US,en;q=0.9")
                sent += "accept-language"
                header("Sec-Fetch-Dest", "image")
                header("Sec-Fetch-Mode", "no-cors")
                header("Sec-Fetch-Site", secFetchSite(page, target))
                sent += "sec-fetch"
                // The one header that is this site's, and it goes only to the origin it was read for.
                if (credentialed) {
                    cookiesFor(target.toString())?.takeIf { it.isNotBlank() }?.let {
                        header("Cookie", it)
                        sent += "cookie(redacted)"
                    }
                }
                lastHeaders = sent
            }.build()
            client.newCall(request).execute().use { response ->
                if (response.isRedirect) {
                    val next = response.header("Location")?.let { target.resolve(it) }
                        ?: return FetchAttempt(target.toString(), null)
                    when (redirectHop(target, next)) {
                        RedirectHop.DOWNGRADE -> {
                            refusal = "redirect-to-http"
                            Log.i(PREFETCH_LOG_TAG, "prefetch image refused=redirect-to-http")
                            return FetchAttempt(target.toString(), null)
                        }
                        RedirectHop.OTHER_ORIGIN -> {
                            credentialed = false
                            Log.i(PREFETCH_LOG_TAG, "prefetch image redirect-other-origin")
                        }
                        RedirectHop.SAME_ORIGIN -> Unit
                    }
                    target = next
                    asked.address = target.toString()
                    return@use
                }
                if (!response.isSuccessful) {
                    refusal = "HTTP ${response.code}"
                    lastTrace = FetchTrace(
                        url, response.code, response.body?.contentType()?.toString().orEmpty(), 0, 0, 0, 0, 0, refusal,
                        finalUrl = target.toString(),
                    )
                    Log.i(PREFETCH_LOG_TAG, "prefetch image status=${response.code}")
                    // What a refusal actually was: the status, the type and whatever body came with it, kept so a site
                    // that answers a fetch with a challenge page can be seen rather than inferred.
                    val body = runCatching { bytesWithin(response) }.getOrNull()
                    CompareDump.fetched(
                        body,
                        "url=$url\nstatus=${response.code}\ncontentType=${response.body?.contentType()}\n" +
                            "bytes=${body?.size ?: 0}",
                    )
                    return FetchAttempt(target.toString(), null)
                }
                val transferStart = System.currentTimeMillis()
                val bytes = bytesWithin(response) ?: return FetchAttempt(target.toString(), null)
                val fetchMs = System.currentTimeMillis() - transferStart
                val type = response.body?.contentType()?.toString().orEmpty()
                CompareDump.fetched(
                    bytes,
                    "url=$url\nstatus=${response.code}\ncontentType=$type\nbytes=${bytes.size}",
                )
                val decodeStart = System.currentTimeMillis()
                var naturalWidth = 0
                var naturalHeight = 0
                var sample = 0
                val decoded = decodeWithin(bytes, maxSide) { w, h, step ->
                    naturalWidth = w; naturalHeight = h; sample = step
                }
                val decodeMs = System.currentTimeMillis() - decodeStart
                if (decoded == null) refusal = "decode-failed"
                lastTrace = FetchTrace(
                    url, response.code, type, bytes.size, fetchMs, decodeMs,
                    decoded?.width ?: 0, decoded?.height ?: 0, refusal, naturalWidth, naturalHeight, sample,
                    finalUrl = target.toString(),
                )
                return decoded?.let { FetchAttempt(target.toString(), FetchedImage(it, bytes, target.toString())) }
                    ?: FetchAttempt(target.toString(), null)
            }
        }
        refusal = "too-many-redirects"
        Log.i(PREFETCH_LOG_TAG, "prefetch image too-many-redirects")
        return FetchAttempt(target.toString(), null)
    }

    /**
     * The response's body, or null when it is larger than [maxBytes].
     *
     * The address is the page's own, so the answer is whatever the site sends - and a swapped-in ad sends whatever it
     * likes. Read whole, a stream of gigabytes is in the heap before the decoder ever sees a pixel, which is the phone
     * gone. The declared length is refused before a byte is read, and the bytes are counted again as they arrive,
     * because a declared length can be a lie.
     */
    private fun bytesWithin(response: Response): ByteArray? {
        val body = response.body ?: return null
        val declared = body.contentLength()
        if (declared > maxBytes) {
            refusal = "too-large"
            Log.i(PREFETCH_LOG_TAG, "prefetch image refused=too-large")
            return null
        }
        val out = ByteArrayOutputStream(if (declared > 0) minOf(declared, maxBytes).toInt() else CHUNK_BYTES)
        val buffer = ByteArray(CHUNK_BYTES)
        body.byteStream().use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (out.size() + read > maxBytes) {
                    Log.i(PREFETCH_LOG_TAG, "prefetch image refused=too-large")
                    return null
                }
                out.write(buffer, 0, read)
            }
        }
        return out.toByteArray()
    }

    /** A reader scoped to one response. Hold at most one decoded window at a time. */
    internal class Strip internal constructor(private val decoder: BitmapRegionDecoder) : AutoCloseable {
        val width = decoder.width
        val height = decoder.height
        val count = (height - 1) / TILE_PX + 1
        fun top(index: Int): Int = index * TILE_PX
        fun read(index: Int): Bitmap? {
            val top = top(index)
            return runCatching {
                decoder.decodeRegion(Rect(0, top, width, minOf(height, top + TILE_PX)), BitmapFactory.Options())
            }.getOrNull()
        }
        override fun close() = decoder.recycle()
    }

    /** Only a tall strip whose bounded decode is too narrow needs full-width windows. */
    internal fun strip(image: FetchedImage): Strip? {
        val width = image.bitmap.width
        val height = image.bitmap.height
        if (width >= MIN_SHORT_SIDE || height <= 4 * width) return null
        val bytes = image.encoded
        val decoder = runCatching { BitmapRegionDecoder.newInstance(bytes, 0, bytes.size, false) }.getOrNull()
            ?: return null
        if (decoder.width <= 0 || decoder.height <= TILE_PX || decoder.height <= 4L * decoder.width) {
            decoder.recycle()
            return null
        }
        return Strip(decoder)
    }

    /**
     * Decodes [bytes] no larger than [maxSide] on either side, or null when it is not an image we can read.
     *
     * [ImageDecoder] rather than [BitmapFactory] alone: a page served as a JPEG can carry its turn in EXIF, and the
     * browser draws that turn while BitmapFactory reads pixels only. The prepared copy came back sideways from a page
     * the reader was looking at upright, so the text found on it, and the lettering drawn over it, belonged to a page
     * turned a quarter turn away from the one on screen.
     */
    private fun decodeWithin(bytes: ByteArray, maxSide: Int, boundsFound: (Int, Int, Int) -> Unit): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > maxSide || bounds.outHeight / sample > maxSide) sample *= 2
        boundsFound(bounds.outWidth, bounds.outHeight, sample)
        val decoded = runCatching {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { d, _, _ ->
                // Software, as everywhere else here: the pipeline reads these pixels and draws with them.
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                d.setTargetSampleSize(sample)
            }
        }.getOrNull() ?: return BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample },
        )
        // A turn the decoder applied can leave the long side a step over the cap, and the cap is the memory guard: it is
        // honoured rather than assumed.
        val long = maxOf(decoded.width, decoded.height)
        if (long <= maxSide) return decoded
        val scale = maxSide.toFloat() / long
        val small = Bitmap.createScaledBitmap(
            decoded, (decoded.width * scale).toInt().coerceAtLeast(1), (decoded.height * scale).toInt().coerceAtLeast(1), true,
        )
        if (small !== decoded) decoded.recycle()
        return small
    }

    companion object {
        /** The largest side a page image is decoded at. A page wider than this is prepared smaller, never refused. */
        const val MAX_SIDE = 4096

        /** The shortest side a page image may be decoded to and still be worth reading. Below it, the strip is tiled. */
        const val MIN_SHORT_SIDE = 600

        /** How much of a tall strip one window holds, in pixels. Full width, so nothing is thrown away sideways. */
        const val TILE_PX = 2048

        /** What a browser puts on an image request, so a CDN that chooses a variant by it is asked the same question. */
        private const val IMAGE_ACCEPT = "image/avif,image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8"

        /** How many redirects a page image may take before it is treated as a failure, as a browser would. */
        const val MAX_REDIRECTS = 5

        /**
         * The most bytes one page image may carry. Far above any page (a long strip is a few megabytes) and far below
         * what would cost the phone its memory for one picture.
         */
        const val MAX_BYTES = 32L * 1024 * 1024

        /** How much is read at a time, and how much is reserved before the first read when the length is unknown. */
        private const val CHUNK_BYTES = 64 * 1024
    }
}

/**
 * The http(s) URL [identity] names, or null when it names something that cannot be fetched: a canvas the site draws
 * into, a blob, a data URL, or a path with no scheme.
 */
fun pageImageUrl(identity: String): String? {
    val trimmed = identity.trim()
    if (trimmed.isEmpty()) return null
    if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) return null
    return trimmed
}

/**
 * What a page image's identity is, in one word for the status line: `http` when it can be fetched, `blob` or `data`
 * when the site hands the page a URL only its own scripts can read, `canvas` when the site draws the page itself, and
 * `no-scheme` when it named nothing at all. The reader says the same sentence for all of them, and they need different
 * fixes, so the measured one is shown beside it.
 */
internal fun identityScheme(identity: String): String {
    val trimmed = identity.trim()
    return when {
        trimmed.startsWith("http://") || trimmed.startsWith("https://") -> "http"
        trimmed.startsWith("canvas#") -> "canvas"
        else -> {
            val colon = trimmed.indexOf(':')
            if (colon > 0) trimmed.substring(0, colon).take(12) else "no-scheme"
        }
    }
}

/** What a redirect hop means for the request that carries this site's cookies. */
internal enum class RedirectHop {
    /** Same scheme, host and port: the cookies belong to this hop and the header stays. */
    SAME_ORIGIN,

    /** Another scheme, host or port: the bytes may still be wanted, the cookies are not this host's to see. */
    OTHER_ORIGIN,

    /** https to plain http: refused, because everything after it would be readable on the wire. */
    DOWNGRADE,
}

/** The origin of [url] the way a browser writes it: scheme, host and port, with the path cut to a bare slash. */
internal fun originOf(url: HttpUrl): String =
    url.newBuilder().encodedPath("/").query(null).fragment(null).build().toString()

/**
 * What a browser puts in `Sec-Fetch-Site` for a request to [to] made from the page [from].
 *
 * It used to be the constant "same-site" on every hop, which told a host that was nothing to do with the site that the
 * request had come from its own. `none` when there is no page to speak of, `same-origin` for the site's own address,
 * `same-site` for a sibling host under the same registrable domain, and `cross-site` for anyone else.
 */
internal fun secFetchSite(from: HttpUrl?, to: HttpUrl): String = when {
    from == null -> "none"
    from.scheme == to.scheme && from.host == to.host && from.port == to.port -> "same-origin"
    registrableOf(from.host) == registrableOf(to.host) -> "same-site"
    else -> "cross-site"
}

/**
 * The last two labels of a host: what two addresses have to share to count as the same site.
 *
 * Deliberately simple, and it errs towards calling two hosts the same site rather than different ones. The header it
 * feeds says nothing about the page's address - that is cut to the origin first - and a CDN under a two-label suffix is
 * the ordinary case a hotlink-protected page image needs to pass.
 */
internal fun registrableOf(host: String): String {
    val labels = host.lowercase().split('.').filter { it.isNotEmpty() }
    return if (labels.size <= 2) labels.joinToString(".") else labels.takeLast(2).joinToString(".")
}

/** Which of the three a hop from [from] to [to] is. */
internal fun redirectHop(from: HttpUrl, to: HttpUrl): RedirectHop = when {
    from.isHttps && !to.isHttps -> RedirectHop.DOWNGRADE
    from.scheme == to.scheme && from.host == to.host && from.port == to.port -> RedirectHop.SAME_ORIGIN
    else -> RedirectHop.OTHER_ORIGIN
}

/** Never share URL userinfo, query/fragment contents, data or blob payloads, or opaque path segments verbatim. */
internal fun pageReportKey(key: String?, salt: String): String {
    if (key.isNullOrBlank()) return "none"
    if (Regex("canvas#[0-9]{1,9}").matches(key)) return key
    val fingerprint = java.security.MessageDigest.getInstance("SHA-256")
        .digest((salt + "\u0000" + key).toByteArray()).take(6).joinToString("") { "%02x".format(it) }
    val url = runCatching { java.net.URI(key) }.getOrNull()
    if (url?.scheme !in setOf("http", "https") || url?.host == null) return "${identityScheme(key)}#$fingerprint"
    val obscure = Regex("[A-Za-z0-9_-]{24,}")
    val path = url.rawPath.orEmpty().split('/').joinToString("/") { segment ->
        if (segment.contains('%') || segment.contains(';') || obscure.containsMatchIn(segment)) "[redacted]" else segment
    }.take(220)
    return "${url.scheme}://${url.host}$path" + (if (url.rawQuery != null) "?[redacted]" else "") +
        (if (url.rawFragment != null) "#[redacted]" else "") + "#$fingerprint"
}
