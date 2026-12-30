package com.smnexstudio.panelglass.feature.browser

import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Patch
import kotlin.math.roundToInt

/**
 * The pages prepare-ahead has translated, by identity, with the patches each one produced.
 *
 * This is what makes a prepared page reach the screen. The patch cache cannot do it: it is keyed by the pixels of the
 * image that was translated, and the page prepared ahead is the whole page image while the viewport path asks for the
 * key of the screen snapshot, so the two keys never meet. Kept here, the patches are drawn over the visible part of
 * that page the moment it scrolls into view, instead of being paid for a second time.
 *
 * Bounded by bytes rather than by pages: the queue works through as many pages as the setting asks for, and a page of
 * dialogue costs several times a page of art. The oldest page goes first, so the pages he is closest to are the ones
 * kept.
 */
internal class PreparedPages(
    private val budgetBytes: Long = BUDGET_BYTES,
    /**
     * Told which page went when the budget takes one, so the mark that says it is prepared can go with its patches.
     *
     * It runs inside this class's own lock, so it must not call back into it: the reader's view model keeps the mark in
     * its own sets, and that is all this is for.
     */
    private val onEvicted: (String) -> Unit = {},
) {
    private val pages = LinkedHashMap<String, List<Patch>>()

    /** Pages that may not be evicted: the one being prepared, while its windows are still arriving. */
    private val protected = HashSet<String>()

    /**
     * Keeps [patches] as the answer for [identity].
     *
     * An empty list is still an answer: the page was translated and had nothing to letter, which is not the same as a
     * page that was never prepared, and the screen must not read it as "translate this again".
     */
    @Synchronized
    fun put(identity: String, patches: List<Patch>) {
        pages[identity] = patches
        trim()
    }

    /**
     * Keeps [identity] out of the eviction order until [release] is called.
     *
     * A strip is published a window at a time, so the page being prepared is in this map while it is still growing. Left
     * to the oldest-first rule, a long page would evict its own first windows while the last ones were still coming.
     */
    @Synchronized
    fun protect(identity: String) {
        protected += identity
    }

    @Synchronized
    fun release(identity: String) {
        protected -= identity
    }

    /** The patches prepared for [identity], or null when that page was not prepared. */
    @Synchronized
    fun get(identity: String): List<Patch>? = pages[identity]

    /** Forgets every prepared page, for leaving the chapter, the site, or the page that was translated. */
    @Synchronized
    fun clear() {
        pages.clear()
    }

    /** The identities it holds, oldest first. For a test, and the cheapest way to ask whether anything is left. */
    @Synchronized
    fun identities(): List<String> = pages.keys.toList()

    /**
     * Drops the oldest pages until the patches fit the budget; the last one is always kept.
     *
     * A page dropped here is gone: its patches are what the screen draws, and the mark that says "this page is prepared,
     * do not pay for it again" has to go with them, or the reader waits for bubbles that were thrown away.
     */
    private fun trim() {
        while (pages.size > 1 && bytes() > budgetBytes) {
            val oldest = pages.keys.firstOrNull { it !in protected } ?: return
            pages.remove(oldest)
            onEvicted(oldest)
        }
    }

    @Synchronized
    internal fun report(): Triple<Int, Long, Int> = Triple(pages.size, bytes(), protected.size)

    private fun bytes(): Long = pages.values.sumOf { patches -> patches.sumOf { it.approxBytes() } }

    companion object {
        /** What the prepared pages may hold in memory: a few chapters' worth of bubbles, never a whole chapter's art. */
        const val BUDGET_BYTES = 24L * 1024 * 1024
    }
}

/**
 * A patch's size in memory: its rendered pixels when it still has them, its encoded bytes otherwise.
 *
 * Never re-encodes: a freshly rendered patch carries its bitmap, and [Patch.webp] would encode it just to be measured.
 */
internal fun Patch.approxBytes(): Long =
    (image as? android.graphics.Bitmap)?.byteCount?.toLong() ?: webp.size.toLong()

/**
 * Where a prepared patch sits inside [image]'s on-screen rect, in view pixels.
 *
 * The whole page was translated at its own size, and the screen draws that page into a rect that changes with the zoom
 * and with the reader's layout. A patch is therefore placed by its share of the image, never by a pixel count taken
 * from the size it was made at.
 */
internal fun preparedRect(patch: Patch, image: IntRect): IntRect {
    val left = image.left + (patch.xPct / 100f * image.width).roundToInt()
    val top = image.top + (patch.yPct / 100f * image.height).roundToInt()
    val width = (patch.wPct / 100f * image.width).roundToInt().coerceAtLeast(1)
    val height = (patch.hPct / 100f * image.height).roundToInt().coerceAtLeast(1)
    return IntRect(left, top, left + width, top + height)
}

/**
 * Whether a prepared patch lands under one of the page's floating controls.
 *
 * The whole page was translated without a region of interest, so it lettered everything inside the page image, the part
 * a control floats over included. Drawn there, the patch would cover the control; the page's own control wins.
 */
internal fun preparedUnderControl(rect: IntRect, overlays: List<IntRect>): Boolean =
    overlays.any { it.contains(rect.centerX.toInt(), rect.centerY.toInt()) }
