package com.smnexstudio.panelglass

import android.graphics.Bitmap
import android.graphics.Canvas
import android.text.TextUtils
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import com.smnexstudio.panelglass.core.ui.StickerCard
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.R as UiR
import java.io.File
import java.util.Locale
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The first-open setup card in both languages, the same state: three things still to download, Wi-Fi only chosen.
 *
 * Its rows are a name on one side and a size on the other, and its Wi-Fi choice is a radio row, which is the shape that
 * has to mirror for an Arabic reader rather than only changing language. The card is drawn inside the screen: a dialog
 * is a window of its own, and a capture only reaches the activity's window.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class SetupScreenScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    @Config(qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
    fun theSetupCardIsDrawnInArabic() = card("setup-card-ar")

    @Test
    @Config(qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
    fun theSetupCardIsDrawnInEnglish() = card("setup-card-en")

    private fun card(name: String) {
        compose.setContent {
            LocalizedFrame {
                val ui = LocalConfiguration.current.locales[0]
                val pack = Locale.forLanguageTag("ja").getDisplayLanguage(ui).replaceFirstChar { it.titlecase(ui) }
                Box(Modifier.fillMaxSize().background(Tokens.Bg).padding(16.dp)) {
                    StickerCard {
                        FirstDownloadsBody(
                            items = listOf(
                                FirstDownload(stringResource(UiR.string.model_manga_ocr), 41L * 1024 * 1024),
                                FirstDownload(stringResource(UiR.string.model_lama), 190L * 1024 * 1024),
                                FirstDownload(stringResource(UiR.string.setup_pack, pack), 30L * 1024 * 1024),
                            ),
                            wifiOnly = true,
                            onWifiOnly = {},
                            onDownload = {},
                            onLater = {},
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        val dir = File("build/screenshots").apply { mkdirs() }
        runCatching {
            val view = compose.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }.onFailure { e ->
            File(dir, "$name-failure.txt").writeText(e.stackTraceToString())
        }.getOrThrow()
    }
}

/** The theme, and the layout direction the frame's own locale asks for: Robolectric's window stays left to right. */
@Composable
private fun LocalizedFrame(content: @Composable () -> Unit) {
    val rtl = TextUtils.getLayoutDirectionFromLocale(LocalConfiguration.current.locales[0]) == View.LAYOUT_DIRECTION_RTL
    CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        PanelglassTheme(AppTheme.DEFAULT) { content() }
    }
}
