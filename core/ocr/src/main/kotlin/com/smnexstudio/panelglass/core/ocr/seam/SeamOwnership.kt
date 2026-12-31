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

        /** What the tests run on: no slack at the seam, and sound effects left as artwork. */
        val PROVISIONAL = SeamOwnershipConfig(enabled = true, sfxUnits = false)
    }
}

/** Why a seam owns a unit. */
enum class SeamUnitSource {
    /** A text line's box reaches the seam row. */
    LINE_BOX,

    /** No text line sits on the ink: the unit is the crossing itself, carried as the drawing it is. */
    CROSSING,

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
 * [shortLine] is the one refusal that is not about ownership: the line did cross the seam, and it is too short to be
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
 * 4. No text line on the ink: the unit is the crossing itself, with no text. A drawing cut by the join is still a mark
 *    cut in two, and the unit is what erases the join on both pages; whether it carries a line is a separate question
 *    from whether the boundary owns a unit at all.
 * 5. Sound-effect lettering is artwork unless [SeamOwnershipConfig.sfxUnits] is on, and even then it owns the seam only
 *    when the missed-text pass actually found it. Nothing is guessed.
 *
 * The text candidates are weighed together rather than one at a time: the one nearest the seam is tried first, and at
 * the same distance a single line beats a pair of them. A candidate under [MIN_UNIT_CHARS] does not refuse the boundary
 * while another one could carry it - but a boundary whose only text is under the floor owns no text unit, and the floor
 * is about text the unit would carry, not about the ink.
 *
 * Doubt resolves the other way here than it does in detection. Detection doubt means not cut, because a false cut costs
 * a whole element. Ownership doubt means unit, because a false unit costs one small item while a false single owner
 * reproduces the broken line this work exists to fix.
 *
 * One answer overrides the text rules: a line under [MIN_UNIT_CHARS] characters is not text a unit carries, whatever
 * rule found it. It does not take the ink with it - a boundary whose only text is under the floor still owns the
 * crossing, with no line. The
 * line is too short to be worth an item of its own, so the two pages keep their boxes as ordinary bubbles and the join
 * carries nothing. It is the only refusal that is not about ownership, which is why the result says so separately.
 */
object SeamOwnership {

    /**
     * The shortest line that owns a unit: four characters, counted after the width is folded and the punctuation, the
     * whitespace and the symbols are dropped. One number, one place - a line under it stays a bubble on its own page,
     * and a balloon's lettering is carried at any length.
     */
    const val MIN_UNIT_CHARS = 4

    /** How far from the seam row a split line's half may end or start and still be that line's half. */
    private const val SPLIT_TOUCH_ROWS = 2

    /** How much of the narrower half a split pair must share to be one line rather than two that sit at the edges. */
    private const val SPLIT_MIN_SHARE = 0.5f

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
        val lines = knownLines ?: source.lines(above, below)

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
            candidates += OwnedLine(box, line.text, SeamUnitSource.LINE_BOX, distanceFromSeam(box, seam))
        }
        splitPair(lines, seam)?.let { candidates += it }
        // The nearest first: a line with rows on both sides of the seam is at zero, a half that ends or starts on the
        // seam row is at one, and the gap grows from there. At the same distance a pair that genuinely forms one split
        // line beats either of its own halves - half a line's text is a worse unit than the pair's whole line - and both
        // beat ink alone. The pair can only tie with its own halves, never with a line that spans the join: that one is
        // nearer, which is what the distance is for.
        val ordered = candidates.sortedWith(compareBy({ it.distance }, { priorityOf(it.source) }))
        val first = ordered.firstOrNull { TextNorm.sfxKey(it.text).length >= MIN_UNIT_CHARS }
        if (first != null) {
            return SeamOwnershipResult(SeamUnit(candidate.above, candidate.below, first.box, first.source), first.source.name.lowercase())
        }
        ordered.firstOrNull()?.let { short ->
            val characters = TextNorm.sfxKey(short.text).length
            return SeamOwnershipResult(
                null, "short: the line is $characters character(s) once punctuation is dropped", shortLine = true,
            )
        }

        // Sound effects: artwork unless they are carried, and then only when the missed-text pass found them.
        if (config.sfxUnits) {
            val missed = source.missedLettering(above, below).firstOrNull { crossingsUnder(it.rect, verdict) != null }
            if (missed != null) return unit(missed.rect, SeamUnitSource.MISSED_LETTERING, candidate, missed.text)
        }

        // No text line on the ink at all: the unit is the crossing. A drawing cut by the join is still a mark cut in
        // two, and the unit is what erases the join on both pages. It carries no line, so it is never sent and never
        // drawn - but the boundary owns it, and a run that does not build it cannot clean the cut.
        val ink = verdict.components.maxByOrNull { it.area }?.rect
        if (ink != null) {
            return SeamOwnershipResult(
                SeamUnit(candidate.above, candidate.below, ink, SeamUnitSource.CROSSING), "crossing",
            )
        }
        return SeamOwnershipResult(
            null,
            if (config.sfxUnits) {
                "art: the verdict carries no crossing to build a unit from"
            } else {
                "art: the verdict carries no crossing to build a unit from, and sound effects are not carried"
            },
        )
    }

    /**
     * The unit, or the refusal of a line too short to be one.
     *
     * A line under [MIN_UNIT_CHARS] characters - counted after [TextNorm.sfxKey] folds the width and drops the
     * whitespace, the punctuation and the symbols - is not a unit at all: the join carries nothing worth a call, and the
     * two pages keep their boxes as ordinary bubbles. The rule lives here, where a unit is decided, rather than at the
     * request: a unit that is made and then not sent leaves the page's box given up for a line nothing draws.
     */
    private fun unit(
        box: IntRect, source: SeamUnitSource, candidate: SeamCandidate, text: String,
    ): SeamOwnershipResult {
        val characters = TextNorm.sfxKey(text).length
        if (characters < MIN_UNIT_CHARS) {
            return SeamOwnershipResult(
                null, "short: the line is $characters character(s) once punctuation is dropped", shortLine = true,
            )
        }
        return SeamOwnershipResult(SeamUnit(candidate.above, candidate.below, box, source), source.name.lowercase())
    }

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
        SeamUnitSource.CROSSING -> 3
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
