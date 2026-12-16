package com.smnexstudio.panelglass.core.data.studio

/**
 * The grid's rule about repeats, decided one candidate at a time.
 *
 * His rule is that the same series twice is fine and the same picture twice is not, so a candidate whose picture matches
 * one already on the grid is not a second tile. What the second copy can still be is the **better** copy: the catalogues
 * serve one artwork at different sizes, and the sharp copy is often the one that arrives second, so a repeat that is
 * sharper than the tile it repeats takes that tile's place instead of being thrown away.
 *
 * Which of two copies of the same picture is better is the picture's own pixel area first and the bytes it arrived as
 * second, both of which are already known when the picture is printed. Equal on both counts is not better, so the tile
 * that is already there stays - the first copy keeps its place, and nothing on screen moves for a coin toss.
 */
class CoverPicker(private val cap: Int = 6) {

    /** What [offer] did with a candidate. */
    enum class Verdict {
        /** A new tile, at [Offer.index]. */
        TAKEN,

        /** A sharper copy of the picture already at [Offer.index]: that tile now shows this cover. */
        REPLACED,

        /** Nothing on the grid changed: a repeat that is no better, a picture that could not be read, or no room. */
        REFUSED,
    }

    /** Where a candidate landed, so the caller can draw it in that place rather than appending a second tile. */
    data class Offer(val verdict: Verdict, val index: Int = -1)

    /** A tile: the picture it shows, the bytes it arrived as, and the cover it came from. */
    private data class Slot(val cover: OnlineCover, val print: CoverHash.Print, val bytes: Int)

    private val kept = ArrayList<Slot>()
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
     * Offers a cover, with the picture's print when it could be decoded and the size it arrived as.
     *
     * A cover whose picture could not be decoded is not accepted: a tile with no picture is a hole in the grid, and the
     * caller's next candidate should have the place instead.
     */
    fun offer(cover: OnlineCover, print: CoverHash.Print?, bytes: Int = 0): Offer {
        if (print == null) return Offer(Verdict.REFUSED)
        if (alreadyKnown(cover)) return Offer(Verdict.REFUSED)
        val same = kept.indexOfFirst { CoverHash.same(it.print, print) }
        if (same >= 0) {
            // The same picture again. It only earns the place if it is the sharper copy, and the grid stays the same size.
            if (!sharper(print, bytes, kept[same])) return Offer(Verdict.REFUSED)
            kept[same] = Slot(cover, print, bytes)
            entries += entryOf(cover)
            addresses += cover.imageUrl
            return Offer(Verdict.REPLACED, same)
        }
        if (full) return Offer(Verdict.REFUSED)
        kept += Slot(cover, print, bytes)
        entries += entryOf(cover)
        addresses += cover.imageUrl
        return Offer(Verdict.TAKEN, kept.lastIndex)
    }

    /**
     * Whether a second copy of a picture already on the grid is the better copy: the larger picture wins, then the one
     * that arrived as more bytes, and a tie keeps the copy that is already there.
     */
    private fun sharper(print: CoverHash.Print, bytes: Int, than: Slot): Boolean {
        if (print.area != than.print.area) return print.area > than.print.area
        return bytes > than.bytes
    }

    private fun entryOf(cover: OnlineCover) = "${cover.service}:${cover.catalogueId}"
}
