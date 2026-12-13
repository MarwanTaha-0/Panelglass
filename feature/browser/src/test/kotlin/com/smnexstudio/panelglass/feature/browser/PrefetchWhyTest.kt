package com.smnexstudio.panelglass.feature.browser

import com.smnexstudio.panelglass.core.model.PrefetchVerdict
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The one gate prepare-ahead is told about, in the order the reader passes them.
 *
 * The feature has five gates and each used to be a silent return, so a reader with one of them shut looked like a
 * feature that does nothing. The first shut gate is the one named, because it is the one he can open first.
 */
class PrefetchWhyTest {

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
}
