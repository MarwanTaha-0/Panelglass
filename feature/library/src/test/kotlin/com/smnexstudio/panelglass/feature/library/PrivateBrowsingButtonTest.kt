package com.smnexstudio.panelglass.feature.library

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import com.smnexstudio.panelglass.core.ui.PrivateWindowPhase
import com.smnexstudio.panelglass.core.ui.R
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The private window's button says which of its four states it is in, and each state is a different thing to a screen
 * reader rather than a different colour. The spinner states carry their own description too, so "it is doing
 * something" is not silent.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
class PrivateBrowsingButtonTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun draw(phase: PrivateWindowPhase) {
        compose.setContent {
            PanelglassTheme(AppTheme.DEFAULT) { Box { PrivateBrowsingButton(phase) {} } }
        }
        compose.waitForIdle()
    }

    @Test
    fun shutSaysItOpensTheWindow() {
        draw(PrivateWindowPhase.CLOSED)
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.cd_private_closed)).assertExists()
    }

    @Test
    fun theFirstPageSaysItIsOpening() {
        draw(PrivateWindowPhase.OPENING)
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.cd_private_opening)).assertExists()
    }

    @Test
    fun anOpenWindowSaysSo() {
        draw(PrivateWindowPhase.OPEN)
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.cd_private_open)).assertExists()
    }

    @Test
    fun aLaterPageSaysItIsLoading() {
        draw(PrivateWindowPhase.LOADING)
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.cd_private_loading)).assertExists()
    }
}
