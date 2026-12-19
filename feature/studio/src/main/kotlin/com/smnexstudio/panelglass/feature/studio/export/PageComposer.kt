package com.smnexstudio.panelglass.feature.studio.export

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.data.studio.StudioFiles
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.core.model.StudioStage
import com.smnexstudio.panelglass.core.render.StudioRenderer
import com.smnexstudio.panelglass.feature.studio.translate.PageLoader
import com.smnexstudio.panelglass.feature.studio.translate.StudioTranslator
import java.io.File
import java.io.OutputStream
import javax.inject.Inject
import javax.inject.Singleton

/** Writes one finished page as PNG or JPEG. A seam: tests check the exporter without decoding or drawing pixels. */
interface PageComposer {
    /**
     * Writes [page] to [out] in [quality], lettered in [tgt], or only cleaned for [ExportContent.CLEAN]; false when the
     * page cannot be read.
     */
    suspend fun write(
        page: StudioPage, tgt: Lang, out: OutputStream, quality: PageQuality = PageQuality.PNG,
        content: ExportContent = ExportContent.TRANSLATED,
        /** Draw the accepted-page mark: a page he chose to keep as it is carries it on the written image. */
        accepted: Boolean = false,
    ): Boolean

    /** About how many bytes [write] will produce for [page], for the free space check and the size shown. */
    fun estimateBytes(page: StudioPage, quality: PageQuality = PageQuality.PNG): Long
}

/**
 * The exported page is the Final layer at full size: the clean layer (rebuilt first when an edit cleared it) with
 * every bubble lettered by [StudioRenderer], the same drawing the editor shows; a clean export stops before the
 * lettering, as the editor's Clean layer. A page that was never read is written as it is. One page is in memory at a
 * time, and its bitmap is recycled before the next.
 */
@Singleton
class RenderedPageComposer @Inject constructor(
    private val repo: StudioRepository,
    private val translator: StudioTranslator,
    private val loader: PageLoader,
    private val renderer: StudioRenderer,
) : PageComposer {
    override suspend fun write(
        page: StudioPage, tgt: Lang, out: OutputStream, quality: PageQuality, content: ExportContent, accepted: Boolean,
    ): Boolean {
        if (StudioStage.DETECTED in page.stages && translator.needsCurrentClean(page)) translator.cleanPage(page.id)
        val fresh = repo.getPage(page.id) ?: return false
        val original = repo.files.file(fresh.file)
        val pageW = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeFile(original.path, it) }.outWidth
        if (pageW <= 0) return false
        val clean = repo.files.file(StudioFiles.layer(fresh.file, StudioFiles.CLEAN))
        // One bitmap: the clean layer is decoded straight into a mutable one, and a page with no clean layer yet is
        // decoded that way in the first place (the loader's own copy was a second full-size allocation, which is what a
        // 40 MP page on a small phone could not afford).
        val base = (if (StudioStage.CLEANED in fresh.stages && clean.isFile) decodeMutable(clean) else null)
            ?: loader.loadMutable(original)?.bitmap
            ?: return false
        try {
            // The clean layer is at the analysis resolution: full size, or 1/2ⁿ for a page over the pixel budget.
            val scale = base.width.toFloat() / pageW
            val canvas = Canvas(base)
            if (content == ExportContent.TRANSLATED) renderer.draw(canvas, repo.bubbleList(page.id), tgt, scale, art = base)
            // The mark goes on the written image and nowhere else: never on the source, never on the clean layer on
            // disk, and never before the lettering, so it cannot sit under a bubble it was meant to sit beside.
            if (accepted) drawAcceptedMark(canvas, base.width)
            return when (quality) {
                PageQuality.PNG -> base.compress(Bitmap.CompressFormat.PNG, 100, out)
                PageQuality.JPEG -> base.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            }
        } finally {
            base.recycle()
        }
    }

    /**
     * About how many bytes this page's export takes.
     *
     * The exported page is the clean layer's pixels with the lettering drawn over them, compressed again, so a clean
     * layer already on disk is the measure itself. A page not cleaned yet is the case that matters: it used to count
     * twice the original's length, which only holds when the original is already a PNG. The pages this app is given are
     * usually JPEG or WebP, and a cleaned page written losslessly comes out several times larger than the source it came
     * from - so that figure could be a quarter of what the export was about to write, the free-space check passed on it,
     * and the disk filled in the middle of a chapter. It now comes from the page's own pixels.
     *
     * A JPEG page counts a third of the PNG: screentone and lettering keep a page at quality 90 well above the usual
     * tenth, so this stays on the asking-for-room side too.
     */
    override fun estimateBytes(page: StudioPage, quality: PageQuality): Long {
        val clean = repo.files.file(StudioFiles.layer(page.file, StudioFiles.CLEAN))
        return estimateExportBytes(
            cleanBytes = clean.length().takeIf { clean.isFile },
            pageW = page.width,
            pageH = page.height,
            sourceBytes = repo.files.file(page.file).length(),
            jpeg = quality == PageQuality.JPEG,
        )
    }

    /** The accepted-page mark, drawn on the written image only. Its own object so a render can be produced without a
     * page, a repository or an engine: the mark is geometry, and what it looks like is worth checking on its own. */
    private fun drawAcceptedMark(canvas: Canvas, pageWidth: Int) = AcceptedMark.draw(canvas, pageWidth)

    private companion object {
        const val JPEG_QUALITY = 90
    }

    private fun decodeMutable(f: File): Bitmap? = BitmapFactory.decodeFile(
        f.path,
        BitmapFactory.Options().apply {
            inMutable = true
            inPreferredConfig = Bitmap.Config.ARGB_8888
        },
    )
}

/**
 * About what one page's export takes, from what is known before anything is written.
 *
 * [cleanBytes] is the clean layer's own length when it is on disk, which is exact: the export compresses the same
 * pixels. Without it the page has yet to be cleaned, and its size comes from its pixels rather than from its source
 * file - a JPEG source is several times smaller than the lossless page it becomes. [sourceBytes] is only the fallback
 * for a row with no dimensions. [jpeg] applies the divisor a JPEG page needs against its PNG.
 */
internal fun estimateExportBytes(cleanBytes: Long?, pageW: Int, pageH: Int, sourceBytes: Long, jpeg: Boolean): Long {
    val png = when {
        cleanBytes != null -> cleanBytes
        pageW > 0 && pageH > 0 -> pngEstimate(pageW, pageH)
        else -> sourceBytes * 2
    }
    return if (jpeg) png / JPEG_OF_PNG else png
}

/**
 * About what [pageW] x [pageH] pixels take as a lossless PNG of a cleaned comic page: about a byte a pixel.
 *
 * The clean layer is the page with its text painted out, at the size it was analysed at, and a manga page of screentone
 * and line art lands around that figure once the flat background has compressed. It is an estimate for a warning and a
 * free-space check, so it is written to be a figure the export fits inside rather than the best case. A page whose clean
 * layer is already on disk uses that file's own length instead, which is exact.
 */
internal fun pngEstimate(pageW: Int, pageH: Int): Long = maxOf(pageW.toLong() * pageH, MIN_PNG_BYTES)

/** Below this the estimate is not a picture: a page too small to measure still needs room for its file. */
private const val MIN_PNG_BYTES = 64L * 1024

/** What a JPEG export of the same page takes against its PNG: the divisor the estimate has always used. */
private const val JPEG_OF_PNG = 3
