package com.smnexstudio.panelglass.feature.settings

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.LayoutDirection
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.ui.ApiKeyCard
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * The copy button beside the key field: drawn, and saying so when it is pressed.
 *
 * His key is masked on screen and the button is the only way it leaves the entry, so the pictures are the review of it:
 * the button in the row, and the sentence that says the key went. With nothing to copy there is no button at all, and
 * the room it takes is kept either way, so the field does not change width under his finger.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h1600dp-xxhdpi")
class KeyCopyScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun sheet(hasKey: Boolean) {
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    ApiKeyCard(
                        engine = EngineId.CUSTOM,
                        hasKey = hasKey,
                        currentModel = "grok-4-fast",
                        currentBaseUrl = "https://api.x.ai/v1",
                        onSave = { _, _, _, _ -> },
                        onRemove = if (hasKey) ({}) else null,
                        onDismiss = {},
                        // The list is not what this picture is about, and asking for it would put a request behind it.
                        autoLoadModels = false,
                        onTest = { _, _, _ -> },
                        onCopyKey = { "sk-live-1234" },
                    )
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

    private fun text(id: Int) = compose.activity.getString(id)

    @Test
    fun theCopyButtonIsDrawnBesideTheKeyInArabic() {
        sheet(hasKey = true)
        compose.waitForIdle()

        capture("settings-key-copy-ar", compose.activity.window.decorView)
        compose.onNodeWithContentDescription(text(UiR.string.key_copy)).assertExists()
    }

    /** Nothing saved and nothing typed: no button, and the room it would take is still kept, so nothing shifts. */
    @Test
    fun nothingToCopyDrawsNoButton() {
        sheet(hasKey = false)
        compose.waitForIdle()

        compose.onNodeWithContentDescription(text(UiR.string.key_copy)).assertDoesNotExist()
        capture("settings-key-copy-empty-ar", compose.activity.window.decorView)
    }

    @Test
    fun copyingSaysSoInArabic() {
        sheet(hasKey = true)
        compose.waitForIdle()
        // The clock is held so the sentence is still there when the picture is taken: it lasts a second and a half.
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription(text(UiR.string.key_copy)).performClick()
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()

        compose.onNodeWithText(text(UiR.string.key_copied)).assertExists()
        capture("settings-key-copied-ar", compose.activity.window.decorView)
    }
}
