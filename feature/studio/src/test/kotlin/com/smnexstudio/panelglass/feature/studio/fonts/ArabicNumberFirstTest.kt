package com.smnexstudio.panelglass.feature.studio.fonts

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.room.Room
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.ui.StickerCard
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.numberedPlural
import com.smnexstudio.panelglass.core.ui.R as UiR
import com.smnexstudio.panelglass.feature.studio.LocalizedFrame
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * A line that starts with a number, read the way an Arabic reader reads it: the number comes first.
 *
 * Forty-seven Arabic strings open with a number placeholder, and an Arabic paragraph is right to left, so a leading
 * number without a strong character in front of it is placed at the visual end of the line - the wrong end for a
 * sentence that begins with it. U+200F is that character. This test reads the line the fonts screen actually draws and
 * asks the bidi algorithm where the leftmost character of the line comes from: with the mark, the leftmost character is
 * the end of the Arabic sentence, and without it, it is the number.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
class ArabicNumberFirstTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun aLineThatStartsWithANumberReadsWithTheNumberFirst() {
        var drawn = ""
        compose.setContent {
            LocalizedFrame(AppTheme.DEFAULT) {
                Box(Modifier.fillMaxSize().background(Tokens.Bg).padding(16.dp)) {
                    StickerCard {
                        Column(Modifier.width(320.dp)) {
                            val line = numberedPlural(UiR.plurals.studio_font_delete_used, 3, 3, "Inter")
                            drawn = line
                            Text(line)
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        capture("arabic-number-first")
        assertTrue("nothing was drawn", drawn.isNotEmpty())
        // The level of the line's first character: odd means the line starts with a character of its own direction, so
        // the number that follows it stays where the sentence starts. Even means the first character is the number
        // itself, which in a right-to-left paragraph puts it at the visual end of the line.
        val level = android.icu.text.Bidi(drawn, android.icu.text.Bidi.DIRECTION_RIGHT_TO_LEFT).getLevelAt(0)
        assertTrue(
            "the line reads '$drawn' and starts at bidi level $level, so its number is not read first",
            level % 2 == 1,
        )
    }

    private fun capture(name: String) {
        val dir = File("build/screenshots").apply { mkdirs() }
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
