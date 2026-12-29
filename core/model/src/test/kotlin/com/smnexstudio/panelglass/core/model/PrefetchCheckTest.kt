package com.smnexstudio.panelglass.core.model

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Which sites may prepare their pages ahead, and when a record stops counting. */
class PrefetchCheckTest {

    @Test fun aSiteThatWasNeverCheckedDoesNotPrefetch() {
        assertEquals(PrefetchVerdict.UNCHECKED, prefetchVerdict(emptySet(), "manhwa.example", "MLKIT", 1f))
    }

    @Test fun aSiteThatPassedTheCheckPrefetches() {
        val checks = setOf(prefetchEntry("plain.example", "MLKIT", 1f, agrees = true))
        assertEquals(PrefetchVerdict.TRUSTED, prefetchVerdict(checks, "plain.example", "MLKIT", 1f))
    }

    @Test fun aSiteThatFailedStaysRejectedAcrossRuns() {
        val checks = setOf(prefetchEntry("tiles.example", "MLKIT", 1f, agrees = false))
        assertEquals(PrefetchVerdict.REJECTED, prefetchVerdict(checks, "tiles.example", "MLKIT", 1f))
    }

    @Test fun aFailureWinsOverAPassOnTheSameConfig() {
        val checks = setOf(
            prefetchEntry("x.example", "MLKIT", 1f, agrees = true),
            prefetchEntry("x.example", "MLKIT", 1f, agrees = false),
        )
        assertEquals(PrefetchVerdict.REJECTED, prefetchVerdict(checks, "x.example", "MLKIT", 1f))
    }

    @Test fun aCheckMadeWithAnotherModelIsNotEvidence() {
        val checks = setOf(prefetchEntry("plain.example", "QWEN", 1f, agrees = true))
        assertEquals(PrefetchVerdict.UNCHECKED, prefetchVerdict(checks, "plain.example", "MLKIT", 1f))
    }

    @Test fun aCheckMadeInAnotherZoomBandIsNotEvidence() {
        val checks = setOf(prefetchEntry("plain.example", "MLKIT", 1f, agrees = false))
        assertEquals(PrefetchVerdict.UNCHECKED, prefetchVerdict(checks, "plain.example", "MLKIT", 2.5f))
        assertEquals(PrefetchVerdict.UNCHECKED, prefetchVerdict(checks, "plain.example", "MLKIT", 0.8f))
    }

    /**
     * The three bands and their edges, which is Marwan's call: a check at 1.4 is evidence at 1.0 and at 2.0 (the middle
     * band's own ends) and says nothing at 0.99 or at 2.01.
     */
    @Test fun aCheckCoversItsWholeBandAndStopsAtItsEdges() {
        val checks = setOf(prefetchEntry("plain.example", "MLKIT", 1.4f, agrees = true))
        assertEquals(PrefetchVerdict.TRUSTED, prefetchVerdict(checks, "plain.example", "MLKIT", 1f))
        assertEquals(PrefetchVerdict.TRUSTED, prefetchVerdict(checks, "plain.example", "MLKIT", 2f))
        assertEquals(PrefetchVerdict.TRUSTED, prefetchVerdict(checks, "plain.example", "MLKIT", 1.99f))
        assertEquals(PrefetchVerdict.UNCHECKED, prefetchVerdict(checks, "plain.example", "MLKIT", 0.99f))
        assertEquals(PrefetchVerdict.UNCHECKED, prefetchVerdict(checks, "plain.example", "MLKIT", 2.01f))
    }

    /** Each band is its own answer: a pass below 1 says nothing at 1.0, and one above 2 says nothing at 2.0. */
    @Test fun theThreeBandsAreTheirOwnAnswers() {
        val low = setOf(prefetchEntry("a.example", "MLKIT", 0.8f, agrees = true))
        val middle = setOf(prefetchEntry("a.example", "MLKIT", 1f, agrees = true))
        val high = setOf(prefetchEntry("a.example", "MLKIT", 2.5f, agrees = true))
        assertEquals(PrefetchVerdict.TRUSTED, prefetchVerdict(low, "a.example", "MLKIT", 0.5f))
        assertEquals(PrefetchVerdict.UNCHECKED, prefetchVerdict(low, "a.example", "MLKIT", 1f))
        assertEquals(PrefetchVerdict.TRUSTED, prefetchVerdict(middle, "a.example", "MLKIT", 2f))
        assertEquals(PrefetchVerdict.UNCHECKED, prefetchVerdict(middle, "a.example", "MLKIT", 2.5f))
        assertEquals(PrefetchVerdict.TRUSTED, prefetchVerdict(high, "a.example", "MLKIT", 2.01f))
        assertEquals(PrefetchVerdict.UNCHECKED, prefetchVerdict(high, "a.example", "MLKIT", 2f))
    }

