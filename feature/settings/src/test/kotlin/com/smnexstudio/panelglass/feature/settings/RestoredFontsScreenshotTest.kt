package com.smnexstudio.panelglass.feature.settings

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.backup.RestoredFont
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.model.CatalogueFontState
import com.smnexstudio.panelglass.core.model.FontSlot
import com.smnexstudio.panelglass.core.render.StudioFonts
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
 * The fonts a restore could not use, as a picture at 360 dp: Arabic first, because that is how he reads the app, then
 * English.
 *
 * Drawn from [RestoredFontsList], the content the sheet shows, rather than from the sheet itself: a Robolectric capture
 * reads the activity's window and a bottom sheet is a dialog's, so a picture of the sheet would be a picture of an empty
 * screen. The rows are the three answers the screen can give - a family mid-transfer, a family waiting, and a font he
 * added on the other phone, which cannot be fetched - so one picture shows all of them.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h680dp-xhdpi")
class RestoredFontsScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    /** Every theme, because this sheet is read at night as often as by day and a row that vanishes on a dark card is a row lost. */
    @Test fun theArabicListDrawsEveryStateInEveryTheme() = capture("ar", AppTheme.entries.toList())

    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h680dp-xhdpi")
    fun theEnglishListDrawsEveryState() = capture("en", listOf(AppTheme.DEFAULT))

    private fun capture(language: String, themes: List<AppTheme>) {
        val activity = compose.activity
        StudioFonts.init(activity)
        val rows = listOf(
            row("cat:amiri", FontSlot.DIALOGUE),
            row("cat:handjet", FontSlot.SFX),
            PendingFontRow(RestoredFont("user:0123456789abcdef", FontSlot.READER, downloadable = false), null, 0L, null),
        )
        val states = mapOf("cat:amiri" to CatalogueFontState.Downloading(180_000, 431_116))
        val theme = mutableStateOf(themes.first())
        compose.setContent {
            // The direction follows the language, as the app's does: Robolectric gives the resources the qualifier's
            // locale but leaves the window left to right, so an Arabic capture without this draws Arabic in an English
            // layout - a picture of a screen nobody will ever see.
            val arabic = LocalConfiguration.current.locales[0].language == "ar"
            CompositionLocalProvider(LocalLayoutDirection provides if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                PanelglassTheme(theme.value) {
                    Box(Modifier.fillMaxWidth().background(Tokens.Card)) {
                        RestoredFontsList(rows, states, onDownload = {}, onDownloadNow = {}, onIgnore = {}, onDone = {})
                    }
                }
            }
        }
        compose.waitForIdle()

        // The three rows, each with the answer it can give: a download in progress, a family waiting, and the sentence
        // that says a font from the other phone has to be added again.
        compose.onNodeWithText("Amiri").assertExists()
        compose.onNodeWithText("Handjet").assertExists()
        compose.onNodeWithText(activity.getString(UiR.string.backup_fonts_local_name)).assertExists()
        compose.onNodeWithText(activity.getString(UiR.string.backup_fonts_downloading)).assertExists()
        assertTrue(
            "no row offers a download, so the sheet cannot fetch anything",
            compose.onAllNodesWithText(activity.getString(UiR.string.action_download)).fetchSemanticsNodes().isNotEmpty(),
        )
        assertTrue(
            "no row offers Ignore",
            compose.onAllNodesWithText(activity.getString(UiR.string.backup_fonts_ignore)).fetchSemanticsNodes().size >= 3,
        )

        for (identity in themes) {
            theme.value = identity
            compose.waitForIdle()
            val view = activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File("build/screenshots").apply { mkdirs() }
                .resolve("settings-restored-fonts-$language-${identity.id}.png").outputStream()
                .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }

    /** One row as the screen shows it: the family's name here, and the pinned download the catalogue carries. */
    private fun row(id: String, slot: FontSlot): PendingFontRow {
        val entry = StudioFonts.find(id) ?: error("$id is not in the catalogue")
        return PendingFontRow(RestoredFont(id, slot, downloadable = true), entry.name, entry.downloadSize, entry.download)
    }
}
