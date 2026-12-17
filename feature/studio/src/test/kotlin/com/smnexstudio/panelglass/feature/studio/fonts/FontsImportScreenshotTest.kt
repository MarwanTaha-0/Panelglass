package com.smnexstudio.panelglass.feature.studio.fonts

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.repo.UserFontRepository
import com.smnexstudio.panelglass.core.data.work.StopSignal
import com.smnexstudio.panelglass.feature.studio.LocalizedFrame
import com.smnexstudio.panelglass.feature.studio.importer.StudioImporterTest.PickedFiles
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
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
 * My fonts with a pick running, and after a pick was stopped: the spinner's new Cancel beside it, and the line that
 * says the fonts already added are kept. Drawn in both languages, from the real screen over the real store; the font
 * file is the bundled Comic Neue (OFL, see NOTICE), served by the fake documents provider the other font tests use.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FontsImportScreenshotTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb
    private lateinit var store: UserFontStore
    private lateinit var picked: File

    @get:Rule val rule = compose

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        store = UserFontStore(context, UserFontRepository(db, SettingsRepository(MemoryDataStore()), context))
        store.dir.deleteRecursively()
        picked = File(context.filesDir, "picked-fonts").apply { deleteRecursively(); mkdirs() }
        PickedFiles.files.clear()
        Robolectric.setupContentProvider(PickedFiles::class.java, PickedFiles.AUTHORITY)
    }

    @After fun tearDown() {
        db.close()
        store.dir.deleteRecursively()
        picked.deleteRecursively()
    }

    @Test fun theRunningImportIsDrawnInArabic() = drawn("fonts-import-running-ar")

    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
    fun theRunningImportIsDrawnInEnglish() = drawn("fonts-import-running-en")

    private fun drawn(prefix: String) = runBlocking<Unit> {
        val vm = FontsViewModel(store)
        // One real font first, so the frame is the list as he sees it rather than an empty screen.
        val added = store.import(listOf(serve("ComicNeue-Bold.ttf"))).added
        assertTrue("the font was added for the frame", added.isNotEmpty())
        compose.setContent { LocalizedFrame { FontsScreen(onBack = {}, vm = vm) } }
        compose.waitForIdle()

        // The importing state is the screen's own: the flag it renders while a pick runs, with Cancel beside the
        // spinner. A real pick finishes in milliseconds here, so the flag is set rather than raced.
        vm.importing.value = true
        compose.waitForIdle()
        // The spinner is an animation: left at its first frame it draws as a dot, which is a picture of a state nobody
        // sees. The clock is advanced to a frame where the arc is drawn.
        // Material's indeterminate arc starts at zero length: stepping the clock in a few places and keeping the
        // frame where the arc is actually drawn is what makes the picture show the spinner he sees.
        compose.mainClock.advanceTimeBy(900)
        capture("$prefix-importing")

        // The stopped line is drawn from a result the store really produced: a pick stopped before its first file.
        vm.importing.value = false
        vm.result.value = store.import(listOf(serve("ComicNeue-Italic.ttf")), StopSignal().apply { ask() })
        compose.waitForIdle()
        capture("$prefix-stopped")
    }

    private fun serve(name: String): Uri {
        val root = generateSequence(File(System.getProperty("user.dir")!!).absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile }
        PickedFiles.files[name] = File(picked, name).apply {
            writeBytes(File(root, "feature/studio/src/test/fixtures/fonts/$name").readBytes())
        }
        return Uri.parse("content://${PickedFiles.AUTHORITY}/$name")
    }

    /** The window is drawn into a bitmap directly: under Robolectric captureToImage waits for a redraw it never does. */
    private fun capture(name: String) {
        val dir = File("build/screenshots").apply { mkdirs() }
        runCatching {
            val view = compose.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }.onFailure { e ->
            File(dir, "$name-failure.txt").writeText(e.stackTraceToString())
        }.getOrThrow()
    }
}
