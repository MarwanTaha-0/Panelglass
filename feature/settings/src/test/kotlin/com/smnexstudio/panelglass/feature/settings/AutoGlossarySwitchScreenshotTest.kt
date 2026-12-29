package com.smnexstudio.panelglass.feature.settings

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import com.smnexstudio.panelglass.core.ui.ToggleCardRow
import com.smnexstudio.panelglass.core.ui.TokenCard
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * The switch that stops the automatic glossary, in its row on the translation settings page.
 *
 * The pictures are the review of it: the label and the note under it say what stops, so the switch cannot be read as
 * deleting the glossary, in Arabic and in English, on and off.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h1600dp-xxhdpi")
class AutoGlossarySwitchScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun row(checked: Boolean) {
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    Column(Modifier.padding(16.dp)) {
                        TokenCard {
                            ToggleCardRow(
                                compose.activity.getString(UiR.string.set_auto_glossary), checked,
                                secondary = compose.activity.getString(UiR.string.set_auto_glossary_note),
                            ) {}
                        }
                    }
                }
            }
        }
    }

    private fun capture(name: String, view: View) {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File("build/screenshots").apply { mkdirs() }.resolve("$name.png").outputStream()
            .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun theSwitchIsDrawnOnInArabic() {
        row(checked = true)
        compose.waitForIdle()

        capture("settings-auto-glossary-on-ar", compose.activity.window.decorView)
        compose.onNodeWithText(compose.activity.getString(UiR.string.set_auto_glossary)).assertExists()
    }

    @Test
    fun theSwitchIsDrawnOffInArabic() {
        row(checked = false)
        compose.waitForIdle()

        capture("settings-auto-glossary-off-ar", compose.activity.window.decorView)
        compose.onNodeWithText(compose.activity.getString(UiR.string.set_auto_glossary_note)).assertExists()
    }
}
