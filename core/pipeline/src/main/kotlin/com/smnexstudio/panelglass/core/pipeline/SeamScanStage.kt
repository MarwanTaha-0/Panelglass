package com.smnexstudio.panelglass.core.pipeline

import com.smnexstudio.panelglass.core.ocr.seam.SeamBandGeometry
import com.smnexstudio.panelglass.core.ocr.seam.SeamCandidate
import com.smnexstudio.panelglass.core.ocr.seam.SeamChapterPlan
import com.smnexstudio.panelglass.core.ocr.seam.bandCrop
import com.smnexstudio.panelglass.core.ocr.seam.EdgeImage
import com.smnexstudio.panelglass.core.ocr.seam.SeamConfig
import com.smnexstudio.panelglass.core.ocr.seam.SeamOwnership
import com.smnexstudio.panelglass.core.ocr.seam.SeamOwnershipConfig
import com.smnexstudio.panelglass.core.ocr.seam.SeamOwnershipResult
import com.smnexstudio.panelglass.core.ocr.seam.SeamPage
import com.smnexstudio.panelglass.core.ocr.seam.SeamScanner
import com.smnexstudio.panelglass.core.ocr.seam.SeamTextLine
import com.smnexstudio.panelglass.core.ocr.seam.SeamTextSource
import com.smnexstudio.panelglass.core.ocr.seam.SeamVerdict
import com.smnexstudio.panelglass.core.ocr.seam.readEdge

/**
 * The seam pass a chapter runs before its translation.
 *
 * It walks the chapter's pages in reading order, streams one strip per page, and for every boundary that carries something
 * across asks ownership what it is. It produces seam candidates with their ownership answer and nothing else: the caller
 * owns the keys, the records and the storage.
 *
 * **Inert while [config] is unset**: [scan] returns nothing, no page is read, and the chapter translates exactly as it
 * did before this module existed. The app builds it with [SeamConfig.PROVISIONAL] and [SeamOwnershipConfig.PROVISIONAL]
 * and hands it [DetectorSeamTextSource] as its text source, so a scan on a device is the whole pass - but only when the
 * user's seam switch is on: with the switch off the chapter's seams are never asked for and nothing here runs.
 */
