package com.smnexstudio.panelglass.feature.browser

import com.smnexstudio.panelglass.core.model.IntRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Whether the page image translated whole says the same thing as the viewport capture of the same region. */
class PrefetchGateTest {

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

    @Test fun theLogLineCarriesTheSiteTheConfigAndTheResultInWesternDigits() {
        val line = prefetchLogLine("plain.example", "MLKIT", 1f, agrees = true, agreement = 0.9375f, pages = 1)
        assertEquals("prefetch site=plain.example engine=MLKIT scale=1.00 agrees=true agreement=0.938 pages=1", line)
    }

    @Test fun anOffscreenRenderOfAHiddenPageIsNeverTrusted() {
        // Chrome does not call requestAnimationFrame for a backgrounded page, so a canvas reader drawn on rAF can
        // render blank offscreen even when its text would have agreed.
        assertFalse(offscreenRenderTrustworthy("hidden", agrees = true))
        assertFalse(offscreenRenderTrustworthy("prerender", agrees = true))
        assertFalse(offscreenRenderTrustworthy("", agrees = true))
    }

    @Test fun anOffscreenRenderIsTrustedOnlyWhenThePageIsVisibleAndTheTextAgrees() {
        assertTrue(offscreenRenderTrustworthy("visible", agrees = true))
        assertFalse(offscreenRenderTrustworthy("visible", agrees = false))
        assertTrue(offscreenRenderTrustworthy("  visible  ", agrees = true))
    }

    @Test fun aHiddenRenderIsNeverUsedForAPageImage() {
        // A blank or half-drawn hidden render is the failure this guards: the page says nothing, so nothing is used.
        assertFalse(offscreenRenderUsable("https://plain.example/01.jpg", "hidden", "some text"))
        assertFalse(offscreenRenderUsable("https://plain.example/01.jpg", "visible", ""))
        assertFalse(offscreenRenderUsable("https://plain.example/01.jpg", "visible", "   "))
    }

    /**
     * A small scroll re-aims the window from the image under the middle of the screen, not from the last plan's.
     *
     * The plan used to be re-aimed from the identity it was last made for, so scrolling below the capture threshold left
     * the window on the page he had already read.
     */
    @Test fun thePlanIsAimedFromTheImageUnderTheMiddleOfTheScreen() {
        val first = IntRect(0, 0, 800, 1000)
        val second = IntRect(0, 1000, 800, 2000)
        val third = IntRect(0, 2000, 800, 3000)
        val rects = mapOf("a.jpg" to first, "b.jpg" to second, "c.jpg" to third)

        // A screen 1000 tall at scale 1: the middle of it is the page pixel 500 further down than the scroll.
        assertEquals("a.jpg", imageAtCentre(rects, scrollY = 0, viewportHeight = 1000, scale = 1f))
        assertEquals("b.jpg", imageAtCentre(rects, scrollY = 900, viewportHeight = 1000, scale = 1f))
        assertEquals("c.jpg", imageAtCentre(rects, scrollY = 2400, viewportHeight = 1000, scale = 1f))
        // Zoomed out, the same offset is further down the page: 1200 device pixels are 2400 page pixels at half scale.
        assertEquals("c.jpg", imageAtCentre(rects, scrollY = 700, viewportHeight = 1000, scale = 0.5f))
        // Where one image ends and the next begins, the next one holds the middle.
        assertEquals("b.jpg", imageAtCentre(rects, scrollY = 500, viewportHeight = 1000, scale = 1f))
        // Nothing the page has said: the caller keeps its own fallback rather than aiming at a guess.
        assertNull(imageAtCentre(emptyMap(), scrollY = 0, viewportHeight = 1000, scale = 1f))
    }

