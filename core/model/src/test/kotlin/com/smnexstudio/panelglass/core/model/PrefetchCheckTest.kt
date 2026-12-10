package com.smnexstudio.panelglass.core.model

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
}
