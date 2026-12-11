package com.smnexstudio.panelglass.core.data.repo

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.MemoryDataStore
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.prefs.NavigationAllowList
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.GlossaryEntry
import com.smnexstudio.panelglass.core.model.SeriesNotes
import com.smnexstudio.panelglass.core.model.Site
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Deleting a site takes the glossary and the notes filed under its key with it: the reader only ever looks a key up from
 * the site it is on, so nothing could reach those rows again. A key a second saved site still produces is kept, because
 * those rows are still that site's to show.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SiteRepositoryDeleteTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb
    private lateinit var settings: SettingsRepository
    private lateinit var repo: SiteRepository

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        settings = SettingsRepository(MemoryDataStore())
        repo = SiteRepository(db, NavigationAllowList.onDisk(context), settings)
    }

    @After fun tearDown() = db.close()

    private suspend fun site(url: String): Site {
        val id = db.sites().upsert(Site(name = url, url = url))
        return db.sites().byId(id)!!
    }

    @Test fun theSitesGlossaryAndNotesGoWithIt() = runBlocking {
        val one = site("https://one.example/series/")
        val two = site("https://two.example/")
        db.glossary().upsert(GlossaryEntry(seriesKey = Site.seriesKeyFor(one), source = "ミナ", target = "Mina"))
        db.seriesNotes().put(SeriesNotes(Site.seriesKeyFor(one), "Mina is the narrator."))
        db.glossary().upsert(GlossaryEntry(seriesKey = Site.seriesKeyFor(two), source = "ミナ", target = "Mina"))
        db.seriesNotes().put(SeriesNotes(Site.seriesKeyFor(two), "The other series."))

        repo.delete(one)

        assertTrue(db.glossary().forSeries(Site.seriesKeyFor(one)).isEmpty())
        assertNull(db.seriesNotes().get(Site.seriesKeyFor(one)))
        // The other site's rows are untouched: the key, not the term, is what a delete names.
        assertEquals(1, db.glossary().forSeries(Site.seriesKeyFor(two)).size)
        assertEquals("The other series.", db.seriesNotes().get(Site.seriesKeyFor(two)))
    }

    /**
     * The prepare-ahead verdicts are the site's too: they are answers about its pages, and nothing opens them again
     * once the site is gone. They are kept in the settings rather than in a table, so a delete has to forget them.
     */
    @Test fun theSitesPrepareAheadVerdictsGoWithIt() = runBlocking {
        val one = site("https://one.example/series/")
        site("https://two.example/")
        settings.setPrefetchVerdict("one.example", EngineId.GOOGLE.name, 1f, agrees = true)
        settings.setOffscreenVerdict("one.example", EngineId.GOOGLE.name, 1f, agrees = true)
        settings.setPrefetchVerdict("two.example", EngineId.GOOGLE.name, 1f, agrees = false)

        repo.delete(one)

        val left = settings.settings.first().prefetchChecks
        assertTrue("nothing about the deleted site is left", left.none { it.startsWith("one.example|") })
        assertEquals("and the other site's answers are untouched", 1, left.count { it.startsWith("two.example|") })
    }

    /**
     * The record is filed under the host the page was served from, and a saved site's host drops a leading `www.`: the
     * reader writes `www.one.example` and the site says `one.example`. A delete that matched only the site's own spelling
     * left the answers behind for every site saved with `www.`.
     */
    @Test fun theSitesVerdictsGoEvenWhenTheReaderFiledThemUnderWww() = runBlocking {
        val one = site("https://www.one.example/series/")
        assertEquals("one.example", one.host)
        // What the reader writes: java.net.URI(url).host of the page he is on.
        settings.setPrefetchVerdict("www.one.example", EngineId.GOOGLE.name, 1f, agrees = true)

        repo.delete(one)

        assertTrue(
            "the verdict filed under the page's own host is left behind",
            settings.settings.first().prefetchChecks.none { it.startsWith("www.one.example|") },
        )
    }

    /** A host another saved site still covers keeps its answers: the reader can still reach those pages. */
    @Test fun aHostAnotherSavedSiteStillCoversKeepsItsVerdicts() = runBlocking {
        val one = site("https://one.example/series/")
        val other = site("https://one.example/other/")
        settings.setPrefetchVerdict("one.example", EngineId.GOOGLE.name, 1f, agrees = true)

        repo.delete(one)

        assertEquals(1, settings.settings.first().prefetchChecks.count { it.startsWith("one.example|") })
    }

    @Test fun aKeyAnotherSavedSiteStillProducesIsKept() = runBlocking {
        // The same reader and the same path saved twice, with and without the trailing slash: one key for both.
        val first = site("https://one.example/series/")
        val second = site("https://one.example/series")
        assertEquals(Site.seriesKeyFor(first), Site.seriesKeyFor(second))
        db.glossary().upsert(GlossaryEntry(seriesKey = Site.seriesKeyFor(first), source = "ミナ", target = "Mina"))
        db.seriesNotes().put(SeriesNotes(Site.seriesKeyFor(first), "Mina is the narrator."))

        repo.delete(first)

        assertEquals(1, db.glossary().forSeries(Site.seriesKeyFor(second)).size)
        assertEquals("Mina is the narrator.", db.seriesNotes().get(Site.seriesKeyFor(second)))
    }
}
