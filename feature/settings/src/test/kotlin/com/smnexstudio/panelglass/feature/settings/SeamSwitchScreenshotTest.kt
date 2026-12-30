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
 * The seam feature's switch in its row on the translation settings page, in Arabic and in English, on and off.
 *
 * The row is the same one the batch sheet shows, so these pictures are the review of the label as much as of the switch.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h1600dp-xxhdpi")
class SeamSwitchScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun row(checked: Boolean, rtl: Boolean) {
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    Column(Modifier.padding(16.dp)) {
                        TokenCard {
                            ToggleCardRow(
                                compose.activity.getString(UiR.string.set_seams), checked,
                                secondary = compose.activity.getString(UiR.string.set_seams_note),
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
    fun theSeamSwitchInArabic() {
        row(checked = true, rtl = true)
        compose.waitForIdle()
        capture("settings-seams-on-ar", compose.activity.window.decorView)
        compose.onNodeWithText(compose.activity.getString(UiR.string.set_seams)).assertExists()
    }

}

/**
 * The same row in English.
 *
 * Its own class because the locale is a class annotation: a test method cannot ask for another one, and the Arabic class
 * drew Arabic whatever the layout direction was.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-rUS-ldltr-w411dp-h1600dp-xxhdpi")
class SeamSwitchEnglishScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theSeamSwitchOffInEnglish() {
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    Column(Modifier.padding(16.dp)) {
                        TokenCard {
                            ToggleCardRow(
                                compose.activity.getString(UiR.string.set_seams), false,
                                secondary = compose.activity.getString(UiR.string.set_seams_note),
                            ) {}
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        val bitmap = Bitmap.createBitmap(
            compose.activity.window.decorView.width,
            compose.activity.window.decorView.height,
            Bitmap.Config.ARGB_8888,
        )
        compose.activity.window.decorView.draw(Canvas(bitmap))
        File("build/screenshots").apply { mkdirs() }.resolve("settings-seams-off-en.png").outputStream()
            .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        compose.onNodeWithText(compose.activity.getString(UiR.string.set_seams)).assertExists()
    }
}
