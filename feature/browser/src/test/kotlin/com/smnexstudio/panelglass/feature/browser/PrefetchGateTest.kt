package com.smnexstudio.panelglass.feature.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules that decide whether a site may prepare its pages ahead, or keeps today's spinner. */
class PrefetchGateTest {

    @Test fun aSiteThatWasNeverCheckedDoesNotPrefetch() {
        assertEquals(
            PrefetchVerdict.UNCHECKED,
            prefetchVerdict(trusted = emptySet(), rejected = emptySet(), host = "manhwa.example"),
        )
    }

    @Test fun aSiteThatPassedTheCheckPrefetches() {
        assertEquals(
            PrefetchVerdict.TRUSTED,
            prefetchVerdict(trusted = setOf("plain.example"), rejected = emptySet(), host = "plain.example"),
        )
    }

    @Test fun aSiteThatFailedStaysRejectedAcrossRuns() {
        assertEquals(
            PrefetchVerdict.REJECTED,
            prefetchVerdict(trusted = emptySet(), rejected = setOf("tiles.example"), host = "tiles.example"),
        )
    }

    @Test fun aHostOnBothListsCountsAsRejected() {
        assertEquals(
            PrefetchVerdict.REJECTED,
            prefetchVerdict(trusted = setOf("x.example"), rejected = setOf("x.example"), host = "x.example"),
        )
    }

    @Test fun aBlankHostIsUncheckedRatherThanTrusted() {
        assertEquals(PrefetchVerdict.UNCHECKED, prefetchVerdict(setOf(""), emptySet(), host = ""))
    }

    @Test fun aFailedCheckCountsAsNoMatch() {
        assertFalse(prefetchAgrees(viewport = "", prefetched = "anything"))
        assertFalse(prefetchAgrees(viewport = "anything", prefetched = ""))
        assertFalse(prefetchAgrees(viewport = "   ", prefetched = "   "))
    }

    @Test fun theSameLineAtTwoResolutionsAgrees() {
        assertTrue(
            prefetchAgrees(
                viewport = "I never said that!  She turned away.",
                prefetched = "i never said that she turned away",
            ),
        )
    }

    @Test fun oneChangedWordInTenIsARejection() {
        // Nine of the viewport's ten words appear; the tenth is a different word, which is a different sentence.
        assertFalse(
            prefetchAgrees(
                viewport = "one two three four five six seven eight nine ten",
                prefetched = "one two three four five six seven eight nine eleven",
            ),
        )
    }

    @Test fun oneChangedWordInTwentyStillAgrees() {
        // The tolerated end: OCR noise on the same art, not a different sentence.
        val viewport = (1..20).joinToString(" ") { "w$it" }
        val prefetched = (1..19).joinToString(" ") { "w$it" } + " w99"
        assertTrue(prefetchAgrees(viewport, prefetched))
    }

    @Test fun theLogLineCarriesTheSiteAndTheResultInWesternDigits() {
        val line = prefetchLogLine("plain.example", agrees = true, agreement = 0.9375f, pages = 1)
        assertEquals("prefetch site=plain.example agrees=true agreement=0.938 pages=1", line)
    }
}
