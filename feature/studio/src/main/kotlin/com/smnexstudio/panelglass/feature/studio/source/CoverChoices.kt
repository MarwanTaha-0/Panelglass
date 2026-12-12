package com.smnexstudio.panelglass.feature.studio.source

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.smnexstudio.panelglass.feature.studio.cover.CoverCrop
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** One picture the user could put in the save folder as the series' cover. */
data class CoverCandidate(
    val uri: Uri,
    val label: String,
    /** Which page of its chapter the picture is, and that chapter's number, so the tile can name the picture. */
    val page: Int? = null,
    val chapter: String? = null,
)

/**
 * The covers a series offers before a batch starts, and the bytes of the one he picks.
 *
 * A series in the source folder has at most one cover file, and Mihon's own fallback is to borrow the first page of the
 * first chapter. Both are offered, plus the opening page of the next few chapters, six in all: the point is that the
 * cover in the save folder is a picture he chose rather than whichever page happened to come first. A cover that is only
 * a copy of chapter one's first page is not evidence of a choice, which is why it is one candidate among the six and not
 * a settled answer.
 */
@Singleton
class CoverChoices @Inject constructor(
    private val scan: MihonScan,
    @ApplicationContext private val context: Context,
) {
    /** At most [MOST] candidates: the series' own cover file first, then the opening page of its folder chapters. */
    suspend fun of(series: SourceSeries): List<CoverCandidate> {
        val found = ArrayList<CoverCandidate>()
        series.cover?.let { found += CoverCandidate(it, series.title) }
        for (chapter in series.chapters) {
            if (found.size >= MOST) break
            if (chapter.format != ChapterFormat.FOLDER) continue
            val first = scan.pages(chapter).firstOrNull() ?: continue
            found += CoverCandidate(
                uri = first,
                label = chapter.title.ifEmpty { chapter.name },
                page = 1,
                chapter = chapter.number?.let(::paddedNumber),
            )
        }
        return found.take(MOST)
    }

    /**
     * A chapter number as a file name would carry it: three digits, so a tile reads "Ch 007" beside "Ch 012" instead of
     * "Ch 7" beside "Ch 12". A half chapter keeps its fraction, because rounding it would name the wrong chapter.
     */
    private fun paddedNumber(n: Float): String =
        if (n % 1f == 0f) String.format(java.util.Locale.US, "%03d", n.toInt()) else n.toString()

    /**
     * The picked picture as the cover the folder will hold: cropped where he framed it on the cover screen and encoded
     * at the cover's size, so the batch writes the same picture the cover store would have saved for the series.
     */
    suspend fun bytes(uri: Uri, biasX: Float, biasY: Float): ByteArray? = withContext(Dispatchers.IO) {
        val bmp = decode(uri, CoverCrop.H * 2) ?: return@withContext null
        try {
            CoverCrop.encode(bmp, biasX, biasY, CoverCrop.W, CoverCrop.H)
        } finally {
            bmp.recycle()
        }
    }

    /** The same crop for a picture that arrived as bytes, which is how a catalogue cover comes in. */
    suspend fun bytes(image: ByteArray, biasX: Float, biasY: Float): ByteArray? = withContext(Dispatchers.IO) {
        val bmp = bitmap(image, CoverCrop.H * 2) ?: return@withContext null
        try {
            CoverCrop.encode(bmp, biasX, biasY, CoverCrop.W, CoverCrop.H)
        } finally {
            bmp.recycle()
        }
    }

    /**
     * A picture that arrived as bytes rather than as a file: a catalogue's cover, decoded small for its tile.
     *
     * Sampled the same way a page on disk is, so a catalogue that answers with a large poster costs no more memory than
     * a folder page does, and nothing full-size is ever held for a thumbnail.
     */
    suspend fun bitmap(bytes: ByteArray, targetPx: Int): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= targetPx) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        }.getOrNull()
    }

    /** A candidate's picture at tile size, for a screen that shows options rather than files. */
    suspend fun preview(uri: Uri, targetPx: Int): Bitmap? = withContext(Dispatchers.IO) { decode(uri, targetPx) }

    /**
     * [uri]'s picture, decoded no larger than about [targetPx] on its long side, or null when it cannot be read.
     *
     * The stream is read twice - once for the size, once to decode at the sample size that size asks for - because the
     * file's own bytes are never wanted. A picture picked from the gallery can be tens of megabytes, and reading it
     * whole is what cost the heap its memory while the cover sheet was opening. It is the same two passes a page on
     * disk gets, and a picture that lies about its own size is still bounded by the sample.
     */
    private fun decode(uri: Uri, targetPx: Int): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= targetPx) sample *= 2
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        }
    }.getOrNull()

    /**
     * The cover as the settings remember it: a picture on this phone that he picked for this series.
     *
     * Only a `content` or `file` address is a picture this app can read back. A catalogue pick is remembered as
     * `catalogue:<service>:<id>` and a search result as `picture:<url>`, and handing either to the reader as if it were a
     * file gave it a Uri it could not open: the batch then wrote no cover and said nothing about it, so a cover it had
     * "remembered" for him quietly stopped appearing. Those are not restored yet ([rememberedCatalogueId] is the way in),
     * and saying so is better than pretending the address is a picture.
     */
    fun remembered(saved: String?): Uri? = saved?.takeIf { it.isNotBlank() }?.let(Uri::parse)
        ?.takeIf { it.scheme == "content" || it.scheme == "file" }

    companion object {
        /** Six is what fits on one row of thumbnails without scrolling. */
        const val MOST = 6
    }
}
