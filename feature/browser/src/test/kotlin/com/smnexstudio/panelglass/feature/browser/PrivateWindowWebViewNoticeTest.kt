package com.smnexstudio.panelglass.feature.browser

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * The line a private window shows when the device could not give it a profile of its own.
 *
 * `PrivateBrowserStores.Choice.needsWebViewUpdate` was computed on every open and never read, so a window that fell
 * back to the shared jar kept the weaker promise in silence. These two tests hold the two answers apart: the line and
 * its button when the device cannot keep a profile, nothing at all when it can.
 */
@RunWith(RobolectricTestRunner::class)
class PrivateWindowWebViewNoticeTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun text(id: Int): String = ApplicationProvider.getApplicationContext<Context>().getString(id)

    @Test
    fun aWindowWithoutAProfileOfItsOwnSaysWhatItSharesAndOffersTheUpdate() {
        var updates = 0
        compose.setContent { PrivateWindowWebViewNotice(needsUpdate = true, onUpdate = { updates++ }) }
        compose.onNodeWithText(text(UiR.string.reader_webview_update)).assertExists()
        compose.onNodeWithText(text(UiR.string.reader_webview_update_action))
            .assertHasClickAction()
            .performClick()
        assertEquals("the update button did not open the store", 1, updates)
    }

    @Test
    fun aWindowWithAProfileOfItsOwnSaysNothing() {
        compose.setContent { PrivateWindowWebViewNotice(needsUpdate = false, onUpdate = {}) }
        compose.onNodeWithText(text(UiR.string.reader_webview_update)).assertDoesNotExist()
    }
}
