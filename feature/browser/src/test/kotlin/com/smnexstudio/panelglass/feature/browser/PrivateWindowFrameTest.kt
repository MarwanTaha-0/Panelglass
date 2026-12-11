package com.smnexstudio.panelglass.feature.browser

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.ui.PrivateWindowPalette
import com.smnexstudio.panelglass.core.ui.Tokens
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The private window as it stands the moment it opens: its real top row, with the way out where the back arrow sits in
 * an ordinary reader, over the page area before anything has loaded.
 *
 * What this cannot show, and does not pretend to: the page itself. The page is a WebView, and Robolectric cannot draw
 * one. So the frame is the window's chrome and its empty ground, which is exactly what he sees for the first moment,
 * and not a picture of a loaded page.
 */
@Composable
private fun ThePrivateWindow() {
    ReaderLocalizedFrame(AppTheme.DEFAULT) {
        PrivateWindowPalette(enabled = true) {
            Column(Modifier.fillMaxSize().background(Tokens.Ink)) {
                ReaderTopBar(
                    privateWindow = true,
                    // Short enough to sit whole in the pill in both languages: the same string clipped at opposite
                    // ends in Arabic and English reads as two different addresses, and a frame pair that looks like
                    // two different windows is worse than a shorter address.
                    url = "https://www.google.com/?q=saga",
                    onUrlChange = {}, onGo = {},
                    adBlockEnabled = true, onToggleAdBlock = {},
                    menuOpen = false, onMenuOpen = {}, onMenuDismiss = {},
                    onBack = {},
                ) {}
                HorizontalDivider(thickness = 1.dp, color = Tokens.InkRaised)
                // The page area, before the first frame: the reader paints it with the same ink it paints its chrome.
                Box(Modifier.weight(1f).fillMaxWidth())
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
@Config(sdk = [34], qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
class PrivateWindowFrameEnglishTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theWindowAsItOpens() {
        compose.setContent { ThePrivateWindow() }
        compose.waitForIdle()
        save("private-window-en", compose.activity.window.decorView)
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
class PrivateWindowFrameArabicTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theWindowAsItOpens() {
        compose.setContent { ThePrivateWindow() }
        compose.waitForIdle()
        save("private-window-ar", compose.activity.window.decorView)
    }
}
