package com.smnexstudio.panelglass.core.ocr.seam

import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.RegionKind

/**
 * What a boundary with more than one crossing is worth, once the two pages' own detections are known.
 *
 * More than one line over one seam has no single element to carry, and the verdict says so rather than quietly taking the
 * biggest one. But the crossings are not all elements: on a page that is a slice of a larger picture, art, lettering and
 * a balloon's edge can all meet the join. What separates them is what the app's own reader found there: a crossing that
 * sits inside a detected bubble is a line of a balloon, and a balloon cut by the join is the case this whole pass exists
 * for. A crossing that sits in nothing the reader found is art, and art belongs to its page.
 *
 * A balloon is not one kind. The reader classifies a box by the ring around it: a bright flat one is ENCLOSED, and a flat
 * one that is not bright is CAPTION - the dark balloon and the dark caption box alike. Asking about ENCLOSED alone would
 * turn every dark balloon into art and leave its lettering on the join. What is never a balloon is the sound effect: that
 * is a kind the reader assigns from the text it read, and English lettering never becomes one, so a rule built on it
 * would miss every English sound effect in a chapter and take every Japanese one.
 */
object SeamAmbiguity {

    /**
     * The kinds the reader gives a balloon: a bright flat box is a speech balloon, a flat box that is not bright is the
     * dark balloon and the caption box. Everything else - FREE, SFX, IN_SCENE - is lettering on the art.
     */
    val BUBBLE_KINDS: Set<RegionKind> = setOf(RegionKind.ENCLOSED, RegionKind.CAPTION)

    /** One box the page's reader found, with the kind it gave it. */
    data class Detected(val kind: RegionKind, val box: IntRect)

    /**
     * Whether an ambiguous boundary is a cut: one of its crossings sits inside a detected balloon on either page.
     *
     * [above] and [below] are the two pages' detected boxes in their own page pixels, and [work] carries the band's
     * geometry, so a crossing box in band rows lands on the page row it really came from.
     */
    fun isCut(work: SeamPageWork, above: List<Detected>, below: List<Detected>): Boolean =
        work.crossings.any { crossing -> insideABubble(work.band, crossing, above, below) }

    /** Whether the middle of one band box lands inside one of the page's own balloons. */
    fun insideABubble(band: SeamBandGeometry, box: IntRect, above: List<Detected>, below: List<Detected>): Boolean {
        val x = (box.left + box.right) / 2
        val middle = (box.top + box.bottom) / 2
        // The band's rows above the seam are the upper page's last rows, not its first.
        val (side, pageRow) = if (middle < band.seamRowInBand) {
            above to band.abovePageHeight - band.seamRowInBand + middle
        } else {
            below to middle - band.seamRowInBand
        }
        return side.any { it.kind in BUBBLE_KINDS && it.box.contains(x, pageRow) }
    }
}
