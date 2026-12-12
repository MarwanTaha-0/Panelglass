package com.smnexstudio.panelglass.feature.studio.review

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.smnexstudio.panelglass.core.model.BubbleStyle
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.ui.R as UiR
import com.smnexstudio.panelglass.core.ui.fonts.FontChoices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
        val inlineFontLabel = compose.onNodeWithText("$auto ·", substring = true)
        inlineFontLabel.performClick()
        inlineFontLabel.assertDoesNotExist()
        val autoRow = compose.onNodeWithText(auto)
        assertNull("Auto does not have font details", autoRow.fetchSemanticsNode().config.getOrNull(SemanticsActions.OnLongClick))
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        inlineFontLabel.assertExists()
        compose.runOnIdle { assertEquals(0, outerBacks) }
    }
}
