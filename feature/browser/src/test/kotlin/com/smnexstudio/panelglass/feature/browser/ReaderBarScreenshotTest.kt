package com.smnexstudio.panelglass.feature.browser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import com.smnexstudio.panelglass.core.ui.R
import com.smnexstudio.panelglass.core.ui.Tokens
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The reader's bar, drawn on its own so it can be looked at in both languages with the same state: three patches made,
 * translation on, and the one quiet line a site says when prepare-ahead is off there.
 *
 * Two classes because the locale qualifiers have to sit on the class: on a single method the frame keeps the window's
 * own language and direction, so it proves nothing about what he reads.
 */
@Composable
private fun TheBar(hiddenWindow: HiddenWindowOffer = HiddenWindowOffer.NONE) {
    val context = ApplicationProvider.getApplicationContext<Context>()
    PanelglassTheme(AppTheme.DEFAULT) {
        Box(Modifier.fillMaxWidth().background(Tokens.Ink)) {
            ReaderBarActive(
                working = false,
                error = null,
                scanStep = null,
                scanSteps = 0,
                patchCount = 3,
                engineLabel = "Gemini 2.5 Flash",
                note = context.getString(R.string.reader_prefetch_off_here),
                hiddenWindow = hiddenWindow,
                onCancelScan = {},
                onStop = {},
            )
        }
    }
}

/** The window is drawn into a bitmap directly: captureToImage waits for a redraw Robolectric never performs. */
private fun save(name: String, view: View) {
    val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
    view.draw(Canvas(bitmap))
    File("build/screenshots").apply { mkdirs() }.resolve("$name.png").outputStream()
        .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
}

/** Arabic, right to left, the direction he reads the app in. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h120dp-xxhdpi")
class ReaderBarArabicScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theQuietLineReadsRightToLeft() {
        compose.setContent { TheBar() }
        compose.waitForIdle()
        save("reader-bar-off-ar", compose.activity.window.decorView)
    }

    /** The same site where there is nothing to fetch: the line, and the offer to draw the page in a hidden window. */
    @Test
    fun theHiddenWindowOfferReadsRightToLeft() {
        compose.setContent { TheBar(HiddenWindowOffer.OFFERED) }
        compose.waitForIdle()
        save("reader-bar-hidden-ar", compose.activity.window.decorView)
    }
}

/** English, left to right, for the side-by-side look at the same state. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-rUS-ldltr-w411dp-h120dp-xxhdpi")
class ReaderBarEnglishScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theQuietLineReadsLeftToRight() {
        compose.setContent { TheBar() }
        compose.waitForIdle()
        save("reader-bar-off-en", compose.activity.window.decorView)
    }

    /** The same site where there is nothing to fetch: the line, and the offer to draw the page in a hidden window. */
    @Test
    fun theHiddenWindowOfferReadsLeftToRight() {
        compose.setContent { TheBar(HiddenWindowOffer.OFFERED) }
        compose.waitForIdle()
        save("reader-bar-hidden-en", compose.activity.window.decorView)
    }
}
