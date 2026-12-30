package com.smnexstudio.panelglass.feature.browser

import com.smnexstudio.panelglass.core.model.PrefetchVerdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The one gate prepare-ahead is told about, in the order the reader passes them.
 *
 * The feature has five gates and each used to be a silent return, so a reader with one of them shut looked like a
 * feature that does nothing. The first shut gate is the one named, because it is the one he can open first.
 */
class PrefetchWhyTest {

    /**
     * The bar offers `Check again` in every stop state where the answer can be asked for again, and only there.
     *
     * It was offered in three of them - a refusal, a site with no image to fetch, a hidden window that failed - and a
     * check that never ran, or a page that could not be prepared, left him with a line and nothing to press.
     */
    @Test
    fun theQuestionCanBeAskedAgainInEveryStopState() {
        for (why in listOf(
            PrefetchWhy.REJECTED, PrefetchWhy.CANNOT_FETCH, PrefetchWhy.HIDDEN_FAILED,
            PrefetchWhy.UNCHECKED, PrefetchWhy.PAGE_FAILED,
        )) {
            assertTrue("$why is a stop state and the bar offers no way out of it", offersCheckAgain(why))
        }
        // Working states, and the two answers he set himself, are not a question.
        for (why in listOf(
            PrefetchWhy.PREPARING, PrefetchWhy.CHECK_PENDING, PrefetchWhy.QUEUED, PrefetchWhy.READY,
            PrefetchWhy.IDLE, PrefetchWhy.OFF_IN_SETTINGS, PrefetchWhy.NETWORK, PrefetchWhy.NO_PAGES_LEFT,
            PrefetchWhy.NO_CHAPTER_IMAGES, PrefetchWhy.NO_CURRENT_IMAGE, PrefetchWhy.START_TRANSLATION,
            PrefetchWhy.READING_CHAPTER, null,
        )) {
            assertFalse("$why offered Check again over something that is not a question", offersCheckAgain(why))
        }
    }

    @Test
    fun zeroPagesIsTheSetting() {
        assertEquals(PrefetchWhy.OFF_IN_SETTINGS, prefetchReason(0, networkAllowed = false, verdict = PrefetchVerdict.UNCHECKED, cannotFetch = true))
    }

    @Test
    fun aMeteredConnectionIsTheNetwork() {
        assertEquals(PrefetchWhy.NETWORK, prefetchReason(3, networkAllowed = false, verdict = PrefetchVerdict.TRUSTED, cannotFetch = false))
    }

    /** Nothing to fetch is its own answer: the site cannot be prepared by image at all, which is not a disagreement. */
    @Test
    fun aSiteWithNoImageIsItsOwnAnswer() {
        assertEquals(PrefetchWhy.CANNOT_FETCH, prefetchReason(3, networkAllowed = true, verdict = PrefetchVerdict.REJECTED, cannotFetch = true))
    }

    @Test
    fun aRejectedSiteSaysSo() {
        assertEquals(PrefetchWhy.REJECTED, prefetchReason(3, networkAllowed = true, verdict = PrefetchVerdict.REJECTED, cannotFetch = false))
    }

    @Test
    fun anUncheckedSiteSaysSo() {
        assertEquals(PrefetchWhy.UNCHECKED, prefetchReason(3, networkAllowed = true, verdict = PrefetchVerdict.UNCHECKED, cannotFetch = false))
    }

    @Test
    fun aTrustedSiteOnAGoodConnectionIsPreparing() {
        assertEquals(PrefetchWhy.PREPARING, prefetchReason(3, networkAllowed = true, verdict = PrefetchVerdict.TRUSTED, cannotFetch = false))
    }

    /**
     * A check that could not run leaves the site unchecked, and never names a verdict it did not reach.
     *
     * A spent key or a rate limit came back as a failed comparison, so the line under the bar read `REJECTED` - and on
     * the hidden window's path `HIDDEN_FAILED` - for a site nothing had been measured on. The fault is named in the
     * detail line instead, and `Check again` is offered because the site is still unchecked.
     */
    @Test
    fun aFaultOfThisSecondIsNotARefusalOnTheBar() {
        val engine = "engine-could-not-translate"
        assertEquals(PrefetchWhy.UNCHECKED, prefetchWhyAfterCheck("translate-failed", hidden = false, unmeasured = engine))
        assertEquals(PrefetchWhy.UNCHECKED, prefetchWhyAfterCheck("translate-failed", hidden = true, unmeasured = engine))
        assertEquals(PrefetchWhy.UNCHECKED, prefetchWhyAfterCheck("no-text", hidden = true, unmeasured = "no-text-from-a-fault"))
        // The answers that are about the site keep their own words.
        assertEquals(PrefetchWhy.REJECTED, prefetchWhyAfterCheck("compared", hidden = false, unmeasured = null))
        assertEquals(PrefetchWhy.HIDDEN_FAILED, prefetchWhyAfterCheck("compared", hidden = true, unmeasured = null))
        assertEquals(PrefetchWhy.CANNOT_FETCH, prefetchWhyAfterCheck("no-image", hidden = false, unmeasured = null))
        assertEquals(PrefetchWhy.UNCHECKED, prefetchWhyAfterCheck("centre-empty", hidden = false, unmeasured = null))
        assertEquals(PrefetchWhy.UNCHECKED, prefetchWhyAfterCheck("centre-empty", hidden = true, unmeasured = null))
    }

