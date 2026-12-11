package com.smnexstudio.panelglass.feature.studio.review

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.core.model.StudioStage
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.feature.studio.LocalizedFrame
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The review screen's status bar in both languages, the same state: page 3 of 9, four of them reviewed.
 *
 * The shortcut line opens with "Alt", a Latin word, which is the shape that used to lay the whole line out left to right
 * inside an Arabic screen and read the four shortcuts in the wrong order: the reader met Ctrl+Enter first.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class StatusBarScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    @Config(qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
    fun theShortcutLineIsDrawnInArabic() = bar("review-status-bar-ar")

    @Test
    @Config(qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
    fun theShortcutLineIsDrawnInEnglish() = bar("review-status-bar-en")

    private fun bar(name: String) {
        val pages = (1..9).map {
            StudioPage(
                id = it.toLong(), chapterId = 1, index = it - 1, file = "pages/k/original.png",
                width = 800, height = 1200,
                stages = if (it <= 4) setOf(StudioStage.REVIEWED) else emptySet(),
            )
        }
        compose.setContent {
            LocalizedFrame {
                Box(Modifier.fillMaxWidth().background(Tokens.Card).padding(vertical = 8.dp)) {
                    StatusBar(index = 2, pages = pages)
                }
            }
        }
        compose.waitForIdle()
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
