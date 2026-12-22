package com.smnexstudio.panelglass.feature.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.backup.AppBackup
import com.smnexstudio.panelglass.core.data.backup.BackupFile
import com.smnexstudio.panelglass.core.data.backup.FontPresence
import com.smnexstudio.panelglass.core.data.backup.RestoredFont
import com.smnexstudio.panelglass.core.model.FontSlot
import com.smnexstudio.panelglass.core.render.StudioFonts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * The fonts a restore could not use, from the screen's side: what the list shows, that a family which arrives takes its
 * pick back without being asked again, and that ignoring it leaves that lettering on Auto and stops asking.
 *
 * Each test starts from a real restore of a file made on another phone, so the pending list is the one the backup layer
 * writes rather than one this test invented. The download is made with a file of the catalogue's own size already where
 * the downloader would install it: the lettering path asks a font for its size, and the hash is the downloader's check on
 * the way in, not this one's, so the repository reports Ready without a network.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RestoredFontsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private var rig: SettingsRig? = null

    /**
     * The view model's own scope runs on the main dispatcher, which a unit test has to supply: unconfined, so a write
     * from a test thread is seen at once rather than waiting for a looper that nothing pumps here.
     */
    @Before fun setUp() { Dispatchers.setMain(UnconfinedTestDispatcher()) }

    /**
     * The swap back to the real main dispatcher happens only once the scopes this test started have finished. Clearing a
     * view model cancels it, but a cancellation is not an end: a coroutine suspended on a background dispatcher still has
     * to come back to Main, and swapping Main under it is what kotlinx-coroutines-test reports as "Dispatchers.Main is
     * used concurrently with setting it" - which is how two of these tests failed intermittently on a slow runner while
     * passing on the runs either side. This is the wait [SettingsRig.anyRunning] exists for.
     */
    @After fun tearDownMain() {
        val r = rig
        if (r != null) {
            r.cancelViewModels()
            runBlocking { withTimeout(10_000) { while (r.anyRunning()) delay(10) } }
            r.close()
            rig = null
        }
        Dispatchers.resetMain()
    }

    @get:Rule val rules: RuleChain =
        RuleChain.outerRule(object : ExternalResource() { override fun after() { rig?.close() } })

    /** A fresh catalogue directory per test: StudioFonts is one object, so a path from a test before this one is stale. */
    private fun rigWithFonts(): SettingsRig {
        val fresh = SettingsRig(context)
        rig = fresh
        StudioFonts.init(context)
        StudioFonts.catalogueDir = File(context.filesDir, "fonts/catalogue").apply { deleteRecursively() }
        return fresh
    }

    /**
     * A restore of a backup made on another phone: [known] are the catalogue's families it offers, none of them here, and
     * [settings] are the picks the file carries under the store's own names, which is how a backup writes them.
     */
    private suspend fun restore(vararg settings: Pair<String, String>, known: Set<String> = emptySet()) {
        val presence = object : FontPresence {
            override fun known(id: String) = id in known
            override fun here(id: String) = false
            override fun size(id: String) = StudioFonts.find(id)?.downloadSize ?: 0L
        }
        val rig = rig ?: error("the rig is made before anything is restored into it")
        AppBackup(rig.db, rig.settings, fonts = presence).restore(BackupFile(settings = settings.toMap()))
    }

    private suspend fun waitFor(condition: suspend () -> Boolean) {
        withTimeout(10_000) { while (!condition()) delay(20) }
    }

    /**
     * Where the downloader installs a family's file: a real font's bytes at the size the catalogue pins, so the app can
     * letter with it. Zeros would not do - a file that is not a font is not a family that is here.
     */
    private fun install(id: String) {
        val entry = StudioFonts.find(id) ?: error("$id is not in the catalogue")
        val file = File(StudioFonts.catalogueDir!!, entry.download!!.relativePath)
        file.parentFile!!.mkdirs()
        val real = context.assets.open("fonts/tajawal/Tajawal-Regular.ttf").use { it.readBytes() }
        file.writeBytes(real.copyOf(entry.downloadSize.toInt()))
    }

    @Test fun aFamilyThatArrivesTakesItsPickBackAndLeavesTheList() = runBlocking {
        val rig = rigWithFonts()
        restore("fontDialogue" to "cat:amiri", known = setOf("cat:amiri"))
        assertNull("the restore has to clear a pick it cannot draw", rig.settings.current().fontDialogue)
        val vm = rig.vm()

        val row = withTimeout(10_000) { vm.pendingFonts.filter { it.isNotEmpty() }.first() }.single()
        assertEquals("Amiri", row.name)
        assertEquals(431_116L, row.size)

        // The transfer: the repository finds the family's file and reports Ready, which is what a finished download does.
        install("cat:amiri")
        vm.downloadPendingFont(row)

        // The row is the store mapped, not the store itself: waiting on the store alone let this assertion run before
        // the map had been applied, which is how it failed on a slow runner with the row still there.
        waitFor { rig.settings.current().fontDialogue == "cat:amiri" && vm.pendingFonts.value.isEmpty() }
        assertEquals(
            "the pick the backup carried is put back when the font arrives",
            "cat:amiri",
            rig.settings.current().fontDialogue,
        )
        assertTrue("the pending list keeps the family after the font arrived", rig.settings.restoredFontsPending.first().isEmpty())
    }

    @Test fun ignoringLeavesTheLetteringOnAutoAndStopsAsking() = runBlocking {
        val rig = rigWithFonts()
        restore("fontSfx" to "cat:handjet", known = setOf("cat:handjet"))
        assertNull(rig.settings.current().fontSfx)
        val vm = rig.vm()

        val row = withTimeout(10_000) { vm.pendingFonts.filter { it.isNotEmpty() }.first() }.single()
        assertEquals("Handjet", row.name)

        vm.ignorePendingFont(row)
        waitFor { vm.pendingFonts.value.isEmpty() }
        assertNull("ignoring must leave the lettering on Auto, not restore a pick", rig.settings.current().fontSfx)
        assertTrue("the offer came back after it was answered", rig.settings.restoredFontsPending.first().isEmpty())
    }

    /** A font he added on the other phone has no name here and nothing to fetch: the row says so and offers Ignore. */
    @Test fun aFontFromTheOtherPhoneIsListedWithNothingToDownload() = runBlocking {
        val rig = rigWithFonts()
        restore("readerFont" to "user:0123456789abcdef")
        val vm = rig.vm()

        val row = withTimeout(10_000) { vm.pendingFonts.filter { it.isNotEmpty() }.first() }.single()
        assertEquals(FontSlot.READER, row.font.slot)
        assertNull(row.name)
        assertNull(row.download)
        assertEquals(0L, row.size)
    }

    /** A family the catalogue dropped in a later version cannot be named, fetched or kept: the list lets it go. */
    @Test fun aFamilyTheCatalogueNoLongerHasLeavesTheList() = runBlocking {
        val rig = rigWithFonts()
        // A list written by a version whose catalogue had this family; this one has no name, size or download for it.
        rig.settings.setPendingFonts(listOf(RestoredFont("cat:dropped_from_a_later_version", FontSlot.DIALOGUE, downloadable = true)))
        val vm = rig.vm()

        // The list the screen shows is what goes, and the store it is mapped from has to have let it go first.
        waitFor { vm.pendingFonts.value.isEmpty() }
        assertTrue("the dropped family stays on the list", rig.settings.restoredFontsPending.first().isEmpty())
    }
}
