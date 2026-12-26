package com.smnexstudio.panelglass.feature.settings

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import com.smnexstudio.panelglass.core.ui.R as UiR
import com.smnexstudio.panelglass.core.ui.themeBackground
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The per-minute limit's switch and its number, in the batch pacing card: off by default, and on with its number when he
 * turns it on.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h914dp-xhdpi")
class RateLimitRowEnglishCaptureTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun theSwitchAndItsNumberOnTheStudioPage() = capture(compose, compose.activity, "rate-limit-row-en")
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h914dp-xhdpi")
class RateLimitRowArabicCaptureTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun theSwitchAndItsNumberOnTheStudioPage() = capture(compose, compose.activity, "rate-limit-row-ar")
}

private fun capture(
    rule: androidx.compose.ui.test.junit4.ComposeContentTestRule,
    activity: ComponentActivity,
    name: String,
) {
    val rig = SettingsRig(ApplicationProvider.getApplicationContext())
    val vm = rig.vm()
    // On, with a number that is his to change: the picture has to show the row he will actually see when he turns it on.
    runBlocking {
        rig.settings.setRateLimitPerMinuteOn(true)
        rig.settings.setRateLimitPerMinute(40)
    }
    rule.setContent {
        val arabic = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language == "ar"
        CompositionLocalProvider(LocalLayoutDirection provides if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr) {
            PanelglassTheme(AppTheme.DEFAULT) {
                androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().themeBackground(AppTheme.DEFAULT)) {
                    SettingsScreen(vm = vm)
                }
            }
        }
    }
    // The hub's Studio row, then the card, scrolled to the limit's own row.
    rule.onNodeWithText(activity.getString(UiR.string.nav_studio)).performClick()
    rule.waitForIdle()
    val label = activity.getString(UiR.string.set_rate_limit_on)
    rule.onNodeWithText(label).performScrollTo()
    rule.waitForIdle()
    // The number is under the switch, and it is the one he set.
    rule.onNodeWithText(activity.getString(UiR.string.set_rate_limit_value, 40)).assertExists()
    val view = (rule as androidx.compose.ui.test.junit4.AndroidComposeTestRule<*, ComponentActivity>).activity.window.decorView
    val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
    view.draw(android.graphics.Canvas(bitmap))
    File("build/screenshots").apply { mkdirs() }.resolve("$name.png").outputStream()
        .use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
}
