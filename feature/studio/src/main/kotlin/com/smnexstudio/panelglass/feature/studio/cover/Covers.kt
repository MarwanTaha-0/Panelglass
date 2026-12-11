package com.smnexstudio.panelglass.feature.studio.cover

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.data.studio.StudioFiles
import okhttp3.OkHttpClient
import okhttp3.Request
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

/**
 * Where a 2 : 3 cover sits in a picture: the largest 2 : 3 window that fits, slid by [biasX] / [biasY] (−1 left/top,
 * 0 centre, 1 right/bottom) along the side that has room.
 */
object CoverCrop {
    const val RATIO = 2f / 3f

    /** The cover's own size, 2 : 3 at 600 x 900: one place decides it, whatever writes the picture. */
    const val W = 600
    const val H = 900

    /** The window in [w] × [h] pixels: left, top, right, bottom. */
    fun window(w: Int, h: Int, biasX: Float, biasY: Float): IntArray {
        if (w <= 0 || h <= 0) return intArrayOf(0, 0, 0, 0)
        val cw: Int
        val ch: Int
        if (w.toFloat() / h > RATIO) { ch = h; cw = (h * RATIO).roundToInt().coerceIn(1, w) } else { cw = w; ch = (w / RATIO).roundToInt().coerceIn(1, h) }
        val left = ((w - cw) * (biasX.coerceIn(-1f, 1f) + 1f) / 2f).roundToInt()
        val top = ((h - ch) * (biasY.coerceIn(-1f, 1f) + 1f) / 2f).roundToInt()
        return intArrayOf(left, top, left + cw, top + ch)
    }

    /**
     * The cover itself: [bmp]'s window drawn into a [w] x [h] tile and encoded as a JPEG. It lives beside [window] so
     * that every writer of a cover, the store and the batch alike, produces the same picture from the same place.
     */
    fun encode(bmp: Bitmap, biasX: Float, biasY: Float, w: Int, h: Int): ByteArray {
        val (l, t, r, b) = window(bmp.width, bmp.height, biasX, biasY).let { listOf(it[0], it[1], it[2], it[3]) }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            Canvas(out).drawBitmap(bmp, Rect(l, t, r, b), Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
            return java.io.ByteArrayOutputStream().use { bytes ->
                out.compress(Bitmap.CompressFormat.JPEG, 90, bytes)
                bytes.toByteArray()
            }
        } finally {
            out.recycle()
        }
    }
}

/** What a cover is made from: a page of the manga, or a picture the user picked. */
sealed interface CoverSource {
    data class Page(val file: File) : CoverSource
    data class Picked(val uri: Uri) : CoverSource
    /** A cover offered from the web (AniList): fetched when it is shown and when it is saved, kept nowhere in between. */
    data class Web(val url: String) : CoverSource
}

/**
 * The manga's cover file: made from a page or a picked picture, cropped to 2 : 3 at the chosen place and saved as a
 * 600 × 900 JPEG (`covers/<mangaId>.jpg`); removed, the first page stands in again. The picture is decoded small
 * (no more than twice the cover's size), so a huge photo costs little.
 */
