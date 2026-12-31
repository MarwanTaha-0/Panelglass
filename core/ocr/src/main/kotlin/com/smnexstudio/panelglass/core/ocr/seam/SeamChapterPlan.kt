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
class SeamChapterPlan(private val work: Map<Int, SeamPageWork>, private val ignores: Map<Int, List<IntRect>>) {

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
     * Records the answer for one host page: true when a crossing sits in a balloon the reader found, and the record of
     * why and on what numbers, so a row can carry the decision rather than only its outcome.
     */
    fun judge(pageIndex: Int, cut: Boolean, record: String = "", why: SeamAmbiguity.Why? = null) {
        // Every boundary is answered, not only the ambiguous ones: whether a crossing sits in a balloon is the question
        // the short-line floor asks too, and a boundary with one crossing has an answer to it like any other. What the
        // answer is *used* for is the caller's business - an ambiguous boundary is dropped on it, a single-crossing one
        // keeps its unit and only lends the answer to the floor.
        if (work[pageIndex] == null) return
        judged[pageIndex] = cut
        if (why != null) reasons[pageIndex] = why
        if (record.isNotEmpty()) records[pageIndex] = record
    }

    /**
     * Why the boundary was answered the way it was: a balloon holds the ink, the line was long enough, it was not, the
     * run does not carry sound effects, or nothing crossed.
     *
     * Kept beside the answer because the answer is one bit and the reasons are not: a boundary that owns a unit because
     * a balloon holds it and a boundary that owns one because its line was long enough are the same `true`, and only the
     * second one is a line the reader could have invented.
     */
    fun judgedWhy(pageIndex: Int): SeamAmbiguity.Why? = reasons[pageIndex]

    /** What the verdict was made on, for the page that hosts the unit; empty when nothing was recorded. */
    fun judgedRecord(pageIndex: Int): String = records[pageIndex].orEmpty()

    /** The answer for one host page, or null when its boundary was never judged. */
    fun judgedCut(pageIndex: Int): Boolean? = judged[pageIndex]

    /** The host pages whose boundary is ambiguous and still unanswered: what a run reports and leaves as it is. */
    fun unjudged(): List<Int> = work.filterValues { it.ambiguous }.keys.filter { it !in judged }.sorted()

    /** The boxes the page's detector must ignore, in the page's own rows. */
    fun ignoreFor(pageIndex: Int): List<IntRect> = ignores[pageIndex].orEmpty()

    /** The unit this page carries, or null when it carries none. */
    fun workFor(pageIndex: Int): SeamPageWork? = work[pageIndex]

    val isEmpty: Boolean get() = work.isEmpty() && ignores.isEmpty()

    /** How many units the chapter carries: one per host page, and the number a run reports finding. */
    val unitCount: Int get() = work.size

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
    val work = HashMap<Int, SeamPageWork>()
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
        work[aboveIndex] = SeamPageWork(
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
