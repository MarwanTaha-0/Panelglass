package com.smnexstudio.panelglass.feature.settings

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * The hidden-window row on Settings › Reader, scrolled into view and drawn, because it is a new switch with a long cost
 * line under it and the sentence has to fit the card in both languages.
 *
 * The page is the real one, with the real store behind it, so the switch is drawn off: that is the state it ships in.
 * Two classes because the locale has to sit on the class, as the other screenshot tests do.
 */
private fun drawSettings(context: android.content.Context, name: String, compose: androidx.compose.ui.test.junit4.AndroidComposeTestRule<*, ComponentActivity>, rig: SettingsRig) {
    val vm = rig.vm()
    compose.setContent {
        // Robolectric gives the resources the qualifier's language but leaves the window left to right, so an Arabic
        // capture without this draws Arabic words in a left-to-right layout - a screen nobody will ever see.
        val arabic = LocalConfiguration.current.locales[0].language == "ar"
        CompositionLocalProvider(LocalLayoutDirection provides if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr) {
            PanelglassTheme(AppTheme.DEFAULT) { SettingsScreen(vm = vm) }
        }
    }
    compose.onNodeWithText(compose.activity.getString(UiR.string.nav_sites)).performSemanticsAction(SemanticsActions.OnClick)
    compose.waitForIdle()
    compose.onNodeWithText(context.getString(UiR.string.set_offscreen_label)).performScrollTo()
    compose.waitForIdle()
    val view = compose.activity.window.decorView
    val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
    view.draw(Canvas(bitmap))
    File("build/screenshots").apply { mkdirs() }.resolve("$name.png").outputStream()
        .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
}

/** Arabic, right to left, the direction he reads the app in. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
class OffscreenRowArabicScreenshotTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var rig: SettingsRig

    @get:Rule val rules: RuleChain =
        RuleChain.outerRule(object : ExternalResource() { override fun after() = rig.close() }).around(compose)

    @Test
    fun theHiddenWindowRowReadsRightToLeft() {
        rig = SettingsRig(ApplicationProvider.getApplicationContext())
        drawSettings(ApplicationProvider.getApplicationContext(), "settings-offscreen-ar", compose, rig)
    }
}

/** English, left to right, the same row in the same state. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
class OffscreenRowEnglishScreenshotTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var rig: SettingsRig

    @get:Rule val rules: RuleChain =
        RuleChain.outerRule(object : ExternalResource() { override fun after() = rig.close() }).around(compose)

    @Test
    fun theHiddenWindowRowReadsLeftToRight() {
        rig = SettingsRig(ApplicationProvider.getApplicationContext())
        drawSettings(ApplicationProvider.getApplicationContext(), "settings-offscreen-en", compose, rig)
    }
}
