package com.smnexstudio.panelglass.core.ocr.seam

import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.TextNorm

/**
 * What the app's own detection found on the two strips of one seam.
 *
 * The seam detector says where something crosses; this is what says what it is. Step C wires it to the text detector the
 * app already runs: the comic text detector and its missed-text pass. Nothing here calls a model, so the ownership rules
 * are testable on their own.
 */
interface SeamTextSource {
    /** The text lines the app's detector found, in the joined strip's coordinates. */
    fun lines(above: EdgeImage, below: EdgeImage): List<SeamTextLine>

    /** Lettering the missed-text pass found and the line detector did not: empty when the pass is off or found nothing. */
    fun missedLettering(above: EdgeImage, below: EdgeImage): List<SeamTextLine>
}

/**
 * The ownership pass's thresholds.
 *
 * [enabled] is the switch, and it is the only one: the pass answers "no unit" until it is on, the same way an unset
 * [SeamConfig] makes the detector answer nothing. It is a flag of its own rather than a reading of the numbers below,
 * because a rule with no numbers left in it would otherwise read as "unset" and stop the whole pass in silence.
 *
 * [sfxUnits] whether crossing sound-effect lettering is carried at all.
 */
data class SeamOwnershipConfig(
    val enabled: Boolean = false,
    val sfxUnits: Boolean = false,
) {
    val isSet: Boolean get() = enabled

    companion object {
        val UNSET = SeamOwnershipConfig()

        /**
         * What the tests run on: sound effects left as artwork. [sfxUnits] is off here and nothing in the app turns it
         * on, so a sound-effect lettering unit is not built in production at all.
         */
        val PROVISIONAL = SeamOwnershipConfig(enabled = true, sfxUnits = false)
    }
}

/** Why a seam owns a unit. */
enum class SeamUnitSource {
    /** A text line's box reaches the seam row. */
    LINE_BOX,

    /** Two recognised lines sit against the row on either side: the text itself is split. */
    SPLIT_TEXT,


    /** Lettering the missed-text pass found, when sound effects are carried. */
    MISSED_LETTERING,
}

/** One seam unit: the line that crosses, and the two pages it belongs to. */
data class SeamUnit(val above: SeamPage, val below: SeamPage, val line: IntRect, val source: SeamUnitSource)

/**
 * The pass's answer: a unit, or why there is none.
 *
 * [shortLine] is the refusal the read pass makes for a line no balloon holds: the line did cross the seam, and it is too short to be
 * worth a unit of its own. The chapter's log counts them, because a chapter where a dozen were refused is a chapter
 * whose joins were mostly punctuation.
 */
data class SeamOwnershipResult(val unit: SeamUnit?, val reason: String, val shortLine: Boolean = false)

/**
 * Decides whether a detected seam owns a unit of its own.
 *
 * The rules, and the order the answers are weighed in:
 *
 * 1. Anything that does not cross owns nothing. A crossing is a crossing whether the detector read one element across
 *    it or several: the seam is one boundary however many things were sliced by it, and every one of them is a mark cut
 *    in two.
 * 2. A text line that sits on the ink that crosses is the unit's text, and its box is the unit's box.
 * 3. Two recognised lines that sit against the row on either side, overlapping horizontally, mean the text itself is
 *    split: the seam owns the pair's box. This is the case the unit exists for - the text is not on one page, it is one
 *    line with half of it on each - so it stands although neither half's box crosses the row.
 * 4. No text line holds the ink: no unit. Ink alone is art, and art belongs to its page. Whether the join separated
 *    anything at all is asked again once both pages are read, of the text the reader found on each of them - a balloon
 *    the join cut is a unit only when it holds lettering on both sides.
 * 5. Sound-effect lettering is artwork unless [SeamOwnershipConfig.sfxUnits] is on, and even then it owns the seam only
 *    when the missed-text pass actually found it. Nothing is guessed.
 *
 * The text candidates are weighed together rather than one at a time: the one nearest the seam is tried first, and at
 * the same distance a single line beats a pair of them. Length is not weighed here: [MIN_UNIT_CHARS] belongs to the pass
 * that reads the pages, because a balloon carries its lettering at any length and only that pass knows the balloons.
 *
 * Doubt resolves the other way here than it does in detection. Detection doubt means not cut, because a false cut costs
 * a whole element. Ownership doubt means unit, because a false unit costs one small item while a false single owner
 * reproduces the broken line this work exists to fix - and that doubt is about *which* text a crossing belongs to, never
 * about whether a crossing with no text on it is one.
 *
 * Length is not weighed here at all. A unit's text may be one character: the floor that keeps a stray mark from being a
 * unit is about a line no balloon holds, and the balloons are known after the read pass, not at the join. The unit is
 * built either way - the pass that reads the pages drops the ones the floor refuses, and it is the pass that knows. The
 * line is too short to be worth an item of its own, so the two pages keep their boxes as ordinary bubbles and the join
 * carries nothing. It is the only refusal that is not about ownership, which is why the result says so separately.
 */
