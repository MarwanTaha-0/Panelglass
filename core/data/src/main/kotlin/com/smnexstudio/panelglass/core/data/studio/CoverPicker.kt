package com.smnexstudio.panelglass.core.data.studio

/**
 * Which of the covers a search found actually reach the grid.
 *
 * The rules are the user's: the same series twice is fine, the same picture twice is not, and the grid shows six. So this
 * decides on the picture ([CoverHash]) and stops at [cap], and it decides one cover at a time - the grid draws each tile as
 * soon as it is accepted, rather than waiting for the whole search.
 *
 * The same catalogue entry and the same address are refused before the picture is even fetched, which is the cheap part of
 * the rule; the picture itself is what catches one artwork served by two catalogues.
 */
class CoverPicker(private val cap: Int = 6) {

    private val kept = ArrayList<CoverHash.Print>()
    private val entries = HashSet<String>()
    private val addresses = HashSet<String>()

    /** How many covers have been accepted so far. */
    val size: Int get() = kept.size

    /** Whether the grid is full and the search may stop. */
    val full: Boolean get() = kept.size >= cap

    /**
     * Whether the same catalogue entry or the same address has already been taken. Cheap enough to ask before fetching a
     * picture, so an obvious repeat costs no download.
     */
    fun alreadyKnown(cover: OnlineCover): Boolean = entryOf(cover) in entries || cover.imageUrl in addresses

    /**
     * Offers a cover, with the picture's print when it could be decoded.
     *
     * A cover whose picture could not be decoded is not accepted: a tile with no picture is a hole in the grid, and the
     * caller's next candidate should have the place instead.
     */
    fun offer(cover: OnlineCover, print: CoverHash.Print?): Boolean {
        if (full) return false
        if (alreadyKnown(cover)) return false
        if (print == null) return false
        if (kept.any { CoverHash.same(it, print) }) return false
        kept += print
        entries += entryOf(cover)
        addresses += cover.imageUrl
        return true
    }

    private fun entryOf(cover: OnlineCover) = "${cover.service}:${cover.catalogueId}"
}
