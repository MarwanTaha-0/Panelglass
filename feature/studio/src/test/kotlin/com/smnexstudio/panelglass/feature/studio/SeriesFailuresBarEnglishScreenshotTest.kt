package com.smnexstudio.panelglass.feature.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.LayoutDirection
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Locale
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * The series' failed pages in English, which is the language whose words are longest for these two buttons: the bar has
 * to hold "Ignore failed" beside "Retry failed" without either being cut.
 *
 * A class of its own rather than a method in the Arabic one: a test's qualifiers are merged with its class's, and the
 * Arabic class's language would win, so the picture would come out in the wrong language under an English name.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-rUS-w411dp-h500dp-xxhdpi")
class SeriesFailuresBarEnglishScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theBarIsDrawnInEnglish() {
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    Column(Modifier.fillMaxWidth().background(Color.White)) {
                        SeriesFailuresBar(count = 12, onRetry = {}, onIgnore = {})
                    }
                }
            }
        }
        compose.waitForIdle()

        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File("build/screenshots").apply { mkdirs() }.resolve("series-failed-bar-en.png").outputStream()
            .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }

        // The picture has to be in the language its name says: the words are the app's own, not a default fallback.
        val count = String.format(Locale.US, compose.activity.getString(UiR.string.studio_series_failed), 12)
        compose.onNodeWithText(count).assertExists()
        compose.onNodeWithText(compose.activity.getString(UiR.string.studio_series_retry_failed)).assertExists()
        compose.onNodeWithText(compose.activity.getString(UiR.string.studio_series_ignore_failed)).assertExists()
    }
}
