package com.smnexstudio.panelglass.feature.browser

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.smnexstudio.panelglass.core.ui.R as UiR
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-rUS-ldltr-w411dp-h560dp-xxhdpi")
class HiddenWindowControlTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun theTapTargetAndBothPendingStatesAreLabeled() {
        val offer = mutableStateOf(HiddenWindowOffer.OFFERED)
        var taps = 0
        compose.setContent {
            ReaderLocalizedFrame {
                ReaderBarActive(
                    working = false, error = null, scanStep = null, scanSteps = 0, patchCount = 3,
                    engineLabel = "Google", note = null, hiddenWindow = offer.value,
                    onHiddenWindow = { taps++; offer.value = HiddenWindowOffer.QUEUED },
                    onCancelScan = {}, onStop = {},
                )
            }
        }
        val initial = compose.activity.getString(UiR.string.reader_hidden_window)
        compose.onNodeWithContentDescription(initial).assertIsEnabled().assertWidthIsEqualTo(48.dp).performClick()
        compose.runOnIdle { assertEquals(1, taps) }
        val queued = compose.activity.getString(UiR.string.reader_hidden_window_queued)
        compose.onNodeWithContentDescription(queued).assertIsNotEnabled().assertWidthIsEqualTo(48.dp)
        compose.onNodeWithText(queued).assertExists()

        compose.runOnIdle { offer.value = HiddenWindowOffer.TESTING }
        val testing = compose.activity.getString(UiR.string.reader_hidden_window_testing)
        compose.onNodeWithContentDescription(testing).assertIsNotEnabled().assertWidthIsEqualTo(48.dp)
        compose.onNodeWithText(testing).assertExists()
    }
}
