package com.smnexstudio.panelglass.feature.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The reader's menu, on the one item that was drawn where it could not work.
 *
 * "Add to sites" was shown whenever the page was not a site yet, and a private window never registers one, so the item
 * was always there and always did nothing: the view model answers null for a private window and writes nothing. An item
 * that is offered and cannot work is worse than no item, because the tap reads as the app failing.
 */
class AddToSitesTest {

    @Test
    fun aPrivateWindowNeverOffersIt() {
        assertFalse(
            "a private window offered an item that would have written the address it is not allowed to keep",
            offersAddToSites(privateWindow = true, hasSite = false),
        )
    }

    @Test
    fun anOrdinaryWindowOffersItForAPageThatIsNotASite() {
        assertTrue(offersAddToSites(privateWindow = false, hasSite = false))
    }

    @Test
    fun anOrdinaryWindowDoesNotOfferItForASiteItAlreadyHas() {
        assertFalse(offersAddToSites(privateWindow = false, hasSite = true))
    }
}
