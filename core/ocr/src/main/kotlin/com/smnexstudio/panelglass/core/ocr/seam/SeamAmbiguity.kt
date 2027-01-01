package com.smnexstudio.panelglass.core.ocr.seam

import com.smnexstudio.panelglass.core.model.GlyphMask
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.ReadState
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TextLine

/** One crossing of a boundary, with the ink it is made of: band indices, row-major, at the band's own width. */
data class SeamCrossingInk(val rect: IntRect, val pixels: IntArray = IntArray(0))

/**
 * Whether a boundary cut something the run has to carry, asked once both of its pages have been read.
 *
 * The question used to be asked of the ink alone: a boundary whose ink sat inside a balloon the reader found on one of
 * its pages was a cut. That is not enough, and the way it failed is the reason this pass exists in this shape. A balloon
 * whose box touches the page's edge is a balloon the page's edge ran into, and the join did not cut it - its text is
 * whole on one page, and carrying it would put a canvas around a line nobody cut. The rule is about what the join
 * separated, not about what happens to sit against it:
 *
 * 1. **Text across the join.** A line with half of itself on each page: a box that ends on the join on the page above and
 *    a box that starts on it on the page below, in the same columns. This is the case the whole pass exists for.
 * 2. **A container across the join, with text on both sides.** A balloon the page's edge ran into, holding lettering on
 *    the page above and lettering on the page below. The canvas carries the balloon and both halves of its line.
 * 3. **Anything else owns nothing.** Ink alone is art: a drawing cut by the join belongs to its page, and the page keeps
 *    it. A balloon touching the edge with its whole line on one page is not a cut for the same reason.
 *
 * Doubt resolves towards no unit here, which is the opposite of [SeamOwnership]: that pass answers what a crossing is
 * worth once the boundary is already a cut, and a false single owner reproduces the broken line. This pass decides
 * whether the join separated anything at all, and a false canvas is a page-sized unit over art.
 */
object SeamAmbiguity {

    /**
     * The letters in a region's text, by the one rule the whole seam pass counts by: letters and digits, nothing else.
     *
     * "CAPTAIN..." is seven, "P!" is one, and a line of punctuation is nothing however long it is drawn. One definition,
     * because the same number is asked in more than one place and they have to agree.
     */
    fun lettersIn(text: String): Int = text.count { it.isLetterOrDigit() }

    /**
     * One box the page's reader found: the kind it gave it, its text box, and the balloon around that text when it found
     * one. A balloon whose text neither half could read has no text box worth the name and only its container survives,
     * so the container is what the join is measured against.
     */
    data class Detected(
        val kind: RegionKind,
        val box: IntRect,
        val container: IntRect? = null,
        /**
         * The letters the reader got out of it: spaces and punctuation are not letters, and a sound effect has few.
         *
         * A region the reader could not read has none. A failure is not evidence of a line, so it counts as no text
         * rather than passing for want of a count.
         */
        val letters: Int = 0,
        /**
         * The lettering the reader found in it, in the page's own pixels.
         *
         * A unit is cleaned as one balloon, and the cleaner masks the lettering its region carries: without these it has
         * only a box, and it fills that box - which is the rectangle over the balloon that this pass exists to stop. The
         * page's own bubbles have had lines all along; the unit is given the same thing.
         */
        val lines: List<TextLine> = emptyList(),
        /** The glyphs the reader kept for it, in the page's own pixels, when it kept any. */
        val mask: GlyphMask? = null,
        /** The colour the lettering sits on, as the reader measured it: the balloon's own fill, dark bubbles included. */
        val bgColor: Int = 0xFFFFFFFF.toInt(),
        /** The colour the lettering is drawn in. */
        val fgColor: Int = 0xFF000000.toInt(),
        /** What the reader got out of it, so the unit's region says what the page's own region says. */
        val text: String = "",
        /** How the lettering sits in the box: the two facts the cleaner's glyph test reads off the region. */
        val angle: Float = 0f,
        val vertical: Boolean = false,
        /** Whether the reader could read it, which decides what the region is for. */
        val state: ReadState = ReadState.READ,
    ) {
        /** The space the run will letter or erase: the balloon when there is one, the text box otherwise. */
        val space: IntRect get() = container ?: box

        /** The reader found a balloon around this text, and a balloon is a line worth carrying however short it is. */
        val ballooned: Boolean get() = container != null
    }

