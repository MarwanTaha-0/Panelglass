package com.smnexstudio.panelglass.feature.browser

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** One prepare-ahead check, from the page identity to the verdict a site is filed under. */
class PrefetchCheckTest {

    /**
     * The address the bytes came from is kept beside the identity, which a redirect can part from it.
     *
     * The identity is the page's own name for its image and the key a site's answer is filed under; the fetch follows
     * redirects, so the host that answered can be another one's.
     */
    @Test fun theFetchAddressIsKeptBesideTheIdentity() = runBlocking {
        val proof = PrefetchCheck(
            fetch = { true },
            translateWhole = { listOf("he turned around", "the door was open") },
        ).run(
            host = "site.example",
            identity = page,
            viewportText = viewport,
            fetchedUrl = { "https://cdn.example/moved/003.jpg" },
        )

        assertEquals(page, proof.identity)
        assertEquals("https://cdn.example/moved/003.jpg", proof.fetchedUrl)
    }

    /**
     * The address is this check's own, and it stays on an answer that is not a comparison.
     *
     * Read before the check ran, it named whatever had been fetched last - another page's address, or none - and kept only
     * on a compared result it was missing from every other answer, so a page that read no text lost the one fact that says
     * where its bytes came from.
     */
    @Test fun theAddressIsThisFetchesOwnAndStaysOnAnAnswerWithNoText() = runBlocking {
        var answered: String? = "https://cdn.example/previous-page.jpg"
        val moved = "https://cdn.example/moved/003.jpg"
        val proof = PrefetchCheck(
            fetch = { answered = moved; true },
            translateWhole = { emptyList() },
        ).run(host = "site.example", identity = page, viewportText = viewport, fetchedUrl = { answered })

        assertEquals("no-text", proof.reason)
        assertEquals(moved, proof.fetchedUrl)
    }

    /**
     * An answer that came from a fault of this second writes no verdict about the site.
     *
     * A verdict is a fact about a site that outlives the page it was measured on, so the three answers that are not
     * about the site - a fetch that failed while the page's images were still arriving, an engine that could not
     * translate the page image at all, and a "no text" that a broken render or a cache-only read produced - are named
     * here and filed nowhere.
     */
    @Test fun aFaultOfThisSecondIsNotAVerdictAboutTheSite() {
        assertEquals(
            "a fetch that failed while the image was arriving is this second's",
            "image-still-arriving",
            unmeasuredReason("fetch-failed", pending = 2, noTextIsFault = false),
        )
        assertEquals("image-still-arriving", unmeasuredReason("no-image", 1, false))
        assertEquals("engine-could-not-translate", unmeasuredReason("translate-failed", 0, false))
        assertEquals("no-text-from-a-fault", unmeasuredReason("no-text", 0, true))
    }

    /** And the answers that really are about the site keep writing one. */
    @Test fun anAnswerAboutTheSiteIsAVerdict() {
        assertNull(unmeasuredReason("compared", 0, false))
        assertNull(
            "a fetch that failed on a page that had finished loading is the site's answer",
            unmeasuredReason("fetch-failed", 0, false),
        )
        assertNull("a page with no text of its own is the page's answer", unmeasuredReason("no-text", 0, false))
        assertNull(unmeasuredReason("centre-empty", 0, false))
    }

    private val page = "https://cdn.example/ch1/003.jpg"
    private val viewport = "he turned around and the door was already open"

    @Test fun aCanvasIdentityIsNoImageAndNeverPasses() = runBlocking {
        var fetched = false
        val check = PrefetchCheck(fetch = { fetched = true; true }, translateWhole = { listOf(viewport) })
        val result = check.run("tiles.example", "canvas#1", viewport)
        assertFalse(result.agrees)
        assertEquals("no-image", result.reason)
        // Nothing was fetched or translated: a canvas has no bytes to compare.
        assertFalse(fetched)
    }

    @Test fun aFailedFetchIsADisagreement() = runBlocking {
        val check = PrefetchCheck(fetch = { false }, translateWhole = { listOf(viewport) })
        val result = check.run("plain.example", page, viewport)
        assertFalse(result.agrees)
        assertEquals("fetch-failed", result.reason)
    }

    @Test fun anEngineThatThrowsIsADisagreementNotACrash() = runBlocking {
        val check = PrefetchCheck(fetch = { true }, translateWhole = { error("engine refused") })
        val result = check.run("plain.example", page, viewport)
        assertFalse(result.agrees)
        assertEquals("translate-failed", result.reason)
    }

    @Test fun aTranslationWithNoTextIsADisagreement() = runBlocking {
        val check = PrefetchCheck(fetch = { true }, translateWhole = { emptyList() })
        val result = check.run("plain.example", page, viewport)
        assertFalse(result.agrees)
        assertEquals("no-text", result.reason)
    }

    /**
     * A spent key or a rate limit is not a page with no text, and it files no verdict on either path.
     *
     * The engine answers with a failure rather than throwing, and the reader handed that to the check as an empty
     * translation: a "no text" the report read as the site's own answer, so one rate-limited check wrote a permanent
     * refusal against the site. It is its own reason now, and the filing rule reads it as nothing measured.
     */
    @Test fun aSpentKeyIsNotAPageWithNoTextAndFilesNoVerdict() = runBlocking {
        val check = PrefetchCheck(fetch = { true }, translateWhole = { null })
        val result = check.run("plain.example", page, viewport)
        assertFalse(result.agrees)
        assertEquals("translate-failed", result.reason)
        assertEquals("engine-could-not-translate", unmeasuredReason(result.reason, pending = 0, noTextIsFault = false))
        // The ordinary check and the hidden window's own proof: neither may file a refusal for it.
        assertEquals(
            PrefetchFiling.NOTHING,
            prefetchFiling(result.reason, pending = 0, noTextIsFault = false, hidden = false, renderFailed = false),
        )
        assertEquals(
            PrefetchFiling.NOTHING,
            prefetchFiling(result.reason, pending = 0, noTextIsFault = false, hidden = true, renderFailed = false),
        )
    }

