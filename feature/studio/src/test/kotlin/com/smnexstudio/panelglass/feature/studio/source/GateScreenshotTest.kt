package com.smnexstudio.panelglass.feature.studio.source

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Draws the pre-flight gate's questions and writes them as PNGs under `build/screenshots`, so the sheet can be looked at
 * without a phone: the pictures are what the review of a screen rests on, and this box cannot build the module to take
 * them itself. A capture that the graphics stack refuses prints why and leaves no file; the workflow that uploads these
 * fails when there is nothing to upload, which is where that should be noticed, not here.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class GateScreenshotTest {

    @get:Rule val compose = createComposeRule()

    private val questions = listOf(
        BatchPreflight.Question.ChapterExists(7f, "Ch 007 - The Gate"),
        BatchPreflight.Question.NumberUsedTwice(12f, listOf("Ch 012", "Ch 012 - Extra")),
        BatchPreflight.Question.ChapterWithoutNumber("Bonus Story"),
        BatchPreflight.Question.CoverNotOurs("Solo Leveling"),
    )

    @Test
    fun theGatesQuestionsAreDrawn() {
        compose.setContent {
            PanelglassTheme(AppTheme.PANEL_POP) {
                Box(Modifier.fillMaxSize().background(Color(0xFFF2F1EC))) {
                    GateSheetBody(questions = questions)
                }
            }
        }
        capture("gate-questions")
    }

    @Test
    fun aSingleQuestionIsDrawn() {
        compose.setContent {
            PanelglassTheme(AppTheme.DEFAULT) {
                Box(Modifier.fillMaxSize().background(Color(0xFFF7F6F2))) {
                    GateSheetBody(questions = listOf(BatchPreflight.Question.ChapterTooLong("Ch 003 - Long One", 512)))
                }
            }
        }
        capture("gate-one-question")
    }

    private fun capture(name: String) {
        val dir = File("build/screenshots").apply { mkdirs() }
        runCatching {
            compose.waitForIdle()
            val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
            File(dir, "$name.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }.onFailure { e ->
            // The reason a render did not happen belongs in the artifact too: a test's own output does not reach the
            // job log, and an empty artifact with no explanation costs a whole round trip to find out.
            File(dir, "$name-failure.txt").writeText(e.stackTraceToString())
        }
    }
}
