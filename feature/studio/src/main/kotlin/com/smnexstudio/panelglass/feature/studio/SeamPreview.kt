package com.smnexstudio.panelglass.feature.studio

import android.graphics.Bitmap
import android.util.LruCache
import com.smnexstudio.panelglass.core.data.studio.SeamLayer
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.SeamRow
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.feature.studio.export.ExportContent
import com.smnexstudio.panelglass.feature.studio.export.PageComposer
import com.smnexstudio.panelglass.feature.studio.export.PageQuality
import java.io.File
import java.io.FileOutputStream

/**
 * The unit as the export writes it: the same two pages put through the same composer, cropped to the unit's box.
 *
 * This is not a drawing of its own. The pages are written by [PageComposer] - the lettering by the renderer, the unit's
 * line by the strip the composer sets on each page's edge, the cleaning and the banded path and all - into a pair of
 * temporary files, and the crop is then taken out of those files by the same region decode the cell uses. So what the
 * review screen shows is the export's own pixels, not a preview that resembles them: a line that fits on the page, or
 * one that does not, looks here exactly as it will look in the file he keeps.
 *
 * Cached by [keyOf] - the unit, both pages as the disk reports them, and the target language - because composing two
 * pages is the expensive part and a screen opened twice should pay for it once.
 */
internal object SeamPreviews {
    /** What makes this picture this picture: the unit, both pages' rows, and the language the line is drawn for. */
    fun keyOf(unit: SeamRow, above: String, below: String, tgt: Lang): String =
        // The row's own timestamp is in the key because the pages are not what changes when a unit gains its line: the
        // layer file beside the page does, and the row is what says it happened. Without it a unit retried successfully
        // went on showing the picture taken before the line.
        "${unit.id}:${unit.unitId}:${unit.boxLeft},${unit.boxTop},${unit.boxRight},${unit.boxBottom}:${unit.at}:$above:$below:${tgt.code}"

    private val cache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    fun cached(unit: SeamRow, above: String, below: String, tgt: Lang): Bitmap? = cache.get(keyOf(unit, above, below, tgt))

    /**
     * The unit as the export writes it, composed now. [targetPx] is the width the picture will be shown at.
     *
     * Both pages are written whole - the composer's own two paths, unchanged - and the crop is taken from what it wrote,
     * so nothing here can disagree with the file the export produces. The written files are deleted before returning:
     * they are the composer's output, not something anyone keeps.
     */
    suspend fun load(
        unit: SeamRow,
        above: StudioPage?,
        below: StudioPage?,
        tgt: Lang,
        targetPx: Int,
        composer: PageComposer,
        tempDir: File,
        aboveStamp: String,
        belowStamp: String,
        /** The unit's layer: its balloon and outline are the crop the cell is cut to, the same crop the "before" uses. */
        layer: SeamLayer? = null,
    ): Bitmap? {
        if (above == null || below == null) return null
        val key = keyOf(unit, aboveStamp, belowStamp, tgt)
        cache.get(key)?.let { return it }
        val stamp = "${unit.unitId.hashCode().toUInt().toString(16)}-${above.id}-${below.id}-${tgt.code}"
        val aboveOut = File(tempDir, "seam-above-$stamp.png")
        val belowOut = File(tempDir, "seam-below-$stamp.png")
        try {
            tempDir.mkdirs()
            if (!writePage(composer, above, tgt, aboveOut)) return null
            if (!writePage(composer, below, tgt, belowOut)) return null
            // The band's rows are the original pages' rows, so a page written at another size is not the page the unit
            // was measured on: the crop would be taken from the wrong place, and a wrong picture is worse than none.
            if (unit.abovePageHeight > 0 && heightOf(aboveOut) != unit.abovePageHeight) return null
            val bitmap = SeamThumbs.decode(unit, aboveOut, belowOut, targetPx, layer) ?: return null
            cache.put(key, bitmap)
            return bitmap
        } finally {
            aboveOut.delete()
            belowOut.delete()
        }
    }

    private suspend fun writePage(composer: PageComposer, page: StudioPage, tgt: Lang, out: File): Boolean {
        val stream = runCatching { FileOutputStream(out) }.getOrNull() ?: return false
        return try {
            stream.use { composer.write(page, tgt, it, PageQuality.PNG, ExportContent.TRANSLATED) }
        } catch (e: Exception) {
            false
        }
    }

    private fun heightOf(file: File): Int = runCatching {
        android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }.also {
            android.graphics.BitmapFactory.decodeFile(file.path, it)
        }.outHeight
    }.getOrDefault(0)
}