    /** A pinch inside one band files no second record: the band keeps one answer, replaced as it is re-measured. */
    @Test fun aSecondZoomInTheSameBandKeepsOneRecord() = runBlocking {
        val entries = mutableSetOf<String>()
        val record = StoredPrefetchRecord(
            checks = { entries.toSet() },
            save = { host, engine, scale, agrees ->
                val stale = "$host|$engine|${prefetchScaleKey(scale)}|"
                entries.removeAll { it.startsWith(stale) && it.substringAfterLast('|') in setOf("pass", "fail") }
                entries += prefetchEntry(host, engine, scale, agrees)
            },
            saveOffscreen = { _, _, _, _ -> },
            saveNoFetch = { _, _, _ -> },
        )
        record.record("plain.example", "MLKIT", 1.1f, agrees = true)
        record.record("plain.example", "MLKIT", 1.9f, agrees = true)
        assertEquals(1, entries.size, "a zoom inside the same band filed a second record")
        record.record("plain.example", "MLKIT", 2.5f, agrees = true)
        assertEquals(2, entries.size, "a zoom in another band did not file its own record")
    }

    @Test fun aSiteRejectedUnderOneModelIsCheckedAgainUnderAnother() {
        val checks = setOf(prefetchEntry("tiles.example", "QWEN", 1f, agrees = false))
        assertEquals(PrefetchVerdict.UNCHECKED, prefetchVerdict(checks, "tiles.example", "MLKIT", 1f))
    }

    @Test fun aBlankHostIsUncheckedRatherThanTrusted() {
        assertEquals(
            PrefetchVerdict.UNCHECKED,
            prefetchVerdict(setOf(prefetchEntry("", "MLKIT", 1f, true)), "", "MLKIT", 1f),
        )
    }

    @Test fun aPrivateSessionChecksAgainNextTimeBecauseNothingWasSaved() = runBlocking {
        val first = MemoryPrefetchRecord()
        first.record("plain.example", "MLKIT", 1f, agrees = true)
        assertEquals(PrefetchVerdict.TRUSTED, first.verdict("plain.example", "MLKIT", 1f))
        // A new private window starts from nothing, which is the cost he accepted for leaving no trace.
        val next = MemoryPrefetchRecord()
        assertEquals(PrefetchVerdict.UNCHECKED, next.verdict("plain.example", "MLKIT", 1f))
    }

    @Test fun aPrivateRecordCannotReachTheStoreEvenByMistake() = runBlocking {
        var writes = 0
        val stored = StoredPrefetchRecord(
            checks = { emptySet() },
            save = { _, _, _, _ -> writes++ },
            saveOffscreen = { _, _, _, _ -> writes++ },
            saveNoFetch = { _, _, _ -> writes++ },
        )
        stored.record("plain.example", "MLKIT", 1f, agrees = true)
        assertEquals(1, writes)
        // The private record has no store to write to: recording through it leaves the stored one untouched.
        MemoryPrefetchRecord().record("tiles.example", "MLKIT", 1f, agrees = false)
        assertEquals(1, writes)
        assertEquals(PrefetchVerdict.UNCHECKED, stored.verdict("tiles.example", "MLKIT", 1f))
    }

    @Test fun aStoredRecordReplacesAnEarlierVerdictForTheSameConfig() = runBlocking {
        val entries = mutableSetOf<String>()
        val stored = StoredPrefetchRecord(
            checks = { entries.toSet() },
            save = { host, engine, scale, agrees ->
                val stale = "$host|$engine|${prefetchScaleKey(scale)}|"
                entries.removeAll { it.startsWith(stale) && it.substringAfterLast('|') in setOf("pass", "fail") }
                entries += prefetchEntry(host, engine, scale, agrees)
            },
            saveOffscreen = { host, engine, scale, agrees ->
                val stale = "$host|$engine|${prefetchScaleKey(scale)}|"
                entries.removeAll { it.startsWith(stale) && it.substringAfterLast('|').startsWith("offscreen-") }
                entries += offscreenEntry(host, engine, scale, agrees)
            },
            saveNoFetch = { host, engine, scale ->
                val stale = "$host|$engine|${prefetchScaleKey(scale)}|"
                entries.removeAll { it.startsWith(stale) && it.substringAfterLast('|') in setOf("pass", "fail", "nofetch") }
                entries += noFetchEntry(host, engine, scale)
            },
        )
        stored.record("plain.example", "MLKIT", 1f, agrees = false)
        assertEquals(PrefetchVerdict.REJECTED, stored.verdict("plain.example", "MLKIT", 1f))
        stored.record("plain.example", "MLKIT", 1f, agrees = true)
        assertEquals(PrefetchVerdict.TRUSTED, stored.verdict("plain.example", "MLKIT", 1f))
    }

    @Test fun aHiddenWindowPassIsNotAnIdentityPass() {
        // The two verdicts answer different questions, so one can never stand in for the other.
        val checks = setOf(offscreenEntry("plain.example", "MLKIT", 1f, agrees = true))
        assertEquals(PrefetchVerdict.TRUSTED, offscreenVerdict(checks, "plain.example", "MLKIT", 1f))
        assertEquals(PrefetchVerdict.UNCHECKED, prefetchVerdict(checks, "plain.example", "MLKIT", 1f))
        val identity = setOf(prefetchEntry("plain.example", "MLKIT", 1f, agrees = true))
        assertEquals(PrefetchVerdict.UNCHECKED, offscreenVerdict(identity, "plain.example", "MLKIT", 1f))
    }

