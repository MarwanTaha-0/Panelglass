package com.smnexstudio.panelglass.core.ocr.seam

import com.smnexstudio.panelglass.core.model.IntRect

/**
 * What one page's detected regions become once the box a seam unit owns is excluded.
 *
 * The three lists are indexes into the list the plan was made from, in the order that list came in, so a caller keeps
 * its regions in reading order without rebuilding anything.
 */
class SeamRegionPlan(
    /** The page's own regions: everything the page still sends, including any region that bailed a unit out. */
    val kept: List<Int>,
    /** The seam unit's text: the page gives it up, by box, and the unit carries it instead. */
    val owned: List<Int>,
    /** Regions that reach past the seam's box: the page keeps them and the seam unit is dropped. */
    val bailedOut: List<Int>,
) {
    /**
     * True when the detector read the seam's text and a neighbouring line as one region.
     *
     * The unit cannot be its own item then: excluding that region would lose the other line, and keeping it would send
     * the seam's text twice. The seam is dropped for this boundary and the page translates as it does today.
     */
    val seamTextMerged: Boolean get() = bailedOut.isNotEmpty()
}

/**
 * Sorts a page's regions against the boxes a seam unit owns, at one region source.
 *
 * [mergeSlackPx] is how far past the owned box a region may reach and still count as the unit's own text. A region that
 * reaches further is not silently dropped: it is reported as a bail-out, because the detector has put the seam's text
 * and somebody else's line in one box and only the page can letter both.
 *
 * With no boxes to ignore, which is the app today, every region is kept and nothing is classified.
 */
fun planSeamExclusion(regions: List<IntRect>, ignore: List<IntRect>, mergeSlackPx: Int): SeamRegionPlan {
    if (ignore.isEmpty()) return SeamRegionPlan(regions.indices.toList(), emptyList(), emptyList())
    val kept = ArrayList<Int>(regions.size)
    val owned = ArrayList<Int>()
    val bailedOut = ArrayList<Int>()
    for ((index, region) in regions.withIndex()) {
        var role = SeamRegionRole.KEPT
        for (box in ignore) {
            when (classifyRegion(region, box, mergeSlackPx)) {
                // A region that reaches past a unit's box carries the page's own line with it, and that decides the
                // region whatever another box would have said: stopping at the first box that owns the region hid the
                // bail-out of a second box, and the page lost the line the bail-out exists to keep.
                SeamRegionRole.MERGED_BAIL_OUT -> {
                    role = SeamRegionRole.MERGED_BAIL_OUT
                    break
                }
                SeamRegionRole.OWNED -> if (role == SeamRegionRole.KEPT) role = SeamRegionRole.OWNED
                // The page keeps this region: the role it already holds is the answer, and nothing is written here.
                SeamRegionRole.KEPT -> {}
            }
        }
        when (role) {
            SeamRegionRole.OWNED -> owned += index
            // The page keeps a merged region - dropping it is how a line that is not the seam's would be lost - and the
            // bail-out is reported so the caller drops the unit for this boundary instead.
            SeamRegionRole.MERGED_BAIL_OUT -> {
                kept += index
                bailedOut += index
            }
            SeamRegionRole.KEPT -> kept += index
        }
    }
    return SeamRegionPlan(kept, owned, bailedOut)
}
