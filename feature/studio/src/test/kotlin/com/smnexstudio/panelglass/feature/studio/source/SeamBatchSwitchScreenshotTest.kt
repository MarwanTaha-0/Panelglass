package com.smnexstudio.panelglass.feature.studio.source

import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.LayoutDirection
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.RoleFonts
import com.smnexstudio.panelglass.core.model.Settings
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import com.smnexstudio.panelglass.core.ui.fonts.FontChoices
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * The seam switch in the sheet a batch starts from, in Arabic and in English.
 *
 * It sits above the chapter rows and reads the same stored setting the Settings page shows, so the picture is the review
 * of both the placement and the label.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
class SeamBatchSwitchScreenshotTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun chapter(name: String, number: Float, pages: Int) = SourceChapter(
        name = name,
        uri = Uri.parse("content://mihon/local/tomb-raider-king/" + name),
        format = ChapterFormat.FOLDER,
        number = number,
        title = name,
        pages = pages,
        size = 1024L,
        info = null,
    )

    private fun series() = SourceSeries(
        name = "Tomb Raider King",
        uri = Uri.parse("content://mihon/local/tomb-raider-king"),
        key = "local/tomb-raider-king",
        info = null,
        chapters = listOf(chapter("Ch 001", 1f, 20), chapter("Ch 002", 2f, 18)),
    )

    private fun capture(name: String, view: View) {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File("build/screenshots").apply { mkdirs() }.resolve("$name.png").outputStream()
            .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun sheet(seams: Boolean, rtl: Boolean) {
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    MihonScreenLayout(
                        content = { Column(Modifier.fillMaxSize()) { ChapterList(series()) } },
                        sheets = {
                            BatchSheet(
                                series = series(),
                                settings = Settings(seamsEnabled = seams),
                                tgt = Lang.AR,
                                fonts = RoleFonts.single(null),
                                translated = emptySet(),
                                fontChoices = FontChoices(emptyList(), null, {}, {}),
                                onSetFont = { _, _ -> },
                                onSetSfx = {},
                                onSetQuality = {},
                                onSetBudget = {},
                                onStart = { _, _ -> },
                                onDismiss = {},
                            )
                        },
                    )
                }
            }
        }
    }

    @Test
    fun theSeamSwitchInTheBatchSheetInArabic() {
        sheet(seams = true, rtl = true)
        compose.waitForIdle()
        capture("batch-sheet-seams-on-ar", compose.activity.window.decorView)
        compose.onNodeWithText(compose.activity.getString(UiR.string.set_seams)).assertExists()
    }

}

/**
 * The same sheet in English.
 *
 * Its own class for the same reason as the settings row: the locale is a class annotation, and the Arabic class drew
 * Arabic whatever the layout direction was.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
class SeamBatchSwitchEnglishScreenshotTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun chapter(name: String, number: Float, pages: Int) = SourceChapter(
        name = name,
        uri = Uri.parse("content://mihon/local/tomb-raider-king/" + name),
        format = ChapterFormat.FOLDER,
        number = number,
        title = name,
        pages = pages,
        size = 1024L,
        info = null,
    )

    private fun series() = SourceSeries(
        name = "Tomb Raider King",
        uri = Uri.parse("content://mihon/local/tomb-raider-king"),
        key = "local/tomb-raider-king",
        info = null,
        chapters = listOf(chapter("Ch 001", 1f, 20), chapter("Ch 002", 2f, 18)),
    )

    @Test
    fun theSeamSwitchInTheBatchSheetInEnglish() {
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    MihonScreenLayout(
                        content = { Column(Modifier.fillMaxSize()) { ChapterList(series()) } },
                        sheets = {
                            BatchSheet(
                                series = series(),
                                settings = Settings(seamsEnabled = false),
                                tgt = Lang.AR,
                                fonts = RoleFonts.single(null),
                                translated = emptySet(),
                                fontChoices = FontChoices(emptyList(), null, {}, {}),
                                onSetFont = { _, _ -> },
                                onSetSfx = {},
                                onSetQuality = {},
                                onSetBudget = {},
                                onStart = { _, _ -> },
                                onDismiss = {},
                            )
                        },
                    )
                }
            }
        }
        compose.waitForIdle()
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File("build/screenshots").apply { mkdirs() }.resolve("batch-sheet-seams-off-en.png").outputStream()
            .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        compose.onNodeWithText(compose.activity.getString(UiR.string.set_seams)).assertExists()
    }
}
