package com.smnexstudio.panelglass.feature.studio.source

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.model.BatchProblem
import com.smnexstudio.panelglass.core.model.PageFailure
import com.smnexstudio.panelglass.core.model.ProblemKind
import com.smnexstudio.panelglass.core.model.SaveFailure
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The problems sheet as an Arabic reader gets it: right to left, every row in his own voice, and one row for each kind
 * of answer the sheet gives.
 *
 * It is its own class rather than a method in the English test because the qualifiers have to be on the class: set on a
 * single method the frame came out left to right, with the Arabic text laid out the English way, which is the one thing
 * this capture exists to check.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
class ProblemsSheetArabicScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun everyKindOfProblemReadsRightToLeft() {
        val problems = listOf(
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
        compose.setContent {
            // The locale qualifier gives the screen its Arabic strings, but Robolectric's window keeps an LTR layout
            // direction, so every row came out in code order with the text left-aligned. On a phone the direction comes
            // from the locale; here it has to be said out loud or the frame proves nothing about an Arabic reader.
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    Box(Modifier.fillMaxWidth().background(Color(0xFFF7F6F2))) {
                        ProblemsSheetBody(problems = problems)
                    }
                }
            }
        }
        compose.waitForIdle()
        val dir = File("build/screenshots").apply { mkdirs() }
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File(dir, "problems-list-ar.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
