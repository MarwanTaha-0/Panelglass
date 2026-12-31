package com.smnexstudio.panelglass.feature.studio.translate

import com.smnexstudio.panelglass.core.model.RunLog

/**
 * How many units a chapter's pass met and what became of each: the denominator behind the seam pass' numbers.
 *
 * A **unit**, not an encounter. The same unit rides several pages - it is recorded on the page that hosts it and again on
 * every page that carries it - and it is counted once, under the first thing that happened to it, keyed by the id the
 * engine's replies carry it under. A retry is a unit too, and it is counted apart: he asks for one outside the pass, so it
 * would otherwise be wiped by the next pass' reset before any summary could report it.
 *
 * Measurement only, and it is kept that way on purpose: it holds counts, it writes one line per unit to the run's log, and
 * it formats one summary line when the chapter is reported. Nothing in the pass, in cleaning, in carrying, in a retry or
 * in storage reads it back: no call site passes it into a decision, and the same page run with it on and with it off
 * produces the same result, which a test pins.
 */
internal class SeamExposure {

    /** What became of one unit. Every unit a pass meets is counted once, under one of these. */
    enum class Kind(val word: String) {
        /** A unit this page built and sent: the case the pass' own exposure line was written for. */
        NOT_STORED("not-stored"),

        /** A unit the verdict or the scan took out before anything was built for it. */
        ART_REMOVED("art-removed"),

        /** A unit this page already had stored, so nothing was asked for it again. */
        STORED("stored"),

        /** A unit another page carried into this one, first met there. */
        CARRIED("carried"),

        /** A unit he asked for again from its row. */
        RETRY("retry"),
    }

    private val kinds = LinkedHashMap<String, Kind>()
    private val retries = LinkedHashSet<String>()
    private var on = true

    /** Turned off by a test that runs the same page twice: what the pass does must not depend on this. */
    fun off() {
        on = false
    }

    /**
     * A new chapter's pass: the units it meets are its own.
     *
     * The retries are not cleared here. A retry is his press on a row, outside any pass, and a pass that started after it
     * would wipe it before the summary it belongs to was ever written.
     */
    fun reset() {
        kinds.clear()
    }

    /** The chapter has been reported: the retries it carried are closed with it. */
    fun nextChapter() {
        kinds.clear()
        retries.clear()
    }

    /**
     * One unit, counted once and named in the run's log.
     *
     * [detail] is the rest of the line when the caller has one to add. A unit seen again - the same id on another page,
     * or a second retry of the same row - is not counted again and is not written again.
     */
    fun record(kind: Kind, unitId: String, page: Int, detail: String = "") {
        if (!on || unitId.isEmpty()) return
        val first = if (kind == Kind.RETRY) retries.add(unitId) else kinds.putIfAbsent(unitId, kind) == null
        if (!first) return
        val rest = if (detail.isEmpty()) "" else ", $detail"
        RunLog.add("seam: exposure page $page kind=${kind.word}$rest")
    }

    fun count(kind: Kind): Int =
        if (kind == Kind.RETRY) retries.size else kinds.count { it.value == kind }

    /** Units met and units retried: one number, so the parts can be read against it. */
    val total: Int get() = kinds.size + retries.size

    /** The chapter's denominator in one line: every kind named, so the total can be read against its parts. */
    fun summary(): String =
        "seam: exposure units " +
            Kind.values().joinToString(" ") { "${it.word}=${count(it)}" } +
            " total=$total"
}
