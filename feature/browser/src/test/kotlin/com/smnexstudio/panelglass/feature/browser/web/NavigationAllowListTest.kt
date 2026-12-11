package com.smnexstudio.panelglass.feature.browser.web

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The hosts the reader may move to by itself: the answer the bar remembers, and the way back out of it. A list of its
 * own for the answers that only have to hold in memory, and the real file for the one that has to outlive a restart.
 */
@RunWith(RobolectricTestRunner::class)
class NavigationAllowListTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Test fun aForgottenHostAsksAgain() {
        val list = NavigationAllowList()
        list.allow("elsewhere.example.org")
        assertTrue(list.allows("elsewhere.example.org"))

        list.forget("elsewhere.example.org")

        assertFalse("the host he forgot is not allowed any more", list.allows("elsewhere.example.org"))
    }

    /**
     * The bar names the host the page asked with, `www.` or not, and the Sites list names a saved address, whose host
     * drops the `www.`. Forgetting one spelling while the other stayed would leave the site allowed under a name no
     * screen shows, so both go.
     */
    @Test fun eitherSpellingOfTheSiteIsForgotten() {
        val storedWithWww = NavigationAllowList()
        storedWithWww.allow("www.elsewhere.example.org")
        storedWithWww.forget("elsewhere.example.org")
        assertFalse("the stored www. went with the bare name", storedWithWww.allows("www.elsewhere.example.org"))

        val storedBare = NavigationAllowList()
        storedBare.allow("elsewhere.example.org")
        storedBare.forget("WWW.Elsewhere.Example.ORG")
        assertFalse("the bare name went with the www. one", storedBare.allows("elsewhere.example.org"))
    }

    /** Forgetting is about one site, not the file: a second host on the same list keeps its answer. */
    @Test fun forgettingOneHostLeavesTheOthers() {
        val list = NavigationAllowList()
        list.allow("elsewhere.example.org")
        list.allow("ads.example.net")

        list.forget("elsewhere.example.org")

        assertTrue(list.allows("ads.example.net"))
    }

    /** Nothing to forget writes nothing: deleting a site that was never allowed must not rewrite the file. */
    @Test fun forgettingAHostThatWasNeverAllowedWritesNothing() {
        val writes = mutableListOf<Set<String>>()
        val list = NavigationAllowList(persist = { writes += it })

        list.forget("elsewhere.example.org")
        list.forget("")
        list.forget(null)

        assertTrue("wrote $writes", writes.isEmpty())
    }

    /** The ordinary window's list is the file: what one window forgets, the next one to open does not allow. */
    @Test fun theForgottenHostIsGoneFromTheFile() {
        NavigationAllowList.onDisk(app).allow("elsewhere.example.org")
        NavigationAllowList.onDisk(app).forget("elsewhere.example.org")

        assertFalse("a window opened after the forget reads the file", NavigationAllowList.onDisk(app).allows("elsewhere.example.org"))
    }
}
