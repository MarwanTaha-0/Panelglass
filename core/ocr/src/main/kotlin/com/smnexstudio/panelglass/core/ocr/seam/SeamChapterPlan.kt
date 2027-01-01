package com.smnexstudio.panelglass.core.ocr.seam

import com.smnexstudio.panelglass.core.model.IntRect

/**
 * One page's seam work: the boxes its detector gives up, and the unit it carries as its last item.
 *
 * [band] and [tight] are what the caller needs to cut the crop: the joined strip the unit came from, and the box inside
 * it that is the element plus its margin. The unit's key is the caller's to build, because it carries the engine, the
 * languages and the fonts, which a plan made from a scan knows nothing about.
 */
data class SeamPageWork(
    val band: SeamBandGeometry,
    val tight: IntRect,
    val unit: SeamUnit,
    /**
     * Every component that crossed the boundary, in band rows: what the verdict was decided on.
     *
     * Kept with the unit because the ambiguous verdict is answered later than the scan - once both pages have been read
     * and their own bubbles are known - and the answer needs the crossings, not only the line.
     */
    val crossings: List<SeamCrossingInk> = emptyList(),
    /** More than one line crossed: a cut only when the ink of one of [crossings] sits in something the run will letter. */
    val ambiguous: Boolean = false,
    /**
     * The element the join cut, in each page's own rows, once both pages have been read and the answer was asked.
     *
     * Null until then, and null for a unit that falls back to the strip band because the element is most of the page:
     * the canvas that covers it is the page, and a page-sized unit is a copy of the page with a line inside it.
     */
    val extent: SeamAmbiguity.Extent? = null,
)

/**
 * A chapter's seams, bound to the pages they belong to.
 *
 * The host page is the page **above** the join: it is the one that carries the unit as its last item and the one whose
 * request gives the element up. The page below gives up its own half of the element too - a line cut in two has ink on
 * both pages - but it carries nothing.
 *
 * A page with no seam answers an empty list and null, which is every page today: the plan is built only when the scan
 * found something, and an empty plan is the app as it behaves now.
 */
class SeamChapterPlan(work: Map<Int, List<SeamPageWork>>, private val ignores: Map<Int, List<IntRect>>) {

    /** The plan as it stands: the scan's units, and the extent each boundary was answered with once it was asked. */
    private val work: MutableMap<Int, List<SeamPageWork>> = LinkedHashMap(work)

    /**
     * The answer to each ambiguous boundary, once both of its pages have been read.
     *
     * The verdict is asked after the scan and after the read pass, because it is asked about the balloons the reader
     * found on the two pages - and those are known only once both pages have been read. A boundary nothing answered
     * (the page below was never read this run) is absent, and the caller says so rather than reading absence as "art".
     */
    private val judged = HashMap<Int, Boolean>()
    private val reasons = HashMap<Int, SeamAmbiguity.Why>()

    /** Why each judged boundary was judged the way it was: the reason, the count and the detector's own numbers. */
    private val records = HashMap<Int, String>()

    /**
     * Records the answer for one host page: whether the join separated anything, and the record of why and on what
     * numbers, so a row can carry the decision rather than only its outcome.
     *
     * The answer is asked once both of its pages have been read, and it decides every boundary rather than only the ones
     * with more than one crossing: a line with half of itself on each page, or a balloon the join cut with a balloon on
     * the other side of it, is a cut, and nothing else is.
     */
    fun judge(pageIndex: Int, cut: Boolean, record: String = "", why: SeamAmbiguity.Why? = null) {
        // Every boundary is answered, not only the ambiguous ones: whether a crossing sits in a balloon is the question
        // the short-line floor asks too, and a boundary with one crossing has an answer to it like any other. What the
        // answer is *used* for is the caller's business - an ambiguous boundary is dropped on it, a single-crossing one
        // keeps its unit and only lends the answer to the floor.
        if (work[pageIndex].isNullOrEmpty()) return
        judged[pageIndex] = cut
        if (why != null) reasons[pageIndex] = why
        if (record.isNotEmpty()) records[pageIndex] = record
    }

    /**
     * Why the boundary was answered the way it was: a line across the join, a balloon the join cut, ink with no text on
     * it, nothing across at all, or an element so tall it keeps its strip band.
     *
     * Kept beside the answer because the answer is one bit and the reasons are not: a join carried because a balloon was
     * cut in two and one carried because a line on the art was long enough are the same `true`, and they are not the same
     * thing to look at when a chapter's units come out wrong.
     */
    fun judgedWhy(pageIndex: Int): SeamAmbiguity.Why? = reasons[pageIndex]

    /** What the verdict was made on, for the page that hosts the unit; empty when nothing was recorded. */
    fun judgedRecord(pageIndex: Int): String = records[pageIndex].orEmpty()

    /** The answer for one host page, or null when its boundary was never judged. */
    fun judgedCut(pageIndex: Int): Boolean? = judged[pageIndex]

    /** The host pages whose boundary is ambiguous and still unanswered: what a run reports and leaves as it is. */
    fun unjudged(): List<Int> = work.filterValues { list -> list.any { it.ambiguous } }.keys.filter { it !in judged }.sorted()

