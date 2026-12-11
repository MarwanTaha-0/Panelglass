package com.smnexstudio.panelglass.feature.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What prepare-ahead is allowed to spend, by the connection the phone is on.
 *
 * The rule is deliberately narrow: a metered mobile connection is the only thing refused, and only while the setting
 * asks for Wi-Fi only. Everything else runs, a phone that cannot say included, because a missing answer must not cost
 * the reader a feature. The page on screen never comes through this decision at all.
 */
class PrefetchNetworkTest {

    @Test
    fun mobileDataIsRefusedWhileTheSettingAsksForWifi() {
        assertFalse(
            "prepare-ahead ran on mobile data with Wi-Fi only on",
            prefetchAllowed(wifiOnly = true, network = PrefetchNetwork.MOBILE),
        )
    }

    @Test
    fun wifiRuns() {
        assertTrue(prefetchAllowed(wifiOnly = true, network = PrefetchNetwork.WIFI))
    }

    /** "Always" is the setting's other answer: the pages below run on whatever the phone is on, mobile data included. */
    @Test
    fun alwaysMeansMobileDataToo() {
        assertTrue(prefetchAllowed(wifiOnly = false, network = PrefetchNetwork.MOBILE))
    }

    /**
     * The fail-open case: no permission, no active network, or a transport the platform will not name. A feature that
     * disappears because the app could not ask a question is worse than one that runs on a network it might have skipped.
     */
    @Test
    fun aPhoneThatCannotSayWhichNetworkItIsOnIsAllowed() {
        assertTrue(
            "an unanswerable network blocked prepare-ahead",
            prefetchAllowed(wifiOnly = true, network = PrefetchNetwork.UNKNOWN),
        )
    }

    /**
     * The hidden-window control is drawn only where prepare-ahead may run. On a refused network it is withheld in every
     * state it could have had, because a tap there would record an ask that nothing follows.
     */
    @Test
    fun theHiddenWindowControlIsWithheldOnANetworkPrepareAheadRefuses() {
        HiddenWindowOffer.entries.forEach { offer ->
            assertEquals(
                "the hidden-window control was drawn on a network prepare-ahead refuses: $offer",
                HiddenWindowOffer.NONE,
                hiddenWindowOfferOnNetwork(offer, prepareAheadMayRun = false),
            )
        }
    }

    /** On a network prepare-ahead runs on, the control keeps whatever state the site and its proof gave it. */
    @Test
    fun theHiddenWindowControlKeepsItsStateWhenPrepareAheadMayRun() {
        HiddenWindowOffer.entries.forEach { offer ->
            assertEquals(offer, hiddenWindowOfferOnNetwork(offer, prepareAheadMayRun = true))
        }
    }

    @Test
    fun ethernetAndUnnamedConnectionsAreNotMeteredMobile() {
        assertTrue(prefetchAllowed(wifiOnly = true, network = PrefetchNetwork.ETHERNET))
        assertTrue(prefetchAllowed(wifiOnly = true, network = PrefetchNetwork.OTHER))
    }
}
