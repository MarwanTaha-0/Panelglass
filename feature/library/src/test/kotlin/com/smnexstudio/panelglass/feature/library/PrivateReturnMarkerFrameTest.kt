package com.smnexstudio.panelglass.feature.library

import android.graphics.Bitmap
import android.graphics.Canvas
import android.text.TextUtils
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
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
import com.smnexstudio.panelglass.core.ui.SearchField
import com.smnexstudio.panelglass.core.ui.themeBackground
import com.smnexstudio.panelglass.core.ui.R as UiR
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The marker row above the Sites field, in both languages.
 *
 * It is the only thing between a session he stepped out of and one that gets wiped, and it has never been looked at.
 * Drawn where it actually sits - the ink bar over the field, with the page's own host under it - because a bar that
 * reads well on its own can still be the wrong weight above the field he types in.
 *
 * The direction comes from the frame's own locale through a provider: Robolectric's window stays left to right under an
 * Arabic qualifier, and a frame drawn without that is an English layout wearing Arabic words.
 */
@Composable
private fun TheMarker() {
    val rtl = TextUtils.getLayoutDirectionFromLocale(LocalConfiguration.current.locales[0]) == View.LAYOUT_DIRECTION_RTL
    CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        PanelglassTheme(AppTheme.DEFAULT) {
            Column(Modifier.fillMaxSize().themeBackground(AppTheme.DEFAULT)) {
                PrivateReturnMarker("https://mangadex.org/chapter/6f2a1c", onClick = {}, onClose = {})
                SearchField(
                    value = "", onValueChange = {}, placeholder = stringResource(UiR.string.library_search), onGo = {},
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
    }
}

private fun save(name: String, view: View) {
    val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
    view.draw(Canvas(bitmap))
    File("build/screenshots").apply { mkdirs() }.resolve("$name.png").outputStream()
        .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h200dp-xxhdpi")
class PrivateReturnMarkerArabicFrameTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theWayBackReadsRightToLeft() {
        compose.setContent { TheMarker() }
        compose.waitForIdle()
        save("private-return-marker-ar", compose.activity.window.decorView)
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-rUS-ldltr-w411dp-h200dp-xxhdpi")
class PrivateReturnMarkerEnglishFrameTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theWayBackReadsLeftToRight() {
        compose.setContent { TheMarker() }
        compose.waitForIdle()
        save("private-return-marker-en", compose.activity.window.decorView)
    }
}
