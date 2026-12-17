package com.smnexstudio.panelglass.feature.settings

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.LayoutDirection
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import com.smnexstudio.panelglass.core.ui.Tokens
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * Settings › Storage › Fonts, as a picture: the eight themes in Arabic, because that is how he reads the app, and the
 * same list in English.
 *
 * Drawn from [FontStorageList], the content the sheet shows, rather than from the sheet itself: a Robolectric capture
 * reads the activity's window and a bottom sheet is a dialog's, so a picture of the sheet would be a picture of an empty
 * screen. The rows are the three kinds the page lists - a family he downloaded, a font of his own, and the leftover of a
 * download that never finished - and the last capture adds the line a delete that failed writes, which is the only thing
 * on this screen that is not a row.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h680dp-xhdpi")
class FontStorageScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val rows = listOf(
        FontStorageRow("cat:amiri", "Amiri", 431_116, FontStorageKind.FAMILY),
        FontStorageRow("user:0123456789abcdef", "My own font", 55_000, FontStorageKind.MINE),
        FontStorageRow("cat:handjet", "Handjet", 12_345, FontStorageKind.LEFTOVER),
    )

    @Test fun theArabicListReadsInEveryTheme() = capture(AppTheme.entries.toList(), "ar")

    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h680dp-xhdpi")
    fun theEnglishListReads() = capture(listOf(AppTheme.DEFAULT), "en")

    /** The line a delete that failed writes, on the default theme: the one sentence here that is not a row. */
    @Test fun aFailedDeleteIsDrawnWithTheFontsName() {
        val activity = compose.activity
        compose.setContent {
            AppDirection {
                PanelglassTheme(AppTheme.DEFAULT) {
                    Box(Modifier.fillMaxWidth().background(Tokens.Card)) {
                        FontStorageList(rows, failed = "Handjet", onDelete = {}, onDone = {})
                    }
                }
            }
        }
        compose.waitForIdle()
        val line = activity.getString(UiR.string.set_storage_fonts_delete_failed, "Handjet")
        compose.onNodeWithText(line).assertExists()
        draw("settings-storage-fonts-failed")
    }

    private fun capture(themes: List<AppTheme>, language: String) {
        val activity = compose.activity
        val theme = mutableStateOf(themes.first())
        compose.setContent {
            AppDirection {
                PanelglassTheme(theme.value) {
                    Box(Modifier.fillMaxWidth().background(Tokens.Card)) {
                        FontStorageList(rows, failed = null, onDelete = {}, onDone = {})
                    }
                }
            }
        }
        compose.waitForIdle()
        // Every row, and the one action each of them offers: a theme that draws the text but not the delete is not a
        // screen that works.
        compose.onNodeWithText("Amiri").assertExists()
        compose.onNodeWithText("Handjet").assertExists()
        compose.onNodeWithText(activity.getString(UiR.string.set_storage_fonts_leftover)).assertExists()
        assertTrue(
            "no row offers a delete",
            compose.onAllNodesWithText(activity.getString(UiR.string.action_delete)).fetchSemanticsNodes().isNotEmpty(),
        )
        for (identity in themes) {
            theme.value = identity
            compose.waitForIdle()
            draw("settings-storage-fonts-$language-${identity.id}")
        }
    }

    /**
     * The direction follows the language, as the app's does: Robolectric gives the resources the qualifier's locale but
     * leaves the window left to right, so an Arabic capture without this draws Arabic in an English layout - a picture of
     * a screen nobody will ever see.
     */
    @Composable
    private fun AppDirection(content: @Composable () -> Unit) {
        val arabic = LocalConfiguration.current.locales[0].language == "ar"
        CompositionLocalProvider(LocalLayoutDirection provides if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr) {
            content()
        }
    }

    private fun draw(name: String) {
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File("build/screenshots").apply { mkdirs() }.resolve("$name.png").outputStream()
            .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
}
