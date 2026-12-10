package com.smnexstudio.panelglass.feature.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.smnexstudio.panelglass.core.ui.ActionRow
import com.smnexstudio.panelglass.core.ui.PrimaryPill
import com.smnexstudio.panelglass.core.ui.SearchField
import com.smnexstudio.panelglass.core.ui.SectionLabel
import com.smnexstudio.panelglass.core.ui.ToggleCardRow
import com.smnexstudio.panelglass.core.ui.TokenCard
import com.smnexstudio.panelglass.core.ui.ValueRow
import com.smnexstudio.panelglass.core.ui.numberedPlural
import com.smnexstudio.panelglass.core.ui.numberedString
import com.smnexstudio.panelglass.core.ui.R as UiR
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The shared rows, drawn in both directions with the kind of content that breaks: a Latin series name, a chapter
 * number, and a path like `local/Solo Leveling/Ch 015` sitting inside Arabic sentences.
 *
 * One class with a qualifier per method, because the direction now comes from the locale the frame reads rather than
 * from the window, so a method-level locale is enough to draw it the other way.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class SharedRowsDirectionScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    @Config(qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
    fun theSharedRowsReadRightToLeft() = capture("shared-rows-ar.png")

    @Test
    @Config(qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
    fun theSharedRowsReadLeftToRight() = capture("shared-rows-en.png")

    private fun capture(name: String) {
        compose.setContent {
            LocalizedFrame {
                Column(Modifier.fillMaxWidth().background(Color(0xFFF7F6F2)).padding(16.dp)) {
                    // Every label comes from the resources, so the frame reads the language its locale asks for; only
                    // the content that is the same in both languages - the series name and the path - is written here.
                    SectionLabel(stringResource(UiR.string.nav_studio))
                    TokenCard {
                        ValueRow(stringResource(UiR.string.mihon_author), "Solo Leveling", onClick = {})
                        ValueRow(stringResource(UiR.string.mihon_language), "local/Solo Leveling/Ch 015", onClick = {})
                        ActionRow(
                            numberedString(UiR.string.studio_chapter_label, 15),
                            numberedPlural(UiR.plurals.mihon_pages, 5, 5),
                            stringResource(UiR.string.mihon_summary),
                        )
                        ToggleCardRow(stringResource(UiR.string.mihon_status), true, stringResource(UiR.string.mihon_genres), onChange = {})
                    }
                    PrimaryPill(stringResource(UiR.string.studio_import), onClick = {})
                    SearchField(value = "", onValueChange = {}, placeholder = stringResource(UiR.string.library_search), onGo = {})
                }
            }
        }
        compose.waitForIdle()
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
