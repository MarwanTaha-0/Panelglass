package com.smnexstudio.panelglass.feature.studio

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.smnexstudio.panelglass.core.ui.R as UiR

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RemoveSeriesCoverDialogTest {
    @get:Rule val compose = createComposeRule()
    @Test fun cancellingKeepsTheCoverAndOnlyConfirmationDeletesIt() {
        val asking = mutableStateOf(true)
        var deletes = 0
        val c: Context = ApplicationProvider.getApplicationContext()
        compose.setContent { if (asking.value) RemoveSeriesCoverDialog({ asking.value = false }, { deletes++ }) }
        compose.onNodeWithText(c.getString(UiR.string.studio_remove_cover_message)).assertExists()
        compose.onNodeWithText(c.getString(UiR.string.action_cancel)).performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(0, deletes)
        compose.runOnIdle { asking.value = true }
        compose.onNodeWithText(c.getString(UiR.string.action_delete).uppercase()).performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1, deletes)
    }
}