    /**
     * A plan that stopped early says what stopped it, and does not leave the bar reading the chapter for good.
     *
     * The line is written before the page list is read, and the returns that follow - prepare-ahead off, a metered
     * connection, a scroll that outran the plan - left it there for the rest of the chapter.
     */
    @Test
    fun aPlanThatStoppedEarlyStillSaysWhy() {
        assertEquals(PrefetchWhy.OFF_IN_SETTINGS, prefetchWhyAfterPlan(prepareAheadOn = false, networkAllowed = true))
        assertEquals(PrefetchWhy.NETWORK, prefetchWhyAfterPlan(prepareAheadOn = true, networkAllowed = false))
        assertEquals(PrefetchWhy.IDLE, prefetchWhyAfterPlan(prepareAheadOn = true, networkAllowed = true))
    }

    /**
     * Reading the chapter for its text is a state of its own, and it is not a question the bar offers to ask again.
     *
     * The gate wrote a phone-log line and left the bar with the last thing it said, so a reader whose chapter was being
     * read looked like one whose prepare-ahead was doing nothing. It stops being that state the moment the scan is over:
     * nothing here remembers it, so the next capture's own gate decides.
     */
    @Test
    fun readingTheChapterIsAStateOfItsOwn() {
        assertEquals(PrefetchWhy.SCANNING, prefetchWhyWhileBusy(scanRunning = true, textHidden = false, onScreen = true))
        assertEquals(PrefetchWhy.SCANNING, prefetchWhyWhileBusy(scanRunning = false, textHidden = true, onScreen = true))
        assertNull(
            "nothing is being read",
            prefetchWhyWhileBusy(scanRunning = false, textHidden = false, onScreen = true),
        )
        // The line says the chapter is being read now, and a page he has left is not being read in front of him: the
        // wait still stops the plan, but the bar keeps what it last said rather than claiming a scan of another screen.
        assertNull(
            "the bar claimed a scan of a page that is off screen",
            prefetchWhyWhileBusy(scanRunning = true, textHidden = false, onScreen = false),
        )
        // The page's own text translation went to the background: the same wait, and the same silence about it.
        assertNull(
            "the bar claimed a reading of a hidden page that is off screen",
            prefetchWhyWhileBusy(scanRunning = false, textHidden = true, onScreen = false),
        )
        // Work in progress, not a stop: the bar does not offer to ask again over it.
        assertFalse(offersCheckAgain(PrefetchWhy.SCANNING))
    }

    /**
     * The wait and the line are two answers: the wait holds off screen, the line does not.
     *
     * A page that is being scanned or has been left is not prepared for, on screen or off it. The bar is told why only
     * while the page is in front of him, because that is the only time he can see it and the only time the words are
     * true.
     */
    @Test
    fun theWaitHoldsOffScreenAndTheLineDoesNot() {
        val scanning = busyGate(scanRunning = true, textHidden = false, onScreen = false)
        assertTrue("a scan off screen stopped being a wait", scanning.waits)
        assertNull("the bar claimed a scan off screen", scanning.why)

        val hiddenOffScreen = busyGate(scanRunning = false, textHidden = true, onScreen = false)
        assertTrue(hiddenOffScreen.waits)
        assertNull(hiddenOffScreen.why)

        val scanningOnScreen = busyGate(scanRunning = true, textHidden = false, onScreen = true)
        assertTrue(scanningOnScreen.waits)
        assertEquals(PrefetchWhy.SCANNING, scanningOnScreen.why)

        val idle = busyGate(scanRunning = false, textHidden = false, onScreen = true)
        assertFalse("an idle reader was called a wait", idle.waits)
        assertNull(idle.why)
    }

    /** Every state has words of its own, so the bar can never show one state's line for another. */
    @Test
    fun everyStateHasItsOwnWords() {
        val ids = PrefetchWhy.entries.map { prefetchWhyText(it) }
        // The new state is one of them: were it mapped to another state's words, two ids would be the same one.
        assertEquals("two states share one line", ids.size, ids.toSet().size)
        assertTrue(ids.none { it == 0 })
    }
}
