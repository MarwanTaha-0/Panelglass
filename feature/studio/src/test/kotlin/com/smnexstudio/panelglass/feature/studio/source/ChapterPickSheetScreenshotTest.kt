package com.smnexstudio.panelglass.feature.studio.source

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.headingFont
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The chapter picker in Arabic, as Marwan reads it: twelve chapters, the first three already translated, and the ones
 * that are new ticked.
 *
 * The picture is the check on the promise "ترجمة فصول جديدة": a translated chapter has to be visibly tagged and
 * visibly not ticked, a new one has to be ticked, and both have to be tappable. It also shows what the sheet does with a
 * list longer than three quarters of the screen, since twelve rows do not fit.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
class ChapterPickSheetScreenshotTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun translatedChaptersAreTaggedAndLeftUnticked() {
        val numbers = (1..12).map { it.toFloat() }
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    Column(Modifier.fillMaxSize().background(Tokens.Bg)) {
                        Row(
                            Modifier.fillMaxWidth().height(24.dp).padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("9:41", fontSize = 11.sp, color = Tokens.Ink, fontWeight = FontWeight.W700)
                            Spacer(Modifier.weight(1f))
                            Text("\u25CF \u25CF \u25CF", fontSize = 8.sp, color = Tokens.InkSoft)
                        }
                        Text(
                            "سولو ليفلينغ", fontFamily = headingFont(), fontWeight = FontWeight.W800, fontSize = 22.sp,
                            color = Tokens.Ink, modifier = Modifier.padding(16.dp),
                        )
                    }
                    ChapterPickSheet(
                        numbers = numbers,
                        // Chapters 4 to 12 are the new ones, so they are the ones a batch takes by default.
                        ticked = (3..11).toSet(),
                        translated = (0..2).toSet(),
                        onToggle = {},
                        onDone = {},
                        onDismiss = {},
                    )
                }
            }
        }
        capture("studio-batch-chapters-ar")
    }

    /**
     * A folder with chapters missing, in Arabic. The folder holds 1, 2, 5 and 9: chapters 3 and 4 are listed one by one
     * where they belong, and 6 to 8 read as one row, so the number beside chapter 9 is the chapter's own number and not
     * its place in a list of four.
     */
    @Test
    fun missingChaptersHoldTheirPlacesAndARunOfThemReadsAsOneRow() {
        capturePicker("studio-batch-chapters-gaps-ar", LayoutDirection.Rtl)
    }

    /** The same folder in English, the same state: the two frames differ in language and nothing else. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-w411dp-h914dp-xxhdpi")
    fun theSameGapsAreDrawnInEnglish() {
        capturePicker("studio-batch-chapters-gaps-en", LayoutDirection.Ltr)
    }

    /**
     * The same list in the dark theme. The word غير موجود carries the meaning, so the red only has to be seen; it still
     * has to be seen, and a red picked against a white sheet is the one that disappears on a dark one.
     */
    @Test
    fun theMissingRowsAreStillReadableInTheDarkTheme() {
        capturePicker("studio-batch-chapters-gaps-ar-dark", LayoutDirection.Rtl, AppTheme.DEFAULT_DARK)
    }

    private fun capturePicker(name: String, direction: LayoutDirection, theme: AppTheme = AppTheme.DEFAULT) {
        // 1, 2, 5, 9: one run of two missing chapters and one run of three.
        val numbers = listOf(1f, 2f, 5f, 9f)
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                PanelglassTheme(theme) {
                    ChapterPickSheet(
                        numbers = numbers,
                        // Chapter 5 is the one he ticked; chapter 1 the library already holds translated.
                        ticked = setOf(2),
                        translated = setOf(0),
                        onToggle = {},
                        onDone = {},
                        onDismiss = {},
                    )
                }
            }
        }
        capture(name)
    }

    /** The window is drawn into a bitmap directly: captureToImage waits for a redraw Robolectric never performs. */
    private fun capture(name: String) {
        val dir = File("build/screenshots").apply { mkdirs() }
        runCatching {
            compose.waitForIdle()
            val view = compose.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }.onFailure { e ->
            File(dir, "$name-failure.txt").writeText(e.stackTraceToString())
        }.getOrThrow()
    }
}
