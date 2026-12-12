package com.smnexstudio.panelglass.feature.browser

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** One prepare-ahead check, from the page identity to the verdict a site is filed under. */
class PrefetchCheckTest {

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

    @Test fun oneDifferentWordInTenFailsTheSite() = runBlocking {
        val check = PrefetchCheck(
            fetch = { true },
            translateWhole = { listOf("he turned around and the door was already shut") },
        )
        val result = check.run("plain.example", page, viewport)
        assertFalse(result.agrees)
        assertTrue(result.agreement in 0.8f..0.95f)
    }
}
