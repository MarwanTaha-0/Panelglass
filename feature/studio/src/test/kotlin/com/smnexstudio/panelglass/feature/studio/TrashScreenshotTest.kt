package com.smnexstudio.panelglass.feature.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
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
    fun aSeriesAndAChapterWaitInTheTrash() = capture("trash-entries-en") {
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
    fun aSeriesAndAChapterWaitInTheTrashRightToLeft() = capture("trash-entries-ar") {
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
    fun whatTheLimitsRemovedIsNamedAtTheTop() = capture("trash-swept-en") {
        val rig = rig()
        val repo = rig.repo
        val mangaId = repo.series("Solo Leveling", chapters = 1, pages = 2)
        runBlocking { repo.deleteManga(rig.db.studio().manga(mangaId)!!) }
        // Sixteen days old in the trash's own index, so the sweep the screen runs on open is the one that removes it.
        val trash = StudioTrash(repo.files)
        trash.save(trash.load().map { it.copy(deletedAt = it.deletedAt - StudioTrash.KEEP_MS - 86_400_000L) })
        TrashViewModel(repo)
    }

    private fun capture(name: String, vm: () -> TrashViewModel) {
        val viewModel = vm()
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
