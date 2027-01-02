package com.smnexstudio.panelglass.feature.settings

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNode
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.ui.uiName
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * The engine row of the Settings hub, before the settings have been read.
 *
 * The hub is the first settings screen drawn, and its engine row named the engine and its model straight from the
 * settings' own default - GOOGLE - then swapped to the one he had chosen a frame later. The engine page was fixed and
 * this row was missed, so the flash was still there on the screen he actually opens first.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsHubEngineTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    /** Closes the database only after the screen is disposed: a screen still reading from a closed one fails a test. */
    @get:Rule val rules: RuleChain = RuleChain
        .outerRule(object : ExternalResource() { override fun after() = rig.close() })
        .around(compose)

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var rig: SettingsRig
    private val store = GatedDataStore()

    @Before fun setUp() { rig = SettingsRig(context, store) }

    private fun hub() {
        val vm = rig.vm()
        compose.setContent { SettingsScreen(vm = vm) }
        compose.waitForIdle()
    }

    @Test fun theHubNamesNoEngineUntilTheStoreHasAnswered() {
        hub()
        // The row is drawn and takes the tap; the engine it leads to is not named yet.
        compose.onNode(hasText(context.getString(UiR.string.set_page_engine)) and hasClickAction()).assertExists()
        assertFalse(
            "the hub named the default engine before the read",
            compose.onAllNodesWithText(EngineId.GOOGLE.displayName, substring = true).fetchSemanticsNodes().isNotEmpty(),
        )
    }

    @Test fun theHubNamesTheEngineHeChoseOnceTheStoreAnswers() {
        hub()
        val qwen = EngineId.QWEN15_LOCAL
        val name = qwen.uiName(context)
        store.open(mapOf("readerEngineId" to qwen.name))
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(name, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        // It went from saying nothing to saying his engine: the default was never on the way.
        compose.onAllNodesWithText(EngineId.GOOGLE.displayName, substring = true).assertCountEquals(0)
    }
}
