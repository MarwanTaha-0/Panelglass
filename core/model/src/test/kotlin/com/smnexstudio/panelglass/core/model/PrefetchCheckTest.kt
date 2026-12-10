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

    @Test fun aCheckMadeAtAnotherZoomIsNotEvidence() {
        val checks = setOf(prefetchEntry("plain.example", "MLKIT", 1f, agrees = false))
        assertEquals(PrefetchVerdict.UNCHECKED, prefetchVerdict(checks, "plain.example", "MLKIT", 1.4f))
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
        // And another zoom is another question.
        assertEquals(PrefetchVerdict.UNCHECKED, offscreenVerdict(checks, "plain.example", "MLKIT", 1.4f))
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
        // And another zoom is another question.
        assertFalse(prefetchCannotFetch(checks, "canvas.example", "MLKIT", 1.4f))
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
