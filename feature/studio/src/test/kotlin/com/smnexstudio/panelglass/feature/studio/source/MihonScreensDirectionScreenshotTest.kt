package com.smnexstudio.panelglass.feature.studio.source

import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.smnexstudio.panelglass.core.model.ComicInfo
import com.smnexstudio.panelglass.feature.studio.LocalizedFrame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The Mihon library list and one series, drawn in both languages from the same fixtures.
 *
 * These are the screens where Latin runs sit inside Arabic lines most often: a series name, a chapter title, a
 * `ComicInfo` summary and a size. The same series is drawn twice, so a frame that comes back in the wrong language is
 * a defect rather than a fixture difference.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class MihonScreensDirectionScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun chapter(name: String, number: Float?, title: String, pages: Int, format: ChapterFormat) = SourceChapter(
        name = name,
        uri = Uri.parse("content://mihon/local/Solo Leveling/$name"),
        format = format,
        number = number,
        title = title,
        pages = pages,
        size = pages * 1_800_000L,
        info = null,
    )

    private val solo = SourceSeries(
        name = "Solo Leveling",
        uri = Uri.parse("content://mihon/local/Solo Leveling"),
        key = "local/Solo Leveling",
        info = ComicInfo(
            writer = "Chugong",
            genre = "Action, Fantasy",
            summary = "Sung Jinwoo was the weakest hunter of all mankind, until a system chose him.",
            languageIso = "ko",
            publishingStatus = "Ongoing",
        ),
        chapters = listOf(
            chapter("Ch 014", 14f, "The weakest hunter", 42, ChapterFormat.CBZ),
            chapter("Ch 015", 15f, "A second chance", 38, ChapterFormat.FOLDER),
            chapter("Ch 016", 16f, "The instant dungeon", 51, ChapterFormat.CBZ),
        ),
    )

    private val library = listOf(
        solo,
        SourceSeries(
            name = "The Beginning After The End",
            uri = Uri.parse("content://mihon/local/The Beginning After The End"),
            key = "local/The Beginning After The End",
            info = null,
            chapters = listOf(chapter("Ch 001", 1f, "The beginning", 30, ChapterFormat.CBZ)),
        ),
    )

    @Test
    @Config(qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
    fun theLibraryListReadsRightToLeft() = capture("mihon-library-ar.png") { SeriesList(library) {} }

    @Test
    @Config(qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
    fun theSeriesReadsRightToLeft() = capture("mihon-series-ar.png") { ChapterList(solo) }

    @Test
    @Config(qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
    fun theLibraryListReadsLeftToRight() = capture("mihon-library-en.png") { SeriesList(library) {} }

    @Test
    @Config(qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
    fun theSeriesReadsLeftToRight() = capture("mihon-series-en.png") { ChapterList(solo) }

    /**
     * The bar with the save folder picked, over the real list.
     *
     * Both folders are named in it, so a frame is the only way to see whether two folder names fit side by side in
     * either language, and whether the picked half reads as picked without a colour.
     */
    @Test
    @Config(qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
    fun theSaveSideOfTheFolderBarReadsRightToLeft() = capture("mihon-folders-save-ar.png") {
        androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
            FolderBar(MihonSide.SAVE, "Mihon", "الحفظ", onSide = {})
            SeriesList(library) {}
        }
    }

    @Test
    @Config(qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
    fun theSaveSideOfTheFolderBarReadsLeftToRight() = capture("mihon-folders-save-en.png") {
        androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
            FolderBar(MihonSide.SAVE, "Mihon", "Saved", onSide = {})
            SeriesList(library) {}
        }
    }

    /** The ordinary state: the library is what the list is, and the save folder is one tap away. */
    @Test
    @Config(qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
    fun theSourceSideOfTheFolderBarReadsLeftToRight() = capture("mihon-folders-source-en.png") {
        androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
            FolderBar(MihonSide.SOURCE, "Mihon", "Saved", onSide = {})
            SeriesList(library) {}
        }
    }

    @Test
    @Config(qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
    fun theSourceSideOfTheFolderBarReadsRightToLeft() = capture("mihon-folders-source-ar.png") {
        androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
            FolderBar(MihonSide.SOURCE, "Mihon", "الحفظ", onSide = {})
            SeriesList(library) {}
        }
    }

    /** First run: neither folder picked, so each half says so and the bar still leads to both pickers. */
    @Test
    @Config(qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
    fun theFolderBarSaysWhichFolderIsNotPickedYet() = capture("mihon-folders-none-en.png") {
        androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
            FolderBar(MihonSide.SOURCE, null, null, onSide = {})
            SeriesList(library) {}
        }
    }

    @Test
    @Config(qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
    fun theFolderBarSaysWhichFolderIsNotPickedYetRightToLeft() = capture("mihon-folders-none-ar.png") {
        androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
            FolderBar(MihonSide.SOURCE, null, null, onSide = {})
            SeriesList(library) {}
        }
    }

    private fun capture(name: String, content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.setContent {
            LocalizedFrame {
                Box(Modifier.fillMaxSize().background(Color(0xFFF7F6F2))) { content() }
            }
        }
        compose.waitForIdle()
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
