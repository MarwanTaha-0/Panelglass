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
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.LayoutDirection
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import com.smnexstudio.panelglass.feature.studio.glossary.GlossaryBuildResult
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
 * The two actions the series screen added for its own wording: the terms the engines are told, and the build that reads
 * them back out of the chapters it has already translated.
 *
 * The states that matter are the row itself and the row while a build is going, where the build button is drawn disabled
 * rather than starting a second call, plus the line a finished build leaves under it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h500dp-xxhdpi")
class GlossaryActionsScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun row(building: Boolean = false, result: GlossaryBuildResult? = null) {
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    Column(Modifier.fillMaxWidth().background(Color.White)) {
                        GlossaryActionsRow(building = building, result = result, onOpen = {}, onBuild = {})
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun save(name: String) {
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File("build/screenshots").apply { mkdirs() }.resolve("$name.png").outputStream()
            .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun text(id: Int, vararg args: Any) =
        if (args.isEmpty()) compose.activity.getString(id) else compose.activity.getString(id, *args)

    /** The line a build answered with, as the app writes its numbers: Western digits in every language. */
    private fun builtLine(added: Int, suggested: Int) =
        String.format(Locale.US, compose.activity.resources.getString(UiR.string.studio_glossary_built), added, suggested)

    @Test
    fun theTwoActionsAreDrawnInArabic() {
        row()

        compose.onNodeWithText(text(UiR.string.studio_glossary_open)).assertIsEnabled()
        compose.onNodeWithText(text(UiR.string.studio_glossary_build)).assertIsEnabled()
        save("studio-glossary-actions-ar")
    }

    /** While a build is going the button says so by being disabled, and the line under it is what it answered. */
    @Test
    fun aRunningBuildDisablesTheButtonAndTheAnswerIsShown() {
        row(building = true, result = GlossaryBuildResult.Built(added = 6, suggested = 2, chapters = 4))

        compose.onNodeWithText(text(UiR.string.studio_glossary_build)).assertIsNotEnabled()
        compose.onNodeWithText(builtLine(6, 2)).assertExists()
        save("studio-glossary-actions-ar-built")
    }
}
