package com.smnexstudio.panelglass.feature.library

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.prefs.NavigationAllowList
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.HistoryRepository
import com.smnexstudio.panelglass.core.data.repo.SiteRepository
import com.smnexstudio.panelglass.core.model.Lang
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Sites list: an address is saved https only, named from its host when no name is given, with Settings' ad-block
 * default; a language pair equal to Settings' is stored as "no override". Real Room in memory; unconfined main.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LibraryViewModelTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb
    private lateinit var sites: SiteRepository
    private lateinit var settings: SettingsRepository

    private val main = UnconfinedTestDispatcher()
    @Before fun setUp() {
        Dispatchers.setMain(main)
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).build()
        sites = SiteRepository(db, NavigationAllowList.onDisk(context))
        settings = SettingsRepository(object : DataStore<Preferences> {
            private val state = MutableStateFlow<Preferences>(emptyPreferences())
            override val data: Flow<Preferences> get() = state
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences) = state.updateAndGet { transform(it) }
        })
    }

    @After fun tearDown() {
        // A view model's own scope outlives the test's last await: its collectors are still subscribed to the database,
        // and Room hands them their next value on a thread of its own. That continuation then lands on Main after the
        // test has swapped Main back, which is the "Dispatchers.Main is used concurrently with setting it" this class
        // failed with now and then. Ending the scopes first is what makes the order deterministic.
        made.forEach { it.viewModelScope.cancel() }
        made.clear()
        db.close()
        // A continuation already queued on the test dispatcher has to run before Main is swapped back: otherwise it
        // dispatches into a dispatcher that is being replaced and fails with "Dispatchers.Main is used concurrently
        // with setting it", which is the race that made this class fail now and then on the runner.
        main.scheduler.runCurrent()
        main.scheduler.advanceUntilIdle()
        Dispatchers.resetMain()
    }

    /** Every view model this test made, so its scope is ended before Main is swapped back. */
    private val made = ArrayList<LibraryViewModel>()

    private fun vm() = LibraryViewModel(sites, settings, HistoryRepository(db)).also { made += it }
    private suspend fun saved() = withTimeout(5_000) { sites.sites.first { it.isNotEmpty() } }

    /**
     * Both lists start empty, which is also what an empty library looks like. The screens draw placeholder shapes until
     * the first list arrives, so the view model has to say when that is: nothing read yet, then read for good.
     *
     * The database's answers are held still here, because that is the instant the answer was wrong: a flag derived from
     * the list itself reported "read" the moment the screen subscribed - a state flow replays its placeholder - so the
     * placeholders never drew and "no sites yet" flashed over a library that was already there.
     */
    @Test fun theListsSayTheyAreLoadingUntilTheDatabaseHasAnswered() = runBlocking<Unit> {
        val held = HeldQueries()
        val gated = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).setQueryExecutor(held).build()
        try {
            val vm = LibraryViewModel(SiteRepository(gated, NavigationAllowList.onDisk(context)), settings, HistoryRepository(gated))
            val watching = launch(main) { vm.loadingSites.collect { } }
            assertTrue("subscribing is not reading: the database has not answered yet", vm.loadingSites.value)
            assertTrue("nor the history", vm.loadingHistory.value)

            held.release()
            withTimeout(5_000) { vm.loadingSites.first { !it } }
            withTimeout(5_000) { vm.loadingHistory.first { !it } }
            watching.cancel()
            assertFalse("read stays read: a screen coming back draws the list it has", vm.loadingSites.value)
        } finally {
            held.release()
            gated.close()
        }
    }

    /** A query executor that holds what it is given until [release]: the moment before the database answers. */
    private class HeldQueries : java.util.concurrent.Executor {
        private val held = java.util.concurrent.LinkedBlockingQueue<Runnable>()
        @Volatile private var open = false
        override fun execute(command: Runnable) {
            if (open) command.run() else held.add(command)
        }
        fun release() {
            open = true
            while (true) (held.poll() ?: break).run()
        }
    }

    @Test fun anHttpAddressIsSavedAsHttpsAndNamedFromItsHost() = runBlocking<Unit> {
        vm().add("  ", "http://comics.example.org/series/7").join()
        val s = saved().single()
        assertEquals("https://comics.example.org/series/7", s.url)
        assertEquals("Comics", s.name)
    }

    /** `javascript:`, `file:` and the like are never saved as a site. */
    @Test fun anAddressThatIsNotWebIsNotSaved() = runBlocking<Unit> {
        val vm = vm()
        for (bad in listOf("javascript:alert(1)", "file:///sdcard/x.html", "intent://x", "not a url at all")) vm.add("x", bad).join()
        assertTrue(sites.sites.first().isEmpty())
    }

    @Test fun aNewSiteTakesTheAdBlockDefault() = runBlocking<Unit> {
        settings.setAdBlockDefault(false)
        val vm = vm()
        withTimeout(5_000) { vm.settings.first { !it.adBlockDefault } }
        vm.add("Invented", "https://comics.example.org/").join()
        assertEquals(false, saved().single().adBlockEnabled)
    }

    /** A pair equal to Settings' is no override, so the site follows later changes to Settings. */
    @Test fun openingWithTheDefaultPairStoresNoOverride() = runBlocking<Unit> {
        val vm = vm()
        vm.add("Invented", "https://comics.example.org/", sourceLang = Lang.KO).join()
        val site = saved().single()
        var opened = 0
        vm.openWith(site, Lang.JA, Lang.EN) { opened++ }.join()
        val after = sites.sites.first().single()
        assertNull(after.sourceLang)
        assertNull(after.targetLang)
        assertEquals(1, opened)
        vm.openWith(after, Lang.KO, Lang.FR) { opened++ }.join()
        val pinned = sites.sites.first().single()
        assertEquals(Lang.KO, pinned.sourceLang)
        assertEquals(Lang.FR, pinned.targetLang)
    }

    @Test fun pinningTogglesAndDeletingRemoves() = runBlocking<Unit> {
        val vm = vm()
        vm.add("Invented", "https://comics.example.org/").join()
        vm.togglePin(saved().single()).join()
        assertTrue(sites.sites.first().single().pinned)
        vm.delete(sites.sites.first().single()).join()
        assertTrue(sites.sites.first().isEmpty())
    }
}
