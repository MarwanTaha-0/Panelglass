package com.smnexstudio.panelglass.feature.studio.translate

import com.smnexstudio.panelglass.core.model.RunLog

/**
 * How many units a chapter's pass met and what became of each: the denominator behind the seam pass' numbers.
 *
 * A **unit**, not an encounter. The same unit rides several pages - it is recorded on the page that hosts it and again on
 * every page that carries it - and it is counted once, under the first thing that happened to it, keyed by the id the
 * engine's replies carry it under.
 *
 * The scope is the pass, and the summary says so: these are the units one pass met, not every unit in the chapter. A
 * retry is his press on a row, outside any pass, so it is not in this count at all - it is written to the run's log at
 * the moment it happens ([retried]), which is the only place it can be reported without landing in another chapter's
 * summary or being counted a second time when the next pass meets the same unit.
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

        /** A unit the verdict called art: a crossing outside every balloon, which the page keeps. */
        ART_REMOVED("art-removed"),

        /** A unit the detector merged into a neighbouring region, so its box went to the page and nothing was built. */
        MERGED("merged"),

        /** A unit this page already had stored, so nothing was asked for it again. */
        STORED("stored"),

        /** A unit another page carried into this one, first met there. */
        CARRIED("carried"),
    }

    private val kinds = LinkedHashMap<String, Kind>()
    private var on = true

    /** Turned off by a test that runs the same page twice: what the pass does must not depend on this. */
    fun off() {
        on = false
    }

    /** A new pass: the units it meets are its own. */
    fun reset() {
        kinds.clear()
    }

    /** The chapter has been reported: nothing of it is left to count. */
    fun nextChapter() {
        kinds.clear()
    }

    /**
     * One unit, counted once and named in the run's log.
     *
     * [detail] is the rest of the line when the caller has one to add. A unit seen again - the same id on another page -
     * is not counted again and is not written again.
     */
    fun record(kind: Kind, unitId: String, page: Int, detail: String = "") {
        if (!on || unitId.isEmpty()) return
        if (kinds.putIfAbsent(unitId, kind) != null) return
        val rest = if (detail.isEmpty()) "" else ", $detail"
        RunLog.add("seam: exposure page $page kind=${kind.word}$rest")
    }

    /**
     * A unit he asked for again from its row, said where it happens.
     *
     * This is not a chapter count: the retry is his press, it happens between passes, and the pass that follows it may
     * meet the same unit again. It gets a line of its own, with the unit and the page that hosts it, so a retry can be
     * read in the log where it belongs instead of in a summary that would have to guess which chapter it was his in.
     */
    fun retried(unitId: String, hostPage: Int) {
        if (!on) return
        RunLog.add("seam: exposure retry unit=$unitId host page $hostPage")
    }

    fun count(kind: Kind): Int = kinds.count { it.value == kind }

    /** The units this pass met: one number, so the parts can be read against it. */
    val total: Int get() = kinds.size

    /** The pass' denominator in one line: every kind named, so the total can be read against its parts. */
    fun summary(): String =
        "seam: exposure units this pass met " +
            Kind.values().joinToString(" ") { "${it.word}=${count(it)}" } +
            " total=$total"
}
