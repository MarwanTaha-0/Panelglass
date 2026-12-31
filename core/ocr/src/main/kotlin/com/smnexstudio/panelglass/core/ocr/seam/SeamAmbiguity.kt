package com.smnexstudio.panelglass.core.ocr.seam

import com.smnexstudio.panelglass.core.model.IntRect

/**
 * What a boundary with more than one crossing is worth, once the two pages' own detections are known.
 *
 * More than one line over one seam has no single element to carry, and the verdict says so rather than quietly taking the
 * biggest one. But the crossings are not all elements: on a page that is a slice of a larger picture, art, lettering and
 * a balloon's edge can all meet the join. What separates them is what the app's own reader found there: a crossing that
 * sits inside a detected bubble is a line of a balloon, and a balloon cut by the join is the case this whole pass exists
 * for. A crossing that sits in nothing the reader found is art, and art belongs to its page.
 *
 * The kind asked about is the bubble the reader detected - never the sound effect. A sound effect is a kind the reader
 * assigns from the text it read, and English lettering never becomes one, so a rule built on it would miss every English
 * sound effect in a chapter and take every Japanese one.
 */
object SeamAmbiguity {

    /**
     * Whether an ambiguous boundary is a cut: one of its crossings sits inside a detected bubble on either page.
     *
     * [above] and [below] are the two pages' detected bubble boxes in their own page pixels, and [work] carries the
     * band's geometry, so a crossing box in band rows lands on the page row it really came from.
     */
    fun isCut(work: SeamPageWork, above: List<IntRect>, below: List<IntRect>): Boolean =
        work.crossings.any { crossing -> insideABubble(work.band, crossing, above, below) }

    /** Whether the middle of one band box lands inside one of the page's own boxes. */
    fun insideABubble(band: SeamBandGeometry, box: IntRect, above: List<IntRect>, below: List<IntRect>): Boolean {
        val x = (box.left + box.right) / 2
        val middle = (box.top + box.bottom) / 2
        // The band's rows above the seam are the upper page's last rows, not its first.
        return if (middle < band.seamRowInBand) {
            val pageRow = band.abovePageHeight - band.seamRowInBand + middle
            above.any { it.contains(x, pageRow) }
        } else {
            val pageRow = middle - band.seamRowInBand
            below.any { it.contains(x, pageRow) }
        }
    }
}
