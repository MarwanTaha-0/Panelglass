package com.smnexstudio.panelglass.core.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.model.ModelChoice
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The model list's rows as the list draws them: 13sp ids, 11sp second lines, 10sp "not for translation" note, and 11dp
 * of vertical padding between rows.
 *
 * The popup itself cannot be opened under this harness - it is a separate window a test tap does not reach - so this is
 * the list's content at the sheet's width, not the popup at its 96%. A picture of the popup needs a device.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h914dp-xhdpi")
class ModelListEnglishCaptureTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun theListRowsAtTheirNewSizes() = capture(compose, "model-list-en", rtl = false)
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h914dp-xhdpi")
class ModelListArabicCaptureTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun theListRowsAtTheirNewSizes() = capture(compose, "model-list-ar", rtl = true)
}

private fun capture(rule: androidx.compose.ui.test.junit4.ComposeContentTestRule, name: String, rtl: Boolean) {
    val choices = listOf(
        ModelChoice("nvidia/nemotron-3.5-lightning-30b-a3b", "Nemotron 3.5 Lightning"),
        ModelChoice("google/gemma-3-12b-it", "Gemma 3 12B"),
        ModelChoice("gemini-3.6-flash", "gemini-3.6-flash"),
        ModelChoice("qwen/qwen3-vl-8b-instruct", "Qwen3 VL 8B", canChat = false),
    )
    rule.setContent {
        CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
            PanelglassTheme(AppTheme.DEFAULT) {
                Column(Modifier.fillMaxSize().background(Tokens.Bg).padding(12.dp)) {
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = 360.dp).clip(RoundedCornerShape(16.dp))
                            .background(Tokens.Card).padding(vertical = 6.dp),
                    ) {
                        Text(
                            "4 models", fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 11.sp,
                            color = Tokens.InkFaint, modifier = Modifier.padding(start = 14.dp, bottom = 4.dp),
                        )
                        for (choice in choices) DropdownMenuItem(
                            text = { ModelChoiceText(choice) },
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 11.dp),
                            onClick = {},
                        )
                    }
                }
            }
        }
    }
    rule.waitForIdle()
    val view = (rule as androidx.compose.ui.test.junit4.AndroidComposeTestRule<*, ComponentActivity>).activity.window.decorView
    val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
    view.draw(android.graphics.Canvas(bitmap))
    File("build/screenshots").apply { mkdirs() }.resolve("$name.png").outputStream()
        .use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
}