    /**
     * The element the join cut, in each page's own rows: the box the unit's canvas has to cover.
     *
     * Page rows, not band rows, because the two boxes are on different pages and the band is the thing this extent is
     * meant to stop deciding: the canvas joins the two boxes at the join and the crop comes from there.
     */
    data class Extent(
        val above: IntRect,
        val below: IntRect,
        /**
         * The two boxes that answered, with their kind and their balloon: what the canvas is cleaned from.
         *
         * The boxes alone say where the element is; the cleaner needs to know what it is looking at - a balloon's colours
         * and its lettering's size - and that is the region the reader gave, not a rectangle. Kept here so the clean can
         * happen where the canvas is read, which is after both pages have been read.
         */
        val aboveRegion: Detected? = null,
        val belowRegion: Detected? = null,
    ) {
        /** How many rows the joined element is: the two boxes end to end, which is what the canvas has to hold. */
        val rows: Int get() = above.height + below.height

        /** The wider of the two boxes: the canvas is one rectangle, and the narrower side is paper either way. */
        val width: Int get() = maxOf(above.width, below.width)
    }

    /** Why a boundary was or was not carried, in one word a row can hold. */
    enum class Why {
        /** A line of text has half of itself on each page. */
        TEXT_ACROSS,

        /** A balloon the join cut, holding lettering on both sides of it. */
        CONTAINER_BOTH_SIDES,

        /** The join cut ink, and nothing the reader found holds it on both sides: art belongs to its page. */
        INK_ONLY,

        /** Nothing crossed the join at all. */
        NO_CROSSING,

        /**
         * The element is most of the page. It is carried, but on the strip band it was planned with rather than on a
         * canvas of its own, and the run says so in its log: a canvas that big is the page, and a unit that big is a
         * copy of the page with a line somewhere in it.
         */
        TOO_TALL,
    }

    /**
     * What the pass decided, and on what numbers.
     *
     * [count] is the letters the answering element carries - the larger of its two halves, never their sum, because the
     * join cuts one line and adding the halves would count it twice. [regions] is how many boxes answered, [components]
     * is the detector's own count of crossings, and [height] is the extent against the page.
     */
    data class Decision(
        val cut: Boolean,
        val why: Why,
        val count: Int = 0,
        val regions: Int = 0,
        val components: Int = 0,
        val height: Float = 0f,
        /** The element's box on each page, when the join cut one; null for no unit and for the strip fallback. */
        val extent: Extent? = null,
        /** The element was most of the page: the unit keeps the strip band, and the run logs it. */
        val fallbackToStrip: Boolean = false,
        /** How many rows the element is end to end, kept for the run's line even when it is not carried as a canvas. */
        val extentRows: Int = 0,
    )

    /**
     * Whether the join cut something worth carrying: a line with half of itself on each page, or a balloon the join cut
     * that holds lettering on both sides of it.
     *
     * [above] and [below] are the boxes the two pages' readers found, in their own page pixels, and [work] carries the
     * band's geometry, which is what says where the join sits in those pixels. [sfxTranslated] is the run's own sound
     * effect setting: when it replaces them, a sound effect is content like the rest and counts.
     */
    fun isCut(work: SeamPageWork, above: List<Detected>, below: List<Detected>, sfxTranslated: Boolean): Boolean =
        decide(work, above, below, sfxTranslated).cut