    /**
     * Two images over the middle are broken by how much of the screen each one holds.
     *
     * Both cover the middle point, and the old weight - how far the middle was inside each - was nothing for both, so the
     * first one in the map won: a strip overlapping a page's tail was aimed at as though it were the page.
     */
    @Test fun theImageHoldingMoreOfTheMiddleWinsOverOneThatMerelyTouchesIt() {
        val page = IntRect(0, 0, 800, 3000)
        val strip = IntRect(0, 900, 800, 1100)
        // The strip is listed first, which is what the old weight fell back to.
        val rects = mapOf("strip.jpg" to strip, "page.jpg" to page)

        assertEquals("page.jpg", imageAtCentre(rects, scrollY = 0, viewportHeight = 2000, scale = 1f))

        // Two over the same band of the screen: the wider one holds more of it, and the narrow strip beside the page is
        // not the page. Height alone weighed them the same.
        val wide = IntRect(0, 900, 800, 1100)
        val narrow = IntRect(0, 900, 100, 1100)
        assertEquals(
            "wide.jpg",
            imageAtCentre(mapOf("narrow.jpg" to narrow, "wide.jpg" to wide), scrollY = 0, viewportHeight = 2000, scale = 1f),
        )
    }

    @Test fun aDrawnRenderOfARealPageIsUsed() {
        assertTrue(offscreenRenderUsable("https://plain.example/01.jpg", "visible", "the page's own words"))
    }

    @Test fun aRenderIsNotUsedForSomethingThatIsNotALoadablePage() {
        // A canvas page below the screen has no URL of its own: the hidden window has nothing to open.
        assertFalse(offscreenRenderUsable("canvas#3", "visible", "the page's own words"))
        assertFalse(offscreenRenderUsable("https://plain.example/01.jpg", null, null))
    }

    /**
     * A strip that read nothing is the page's own answer unless this second stopped it.
     *
     * The strip path marked every cause a fault, so a page whose lettering is gone at the strip's own width, and a page
     * the engine found no lines on, filed nothing on every check: the site was never judged at all, and he was told
     * nothing about a site that really cannot prepare ahead.
     */
    @Test fun aStripThatReadNothingIsThePagesAnswerUnlessThisSecondStoppedIt() {
        assertFalse(
            "a strip the engine found no lines on is the page's answer",
            stripReadIsFault(moved = false, translated = true, blank = true, cached = false),
        )
        assertTrue(
            "a yield is this second's",
            stripReadIsFault(moved = true, translated = true, blank = true, cached = false),
        )
        assertTrue(
            "a read that stopped is this second's",
            stripReadIsFault(moved = false, translated = false, blank = true, cached = false),
        )
        assertTrue(
            "a cache-only read never asked the engine",
            stripReadIsFault(moved = false, translated = true, blank = true, cached = true),
        )
        assertFalse(stripReadIsFault(moved = false, translated = true, blank = false, cached = false))
    }

    /**
     * A mixed read is one window from the cache out of three, and that is what the reader's own line answers.
     *
     * The fault flag's tests above take `cached` as a given; this is the number behind it. The reader used to ask
     * whether *every* window came from the cache, so a strip of three with one replayed from it - no text in that one -
     * was a full measurement and filed a verdict about the site from a page it had half read.
     */
    @Test fun oneWindowFromTheCacheIsEnoughToMakeTheReadNoMeasurement() {
        assertTrue("a mixed read was called no cached read at all", readFromCache(hits = 1, read = 3))
        assertFalse("a mixed read was called a cache-only read", readOnlyFromCache(hits = 1, read = 3))
        assertTrue(readFromCache(hits = 3, read = 3))
        assertTrue(readOnlyFromCache(hits = 3, read = 3))
        assertFalse(readFromCache(hits = 0, read = 3))
        assertFalse(readOnlyFromCache(hits = 0, read = 3))
        // Nothing read is not a cached read: there was no window to replay.
        assertFalse(readFromCache(hits = 0, read = 0))
        assertFalse(readOnlyFromCache(hits = 0, read = 0))
        assertTrue(
            "a blank mixed read was called a measurement of the site",
            stripReadIsFault(moved = false, translated = true, blank = true, cached = readFromCache(hits = 1, read = 3)),
        )
    }
}