    /**
     * A hidden render that failed once does not stop the ordinary path from filing its answer.
     *
     * The render's failure is written where the bar's detail line lives, and a fetch that works does not clear that line:
     * read on the ordinary path, a stale "render-failed" made a comparison that ran and agreed file nothing, and the site
     * was paid for again on the next page.
     */
    @Test fun aStaleRenderFailureDoesNotStopTheOrdinaryPath() {
        assertEquals(
            PrefetchFiling.AGREEMENT,
            prefetchFiling("compared", 0, false, hidden = false, renderFailed = true),
        )
        assertEquals(
            PrefetchFiling.NOTHING,
            prefetchFiling("compared", 0, false, hidden = true, renderFailed = true),
        )
    }

    /** A fetch that failed still names the address it tried, so a report can say which page it is about. */
    @Test fun aFailedFetchStillNamesTheAddressItTried() = runBlocking {
        val tried = "https://cdn.example/moved/003.jpg"
        val check = PrefetchCheck(
            fetch = { false },
            translateWhole = { listOf(viewport) },
            fetchedUrl = { tried },
        )
        val result = check.run("site.example", page, viewport)

        assertEquals("fetch-failed", result.reason)
        assertEquals(tried, result.fetchedUrl)
    }

    /** And the answers that are about the site still file one, so the rule cannot quietly stop writing verdicts. */
    @Test fun anAnswerAboutTheSiteStillFilesAVerdict() {
        assertEquals(PrefetchFiling.AGREEMENT, prefetchFiling("compared", 0, false, hidden = false, renderFailed = false))
        assertEquals(PrefetchFiling.OFFSCREEN, prefetchFiling("compared", 0, false, hidden = true, renderFailed = false))
        assertEquals(PrefetchFiling.NO_FETCH, prefetchFiling("no-image", 0, false, hidden = false, renderFailed = false))
        // An image still arriving is this second's: no "nothing to fetch" is filed for it.
        assertEquals(PrefetchFiling.NOTHING, prefetchFiling("no-image", 2, false, hidden = false, renderFailed = false))
        assertEquals(PrefetchFiling.NOTHING, prefetchFiling("no-text", 0, true, hidden = false, renderFailed = false))
        assertEquals(PrefetchFiling.NOTHING, prefetchFiling("no-text", 0, true, hidden = true, renderFailed = false))
        assertEquals(PrefetchFiling.NOTHING, prefetchFiling("compared", 0, false, hidden = true, renderFailed = true))
        assertEquals(PrefetchFiling.NOTHING, prefetchFiling("centre-empty", 0, false, hidden = false, renderFailed = false))
        // A middle of the screen that is not on the page image measured nothing on the hidden window's path either: it
        // used to file a permanent offscreen refusal for it.
        assertEquals(PrefetchFiling.NOTHING, prefetchFiling("centre-empty", 0, false, hidden = true, renderFailed = false))
    }

    @Test fun theSameWordsFromBothPathsPassAndReportTheirAgreement() = runBlocking {
        val check = PrefetchCheck(fetch = { true }, translateWhole = { listOf("he turned around and", "the door was already open") })
        val result = check.run("plain.example", page, viewport)
        assertTrue(result.agrees)
        assertEquals(1f, result.agreement, 0.001f)
        assertEquals("compared", result.reason)
    }

    /**
     * Leaving the reader cancels the check. That is not the site failing it: a cancel reported as a disagreement was
     * filed as a permanent "never prepare ahead here", for a comparison that never ran.
     */
    @Test fun aCancelledCheckIsNotADisagreement() = runBlocking {
        val check = PrefetchCheck(
            fetch = { true },
            translateWhole = { throw kotlinx.coroutines.CancellationException("the reader was left") },
        )
        val thrown = runCatching { check.run("plain.example", page, viewport) }.exceptionOrNull()
        assertTrue("a cancel was reported as a verdict: $thrown", thrown is kotlinx.coroutines.CancellationException)
    }

    @Test fun oneDifferentWordInTenStillAgrees() = runBlocking {
        // The bar is three words in four, set from his own pages: 0.85 on the same picture through both paths, 0.20 and
        // 0.00 on pages where the hidden path read another one. One word in ten is the OCR noise the bar exists to
        // absorb, so this page is a match.
        val check = PrefetchCheck(
            fetch = { true },
            translateWhole = { listOf("he turned around and the door was already shut") },
        )
        val result = check.run("plain.example", page, viewport)
        assertTrue(result.agrees)
        assertTrue(result.agreement in 0.8f..0.95f)
    }

    @Test fun aDifferentPictureStillFailsTheSite() = runBlocking {
        // Three of four words missing is not OCR noise on the same art: it is another picture, and the bar must refuse it.
        val check = PrefetchCheck(fetch = { true }, translateWhole = { listOf("she opened the window quietly") })
        val result = check.run("plain.example", page, viewport)
        assertFalse(result.agrees)
        assertTrue(result.agreement < 0.25f)
    }
}