object SeamOwnership {

    /**
     * The shortest line a unit carries when no balloon holds it: four characters, counted after the width is folded and
     * the punctuation, the whitespace and the symbols are dropped.
     *
     * The floor is not applied here. A balloon's lettering is carried at any length, and whether a unit sits in a balloon
     * is known only after the two pages are read - so the pass that reads them owns this number, and this is where it is
     * written down for it to use.
     *
     * It is not the only four in the seam pass: [SeamAmbiguity.MIN_LETTERS_ON_THE_ART] is the same number for the same
     * rule at the ambiguity judgement. The count itself is one function, [SeamAmbiguity.lettersIn], and every place that
     * asks how many letters a line has goes through it: the judgement, the read pass and the carried units. A change to
     * the count is a change in one place; a change to either four is a change to both.
     */
    const val MIN_UNIT_CHARS = 4

    /** How far from the seam row a split line's half may end or start and still be that line's half. */
    private const val SPLIT_TOUCH_ROWS = 2

    /** How much of the narrower half a split pair must share to be one line rather than two that sit at the edges. */
    private const val SPLIT_MIN_SHARE = 0.5f

    /**
     * Whether the reader's lines are one line cut in two by the join: one against the row on each side of it.
     *
     * The ink detector answers on shape alone, so a bubble whose outline is thin and whose fill is light can read clean
     * while its line is cut across the join. This is that boundary's second witness, and it is the same test the
     * ownership answer uses below - a line ending on the row and a line starting on it - so the two cannot disagree
     * about what counts as split text. Whether the two halves are one line is still [splitPair]'s question, with the
     * overlap it needs; this only says the boundary is worth deciding at all.
     */
    fun linesCrossTheJoin(lines: List<SeamTextLine>, seam: Int): Boolean =
        lines.any { it.rect.bottom in (seam - SPLIT_TOUCH_ROWS)..seam } &&
            lines.any { it.rect.top in seam..(seam + SPLIT_TOUCH_ROWS) }

