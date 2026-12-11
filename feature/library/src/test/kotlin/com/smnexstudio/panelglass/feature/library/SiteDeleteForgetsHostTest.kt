package com.smnexstudio.panelglass.feature.library

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.prefs.NavigationAllowList
import com.smnexstudio.panelglass.core.data.repo.SiteRepository
import com.smnexstudio.panelglass.core.model.Site
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Deleting a saved site, and what that does to the host's standing "always allow": the answer goes with the last site on
 * that host, and stays while another saved site still browses it. Real Room in memory and the real stored list.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SiteDeleteForgetsHostTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb
    private lateinit var allowedHosts: NavigationAllowList
    private lateinit var sites: SiteRepository

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).build()
        allowedHosts = NavigationAllowList.onDisk(context)
        sites = SiteRepository(db, allowedHosts)
    }

    @After fun tearDown() {
        db.close()
    }

    private suspend fun add(url: String): Long = sites.add(Site(name = "Invented", url = url))

    /** A new instance reads the same file: what the delete wrote is what a later window sees. */
    private fun stored() = NavigationAllowList.onDisk(context)

    @Test fun deletingTheLastSiteOnAHostForgetsItsStandingAnswer() = runBlocking<Unit> {
        allowedHosts.allow("comics.example.org")
        val id = add("https://comics.example.org/series/7")

        sites.delete(sites.byId(id)!!)

        assertFalse("a site he deleted does not keep the answer", stored().allows("comics.example.org"))
    }

    /**
     * Two saved sites on one host, one of them written with `www.`: they are the same site, so the first delete leaves the
     * answer alone and the second takes it away.
     */
    @Test fun aSecondSavedSiteOnTheSameHostKeepsTheAnswer() = runBlocking<Unit> {
        allowedHosts.allow("www.comics.example.org")
        val first = add("https://www.comics.example.org/series/7")
        val second = add("https://comics.example.org/other")

        sites.delete(sites.byId(first)!!)
        assertTrue("a second saved site still browses that host", stored().allows("www.comics.example.org"))

        sites.delete(sites.byId(second)!!)
        assertFalse("the last site on the host took the answer with it", stored().allows("www.comics.example.org"))
    }

    /** Another host's answer is not the deleted site's business, and is left exactly as it was. */
    @Test fun anotherHostsAnswerIsLeftAlone() = runBlocking<Unit> {
        allowedHosts.allow("ads.example.net")
        val id = add("https://comics.example.org/series/7")

        sites.delete(sites.byId(id)!!)

        assertTrue(stored().allows("ads.example.net"))
    }
}
