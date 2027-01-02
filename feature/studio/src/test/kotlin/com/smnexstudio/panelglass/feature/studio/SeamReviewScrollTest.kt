package com.smnexstudio.panelglass.feature.studio

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodes
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * The unit screen's details on a screen too short to hold them.
 *
 * The details were a plain column under the picture, so on a short screen the answers at their end were cut off and a
 * unit could not be answered at all from the screen it was opened on. They scroll now, and this is what says so: the
 * last answer is off the screen to begin with, and the column scrolls until it is on it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-rUS-ldltr-w411dp-h400dp-xxhdpi")
class SeamReviewScrollTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun theAnswersAtTheEndOfTheDetailsCanBeReachedOnAShortScreen() {
        val state = SeamReviewFixture.state(File(compose.activity.cacheDir, "seam-review-scroll"), failed = true)
        compose.setContent {
            PanelglassTheme(AppTheme.DEFAULT) {
                Box(Modifier.fillMaxSize()) { SeamReviewContent(state, onBack = {}) }
            }
        }
        compose.waitForIdle()

        val ignore = compose.activity.getString(UiR.string.studio_page_ignore)
        // Below the fold on a 400dp screen, where the picture takes most of the height: the answer he opened the screen
        // for starts under the bottom edge of the screen.
        val screenBottom = compose.onRoot().fetchSemanticsNode().boundsInRoot.bottom
        val answerTop = compose.onNodeWithText(ignore).fetchSemanticsNode().boundsInRoot.top
        assertTrue("the answer is below the fold to begin with ($answerTop of $screenBottom)", answerTop >= screenBottom)
        // The details scroll, so the answer he opened the screen for can be reached.
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText(ignore))
        compose.onNodeWithText(ignore).assertIsDisplayed()
    }
}
