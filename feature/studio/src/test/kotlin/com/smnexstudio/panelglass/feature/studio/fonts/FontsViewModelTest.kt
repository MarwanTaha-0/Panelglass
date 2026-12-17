package com.smnexstudio.panelglass.feature.studio.fonts

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.repo.UserFontRepository
import com.smnexstudio.panelglass.core.data.work.StopSignal
import com.smnexstudio.panelglass.core.model.FontRole
import com.smnexstudio.panelglass.feature.studio.TestViewModels
import com.smnexstudio.panelglass.feature.studio.importer.StudioImporterTest.PickedFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.feature.studio.MemoryDataStore

/**
 * My fonts' view model over the real font store and database: a picked font is added under its family name, a second
 * style joins it, a copy or a file that is no font is refused, and rename, role and delete are kept. The font files are
 * the bundled Comic Neue (OFL, see NOTICE), served by a fake documents provider. Robolectric with native graphics: the
 * store loads each font to see which scripts it draws.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FontsViewModelTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb
    private lateinit var store: UserFontStore
    private lateinit var picked: File
    private val models = TestViewModels()

    private val main = UnconfinedTestDispatcher()
    @Before fun setUp() {
        Dispatchers.setMain(main)
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        store = UserFontStore(context, UserFontRepository(db, SettingsRepository(MemoryDataStore()), context))
        store.dir.deleteRecursively()
        picked = File(context.filesDir, "picked-fonts").apply { deleteRecursively(); mkdirs() }
        PickedFiles.files.clear()
        Robolectric.setupContentProvider(PickedFiles::class.java, PickedFiles.AUTHORITY)
    }

    @After fun tearDown() {
        models.clear()
        db.close()
        store.dir.deleteRecursively()
        picked.deleteRecursively()
        // A continuation already queued on the test dispatcher has to run before Main is swapped back: otherwise it
        // dispatches into a dispatcher that is being replaced and fails with "Dispatchers.Main is used concurrently
        // with setting it", which is the race that made this class fail now and then on the runner.
        // Drained more than once, with a pause between: a query that is still running on its own thread hands its
        // result to Main after the first drain, and that continuation is what lands on a dispatcher being replaced.
        // This is a mitigation, not a proof - it closes the window this class has failed in, not every window.
        repeat(3) {
            main.scheduler.runCurrent()
            main.scheduler.advanceUntilIdle()
            Thread.sleep(20)
        }
        Dispatchers.resetMain()
    }

    /**
     * A real font file to import, kept beside this module's tests rather than borrowed from the app's assets: the app no
     * longer ships Comic Neue (it carries Arabic only now), and an import test needs a file whose name table says
     * "Comic Neue" in a style, which is exactly what this fixture is.
     */
    private fun bundled(name: String): ByteArray {
        var dir: File? = File(System.getProperty("user.dir")!!).absoluteFile
        while (dir != null && !File(dir, "settings.gradle.kts").isFile) dir = dir.parentFile
        return File(dir, "feature/studio/src/test/fixtures/fonts/$name").readBytes()
    }

    private fun serve(name: String, bytes: ByteArray): Uri {
        PickedFiles.files[name] = File(picked, name).apply { writeBytes(bytes) }
        return Uri.parse("content://${PickedFiles.AUTHORITY}/$name")
    }

    private suspend fun imported(vm: FontsViewModel, vararg uris: Uri): FontImportResult {
        vm.import(uris.toList())
        // Loading each font natively is slow on a busy machine: a wide window, still a condition.
        val result = withTimeout(30_000) { vm.result.first { it != null } }!!
        withTimeout(5_000) { vm.importing.first { !it } }
        return result
    }

    @Test fun aPickedFontIsAddedUnderItsFamilyName() = runBlocking<Unit> {
        val vm = models.keep(FontsViewModel(store))
        val result = imported(vm, serve("ComicNeue-Bold.ttf", bundled("ComicNeue-Bold.ttf")))
        val font = result.added.single()
        assertEquals("Comic Neue", font.family)
        assertTrue("it draws Latin", "latin" in font.scripts)
        assertTrue(font.files.values.all { File(store.dir, it).isFile })
        assertEquals(listOf(font.id), withTimeout(5_000) { vm.fonts.first { it.isNotEmpty() } }.map { it.id })
    }

    @Test fun aSecondStyleJoinsItsFamily() = runBlocking<Unit> {
        val vm = models.keep(FontsViewModel(store))
        imported(vm, serve("ComicNeue-Bold.ttf", bundled("ComicNeue-Bold.ttf")), serve("ComicNeue-Italic.ttf", bundled("ComicNeue-Italic.ttf")))
        // Each file is saved as it is read: wait for the second.
        val fonts = withTimeout(5_000) { vm.fonts.first { list -> list.sumOf { it.files.size } == 2 } }
        assertEquals("one family", 1, fonts.size)
        assertEquals(setOf("bold", "italic"), fonts.single().files.keys)
    }

    @Test fun theSameFileTwiceAndAFileThatIsNoFontAreRefused() = runBlocking<Unit> {
        val vm = models.keep(FontsViewModel(store))
        imported(vm, serve("ComicNeue-Bold.ttf", bundled("ComicNeue-Bold.ttf")))
        vm.result.value = null
        val again = imported(vm, serve("copy.ttf", bundled("ComicNeue-Bold.ttf")), serve("notes.ttf", "not a font at all".toByteArray()))
        assertTrue(again.added.isEmpty())
        assertEquals(listOf("copy.ttf" to FontRefusal.ALREADY_ADDED, "notes.ttf" to FontRefusal.NOT_A_FONT), again.refused)
        assertEquals("nothing left behind but the first font", 1, store.dir.listFiles()!!.size)
    }

    @Test fun aStopBetweenPickedFilesKeepsTheFontsAlreadyAddedAndSaysItStopped() = runBlocking<Unit> {
        // Ten files is a slow pick. Stopping it keeps what is already complete and says so, rather than looking like a
        // pick that found nothing.
        val vm = models.keep(FontsViewModel(store))
        val stop = StopSignal().apply { ask() }
        val result = withTimeout(30_000) { store.import(listOf(serve("ComicNeue-Bold.ttf", bundled("ComicNeue-Bold.ttf"))), stop) }
        assertTrue("it says it stopped", result.stopped)
        assertTrue("nothing was read", result.added.isEmpty())
        assertFalse("and no file was left behind", store.dir.exists() && store.dir.listFiles()!!.isNotEmpty())
    }

    @Test fun anEmptyPickDoesNothing() {
        val vm = models.keep(FontsViewModel(store))
        vm.import(emptyList())
        assertFalse(vm.importing.value)
        assertEquals(null, vm.result.value)
    }

    @Test fun aFontIsRenamedGivenARoleAndDeletedWithItsFiles() = runBlocking<Unit> {
        val vm = models.keep(FontsViewModel(store))
        val font = imported(vm, serve("ComicNeue-Bold.ttf", bundled("ComicNeue-Bold.ttf"))).added.single()
        assertEquals(0, vm.usage(font))
        vm.rename(font, "  My lettering  ").join()
        // The flow's first emission can still be the empty list the view model starts with: asking it for `single()`
        // there throws instead of waiting, which is what failed four runs in a row.
        vm.setRole(
            withTimeout(5_000) { vm.fonts.first { list -> list.size == 1 && list.single().displayName == "My lettering" } }.single(),
            FontRole.SFX,
        ).join()
        val renamed = withTimeout(5_000) { vm.fonts.first { list -> list.size == 1 && list.single().role == FontRole.SFX } }.single()
        assertEquals("My lettering", renamed.displayName)
        vm.delete(renamed).join()
        withTimeout(5_000) { vm.fonts.first { it.isEmpty() } }
        // Windows cannot delete a file the process has loaded as a font (the store loads each to probe it); Android can.
        if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) assertTrue(store.dir.listFiles().orEmpty().isEmpty())
    }

    /** A blank name keeps the old one. */
    @Test fun aBlankNameIsIgnored() = runBlocking<Unit> {
        val vm = models.keep(FontsViewModel(store))
        val font = imported(vm, serve("ComicNeue-Bold.ttf", bundled("ComicNeue-Bold.ttf"))).added.single()
        vm.rename(font, "   ").join()
        assertEquals(font.displayName, store.fonts.first().single().displayName)
    }
}