    fun decide(
        candidate: SeamCandidate,
        above: EdgeImage,
        below: EdgeImage,
        config: SeamOwnershipConfig,
        source: SeamTextSource,
        /**
         * The lines the scan already found on these two strips, when the caller has them.
         *
         * The scan asks the text source to decide the boundary, and ownership needs the same lines a moment later. Handed
         * over, they are one detector pass per boundary and nothing kept between boundaries; without them the source is
         * asked here, which is what a caller that decided the boundary elsewhere does.
         */
        knownLines: List<SeamTextLine>? = null,
    ): SeamOwnershipResult {
        val verdict = candidate.verdict
        if (!config.isSet) return SeamOwnershipResult(null, "ownership thresholds unset")
        if (!verdict.isCut) {
            return SeamOwnershipResult(null, "not a cut: ${verdict.kind}")
        }
        val seam = above.height
        // An empty list handed in is not an answer: the scan only asks the line detector when the ink gives it something
        // to map, so a boundary the ink decided without asking carries an empty list that means "not asked", not "no
        // lines". Read as an answer it turned every such boundary into art before the text was ever looked at.
        val lines = knownLines?.takeIf { it.isNotEmpty() } ?: source.lines(above, below)

        // Every way this boundary can own a unit, taken together and ordered by how close each one sits to the seam row:
        // a line that sits on the ink the join cut, and two recognised lines against the row on either side. The
        // closest wins, and a line too short to be a unit does not refuse the boundary while another one here could
        // carry it - the refusal is the answer only when nothing is long enough.
        val candidates = ArrayList<OwnedLine>()
        for (line in lines) {
            val ink = crossingsUnder(line.rect, verdict) ?: continue
            // The box covers the line and the ink it carries: the unit is cropped as a picture, so a crop of the text
            // alone would leave the tail it was built for outside the crop.
            val box = ink.fold(line.rect) { acc, r -> acc.union(r) }
            // The distance is where the line sits, not where the crop reaches: a box grown to cover the ink would put
            // every line on the seam at zero and beat a pair that really is one line cut in two.
            candidates += OwnedLine(box, line.text, SeamUnitSource.LINE_BOX, distanceFromSeam(line.rect, seam))
        }
        splitPair(lines, seam)?.let { candidates += it }
        // The nearest first: a line with rows on both sides of the seam is at zero, a half that ends or starts on the
        // seam row is at one, and the gap grows from there. At the same distance a pair that genuinely forms one split
        // line beats either of its own halves - half a line's text is a worse unit than the pair's whole line - and both
        // beat ink alone. The pair can only tie with its own halves, never with a line that spans the join: that one is
        // nearer, which is what the distance is for.
        val ordered = candidates.sortedWith(compareBy({ it.distance }, { priorityOf(it.source) }))
        // No length floor here. How short a line may be and still be worth a unit is a question about the balloon it
        // sits in, and a balloon is not known until the two pages have been read: the pass that reads them refuses a
        // short line that no balloon holds, and carries a balloon's lettering at any length.
        ordered.firstOrNull()?.let { first ->
            return SeamOwnershipResult(SeamUnit(candidate.above, candidate.below, first.box, first.source), first.source.name.lowercase())
        }

        // Sound effects: artwork unless they are carried, and then only when the missed-text pass found them.
        if (config.sfxUnits) {
            val missed = source.missedLettering(above, below).firstOrNull { crossingsUnder(it.rect, verdict) != null }
            if (missed != null) return unit(missed.rect, SeamUnitSource.MISSED_LETTERING, candidate, missed.text)
        }

        // A line on each side of the join in the same columns, neither of them touching it: the case a balloon the join
        // cut leaves behind. Its lettering stops a few rows short of the edge on each page, so no line holds the ink that
        // crossed and the split pair's tolerance is not met either - and the balloon is still one line to letter, its
        // halves on the two pages. The unit here is a question, not an answer: the pass that reads both pages asks it of
        // the balloons and drops the ones that hold no lettering on one side, so a wrong question costs one answer and
        // no crop.
        bothSides(lines, seam)?.let { owned ->
            return SeamOwnershipResult(
                SeamUnit(candidate.above, candidate.below, owned.box, SeamUnitSource.LINE_BOX),
                "lettering on both sides of the join",
            )
        }

        // No text line holds the ink: no unit. Ink alone is art, and art belongs to its page - a unit built from a
        // crossing alone is a canvas around something nobody is going to letter, and on a page of speed lines it is the
        // whole page. Whether the join separated anything is asked again after both pages are read, of their own text.
        return SeamOwnershipResult(
            null,
            if (config.sfxUnits) {
                "art: no text line holds the crossing"
            } else {
                "art: no text line holds the crossing, and sound effects are not carried"
            },
        )
    }

