package com.smnexstudio.panelglass.feature.studio.source

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.smnexstudio.panelglass.core.model.BatchProblem
import com.smnexstudio.panelglass.core.model.PageFailure
import com.smnexstudio.panelglass.core.model.ProblemKind
import com.smnexstudio.panelglass.core.model.SaveFailure
import com.smnexstudio.panelglass.feature.studio.LocalizedFrame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The problems sheet as a reader gets it, once in each language, from the same four problems: a chapter whose pages
 * could not be read, a save folder that is gone, a phone out of space, and a batch that stopped partway.
 *
 * The same fixture in both directions is the point: the words come from the resources and only the language changes, so
 * a frame that comes back with the other language's words in it is a real defect and not a fixture to explain away.
 * The paths beside the chapters are the Latin runs that break first.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class ProblemsSheetDirectionScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val problems = listOf(
        BatchProblem(
            chapterId = 1, chapter = "Ch 014", series = "Solo Leveling", kind = ProblemKind.PAGES_FAILED, pages = 3,
            pageFailure = PageFailure.SOURCE, at = 1L,
        ),
        BatchProblem(
            chapterId = 2, chapter = "Ch 015", series = "Solo Leveling", kind = ProblemKind.SAVE_FAILED,
            detail = "local/Solo Leveling/Ch 015", failure = SaveFailure.NO_SERIES_FOLDER, at = 2L,
        ),
        BatchProblem(
            chapterId = 3, chapter = "Ch 016", series = "Solo Leveling", kind = ProblemKind.SAVE_FAILED,
            detail = "local/Solo Leveling/Ch 016", failure = SaveFailure.NO_SPACE, at = 3L,
        ),
        BatchProblem(
            chapterId = 4, chapter = "Ch 017", series = "Solo Leveling", kind = ProblemKind.SAVE_STOPPED, pages = 4,
            chapterIds = listOf(4L, 5L, 6L, 7L), at = 4L,
        ),
    )

    @Test
    @Config(qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
    fun theProblemsSheetReadsRightToLeft() = capture("problems-ar.png")

    @Test
    @Config(qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
    fun theProblemsSheetReadsLeftToRight() = capture("problems-en.png")

    private fun capture(name: String) {
        compose.setContent {
            LocalizedFrame {
                Box(Modifier.fillMaxWidth().background(Color(0xFFF7F6F2))) {
                    ProblemsSheetBody(problems = problems)
                }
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
