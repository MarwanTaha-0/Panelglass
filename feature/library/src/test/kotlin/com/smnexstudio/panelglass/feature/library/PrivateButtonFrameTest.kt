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
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import com.smnexstudio.panelglass.core.ui.PrivateWindowPhase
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
 * The Sites window's field with the private button in one of its four states, so the four can be looked at in both
 * languages. Drawn through a provider that sets the direction from the frame's own locale: Robolectric's window stays
 * left to right under an Arabic qualifier, and a frame drawn without that is an English layout with Arabic words.
 */
@Composable
private fun TheField(phase: PrivateWindowPhase, query: String = "") {
    val rtl = TextUtils.getLayoutDirectionFromLocale(LocalConfiguration.current.locales[0]) == View.LAYOUT_DIRECTION_RTL
    CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        PanelglassTheme(AppTheme.DEFAULT) {
            Column(Modifier.fillMaxSize().themeBackground(AppTheme.DEFAULT)) {
                SearchField(
                    value = query, onValueChange = {}, placeholder = stringResource(UiR.string.library_search), onGo = {},
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    trailing = { PrivateBrowsingButton(phase) {} },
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
@Config(sdk = [34], qualifiers = "en-rUS-ldltr-w411dp-h150dp-xxhdpi")
class PrivateButtonFrameEnglishTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun draw(phase: PrivateWindowPhase, name: String, query: String = "") {
        // A spinner animates forever, so the clock is driven by hand: waitForIdle would wait for an animation that never
        // ends, and a frame taken at zero shows a dot rather than the arc the state actually draws.
        val spinning = phase == PrivateWindowPhase.OPENING || phase == PrivateWindowPhase.LOADING
        if (spinning) compose.mainClock.autoAdvance = false
        compose.setContent { TheField(phase, query) }
        if (spinning) compose.mainClock.advanceTimeBy(320) else compose.waitForIdle()
        save(name, compose.activity.window.decorView)
    }

    @Test fun shut() = draw(PrivateWindowPhase.CLOSED, "private-button-1-shut-en")
    @Test fun opening() = draw(PrivateWindowPhase.OPENING, "private-button-2-opening-en", query = "vinland saga")
    @Test fun open() = draw(PrivateWindowPhase.OPEN, "private-button-3-open-en", query = "vinland saga")
    @Test fun loading() = draw(PrivateWindowPhase.LOADING, "private-button-4-loading-en", query = "vinland saga")
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h150dp-xxhdpi")
class PrivateButtonFrameArabicTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun draw(phase: PrivateWindowPhase, name: String, query: String = "") {
        // A spinner animates forever, so the clock is driven by hand: waitForIdle would wait for an animation that never
        // ends, and a frame taken at zero shows a dot rather than the arc the state actually draws.
        val spinning = phase == PrivateWindowPhase.OPENING || phase == PrivateWindowPhase.LOADING
        if (spinning) compose.mainClock.autoAdvance = false
        compose.setContent { TheField(phase, query) }
        if (spinning) compose.mainClock.advanceTimeBy(320) else compose.waitForIdle()
        save(name, compose.activity.window.decorView)
    }

    @Test fun shut() = draw(PrivateWindowPhase.CLOSED, "private-button-1-shut-ar")
    @Test fun opening() = draw(PrivateWindowPhase.OPENING, "private-button-2-opening-ar", query = "فينلاند ساجا")
    @Test fun open() = draw(PrivateWindowPhase.OPEN, "private-button-3-open-ar", query = "فينلاند ساجا")
    @Test fun loading() = draw(PrivateWindowPhase.LOADING, "private-button-4-loading-ar", query = "فينلاند ساجا")
}
