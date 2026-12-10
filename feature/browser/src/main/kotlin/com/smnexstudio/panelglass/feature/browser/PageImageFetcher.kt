package com.smnexstudio.panelglass.feature.browser

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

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
 */
class PageImageFetcher(
    private val client: OkHttpClient,
    /** The cookies this WebView session would send to [url], or null when there are none. */
    private val cookiesFor: (String) -> String?,
    /** The largest side a page image may decode to, so a deliberately huge file cannot exhaust the phone. */
    private val maxSide: Int = MAX_SIDE,
) {
    suspend fun fetch(identity: String): Bitmap? {
        val url = pageImageUrl(identity) ?: return null
        return withContext(Dispatchers.IO) {
            runCatching {
                val request = Request.Builder().url(url).apply {
                    cookiesFor(url)?.takeIf { it.isNotBlank() }?.let { header("Cookie", it) }
                }.build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        Log.i(PREFETCH_LOG_TAG, "prefetch image=$url status=${response.code}")
                        return@use null
                    }
                    val bytes = response.body?.bytes() ?: return@use null
                    decodeWithin(bytes, maxSide)
                }
            }.getOrElse {
                Log.i(PREFETCH_LOG_TAG, "prefetch image=$url failed=${it.javaClass.simpleName}")
                null
            }
        }
    }

    /** Decodes [bytes] no larger than [maxSide] on either side, or null when it is not an image we can read. */
    private fun decodeWithin(bytes: ByteArray, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > maxSide || bounds.outHeight / sample > maxSide) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    companion object {
        /** The largest side a page image is decoded at. A page wider than this is prepared smaller, never refused. */
        const val MAX_SIDE = 4096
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