class SeamScanStage(
    private val config: SeamConfig,
    private val ownership: SeamOwnershipConfig,
) {
    /**
     * The strips the last scan kept for its boundaries, until [crops] has used them.
     *
     * One chapter is scanned and cropped at a time - the caller holds the Studio's own lock - so this is the scan's own
     * handover to the crop and not shared state. It is emptied as soon as the crops are cut, so no strip outlives the
     * work that needed it.
     */
    private val kept = HashMap<SeamCandidate, Pair<EdgeImage, EdgeImage>>()

    /** What the last scan and its crops cost, for the run's own line. Read it after [crops]. */
    val stats = SeamScanner.Stats()

    /** One boundary that carries something across, with the ownership answer for it. */
    data class SeamHit(val candidate: SeamCandidate, val ownership: SeamOwnershipResult)

    /**
     * Scans [pages] in order and answers what each crossing boundary owns.
     *
     * The read is the seam module's own: one strip per page at a time, never two full pages, so a chapter of any length
     * costs two strips of memory per boundary and nothing more.
     */
    fun scan(
        pages: List<SeamPage>, textSource: SeamTextSource? = null, wanted: (Int) -> Boolean = { true },
        /**
         * What this boundary was decided to be, if it was decided before.
         *
         * An empty list is a boundary that carried nothing: a real answer, and the one worth remembering most - most
         * boundaries of a chapter carry nothing, and they are the strips nobody needs to read twice.
         */
        cache: MutableMap<String, List<SeamHit>>? = null,
        keyOf: ((SeamPage, SeamPage) -> String)? = null,
    ): List<SeamHit> {
        if (!config.isSet || !ownership.isSet) return emptyList()
        if (pages.size < 2) return emptyList()
        val hits = ArrayList<SeamHit>()
        kept.clear()
        stats.boundaries = 0
        stats.fromMemory = 0
        stats.strips = 0
        // The scan asks the text source about a boundary's strips, and ownership asks about the same strips again when the
        // boundary carried something: one detector pass per boundary, not two, and the second answer is the first one's.
        val asked = Remembering(textSource)
        val scanner = SeamScanner(config)
        val caching = cache != null && keyOf != null
        // What the scanner asks before it reads a page: a boundary decided before is not read again. A stored empty list
        // is a boundary that carried nothing, which is a real answer and the commonest one.
        val known: ((SeamPage, SeamPage) -> SeamVerdict?)? = if (caching) {
            { a, b -> cache!![keyOf!!(a, b)]?.let { it.firstOrNull()?.candidate?.verdict ?: SeamVerdict.clean() } }
        } else {
            null
        }
        // What it says after deciding one itself: a boundary that carried nothing is remembered here, and one that did
        // is remembered below, with its ownership answer.
        //
        // Not every answer is worth remembering. A boundary that carried nothing is a real answer - most boundaries of a
        // chapter carry nothing - but a boundary that was SKIPPED was not decided at all: its widths differ, or the
        // thresholds are unset. Remembered as an empty list it would come back as "nothing here" for the rest of the
        // process, which is a decision this build never made.
        val onScanned: ((SeamPage, SeamPage, SeamVerdict) -> Unit)? = if (caching) {
            { a, b, v ->
                val carriedNothing = v.kind == SeamVerdict.Kind.CLEAN ||
                    (v.kind == SeamVerdict.Kind.CUT && v.crossings.isEmpty())
                if (carriedNothing) cache!![keyOf!!(a, b)] = emptyList()
            }
        } else {
            null
        }
        val candidates = scanner.scan(
            pages, wanted, kept, known = known, onScanned = onScanned, stats = stats, textSource = asked,
        )
        for (candidate in candidates) {
            // Decided before, ownership and all: nothing about this boundary changed, so nothing is asked again.
            val remembered = if (caching) cache!![keyOf!!(candidate.above, candidate.below)] else null
            if (!remembered.isNullOrEmpty()) {
                hits += remembered
                continue
            }
            // The scan's own strips when it had room to keep them, and a second read when it did not.
            val pair = kept[candidate]
            val above = pair?.first ?: readEdge(candidate.above.file, fromBottom = true, rows = config.stripRows) ?: continue
            val below = pair?.second ?: readEdge(candidate.below.file, fromBottom = false, rows = config.stripRows) ?: continue
            if (pair == null) stats.strips += 2
            val decided = SeamOwnership.decide(
                candidate = candidate,
                above = above,
                below = below,
                config = ownership,
                source = if (textSource == null) NO_TEXT else asked,
            )
            val hit = SeamHit(candidate, decided)
            hits += hit
            if (caching) cache!![keyOf!!(candidate.above, candidate.below)] = listOf(hit)
        }
        return hits
    }

    /**
     * The crop each host page's unit needs, as pixels, in the page's own order.
     *
     * The crop is cut from the same joined band the unit was decided on: the two strips are read again here rather than
     * held from the scan, because a chapter of any length must not keep 88 bands in memory. A band that cannot be read a
     * second time produces no crop, and the caller turns that page's unit off rather than sending an empty one.
     */
    fun crops(pages: List<SeamPage>, plan: SeamChapterPlan, hits: List<SeamHit>): Map<Int, IntArray> {
        if (plan.isEmpty) {
            kept.clear()
            return emptyMap()
        }
        val indexOf = HashMap<SeamPage, Int>()
        pages.forEachIndexed { i, page -> indexOf[page] = i }
        val byIndex = hits.associateBy { indexOf[it.candidate.above] }
        val out = HashMap<Int, IntArray>()
        for (pageIndex in pages.indices) {
            val work = plan.workFor(pageIndex) ?: continue
            val hit = byIndex[pageIndex] ?: continue
            val pair = kept[hit.candidate]
            val above = pair?.first ?: readEdge(hit.candidate.above.file, fromBottom = true, rows = config.stripRows) ?: continue
            val below = pair?.second ?: readEdge(hit.candidate.below.file, fromBottom = false, rows = config.stripRows) ?: continue
            if (pair == null) stats.strips += 2
            val joined = join(above, below, work.band)
            out[pageIndex] = bandCrop(joined, work.band, work.tight)
        }
        // The crop was the last thing that needed them: the chapter's strips are let go here rather than at the next scan.
        kept.clear()
        return out
    }

    /** The two strips as one band, in the order [splitAtSeam] and [bandCrop] read it. */
    private fun join(above: EdgeImage, below: EdgeImage, band: SeamBandGeometry): IntArray {
        val aboveRows = band.seamRowInBand.coerceAtMost(above.height)
        val belowRows = (band.rows - aboveRows).coerceAtMost(below.height)
        val out = IntArray(band.width * band.rows)
        for (y in 0 until aboveRows) {
            val src = (above.height - aboveRows + y) * above.width
            for (x in 0 until band.width) out[y * band.width + x] = above.pixels[src + x]
        }
        for (y in 0 until belowRows) {
            val src = y * below.width
            val dst = (aboveRows + y) * band.width
            for (x in 0 until band.width) out[dst + x] = below.pixels[src + x]
        }
        return out
    }

    /**
     * One text source, one answer per pair of strips.
     *
     * A scan asks about a boundary to decide it, and ownership asks about the same two strips again when it carried
     * something: the same detector pass, on the same picture. The strips are the identity here - the scan keeps the very
     * instances it read - so the second ask is the first one's answer.
     */
    private class Remembering(private val inner: SeamTextSource?) : SeamTextSource {
        private val lines = HashMap<Pair<EdgeImage, EdgeImage>, List<SeamTextLine>>()
        private val missed = HashMap<Pair<EdgeImage, EdgeImage>, List<SeamTextLine>>()

        override fun lines(above: EdgeImage, below: EdgeImage): List<SeamTextLine> =
            lines.getOrPut(above to below) { inner?.lines(above, below).orEmpty() }

        override fun missedLettering(above: EdgeImage, below: EdgeImage): List<SeamTextLine> =
            missed.getOrPut(above to below) { inner?.missedLettering(above, below).orEmpty() }
    }

    /** A scan with no text source at all: nothing is text, so every crossing reads as art and no unit is produced. */
    private object NO_TEXT : SeamTextSource {
        override fun lines(above: com.smnexstudio.panelglass.core.ocr.seam.EdgeImage, below: com.smnexstudio.panelglass.core.ocr.seam.EdgeImage) =
            emptyList<com.smnexstudio.panelglass.core.ocr.seam.SeamTextLine>()

        override fun missedLettering(
            above: com.smnexstudio.panelglass.core.ocr.seam.EdgeImage,
            below: com.smnexstudio.panelglass.core.ocr.seam.EdgeImage,
        ) = emptyList<com.smnexstudio.panelglass.core.ocr.seam.SeamTextLine>()
    }
}