    /** The decision itself, with the reason, the numbers it was made on and the extent it carries. */
    fun decide(work: SeamPageWork, above: List<Detected>, below: List<Detected>, sfxTranslated: Boolean): Decision {
        // The join, in the upper page's own rows: the first row of the lower page is the row after it.
        val seam = work.band.abovePageHeight
        val a = above.filter { content(it, sfxTranslated) }
        val b = below.filter { content(it, sfxTranslated) }
        val crossed = work.crossings.isNotEmpty()
        // Nothing holds the join on both sides: the page keeps what the join cut. The count is zero and the word says
        // which of the two ways it came to nothing, because a chapter of art joins and a chapter of nothing are two
        // different chapters to look at.
        val nothing = Decision(false, if (crossed) Why.INK_ONLY else Why.NO_CROSSING, components = work.crossings.size)

        // The balloon first: a line cut across the join inside a balloon is a balloon the join cut, and the balloon is
        // both the canvas's extent and the answer to the floor a retry holds the unit's line to.
        val cut = containerBothSides(a, b, seam) ?: textAcross(a, b, seam) ?: return nothing
        // The extent is stretched to the join itself: a traced balloon stops a few rows inside the page's edge, and a
        // canvas joined on the trace rather than on the edge loses those rows between its two halves - the cut would then
        // fall a few rows away from the join it is meant to be, on both pages.
        val extent = cut.extent.copy(
            above = IntRect(cut.extent.above.left, cut.extent.above.top, cut.extent.above.right, seam),
            below = IntRect(cut.extent.below.left, 0, cut.extent.below.right, cut.extent.below.bottom),
        )
        val height = extent.rows.toFloat() / seam.coerceAtLeast(1)
        // Most of the page is not a canvas. The unit is still carried - the line is still cut - and it rides the strip
        // band it was planned with, which is what a unit did before the extent existed.
        if (extent.rows >= (seam * MOST_OF_THE_PAGE).toInt()) {
            return Decision(
                true, Why.TOO_TALL, cut.letters, cut.regions, work.crossings.size, height, null,
                fallbackToStrip = true, extentRows = extent.rows,
            )
        }
        return Decision(
            true, cut.why, cut.letters, cut.regions, work.crossings.size, height, extent,
            extentRows = extent.rows,
        )
    }

    /** What the pass found: the element, why it was carried, and the numbers its row keeps. */
    private class Cut(val why: Why, val extent: Extent, val letters: Int, val regions: Int)

    /**
     * A line of text with half of itself on each page, no balloon around it.
     *
     * The two halves end and start **on the join**, within [TOUCH_ROWS] rows of it, and they share at least
     * [MIN_SHARE] of the narrower one's columns. Asked as "each box is near its own edge and they overlap at all", two
     * separate bubbles at the two edges were merged into one unit carrying both texts run together.
     *
     * Lettering on the art is held to [MIN_LETTERS_ON_THE_ART], his own ladder: four letters is a word, and one to three
     * is what the reader makes of a sound effect it misread. A balloon is not held to it - see [containerBothSides].
     */
    private fun textAcross(a: List<Detected>, b: List<Detected>, seam: Int): Cut? {
        val ends = a.filter { it.box.bottom in (seam - TOUCH_ROWS)..seam }
        val starts = b.filter { it.box.top <= TOUCH_ROWS }
        return pair(ends, starts, { it.box })?.let { (x, y) ->
            val letters = maxOf(x.letters, y.letters)
            if (letters < MIN_LETTERS_ON_THE_ART) return null
            Cut(Why.TEXT_ACROSS, extentOf(x.box, y.box, x, y), letters, 2)
        }
    }

