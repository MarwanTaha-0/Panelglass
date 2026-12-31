package com.smnexstudio.panelglass.core.ocr.seam

import com.smnexstudio.panelglass.core.model.ContextPair
import com.smnexstudio.panelglass.core.model.IntRect

/**
 * Where one seam's line belongs in its host page's reading order.
 *
 * The unit rides with the page above the join, so its line is the last thing that page says: after every region that
 * ends above the seam row. A page that is the lower page of one seam and the host of another has both, and each one
 * takes its own slot - the line above the page's own bubbles at the top, the line below them at the bottom.
 *
 * [seamRow] is in the page's own rows. A row past the page's last one puts the line at the end, which is the ordinary
 * case: the join is the page's bottom edge.
 */
fun seamReadingSlot(regions: List<IntRect>, seamRow: Int): Int = regions.count { it.bottom <= seamRow }

/**
 * The page's context pairs with the seam's own pair in [slot].
 *
 * The chain is what the next page is given for continuity, and the glossary files the same pairs, so a seam line in it
 * once is a seam line the next page reads once and the glossary counts once. A null pair is a seam that came back with
 * nothing legible: it contributes nothing rather than an empty line, which would read as a sentence the page does not
 * have. The slot is clamped, so a caller that counted against a different list cannot drop the line.
 */
fun withSeamPair(pairs: List<ContextPair>, seam: ContextPair?, slot: Int): List<ContextPair> {
    if (seam == null) return pairs
    val at = slot.coerceIn(0, pairs.size)
    val out = ArrayList<ContextPair>(pairs.size + 1)
    out.addAll(pairs.subList(0, at))
    out.add(seam)
    out.addAll(pairs.subList(at, pairs.size))
    return out
}
