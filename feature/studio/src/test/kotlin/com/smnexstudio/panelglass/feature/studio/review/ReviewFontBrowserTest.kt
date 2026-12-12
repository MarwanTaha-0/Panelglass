package com.smnexstudio.panelglass.feature.studio.review

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import com.smnexstudio.panelglass.core.model.BubbleStyle
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.ui.R as UiR
import com.smnexstudio.panelglass.core.ui.fonts.FontChoices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-rUS-ldltr-w720dp-h960dp-xhdpi")
class ReviewFontBrowserTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun wideFontBrowserUsesLocalBackAndAutoHasNoLongClick() {
        var outerBacks = 0
        compose.setContent {
            MaterialTheme {
                BackHandler { outerBacks++ }
                TextStylePanel(
                    BubbleStyle(), Lang.EN, FontChoices(favourites = emptyList(), userFontsKey = null, onFavourite = {}, onManage = {}),
                    onStyle = {}, onApplyAll = {},
                )
            }
        }
        val auto = compose.activity.getString(UiR.string.studio_color_auto)
        val back = compose.activity.getString(UiR.string.cd_back)
        // The browser is the screen that carries its own back arrow and the panel is not, so waiting for that arrow is
        // how the click below proves the browser opened. The first version asserted that a label containing "Auto ·"
        // had gone, which was true of nothing: the browser shows the same label in its own rows, so the check could not
        // tell the two screens apart and failed on the browser's copy.
        // The node's own click, not an injected touch: under Robolectric an injected touch misses a panel that is
        // still settling, which is the trap the settings tests documented. performClick found the label, touched it,
        // and nothing opened (quick #30 timed out waiting for the browser).
        compose.onNodeWithText("$auto ·", substring = true).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription(back).fetchSemanticsNodes().isNotEmpty() }
        val autoRows = compose.onAllNodesWithText(auto).fetchSemanticsNodes()
        assertTrue("the Auto row is on screen in the browser", autoRows.isNotEmpty())
        assertTrue(
            "Auto does not offer font details",
            autoRows.all { it.config.getOrNull(SemanticsActions.OnLongClick) == null },
        )
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription(back).fetchSemanticsNodes().isEmpty() }
        compose.runOnIdle { assertEquals("Back closed the browser, not the review screen", 0, outerBacks) }
    }
}