    /**
     * A line on each side of the join, in the same columns, neither of them touching it - and every line between them
     * that shares those columns, the one crossing the join included.
     *
     * Read on pages 36 and 37 of his chapter 377: the balloon's line ends eight rows above the join on one page and starts
     * eight rows below it on the next, the balloon itself spans the join, and the ink that crossed is the balloon's
     * outline - which sits in the columns beside the lettering, not under it. Neither rule above answers it and the join
     * is still one line to letter.
     *
     * Lettering on one side only is not this case: that is a page's own balloon the edge ran into, and carrying it would
     * put a canvas around a line that was never cut. Nor is the unit decided here. What this answers is whether the join
     * is worth asking about; the balloon itself is the answer, and it is asked where the balloons are - the pass that
     * reads both pages, which carries the join only when one container on each side reaches it with lettering inside.
     */
    private fun bothSides(lines: List<SeamTextLine>, seam: Int): OwnedLine? {
        val ends = lines.filter { it.rect.bottom < seam }
        val starts = lines.filter { it.rect.top > seam }
        var best: OwnedLine? = null
        var bestShare = 0f
        for (a in ends) {
            for (b in starts) {
                val shared = minOf(a.rect.right, b.rect.right) - maxOf(a.rect.left, b.rect.left)
                if (shared <= 0) continue
                val narrower = minOf(a.rect.width, b.rect.width)
                if (narrower <= 0) continue
                val share = shared.toFloat() / narrower
                if (share < SPLIT_MIN_SHARE || share <= bestShare) continue
                bestShare = share
                // The pair is the outer two lines, and the lettering between them belongs to the same balloon: a box
                // built from the pair alone dropped the middle line's columns, which is the line that actually crosses
                // the join - on 60/61 it lost 30 columns on the left and 40 on the right, and the crop and the ignore
                // box were cut short by exactly that much. Every line whose rows sit between the pair and whose columns
                // meet theirs is in the unit.
                val columnLeft = maxOf(a.rect.left, b.rect.left)
                val columnRight = minOf(a.rect.right, b.rect.right)
                val inside = lines.filter { line ->
                    line.rect.top >= a.rect.top && line.rect.bottom <= b.rect.bottom &&
                        minOf(line.rect.right, columnRight) - maxOf(line.rect.left, columnLeft) > 0
                }.sortedBy { it.rect.top }
                val box = inside.fold(IntRect(a.rect.left, a.rect.top, a.rect.right, b.rect.bottom)) { acc, line ->
                    IntRect(
                        minOf(acc.left, line.rect.left), minOf(acc.top, line.rect.top),
                        maxOf(acc.right, line.rect.right), maxOf(acc.bottom, line.rect.bottom),
                    )
                }
                best = OwnedLine(
                    box,
                    inside.joinToString("") { it.text },
                    SeamUnitSource.LINE_BOX,
                    maxOf(distanceFromSeam(a.rect, seam), distanceFromSeam(b.rect, seam)),
                )
            }
        }
        return best
    }

    /** The unit a source named outright, when the missed-text pass found the lettering. */
    private fun unit(
        box: IntRect, source: SeamUnitSource, candidate: SeamCandidate, text: String,
    ): SeamOwnershipResult =
        SeamOwnershipResult(SeamUnit(candidate.above, candidate.below, box, source), source.name.lowercase())

