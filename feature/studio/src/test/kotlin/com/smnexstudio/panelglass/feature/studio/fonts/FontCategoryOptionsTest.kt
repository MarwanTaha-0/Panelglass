package com.smnexstudio.panelglass.feature.studio.fonts

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.FontRole
import com.smnexstudio.panelglass.core.ui.R as UiR
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FontCategoryOptionsTest {
    @get:Rule val compose = createComposeRule()
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test fun thePickerExplainsTheCategoryAndReturnsTheChosenRole() {
        var picked: FontRole? = null
        compose.setContent { FontCategoryOptions(FontRole.DIALOGUE) { picked = it } }
        compose.onNodeWithText(context.getString(UiR.string.studio_font_category)).assertExists()
        compose.onNodeWithText(context.getString(UiR.string.studio_font_category_hint)).assertExists()
        compose.onNodeWithText(context.getString(UiR.string.studio_role_sfx)).performClick()
        compose.runOnIdle { assertEquals(FontRole.SFX, picked) }
    }
}
