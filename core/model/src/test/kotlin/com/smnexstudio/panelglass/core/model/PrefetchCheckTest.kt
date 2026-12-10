package com.smnexstudio.panelglass.core.model

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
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
        val stored = StoredPrefetchRecord(checks = { emptySet() }) { _, _, _, _ -> writes++ }
        stored.record("plain.example", "MLKIT", 1f, agrees = true)
        assertEquals(1, writes)
        // The private record has no store to write to: recording through it leaves the stored one untouched.
        MemoryPrefetchRecord().record("tiles.example", "MLKIT", 1f, agrees = false)
        assertEquals(1, writes)
        assertEquals(PrefetchVerdict.UNCHECKED, stored.verdict("tiles.example", "MLKIT", 1f))
    }

    @Test fun aStoredRecordReplacesAnEarlierVerdictForTheSameConfig() = runBlocking {
        val entries = mutableSetOf<String>()
        val stored = StoredPrefetchRecord(checks = { entries.toSet() }) { host, engine, scale, agrees ->
            val stale = "$host|$engine|${prefetchScaleKey(scale)}|"
            entries.removeAll { it.startsWith(stale) }
            entries += prefetchEntry(host, engine, scale, agrees)
        }
        stored.record("plain.example", "MLKIT", 1f, agrees = false)
        assertEquals(PrefetchVerdict.REJECTED, stored.verdict("plain.example", "MLKIT", 1f))
        stored.record("plain.example", "MLKIT", 1f, agrees = true)
        assertEquals(PrefetchVerdict.TRUSTED, stored.verdict("plain.example", "MLKIT", 1f))
    }
}