    @Test fun aFailedHiddenWindowCheckStopsThatConfigOnly() {
        val checks = setOf(
            prefetchEntry("plain.example", "MLKIT", 1f, agrees = true),
            offscreenEntry("plain.example", "MLKIT", 1f, agrees = false),
        )
        assertEquals(PrefetchVerdict.REJECTED, offscreenVerdict(checks, "plain.example", "MLKIT", 1f))
        // A hidden window that cannot draw this site does not take away the path the site already passed.
        assertEquals(PrefetchVerdict.TRUSTED, prefetchVerdict(checks, "plain.example", "MLKIT", 1f))
        // And another band is another question: 2.5 is over the middle band's own end.
        assertEquals(PrefetchVerdict.UNCHECKED, offscreenVerdict(checks, "plain.example", "MLKIT", 2.5f))
    }

    @Test fun oneVerdictLandingDoesNotClearTheOther() = runBlocking {
        val entries = mutableSetOf<String>()
        val stored = StoredPrefetchRecord(
            checks = { entries.toSet() },
            save = { host, engine, scale, agrees ->
                val stale = "$host|$engine|${prefetchScaleKey(scale)}|"
                entries.removeAll { it.startsWith(stale) && it.substringAfterLast('|') in setOf("pass", "fail") }
                entries += prefetchEntry(host, engine, scale, agrees)
            },
            saveOffscreen = { host, engine, scale, agrees ->
                val stale = "$host|$engine|${prefetchScaleKey(scale)}|"
                entries.removeAll { it.startsWith(stale) && it.substringAfterLast('|').startsWith("offscreen-") }
                entries += offscreenEntry(host, engine, scale, agrees)
            },
            saveNoFetch = { host, engine, scale ->
                val stale = "$host|$engine|${prefetchScaleKey(scale)}|"
                entries.removeAll { it.startsWith(stale) && it.substringAfterLast('|') in setOf("pass", "fail", "nofetch") }
                entries += noFetchEntry(host, engine, scale)
            },
        )
        stored.recordOffscreen("plain.example", "MLKIT", 1f, agrees = true)
        stored.record("plain.example", "MLKIT", 1f, agrees = true)
        assertEquals(PrefetchVerdict.TRUSTED, stored.offscreenVerdict("plain.example", "MLKIT", 1f))
        assertEquals(PrefetchVerdict.TRUSTED, stored.verdict("plain.example", "MLKIT", 1f))
    }

    @Test fun aSiteWithNothingToFetchIsItsOwnAnswer() {
        val checks = setOf(noFetchEntry("canvas.example", "MLKIT", 1f))
        // It prepares nothing, so it reads as refused to the prepare path...
        assertEquals(PrefetchVerdict.REJECTED, prefetchVerdict(checks, "canvas.example", "MLKIT", 1f))
        // ...but it is the one case the reader offers the hidden window on, so the two must not be confused.
        assertTrue(prefetchCannotFetch(checks, "canvas.example", "MLKIT", 1f))
        val disagreed = setOf(prefetchEntry("tiles.example", "MLKIT", 1f, agrees = false))
        assertEquals(PrefetchVerdict.REJECTED, prefetchVerdict(disagreed, "tiles.example", "MLKIT", 1f))
        assertFalse(prefetchCannotFetch(disagreed, "tiles.example", "MLKIT", 1f))
        // And another band is another question.
        assertFalse(prefetchCannotFetch(checks, "canvas.example", "MLKIT", 2.5f))
    }

    @Test fun theNewestIdentityAnswerReplacesTheOldOne() = runBlocking {
        val entries = mutableSetOf<String>()
        val stored = StoredPrefetchRecord(
            checks = { entries.toSet() },
            save = { host, engine, scale, agrees ->
                val stale = "$host|$engine|${prefetchScaleKey(scale)}|"
                entries.removeAll { it.startsWith(stale) && it.substringAfterLast('|') in setOf("pass", "fail", "nofetch") }
                entries += prefetchEntry(host, engine, scale, agrees)
            },
            saveOffscreen = { _, _, _, _ -> },
            saveNoFetch = { host, engine, scale ->
                val stale = "$host|$engine|${prefetchScaleKey(scale)}|"
                entries.removeAll { it.startsWith(stale) && it.substringAfterLast('|') in setOf("pass", "fail", "nofetch") }
                entries += noFetchEntry(host, engine, scale)
            },
        )
        stored.recordNoFetch("canvas.example", "MLKIT", 1f)
        assertTrue(prefetchCannotFetch(entries.toSet(), "canvas.example", "MLKIT", 1f))
        // A later image check on the same config answers the same question and takes its place.
        stored.record("canvas.example", "MLKIT", 1f, agrees = true)
        assertFalse(prefetchCannotFetch(entries.toSet(), "canvas.example", "MLKIT", 1f))
        assertEquals(PrefetchVerdict.TRUSTED, stored.verdict("canvas.example", "MLKIT", 1f))
    }
}
