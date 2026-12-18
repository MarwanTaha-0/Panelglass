package com.smnexstudio.panelglass.feature.settings

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.db.TokenUsageRow
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import com.smnexstudio.panelglass.core.ui.R
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.themeBackground
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The tokens window as he will see it: several models, a period picked, and a model hidden while the total stays put.
 *
 * The two numbers the window must never confuse are in the pictures: the total at the top, which counts everything, and
 * the list under it, which leaves out what he hid.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h914dp-xhdpi")
class TokenUsageEnglishScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun theWindowListsTheModelsWithTheTotalAboveThem() = capture(compose, compose.activity, "tokens-window-en", arabic = false, hideFirst = false)

    @Test fun hidingAModelTakesItOutOfTheListAndLeavesTheTotal() = capture(compose, compose.activity, "tokens-hidden-en", arabic = false, hideFirst = true)
}

/** The same in Arabic, right to left. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h914dp-xhdpi")
class TokenUsageArabicScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun theWindowListsTheModelsWithTheTotalAboveThem() = capture(compose, compose.activity, "tokens-window-ar", arabic = true, hideFirst = false)

    @Test fun hidingAModelTakesItOutOfTheListAndLeavesTheTotal() = capture(compose, compose.activity, "tokens-hidden-ar", arabic = true, hideFirst = true)
}

/** Three models with real ids, a period picked, and - when asked - the biggest one hidden. */
private fun capture(rule: ComposeContentTestRule, activity: ComponentActivity, name: String, arabic: Boolean, hideFirst: Boolean) {
    val rig = SettingsRig(ApplicationProvider.getApplicationContext())
    val vm = rig.vm()
    val now = System.currentTimeMillis()
    runBlocking {
        rig.db.tokenUsage().record(TokenUsageRow(at = now - 60_000, engine = "CUSTOM", model = "nvidia/nemotron-3.5-lightning-30b-a3b", inputTokens = 41_200, outputTokens = 9_800))
        rig.db.tokenUsage().record(TokenUsageRow(at = now - 120_000, engine = "GEMINI", model = "gemini-3.6-flash", inputTokens = 18_400, outputTokens = 4_100))
        rig.db.tokenUsage().record(TokenUsageRow(at = now - 180_000, engine = "CUSTOM", model = "google/gemma-3-12b-it", inputTokens = 5_600, outputTokens = 1_200))
        // Hidden before the window opens, so the picture is of a settled state and not of a click landing.
        if (hideFirst) rig.db.tokenUsage().hide(com.smnexstudio.panelglass.core.data.db.TokenUsageHidden("nvidia/nemotron-3.5-lightning-30b-a3b"))
    }
    rule.setContent {
        CompositionLocalProvider(LocalLayoutDirection provides if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr) {
            PanelglassTheme(AppTheme.DEFAULT) {
                Box(Modifier.fillMaxSize().themeBackground(AppTheme.DEFAULT).padding(6.dp), contentAlignment = Alignment.TopCenter) {
                    TokenUsageCard(vm, onDismiss = {})
                }
            }
        }
    }
    rule.waitForIdle()
    // A period picked, not the default: 24 hours, which all three rows fall inside.
    rule.onNodeWithText(activity.getString(R.string.set_tokens_24h)).performClick()
    // The window reads its numbers from the store, so wait for the total to be the real one and not the opening zero.
    val total = activity.getString(R.string.set_tokens_total, formattedCount(80_300L))
    val deadline = System.currentTimeMillis() + 10_000
    while (rule.onAllNodesWithText(total).fetchSemanticsNodes().isEmpty() && System.currentTimeMillis() < deadline) {
        rule.waitForIdle()
        Thread.sleep(20)
    }
    if (hideFirst) {
        // The hidden model is out of the list - one Hide action fewer - while it is still named under the hidden ones,
        // and the total above still counts it: that is the whole point of the flag.
        assertTrue(
            "the hidden model is still one of the listed rows",
            rule.onAllNodesWithText(activity.getString(R.string.set_tokens_hide)).fetchSemanticsNodes().size == 2,
        )
        assertTrue(
            "the hidden model is not named under the hidden ones",
            rule.onAllNodesWithText("nvidia/nemotron-3.5-lightning-30b-a3b").fetchSemanticsNodes().isNotEmpty(),
        )
    }
    // The total is on screen in both cases, and it is the same number: hiding never moves it.
    assertTrue(
        "the total is not the period's whole spend",
        rule.onAllNodesWithText(total).fetchSemanticsNodes().isNotEmpty(),
    )
    save(name, activity.window.decorView)
}

private fun save(name: String, view: android.view.View) {
    val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
    view.draw(android.graphics.Canvas(bitmap))
    File("build/screenshots").apply { mkdirs() }.resolve("$name.png").outputStream()
        .use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
}