@Singleton
class Covers @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repo: StudioRepository,
    private val client: OkHttpClient,
) {
    /** Bumped on every save or clear: lists showing covers read them again. */
    val version = MutableStateFlow(0)

    /** The client web covers are fetched with: the shared one, within a cover's own patience. */
    private val webClient by lazy {
        client.newBuilder()
            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }

    fun file(mangaId: Long): File = repo.files.cover(mangaId)

    /** Where a cover is written before it is renamed into place; a kill between the two leaves it here. */
    private fun partial(mangaId: Long): File = File(file(mangaId).path + StudioFiles.COVER_PART)

    /** The custom cover when there is one. */
    fun custom(mangaId: Long): File? = file(mangaId).takeIf { it.isFile && it.length() > 0 }

    /** A preview-sized picture of [source] (about [targetPx] on its long side), or null when it cannot be read. */
    suspend fun preview(source: CoverSource, targetPx: Int): Bitmap? = withContext(Dispatchers.IO) { decode(source, targetPx) }

    /** Saves [source] cropped at [biasX] / [biasY] as the cover; false when the picture cannot be read. */
    /**
     * The cover as bytes, cropped to the 2 : 3 window he chose and encoded the way a saved cover is.
     *
     * A batch writes a cover into a folder that holds none, and it has to write the picture he framed on the cover
     * screen: the window is the whole of that choice, so it belongs here rather than in either caller. A batch and a
     * saved cover therefore cannot disagree about what a crop means.
     */
    suspend fun bytes(source: CoverSource, biasX: Float, biasY: Float): ByteArray? = withContext(Dispatchers.IO) {
        val bmp = decode(source, H * 2) ?: return@withContext null
        try {
            crop(bmp, biasX, biasY)
        } finally {
            bmp.recycle()
        }
    }

    private fun crop(bmp: Bitmap, biasX: Float, biasY: Float): ByteArray = CoverCrop.encode(bmp, biasX, biasY, W, H)

    suspend fun save(mangaId: Long, source: CoverSource, biasX: Float, biasY: Float): Boolean = withContext(Dispatchers.IO) {
        val bytes = bytes(source, biasX, biasY) ?: return@withContext false
        val target = file(mangaId)
        target.parentFile?.mkdirs()
        val tmp = partial(mangaId)
        tmp.outputStream().buffered().use { it.write(bytes) }
        // The cover that is already there stays until the new one replaces it in one step: deleting it first is a cover
        // lost to a rename that failed, and the folder then falls back to the first page with nothing to say why.
        if (!tmp.renameTo(target)) {
            if (runCatching { Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING) }.isFailure) {
                tmp.delete()
                return@withContext false
            }
        }
        version.value++
        true
    }

    /** Back to the first page. */
    suspend fun clear(mangaId: Long) {
        withContext(Dispatchers.IO) {
            // Half a cover of a save the process did not survive: no screen can show it, and nothing else deletes it.
            partial(mangaId).delete()
            file(mangaId).delete()
        }
        version.value++
    }

    private fun decode(source: CoverSource, targetPx: Int): Bitmap? = runCatching {
        when (source) {
            is CoverSource.Page -> {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(source.file.path, bounds)
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= targetPx) sample *= 2
                BitmapFactory.decodeFile(source.file.path, BitmapFactory.Options().apply { inSampleSize = sample })
            }
            is CoverSource.Web -> {
                // A web cover is a picture a search result chose, not one of his: https only, read within a cover's
                // size and a cover's patience, and refused rather than held in memory when it is more than that. The
                // shared client's 60 s read is meant for a translation reply, not for one tile of a grid.
                if (!source.url.startsWith("https://", ignoreCase = true)) return@runCatching null
                val request = Request.Builder().url(source.url).build()
                val bytes = webClient.newCall(request).execute().use { r ->
                    val body = r.body
                    if (!r.isSuccessful || body == null || body.contentLength() > MAX_WEB_COVER_BYTES) null
                    else body.bytes().takeIf { it.size.toLong() <= MAX_WEB_COVER_BYTES }
                }
                if (bytes == null) null else BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }
            is CoverSource.Picked -> ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, source.uri)) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val long = maxOf(info.size.width, info.size.height)
                var sample = 1
                while (long / (sample * 2) >= targetPx) sample *= 2
                d.setTargetSampleSize(sample)
            }
        }
    }.getOrNull()

    companion object {
        const val W = CoverCrop.W
        const val H = CoverCrop.H

        /** Far above a 600 x 900 cover, far below what would cost the phone its memory for one tile. */
        const val MAX_WEB_COVER_BYTES = 8L * 1024 * 1024
    }
}
