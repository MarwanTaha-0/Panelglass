package com.smnexstudio.panelglass.core.data.prefs

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The hosts the reader may move to by itself: the answer the bar remembers, and the way back out of it. A window's own
 * list for the answers that only have to hold in memory, and the real file for the one that has to outlive a restart.
 */
@RunWith(RobolectricTestRunner::class)
class NavigationAllowListTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Test fun aForgottenHostAsksAgain() {
        val list = NavigationAllowList.none()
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
        val storedWithWww = NavigationAllowList.none()
        storedWithWww.allow("www.elsewhere.example.org")
        storedWithWww.forget("elsewhere.example.org")
        assertFalse("the stored www. went with the bare name", storedWithWww.allows("www.elsewhere.example.org"))

        val storedBare = NavigationAllowList.none()
        storedBare.allow("elsewhere.example.org")
        storedBare.forget("WWW.Elsewhere.Example.ORG")
        assertFalse("the bare name went with the www. one", storedBare.allows("elsewhere.example.org"))
    }

    /** Forgetting is about one site, not the list: a second host keeps its answer. */
    @Test fun forgettingOneHostLeavesTheOthers() {
        val list = NavigationAllowList.none()
        list.allow("elsewhere.example.org")
        list.allow("ads.example.net")

        list.forget("elsewhere.example.org")

        assertTrue(list.allows("ads.example.net"))
    }

    /** Nothing to forget writes nothing: deleting a site that was never allowed must not rewrite the list. */
    @Test fun forgettingAHostThatWasNeverAllowedWritesNothing() {
        val writes = mutableListOf<Set<String>>()
        val list = NavigationAllowList(read = { setOf("elsewhere.example.org") }, write = { writes += it })

        list.forget("ads.example.net")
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

    /** Two windows read the same file, so an answer given in one is seen in the other, and a clear takes it from both. */
    @Test fun twoWindowsShareTheStoredList() {
        val reader = NavigationAllowList.onDisk(app)
        val settings = NavigationAllowList.onDisk(app)
        reader.allow("elsewhere.example.org")
        assertTrue("the other window reads the answer", settings.allows("elsewhere.example.org"))

        settings.clear()

        assertFalse("the reader's next question sees the clear", reader.allows("elsewhere.example.org"))
    }

    /** A private window's list never reaches the file, and the file never reaches it. */
    @Test fun aPrivateWindowWritesNothingAndReadsNothing() {
        NavigationAllowList.onDisk(app).allow("on.disk.example")
        val private = NavigationAllowList.none()
        private.allow("in.memory.example")

        assertTrue("the window remembers its own answer", private.allows("in.memory.example"))
        assertFalse("and knows nothing of the file", private.allows("on.disk.example"))
        assertFalse("nor does the file know of it", NavigationAllowList.onDisk(app).allows("in.memory.example"))
    }
}
