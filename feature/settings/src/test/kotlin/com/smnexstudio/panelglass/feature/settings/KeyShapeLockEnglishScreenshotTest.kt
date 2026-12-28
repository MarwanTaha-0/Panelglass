package com.smnexstudio.panelglass.feature.settings

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.TranslationContract
import com.smnexstudio.panelglass.core.ui.ApiKeyCard
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * The lock on the shape, in English: the same section the Arabic class draws, in the language whose words are longest
 * for it, and unlocked, which is the state the sheet opens in.
 *
 * A class of its own rather than a method in the Arabic one: a test's qualifiers are merged with its class's, and the
 * Arabic class's language would win, so the picture would come out in the wrong language under an English name.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-rUS-w411dp-h1600dp-xxhdpi")
class KeyShapeLockEnglishScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theUnlockedShapeIsDrawnInEnglish() {
        compose.setContent {
            PanelglassTheme(AppTheme.DEFAULT) {
                ApiKeyCard(
                    engine = EngineId.CUSTOM,
                    hasKey = true,
                    currentModel = "grok-4-fast",
                    currentBaseUrl = "https://api.x.ai/v1",
                    onSave = { _, _, _, _ -> },
                    onRemove = null,
                    onDismiss = {},
                    autoLoadModels = false,
                    onTest = { _, _, _ -> },
                    contract = TranslationContract.PLAIN_INSTRUCTION,
                    onContract = {},
                    contractLocked = false,
                    onLockContract = {},
                    authLocked = false,
                    onLockAuth = {},
                )
            }
        }
        compose.waitForIdle()

        val bitmap = Bitmap.createBitmap(
            compose.activity.window.decorView.width,
            compose.activity.window.decorView.height,
            Bitmap.Config.ARGB_8888,
        )
        compose.activity.window.decorView.draw(Canvas(bitmap))
        File("build/screenshots").apply { mkdirs() }.resolve("settings-key-shape-auto-en.png").outputStream()
            .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }

        // The picture has to be in the language its name says: the words are the app's own, not a default fallback.
        // The state word is not the way to say it any more: "Auto" is drawn once per section, and there are two now. The
        // note under the shape's title is one node, and the lock's own description is one node per section.
        compose.onNodeWithText(compose.activity.getString(UiR.string.key_contract_note)).assertExists()
        compose.onNodeWithContentDescription(compose.activity.getString(UiR.string.key_contract_lock)).assertExists()
        compose.onNodeWithText(compose.activity.getString(UiR.string.key_contract_locked_note)).assertDoesNotExist()
        // The header's lock is in the same picture, unlocked: the sheet opens with both switches open.
        compose.onNodeWithContentDescription(compose.activity.getString(UiR.string.key_auth_lock)).assertExists()
        compose.onNodeWithText(compose.activity.getString(UiR.string.key_auth_locked_note)).assertDoesNotExist()
    }
}
