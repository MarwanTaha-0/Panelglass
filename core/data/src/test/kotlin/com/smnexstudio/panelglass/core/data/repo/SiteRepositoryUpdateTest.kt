package com.smnexstudio.panelglass.core.data.repo

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.MemoryDataStore
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.prefs.NavigationAllowList
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.model.GlossaryEntry
import com.smnexstudio.panelglass.core.model.SeriesNotes
import com.smnexstudio.panelglass.core.model.Site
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
 * A site's names and notes are filed under its host and path. Editing a site's address moves that key, and the rows have
 * to move with it: left behind they are unreachable from the reader, and the delete that comes later looks under the new
 * key and misses them, so one edit would quietly cost the user every name and note he typed for that series.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SiteRepositoryUpdateTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb
    private lateinit var repo: SiteRepository

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        repo = SiteRepository(db, NavigationAllowList.onDisk(context), SettingsRepository(MemoryDataStore()))
    }

    @After fun tearDown() = db.close()

    private suspend fun site(url: String): Site {
        val id = db.sites().upsert(Site(name = "Inkwell", url = url))
        return db.sites().byId(id)!!
    }

    @Test fun editingTheAddressMovesTheGlossaryAndTheNotesWithIt() = runBlocking {
        val site = site("https://comics.example/series/7")
        db.glossary().upsert(GlossaryEntry(seriesKey = Site.seriesKeyFor(site), source = "ミナ", target = "Mina"))
        db.seriesNotes().put(SeriesNotes(Site.seriesKeyFor(site), "Mina is the narrator."))

        val edited = site.copy(url = "https://comics.example/series/8")
        repo.update(edited)

        val moved = Site.seriesKeyFor(edited)
        assertEquals("Mina", db.glossary().forSeries(moved).single().target)
        assertEquals("Mina is the narrator.", db.seriesNotes().get(moved))
        assertTrue(
            "nothing is left under the address the site used to have",
            db.glossary().forSeries(Site.seriesKeyFor(site)).isEmpty(),
        )
        assertNull(db.seriesNotes().get(Site.seriesKeyFor(site)))
    }

    /** A new host moves the key too, and a delete of the edited site now takes the moved rows with it. */
    @Test fun aDeleteAfterTheEditStillFindsThem() = runBlocking {
        val site = site("https://one.example/series/")
        db.glossary().upsert(GlossaryEntry(seriesKey = Site.seriesKeyFor(site), source = "ミナ", target = "Mina"))
        db.seriesNotes().put(SeriesNotes(Site.seriesKeyFor(site), "Mina is the narrator."))

        val edited = site.copy(url = "https://two.example/other/")
        repo.update(edited)
        repo.delete(edited)

        assertTrue(db.glossary().forSeries(Site.seriesKeyFor(edited)).isEmpty())
        assertNull(db.seriesNotes().get(Site.seriesKeyFor(edited)))
        assertTrue("and nothing was left behind at the old address", db.glossary().forSeries(Site.seriesKeyFor(site)).isEmpty())
        assertNull(db.seriesNotes().get(Site.seriesKeyFor(site)))
    }

    /** An edit that does not move the address - a rename, a pin, an ad-block switch - leaves the rows where they are. */
    @Test fun anEditThatDoesNotMoveTheAddressLeavesTheRowsAlone() = runBlocking {
        val site = site("https://comics.example/series/7")
        db.glossary().upsert(GlossaryEntry(seriesKey = Site.seriesKeyFor(site), source = "ミナ", target = "Mina"))

        repo.update(site.copy(name = "Inkwell Two", adBlockEnabled = false))

        assertEquals("Mina", db.glossary().forSeries(Site.seriesKeyFor(site)).single().target)
    }
}
