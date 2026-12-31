package com.smnexstudio.panelglass.feature.studio.translate

import com.smnexstudio.panelglass.core.model.RunLog

/**
 * How many units a run met and what became of each: the denominator behind the seam pass' numbers.
 *
 * Measurement only, and it is kept that way on purpose. It holds counts, it writes one line per unit to the run's log, and
 * it formats one summary line at the end of a chapter. Nothing in the pass, in cleaning, in carrying, in a retry or in
 * storage reads it back: no call site passes it into a decision, and the same page run with it on and with it off produces
 * the same result, which a test pins.
 */
internal class SeamExposure {

    /** What became of one unit. Every unit a page pass meets is counted as exactly one of these. */
    enum class Kind(val word: String) {
        /** A unit this page built and sent: the case the pass' own exposure line was written for. */
        NOT_STORED("not-stored"),

        /** A unit its boundary owned and the pass built nothing for: art the verdict removed, or a box the scan dropped. */
        ART_REMOVED("art-removed"),

        /** A unit this page already had stored, so nothing was asked for it again. */
        STORED("stored"),

        /** A unit another page carried into this one. */
        CARRIED("carried"),

        /** A unit he asked for again from its row. */
        RETRY("retry"),
    }

    private val counts = LinkedHashMap<Kind, Int>()
    private var on = true

    /** Turned off by a test that runs the same page twice: what the pass does must not depend on this. */
    fun off() {
        on = false
    }

    fun reset() {
        counts.clear()
    }

    /**
     * One unit, counted and named in the run's log.
     *
     * [detail] is the rest of the line when the caller has one to add; the kinds that are already described by a line of
     * their own pass none.
     */
    fun record(kind: Kind, page: Int, detail: String = "") {
        if (!on) return
        counts[kind] = (counts[kind] ?: 0) + 1
        val rest = if (detail.isEmpty()) "" else ", $detail"
        RunLog.add("seam: exposure page $page kind=${kind.word}$rest")
    }

    fun count(kind: Kind): Int = counts[kind] ?: 0

    val total: Int get() = counts.values.sum()

    /** The chapter's denominator in one line: every kind named, so the total can be read against its parts. */
    fun summary(): String =
        "seam: exposure units " +
            Kind.values().joinToString(" ") { "${it.word}=${count(it)}" } +
            " total=$total"
}
