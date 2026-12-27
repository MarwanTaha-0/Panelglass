package com.smnexstudio.panelglass.feature.settings

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.LayoutDirection
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.TranslationContract
import com.smnexstudio.panelglass.core.ui.ApiKeyCard
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import com.smnexstudio.panelglass.core.ui.message
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * The lock on the shape a Custom AI entry is asked in: drawn, and pressed.
 *
 * Unlocked, the app decides for the entry - the family table answers for the model's name, and a shape that comes back
 * refused is moved on. Locked, the sheet's choice is final, and the note under the title has to say which of the two the
 * sheet is in without being read twice. The pictures are the review of that: the same section locked and unlocked, in
 * Arabic and in English, and the sentence a page gets when the shape it was locked to could not carry it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h1600dp-xxhdpi")
class KeyShapeLockScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    /** The sheet's card, which is what a capture reaches: a dialog is a window of its own and comes out blank. */
    private fun sheet(
        locked: Boolean,
        rtl: Boolean = true,
        onLock: (Boolean) -> Unit = {},
        testResult: String? = null,
    ) {
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    ApiKeyCard(
                        engine = EngineId.CUSTOM,
                        hasKey = true,
                        currentModel = "grok-4-fast",
                        currentBaseUrl = "https://api.x.ai/v1",
                        onSave = { _, _, _, _ -> },
                        onRemove = null,
                        onDismiss = {},
                        // The list is not what this picture is about, and asking for it would put a request behind it.
                        autoLoadModels = false,
                        // The sheet draws its test line - and with it the sentence a failed test left - only when there
                        // is a test to run, so the state it is drawn in has to have one.
                        onTest = { _, _, _ -> },
                        contract = TranslationContract.PLAIN_INSTRUCTION,
                        onContract = {},
                        contractLocked = locked,
                        onLockContract = onLock,
                        testResult = testResult,
                        testFailed = testResult != null,
                    )
                }
            }
        }
    }

    private fun capture(name: String, view: View) {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File("build/screenshots").apply { mkdirs() }.resolve("$name.png").outputStream()
            .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun text(id: Int) = compose.activity.getString(id)

    @Test
    fun theLockedShapeIsDrawnInArabic() {
        sheet(locked = true)
        compose.waitForIdle()

        capture("settings-key-shape-locked-ar", compose.activity.window.decorView)
        compose.onNodeWithText(text(UiR.string.key_contract)).assertExists()
        compose.onNodeWithText(text(UiR.string.key_contract_locked)).assertExists()
        compose.onNodeWithText(text(UiR.string.key_contract_locked_note)).assertExists()
    }

    @Test
    fun theUnlockedShapeIsDrawnInEnglish() {
        sheet(locked = false, rtl = false)
        compose.waitForIdle()

        capture("settings-key-shape-auto-en", compose.activity.window.decorView)
        compose.onNodeWithText(text(UiR.string.key_contract_auto)).assertExists()
        compose.onNodeWithText(text(UiR.string.key_contract_locked_note)).assertDoesNotExist()
    }

    /** The switch itself: pressing it asks for the other state, and the sheet reads it back from where it is saved. */
    @Test
    fun pressingTheLockAsksForIt() {
        var asked: Boolean? = null
        sheet(locked = false, onLock = { asked = it })
        compose.waitForIdle()

        compose.onNodeWithText(text(UiR.string.key_contract_auto)).performClick()

        assertEquals("the lock was not asked for", true, asked)
    }

    /**
     * A page the locked shape could not carry: the sentence names the lock and says it can be opened, instead of the
     * app moving to another shape behind his back.
     */
    @Test
    fun theLockedFailureSaysTheShapeIsLocked() {
        // The names of missing language packs are not what this sentence is about, but the call still takes them: a
        // trailing lambda would land on inReader instead, which is the Boolean after it.
        val said = EngineFailure.Unavailable(EngineId.CUSTOM, "contract:locked")
            .message(compose.activity, packNames = { it.joinToString() })
        sheet(locked = true, testResult = said)
        compose.waitForIdle()

        capture("settings-key-shape-locked-failure-ar", compose.activity.window.decorView)
        compose.onNodeWithText(text(UiR.string.reason_contract_locked), substring = true).assertExists()
    }
}