    /**
     * A balloon the join cut: one on each page reaching it, in the same columns.
     *
     * The pair of balloons is the cut, and the letters are not asked here. An unread half is exactly the case this pass
     * exists for - a line the reader could not read on one page is a line whose other half it could not see either - and
     * asking for letters on both sides dropped those joins, restored their boxes and left the two fragments translated
     * apart. The ladder is applied afterwards, to the line the canvas itself is read into: zero letters builds nothing,
     * one to three inside a balloon, four anywhere.
     *
     * A balloon whose box touches the page's edge with nothing on the other page is not this case: the page's edge ran
     * into it, the join cut nothing, and its whole line is on the page it is on.
     */
    private fun containerBothSides(a: List<Detected>, b: List<Detected>, seam: Int): Cut? {
        val ends = a.filter { it.ballooned && it.space.bottom >= seam - CONTAINER_TOUCH_ROWS }
        val starts = b.filter { it.ballooned && it.space.top <= CONTAINER_TOUCH_ROWS }
        return pair(ends, starts, { it.space })?.let { (x, y) ->
            Cut(Why.CONTAINER_BOTH_SIDES, extentOf(x.space, y.space, x, y), maxOf(x.letters, y.letters), 2)
        }
    }

    /** The two boxes with the best column overlap, when they share at least [MIN_SHARE] of the narrower one. */
    private fun pair(
        above: List<Detected>,
        below: List<Detected>,
        boxOf: (Detected) -> IntRect,
    ): Pair<Detected, Detected>? {
        var best: Pair<Detected, Detected>? = null
        var bestShare = 0f
        for (x in above) {
            val xb = boxOf(x)
            for (y in below) {
                val yb = boxOf(y)
                val shared = minOf(xb.right, yb.right) - maxOf(xb.left, yb.left)
                if (shared <= 0) continue
                val narrower = minOf(xb.width, yb.width)
                if (narrower <= 0) continue
                val share = shared.toFloat() / narrower
                if (share < MIN_SHARE || share <= bestShare) continue
                bestShare = share
                best = x to y
            }
        }
        return best
    }

    /** The two boxes as one element: the same columns on both pages, each page's own rows. */
    private fun extentOf(above: IntRect, below: IntRect, x: Detected, y: Detected): Extent = Extent(
        IntRect(minOf(above.left, below.left), above.top, maxOf(above.right, below.right), above.bottom),
        IntRect(minOf(above.left, below.left), below.top, maxOf(above.right, below.right), below.bottom),
        aboveRegion = x,
        belowRegion = y,
    )

    /** How far from the join a line's half may end or start and still be that line's half. */
    private const val TOUCH_ROWS = 2

    /**
     * How far from the join a balloon may stop and still be a balloon the join cut.
     *
     * Wider than a line's own tolerance on purpose: a balloon's outline is traced from its ink, and the trace stops where
     * the ink it followed stopped - two or three rows inside the page's edge is an ordinary trace, and a three-row gap
     * read as "not cut" left the fragments apart.
     */
    private const val CONTAINER_TOUCH_ROWS = 6

    /**
     * How many letters lettering on the art needs before it is worth a unit, his own ladder.
     *
     * Zero letters builds nothing anywhere; one to three build only inside a balloon; four build anywhere. A balloon is
     * not held to this floor - a balloon of one character is still a balloon - and this is the art's step of the ladder,
     * which a line across the join with no balloon around it has to meet.
     */
    private const val MIN_LETTERS_ON_THE_ART = 4

    /** How much of the narrower half the two halves must share to be one line rather than two at the two edges. */
    private const val MIN_SHARE = 0.5f

    /**
     * How much of the page an element may be before the unit keeps its strip band instead of a canvas of its own.
     *
     * Six tenths. Above it the canvas is the page, the crop is most of a page of pixels, and the join is a line
     * somewhere inside it: the strip band was planned for exactly that shape and is what the unit falls back to.
     */
    private const val MOST_OF_THE_PAGE = 0.6f

    /** Whether the run will translate or erase a box of this kind. */
    private fun content(box: Detected, sfxTranslated: Boolean): Boolean = when (box.kind) {
        RegionKind.ENCLOSED, RegionKind.CAPTION, RegionKind.FREE, RegionKind.IN_SCENE -> true
        RegionKind.SFX -> sfxTranslated
    }
}
