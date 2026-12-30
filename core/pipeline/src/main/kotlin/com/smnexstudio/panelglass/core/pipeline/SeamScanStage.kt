package com.smnexstudio.panelglass.core.pipeline

import com.smnexstudio.panelglass.core.ocr.seam.SeamCandidate
import com.smnexstudio.panelglass.core.ocr.seam.SeamConfig
import com.smnexstudio.panelglass.core.ocr.seam.SeamOwnership
import com.smnexstudio.panelglass.core.ocr.seam.SeamOwnershipConfig
import com.smnexstudio.panelglass.core.ocr.seam.SeamOwnershipResult
import com.smnexstudio.panelglass.core.ocr.seam.SeamPage
import com.smnexstudio.panelglass.core.ocr.seam.SeamScanner
import com.smnexstudio.panelglass.core.ocr.seam.SeamTextSource
import com.smnexstudio.panelglass.core.ocr.seam.readEdge

/**
 * The seam pass a chapter runs before its translation.
 *
 * It walks the chapter's pages in reading order, streams one strip per page, and for every boundary that carries something
 * across asks ownership what it is. It produces seam candidates with their ownership answer and nothing else: the caller
 * owns the keys, the records and the storage.
 *
 * **Inert while [config] is unset**, which is what the app holds today: [scan] returns nothing, no page is read, and the
 * chapter translates exactly as it did before this module existed. Switching the module on is a config change, not a
 * code change.
 *
 * TODO(seam wiring, step 2 of the plan): the text detector. [SeamTextSource] is the app's text detection - the comic
 * text detector, its missed-text pass and the ML Kit backstop - and it needs the model assets and an Android runtime,
 * so it cannot be built here. Until it is wired, a scan runs with no text source and every crossing reads as art.
 */
class SeamScanStage(
    private val config: SeamConfig,
    private val ownership: SeamOwnershipConfig,
) {

    /** One boundary that carries something across, with the ownership answer for it. */
    data class SeamHit(val candidate: SeamCandidate, val ownership: SeamOwnershipResult)

    /**
     * Scans [pages] in order and answers what each crossing boundary owns.
     *
     * The read is the seam module's own: one strip per page at a time, never two full pages, so a chapter of any length
     * costs two strips of memory per boundary and nothing more.
     */
    fun scan(pages: List<SeamPage>, textSource: SeamTextSource? = null): List<SeamHit> {
        if (!config.isSet || !ownership.isSet) return emptyList()
        if (pages.size < 2) return emptyList()
        val hits = ArrayList<SeamHit>()
        val scanner = SeamScanner(config)
        val candidates = scanner.scan(pages)
        for (candidate in candidates) {
            val above = readEdge(candidate.above.file, fromBottom = true, rows = config.stripRows) ?: continue
            val below = readEdge(candidate.below.file, fromBottom = false, rows = config.stripRows) ?: continue
            val decided = SeamOwnership.decide(
                candidate = candidate,
                above = above,
                below = below,
                config = ownership,
                source = textSource ?: NO_TEXT,
            )
            hits += SeamHit(candidate, decided)
        }
        return hits
    }

    /** Until the detector is wired: nothing is text, so every crossing is art and no unit is produced. */
    private object NO_TEXT : SeamTextSource {
        override fun lines(above: com.smnexstudio.panelglass.core.ocr.seam.EdgeImage, below: com.smnexstudio.panelglass.core.ocr.seam.EdgeImage) =
            emptyList<com.smnexstudio.panelglass.core.ocr.seam.SeamTextLine>()

        override fun missedLettering(
            above: com.smnexstudio.panelglass.core.ocr.seam.EdgeImage,
            below: com.smnexstudio.panelglass.core.ocr.seam.EdgeImage,
        ) = emptyList<com.smnexstudio.panelglass.core.ocr.seam.SeamTextLine>()
    }
}