    /**
     * Two recognised lines against the row on either side, which is the text itself split.
     *
     * The pair has to be one line's two halves and not two lines that happen to sit at the two page edges: both halves
     * end or start **on the seam row**, within [SPLIT_TOUCH_ROWS] rows of it, and they share at least
     * [SPLIT_MIN_SHARE] of the narrower one's columns. Asked as "each box is within the margin of its own row and they
     * overlap at all", two separate bubbles at the two edges were merged into one unit carrying both texts run together.
     *
     * What still gets through: two complete lines stacked exactly at the join, in the same columns - one page's last
     * line ending on its bottom row, the next page's first line starting on its top row, with the same width. Geometry
     * alone cannot tell that from one line cut in two, and the pair is carried as one unit; the review screen shows the
     * crop and the two texts, so it is visible before it is exported.
     *
     * The pair's distance is the further of its two halves from the seam, so a line whose own box contains the seam is
     * nearer and wins - a pair's box always contains the seam by construction, and reading its distance as zero made it
     * beat a genuine crossing line every time.
     */
    private fun splitPair(lines: List<SeamTextLine>, seam: Int): OwnedLine? {
        val aboveRow = lines.filter { it.rect.bottom in (seam - SPLIT_TOUCH_ROWS)..seam }
        val belowRow = lines.filter { it.rect.top in seam..(seam + SPLIT_TOUCH_ROWS) }
        var best: OwnedLine? = null
        var bestShare = 0f
        for (a in aboveRow) {
            for (b in belowRow) {
                val shared = minOf(a.rect.right, b.rect.right) - maxOf(a.rect.left, b.rect.left)
                if (shared <= 0) continue
                val narrower = minOf(a.rect.width, b.rect.width)
                if (narrower <= 0) continue
                val share = shared.toFloat() / narrower
                if (share < SPLIT_MIN_SHARE || share <= bestShare) continue
                bestShare = share
                val box = IntRect(
                    minOf(a.rect.left, b.rect.left), a.rect.top, maxOf(a.rect.right, b.rect.right), b.rect.bottom,
                )
                val distance = maxOf(distanceFromSeam(a.rect, seam), distanceFromSeam(b.rect, seam))
                best = OwnedLine(box, a.text + b.text, SeamUnitSource.SPLIT_TEXT, distance)
            }
        }
        return best
    }

    /**
     * Which candidate wins when two sit the same distance from the seam.
     *
     * A pair of halves beats either half alone - the pair's text is the whole line, one half's is not - and both beat a
     * line that merely has ink crossing it. A line whose box spans the join is never in this tie: it is nearer.
     */
    private fun priorityOf(source: SeamUnitSource): Int = when (source) {
        SeamUnitSource.SPLIT_TEXT -> 0
        SeamUnitSource.LINE_BOX -> 1
        SeamUnitSource.MISSED_LETTERING -> 2
    }

    /**
     * How far a box sits from the seam: zero only for a box with rows on both sides of it, one for a box that ends or
     * starts on the seam itself, and the gap in rows past that.
     *
     * "Contains the seam" has to mean rows on both sides. A half that ends exactly at the seam row is the boundary case
     * the split pair lives in: counted as containing the seam it sat at zero, tied with a line that really does span the
     * join, and - because a pair wins the tie - beat it.
     */
    private fun distanceFromSeam(box: IntRect, seam: Int): Int {
        if (box.top <= seam - 1 && box.bottom >= seam + 1) return 0
        val gap = maxOf(seam - box.bottom, box.top - seam, 0)
        return gap + 1
    }

    /** One line the boundary could own, and how close it sits to the seam: the order the candidates are tried in. */
    private class OwnedLine(val box: IntRect, val text: String, val source: SeamUnitSource, val distance: Int)

    /** Whether the box comes within [margin] rows of the seam row. */
    /**
     * The crossings [box] sits on, or null when it sits on none.
     *
     * A line does not have to reach the seam itself: what owns the boundary is the ink, and a line's box is only where
     * the detector says its text is. A line whose box stops a row short of the row is still the text of the mark the
     * join cut in two. What it must not be is a line somewhere else on the strip that happens to share its columns.
     */
    private fun crossingsUnder(box: IntRect, verdict: SeamVerdict): List<IntRect>? {
        val hit = verdict.components.map { it.rect }.filter { r ->
            val slack = maxOf(box.height, r.height)
            r.left < box.right && r.right > box.left && box.top <= r.bottom + slack && box.bottom >= r.top - slack
        }
        return hit.ifEmpty { null }
    }

}