    /**
     * Records the element a boundary cut: the box its unit's canvas covers on each of the two pages.
     *
     * Asked once per boundary, at the end of the read pass, and written over every unit the boundary carries - the extent
     * is about the join, and a page can host more than one unit on it. A boundary with no unit is not in the plan and
     * this does nothing for it.
     */
    fun recordExtent(pageIndex: Int, extent: SeamAmbiguity.Extent?) {
        val units = work[pageIndex] ?: return
        work[pageIndex] = units.map { unit ->
            if (extent == null) {
                // No extent: the unit keeps the strip band the scan planned for it, which is the fallback for an element
                // that is most of the page and the shape every unit had before the canvas existed.
                unit.copy(extent = null)
            } else {
                // The unit's band becomes the element's own rows, and its box the whole of them: the crop, the layer and
                // the split are all cut in the band, so a unit whose band is the canvas needs no other change anywhere.
                // The band stays as wide as the page the canvas is read from - a canvas and a band of two different widths
                // are two different rectangles, and every require() in the seam helpers compares them - and the unit's box
                // is the element's own columns inside it. That box is also what the export places the strip by, so the
                // lettering and the cleaned half land on the element's columns and not at the page's left edge.
                unit.copy(
                    extent = extent,
                    band = SeamBandGeometry(
                        width = unit.band.width,
                        rows = extent.rows,
                        seamRowInBand = extent.above.height,
                        abovePageHeight = unit.band.abovePageHeight,
                    ),
                    tight = IntRect(
                        extent.above.left.coerceIn(0, unit.band.width - 1),
                        0,
                        extent.above.right.coerceIn(1, unit.band.width),
                        extent.rows,
                    ),
                )
            }
        }
    }

    /** The boxes the page's detector must ignore, in the page's own rows. */
    fun ignoreFor(pageIndex: Int): List<IntRect> = ignores[pageIndex].orEmpty()

    /**
     * The units this page carries, in the order they were planned; empty when it carries none.
     *
     * A list and not one unit: a page is the host of the boundary below it, and one boundary can cut more than one element
     * - two balloons over one join is a page of a comic, not a fault. Each unit carries its own box and its own crop, and
     * the page's request carries them one after the other.
     */
    fun workFor(pageIndex: Int): List<SeamPageWork> = work[pageIndex].orEmpty()

    val isEmpty: Boolean get() = work.isEmpty() && ignores.isEmpty()

    /** How many units the chapter carries: the number a run reports finding, and one more than a page can host. */
    val unitCount: Int get() = work.values.sumOf { it.size }

    /** How many pages gave a box up for a unit: the page above the join and, when it has ink, the page below it. */
    val pageCount: Int get() = ignores.size

    companion object {
        val EMPTY = SeamChapterPlan(emptyMap(), emptyMap())
    }
}

/**
 * Binds a chapter's seams to the pages they belong to.
 *
 * [pageIndex] says where a [SeamPage] sits in the chapter, because the scan walks the pages and the translation walks
 * them again: a page the scan saw but the chapter no longer holds is a seam nothing is decided about, not a failure.
 * [stripRows] is the scan's own strip height, which is what the band was cut with, and [marginPx] is the margin the
 * unit's crop keeps around the element.
 *
 * A boundary whose ownership answered no unit is not in the plan: the pages keep their text and nothing rides.
 */
fun planChapterSeams(
    hits: List<Pair<SeamCandidate, SeamOwnershipResult>>,
    pageIndex: (SeamPage) -> Int?,
    stripRows: Int,
    marginPx: Int,
): SeamChapterPlan {
    if (hits.isEmpty() || stripRows <= 0) return SeamChapterPlan.EMPTY
    val work = HashMap<Int, MutableList<SeamPageWork>>()
    val ignores = HashMap<Int, MutableList<IntRect>>()
    for ((candidate, ownership) in hits) {
        val unit = ownership.unit ?: continue
        val aboveIndex = pageIndex(candidate.above) ?: continue
        val belowIndex = pageIndex(candidate.below) ?: continue
        val aboveRows = stripRows.coerceAtMost(candidate.above.height)
        val belowRows = stripRows.coerceAtMost(candidate.below.height)
        if (aboveRows <= 0 || belowRows <= 0) continue
        val band = SeamBandGeometry(
            width = minOf(candidate.above.width, candidate.below.width),
            rows = aboveRows + belowRows,
            seamRowInBand = aboveRows,
            abovePageHeight = candidate.above.height,
        )
        work.getOrPut(aboveIndex) { ArrayList() } += SeamPageWork(
            band = band,
            tight = tightBand(unit.line, band, marginPx),
            unit = unit,
            crossings = candidate.verdict.components.map { SeamCrossingInk(it.rect, it.pixels) },
            ambiguous = candidate.verdict.kind == SeamVerdict.Kind.AMBIGUOUS,
        )
        ignoreRegion(unit.line, band, above = true)?.let { ignores.getOrPut(aboveIndex) { ArrayList() } += it }
        ignoreRegion(unit.line, band, above = false)?.let { ignores.getOrPut(belowIndex) { ArrayList() } += it }
    }
    return SeamChapterPlan(work, ignores)
}
