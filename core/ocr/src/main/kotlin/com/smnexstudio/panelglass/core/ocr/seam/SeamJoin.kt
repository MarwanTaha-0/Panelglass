package com.smnexstudio.panelglass.core.ocr.seam

import com.smnexstudio.panelglass.core.model.IntRect

/**
 * Whether a stored unit's box and the box the plan would build for a hit are the same join.
 *
 * Compared by overlap, not to the pixel: an ordinary re-read moves a box a few pixels, and his answer about the join has
 * to survive that. The two boxes must be mostly the same box - half of the smaller one, in both directions - which is the
 * same join and not the one beside it. A neighbour that shares an edge and no rows is not the same join, and neither is a
 * box a few rows further down the page.
 *
 * It takes the boxes rather than a stored row, so the rule is one function the plan and the pass can both be checked
 * against, and so nothing here depends on how a row is written.
 */
fun sameJoin(rowBox: IntRect, tight: IntRect): Boolean {
    val overlapW = minOf(rowBox.right, tight.right) - maxOf(rowBox.left, tight.left)
    val overlapH = minOf(rowBox.bottom, tight.bottom) - maxOf(rowBox.top, tight.top)
    if (overlapW <= 0 || overlapH <= 0) return false
    val half = 0.5f
    return overlapW >= minOf(rowBox.width, tight.width) * half &&
        overlapH >= minOf(rowBox.height, tight.height) * half
}
