package com.smnexstudio.panelglass.feature.studio

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import com.smnexstudio.panelglass.core.ui.R as UiR
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The translation card's heading before the settings have been read.
 *
 * The card's engine is a stored setting, and the store answers a frame or two after the card is first drawn. Until it
 * does, the only engine there is, is [com.smnexstudio.panelglass.core.model.Settings]'s default - GOOGLE - and the card
 * named it as if it were the engine the chapter would translate with, then swapped to the one he had actually picked.
 * That is the GOOGLE flash on the 0.10.4 device test. The engine is now null until it is read, and null names nothing.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-rUS-w411dp-h500dp-xxhdpi")
class TranslateCardUnknownEngineTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Composable
    private fun TheCard(engine: EngineId?) {
        PanelglassTheme(AppTheme.DEFAULT) {
            Column(Modifier.fillMaxWidth()) {
                TranslationCard(
                    engine = engine,
                    src = Lang.EN,
                    tgt = Lang.AR,
                    pages = emptyList(),
                    run = null,
                    onTranslate = {},
                    onContinue = {},
                    onTranslateAgain = {},
                    onCancel = {},
                    onChangeEngine = {},
                    onAddKey = {},
                    onDownloadPacks = {},
                    onReview = {},
                )
            }
        }
    }

    @Test fun theCardNamesNoEngineBeforeTheSettingsAreRead() {
        compose.setContent { TheCard(null) }
        // The card is really drawn - its Change action is there - and the engine it would translate with is not named.
        compose.onNodeWithText(compose.activity.getString(UiR.string.studio_change)).assertExists()
        compose.onAllNodesWithText(EngineId.GOOGLE.displayName).assertCountEquals(0)
    }

    @Test fun theCardNamesTheEngineOnceItIsKnown() {
        compose.setContent { TheCard(EngineId.GOOGLE) }
        // The same string the first test proves absent, so that one cannot pass because the name is never drawn at all.
        compose.onNodeWithText(EngineId.GOOGLE.displayName).assertExists()
    }
}
