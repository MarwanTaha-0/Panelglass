package com.smnexstudio.panelglass.feature.library

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.prefs.NavigationAllowList
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.HistoryRepository
import com.smnexstudio.panelglass.core.data.repo.SiteRepository
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Site
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The settings a site is created or opened with, when that happens before the settings have been read.
 *
 * The settings reach the screen as a StateFlow that starts at the defaults, and the first moments after the app opens
 * are exactly when the flow has not emitted yet. Both answers below are written into the database, so one taken from the
 * placeholder stays wrong: a site's ad-block switch, and whether a language pair is an override at all.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NewSiteSettingsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb
    private lateinit var sites: SiteRepository
    private val main = UnconfinedTestDispatcher()

    @Before fun setUp() {
        Dispatchers.setMain(main)
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).build()
        sites = SiteRepository(db, NavigationAllowList.onDisk(context))
    }

    @After fun tearDown() {
        db.close()
        main.scheduler.runCurrent()
        main.scheduler.advanceUntilIdle()
        Dispatchers.resetMain()
    }

    @Test fun aSiteAddedBeforeTheSettingsArriveStillTakesTheUsersAnswer() = runBlocking<Unit> {
        // A settings file that has been written but not read yet: the flow the view model exposes still holds the
        // defaults, which is the state this test needs.
        val store = GatedDataStore()
        val settings = SettingsRepository(store)
        settings.setAdBlockDefault(false)
        val vm = LibraryViewModel(sites, settings, HistoryRepository(db))
        assertEquals("nothing has been read yet", true, vm.settings.value.adBlockDefault)

        vm.add("Invented", "https://comics.example.org/")
        store.release()

        val site = withTimeout(5_000) { sites.sites.first { it.isNotEmpty() } }.single()
        assertEquals("the user's answer, not the placeholder", false, site.adBlockEnabled)
    }

    /**
     * A pair equal to the user's own default is still "no override", even when the site is opened before the settings
     * have been read: the comparison used to be against the placeholder's default, which would freeze his real default
     * onto the site as an override and stop it following later changes.
     */
    @Test fun aPairEqualToTheUsersOwnDefaultIsStillNoOverride() = runBlocking<Unit> {
        val store = GatedDataStore()
        val settings = SettingsRepository(store)
        settings.setDefaultSourceLang(Lang.KO)
        settings.setDefaultTargetLang(Lang.FR)
        val vm = LibraryViewModel(sites, settings, HistoryRepository(db))
        assertEquals("nothing has been read yet", Lang.JA, vm.settings.value.defaultSourceLang)
        val id = sites.add(Site(name = "Invented", url = "https://comics.example.org/"))
        val site = withTimeout(5_000) { sites.sites.first { it.isNotEmpty() } }.single()
        assertEquals(id, site.id)

        val opened = CompletableDeferred<Unit>()
        vm.openWith(site, Lang.KO, Lang.FR) { opened.complete(Unit) }
        store.release()
        withTimeout(5_000) { opened.await() }

        val after = withTimeout(5_000) { sites.sites.first() }.single()
        assertNull("the source default is the user's, so it is no override", after.sourceLang)
        assertNull("and neither is the target", after.targetLang)
    }

    /** A DataStore whose reads wait for [release]: the moment before an app's settings arrive, held still. */
    private class GatedDataStore : DataStore<Preferences> {
        private val gate = CompletableDeferred<Unit>()
        private val state = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> = flow { gate.await(); emitAll(state) }
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            state.updateAndGet { transform(it) }

        fun release() {
            gate.complete(Unit)
        }
    }
}
