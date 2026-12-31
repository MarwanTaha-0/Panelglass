package com.smnexstudio.panelglass.core.pipeline

import android.graphics.Bitmap
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.ocr.TextDetector
import com.smnexstudio.panelglass.core.ocr.seam.EdgeImage
import com.smnexstudio.panelglass.core.ocr.seam.SeamTextLine
import com.smnexstudio.panelglass.core.ocr.seam.SeamTextSource
import com.smnexstudio.panelglass.core.ocr.seam.luminanceToArgb
import kotlinx.coroutines.runBlocking

/**
 * The app's own text detection, asked about one seam.
 *
 * The two strips are joined into one band and handed to the detector the app already runs, so a line cut by the join is
 * one line in one picture - which is the whole reason the seam is a picture question and not two separate reads. Its
 * boxes come back in the band's own coordinates, which is what [SeamTextSource] promises.
 *
 * **Why blocking here.** [SeamTextSource] is a plain interface - the seam detector walks pages on the calling thread -
 * while the detector is a suspend function. Rather than make the interface, the ownership rules and every fake in the
 * suite suspend, the one call that needs it waits. Detection is CPU work on a strip, not a network wait, so nothing that
 * this blocks is a call worth yielding during.
 *
 * **The missed-text pass is not here yet.** It is the second detector (lettering the first pass dropped) and it needs the
 * model assets; until it is wired [missedLettering] answers nothing, which is the same answer it gives when it finds
 * nothing, so sound effects stay artwork.
 */
class DetectorSeamTextSource(
    private val detector: TextDetector,
    private val lang: Lang,
) : SeamTextSource {

    /** How many times this source asked the detector, and how long the asking took: one scan's worth. */
    var calls = 0
        private set
    var millis = 0L
        private set

    override fun lines(above: EdgeImage, below: EdgeImage): List<SeamTextLine> {
        val band = join(above, below) ?: return emptyList()
        val bitmap = Bitmap.createBitmap(luminanceToArgb(band.pixels), band.width, band.height, Bitmap.Config.ARGB_8888)
        return try {
            val started = System.currentTimeMillis()
            val found = runBlocking { detector.detect(bitmap, lang) }
            millis += System.currentTimeMillis() - started
            calls++
            found.map { SeamTextLine(it.bbox, it.text) }
                .filter { it.rect.width > 0 && it.rect.height > 0 }
        } finally {
            bitmap.recycle()
        }
    }

    override fun missedLettering(above: EdgeImage, below: EdgeImage): List<SeamTextLine> = emptyList()

    /** The two strips as one picture: the upper page's rows, then the lower page's. */
    private class Band(val width: Int, val height: Int, val pixels: IntArray)

    private fun join(above: EdgeImage, below: EdgeImage): Band? {
        val width = minOf(above.width, below.width)
        if (width <= 0 || above.height <= 0 || below.height <= 0) return null
        val height = above.height + below.height
        val out = IntArray(width * height)
        for (y in 0 until above.height) {
            val src = y * above.width
            val dst = y * width
            for (x in 0 until width) out[dst + x] = above.pixels[src + x]
        }
        for (y in 0 until below.height) {
            val src = y * below.width
            val dst = (above.height + y) * width
            for (x in 0 until width) out[dst + x] = below.pixels[src + x]
        }
        return Band(width, height, out)
    }
}
