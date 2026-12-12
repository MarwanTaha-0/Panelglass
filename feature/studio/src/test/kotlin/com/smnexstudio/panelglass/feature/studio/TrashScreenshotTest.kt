package com.smnexstudio.panelglass.feature.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.repo.ImportTarget
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.data.studio.StudioFiles
import com.smnexstudio.panelglass.core.data.studio.StudioTrash
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.feature.studio.trash.TrashScreen
import com.smnexstudio.panelglass.feature.studio.trash.TrashViewModel
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The trash as it is drawn: empty, holding a deleted series and a deleted chapter, and with the line that names what
 * the limits removed. The three states are separate on purpose - a frame that mixed them would not show what the screen
 * says when there is nothing in it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class TrashScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private class Rig(val repo: StudioRepository, val db: PanelglassDb, val root: File)

    /** The list the two entry frames are about: the trash's own entries, once the screen has read them. */
    private val entriesLoaded: (TrashViewModel) -> Boolean = { it.entries.value.isNotEmpty() }

    /** The sweep the screen runs on open, once it has landed: the swept frame is about what it removed. */
    private val swept: (TrashViewModel) -> Boolean = { !it.sweep.value.isEmpty }

    private fun rig(): Rig {
        val root = File(context.filesDir, "trash-shots").apply { deleteRecursively() }
        val db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        val files = StudioFiles(File(root, "studio"))
        return Rig(StudioRepository(db, files), db, files.root)
    }

    private fun StudioRepository.series(title: String, chapters: Int = 3, pages: Int = 4): Long = runBlocking {
        val mangaId = createManga(Manga(title = title, srcLang = Lang.JA, tgtLang = Lang.EN))
        repeat(chapters) { i ->
            import(
                ImportTarget.NewChapter(mangaId, Chapter(mangaId = 0, number = (i + 1).toFloat())),
                List(pages) {
                    val (rel, dir) = files.newPageDir()
                    File(dir, "original.png").writeText("art".repeat(2000))
                    StudioPage(chapterId = 0, index = 0, file = "$rel/original.png", width = 800, height = 1200)
                },
            )
        }
        mangaId
    }

    private fun Rig.chapterOf(mangaId: Long): Chapter = runBlocking { db.studio().chapters(mangaId).first() }

    @Test
    @Config(qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
    fun anEmptyTrashSaysSo() = capture("trash-empty-en") { TrashViewModel(rig().repo) }

    @Test
    @Config(qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
    fun anEmptyTrashSaysSoRightToLeft() = capture("trash-empty-ar") { TrashViewModel(rig().repo) }

    @Test
    @Config(qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
    fun aSeriesAndAChapterWaitInTheTrash() = capture("trash-entries-en", ready = entriesLoaded) {
        val rig = rig()
        val repo = rig.repo
        val mangaId = repo.series("Solo Leveling")
        val other = repo.series("Sakamoto Days", chapters = 2, pages = 6)
        // One chapter out of a series that stays, so the list holds a chapter entry and a series entry side by side.
        rig.chapterOf(other).let { runBlocking { repo.deleteChapter(it) } }
        runBlocking { repo.deleteManga(rig.db.studio().manga(mangaId)!!) }
        TrashViewModel(repo)
    }

    @Test
    @Config(qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
    fun aSeriesAndAChapterWaitInTheTrashRightToLeft() = capture("trash-entries-ar", ready = entriesLoaded) {
        val rig = rig()
        val repo = rig.repo
        val mangaId = repo.series("Solo Leveling")
        val other = repo.series("Sakamoto Days", chapters = 2, pages = 6)
        // One chapter out of a series that stays, so the list holds a chapter entry and a series entry side by side.
        rig.chapterOf(other).let { runBlocking { repo.deleteChapter(it) } }
        runBlocking { repo.deleteManga(rig.db.studio().manga(mangaId)!!) }
        TrashViewModel(repo)
    }

    /** The limits ran: the entry they removed is named at the top with the limit that took it. */
    @Test
    @Config(qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
    fun whatTheLimitsRemovedIsNamedAtTheTop() = capture("trash-swept-en", ready = swept) {
        val rig = rig()
        val repo = rig.repo
        val mangaId = repo.series("Solo Leveling", chapters = 1, pages = 2)
        runBlocking { repo.deleteManga(rig.db.studio().manga(mangaId)!!) }
        // Sixteen days old in the trash's own index, so the sweep the screen runs on open is the one that removes it.
        val trash = StudioTrash(repo.files)
        trash.save(trash.load().map { it.copy(deletedAt = it.deletedAt - 16 * 24L * 60L * 60L * 1000L) })
        TrashViewModel(repo)
    }

    /**
     * The frame the screen draws, composed from the state it ends at.
     *
     * [ready] is the screen's own state, waited for rather than slept at: opening the trash sweeps it and reads it back,
     * and both land after the view model is built. A frame composed first was drawn from the trash as it was before the
     * sweep - a picture named for the entries showing an empty trash, or the swept card missing from the picture meant to
     * show it - and the list could change size under a measure already in flight, which is the lazy list's
     * IndexOutOfBoundsException, "Index 2, size 2" out of its interval list. The main looper is this thread, so it is
     * pumped rather than slept on: nothing the view model does lands until it is.
     */
    private fun capture(name: String, ready: (TrashViewModel) -> Boolean = { true }, vm: () -> TrashViewModel) {
        val viewModel = vm()
        val deadline = System.nanoTime() + 10_000_000_000L
        while (!ready(viewModel)) {
            check(System.nanoTime() < deadline) { "$name was drawn before the trash reached the state it draws" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        compose.setContent {
            LocalizedFrame {
                Box(Modifier.fillMaxSize().background(Color(0xFFF7F6F2))) { TrashScreen(onBack = {}, vm = viewModel) }
            }
        }
        compose.waitForIdle()
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
