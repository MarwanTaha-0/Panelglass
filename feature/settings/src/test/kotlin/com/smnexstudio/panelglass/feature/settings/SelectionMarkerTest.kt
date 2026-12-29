package com.smnexstudio.panelglass.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.LayoutDirection
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.EngineTarget
import com.smnexstudio.panelglass.core.model.Settings
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import com.smnexstudio.panelglass.core.ui.R
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Exactly one engine reads as selected at any moment.
 *
 * The engine rows draw their own tick from the batch engine - the choice the list sets - and the Custom AI rows draw
 * theirs from the entry in use
 * - which is why the rule that decides the second one lives in one place ([markedCustomEntry]). He saw the two light up
 * together before the flat list existed: Gemini chosen, and a Custom AI key still marked. This walks the states that
 * can produce that and fails if two markers are ever shown, in the flat rows and in the order sheet.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-rUS-ldltr-w411dp-h1600dp-xxhdpi")
class SelectionMarkerTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val rig = SettingsRig(ApplicationProvider.getApplicationContext())

    private fun threeKeys() = runBlocking {
        rig.settings.setCustomKeys(
            listOf(
                CustomAiEntry("c1", "https://api.openai.com/v1", "gpt-4o-mini", 1),
                CustomAiEntry("c2", "https://api.deepseek.com", "deepseek-chat", 2),
                CustomAiEntry("c3", "https://openrouter.ai/api/v1", "provider/model", 3),
            ),
        )
    }

    private fun settings(): Settings = runBlocking { rig.settings.current() }

    /** The Custom AI rows as the screen draws them, with the settings state under test. */
    private fun drawRows() {
        val vm = rig.vm()
        compose.setContent {
            // The live state, not a snapshot: a test that changes the engine or the selection has to see the rows
            // redraw, which is the whole point of walking the states.
            val s by vm.settings.collectAsStateWithLifecycle()
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    Column(Modifier.fillMaxWidth()) { CustomKeyRows(vm, SettingsSheets(), s) }
                }
            }
        }
        compose.waitForIdle()
    }

    /** The order sheet, which draws its own "in use" chip. */
    private fun drawOrderSheet() {
        val vm = rig.vm()
        compose.setContent {
            val s by vm.settings.collectAsStateWithLifecycle()
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) { CustomOrderCard(vm, s, onDismiss = {}) }
            }
        }
        compose.waitForIdle()
    }

    private fun markers(): Int = compose.onAllNodes(isSelected()).fetchSemanticsNodes().size

    private fun chips(): Int =
        compose.onAllNodesWithText(compose.activity.getString(R.string.set_custom_in_use)).fetchSemanticsNodes().size

    @Test
    fun withAnotherEngineSelectedNoCustomKeyIsMarked() {
        threeKeys()
        runBlocking { rig.settings.setEngine(EngineTarget.BATCHES, EngineId.GEMINI) }
        drawRows()
        assertEquals("a Custom AI key is marked while Gemini is the engine", 0, markers())
        assertNull("the rule still names an entry in use", markedCustomEntry(settings()))
    }

    @Test
    fun withCustomAiSelectedExactlyOneKeyIsMarked() {
        threeKeys()
        runBlocking {
            rig.settings.setEngine(EngineTarget.BATCHES, EngineId.CUSTOM)
            rig.settings.setBatchCustomSelectedKey("c2")
        }
        drawRows()
        assertEquals("not exactly one key marked", 1, markers())
    }

    @Test
    fun choosingGeminiAfterACustomKeyClearsTheKeyAndTheReverseMarksIt() {
        threeKeys()
        runBlocking {
            rig.settings.setEngine(EngineTarget.BATCHES, EngineId.CUSTOM)
            rig.settings.setBatchCustomSelectedKey("c1")
        }
        drawRows()
        assertEquals("the Custom AI key is not marked to begin with", 1, markers())
        // The path he named: with a Custom AI key selected, choose Gemini.
        runBlocking { rig.settings.setEngine(EngineTarget.BATCHES, EngineId.GEMINI) }
        compose.waitForIdle()
        assertEquals("the Custom AI key stayed marked after Gemini was chosen", 0, markers())
        // And back: choosing the Custom AI key marks it again, once.
        runBlocking {
            rig.settings.setEngine(EngineTarget.BATCHES, EngineId.CUSTOM)
            rig.settings.setBatchCustomSelectedKey("c1")
        }
        compose.waitForIdle()
        assertEquals("the key is not marked after choosing Custom AI again", 1, markers())
    }

    @Test
    fun autoSwitchOnStillMarksExactlyOneKey() {
        threeKeys()
        runBlocking {
            rig.settings.setEngine(EngineTarget.BATCHES, EngineId.CUSTOM)
            rig.settings.setAutoSwitchCustomKeys(true)
        }
        drawRows()
        assertEquals("auto-switch left no key marked, or more than one", 1, markers())
    }

    @Test
    fun deletingTheSelectedKeyMarksTheOneThatTakesOver() {
        threeKeys()
        runBlocking {
            rig.settings.setEngine(EngineTarget.BATCHES, EngineId.CUSTOM)
            rig.settings.setBatchCustomSelectedKey("c2")
        }
        drawRows()
        assertEquals(1, markers())
        runBlocking {
            rig.settings.setCustomKeys(settings().customKeys.filter { it.id != "c2" }.map { it.copy(number = if (it.id == "c3") 2 else it.number) })
        }
        compose.waitForIdle()
        assertEquals("after the delete the rows show no key, or two", 1, markers())
    }

    @Test
    fun reorderingLeavesExactlyOneKeyMarked() {
        threeKeys()
        runBlocking {
            rig.settings.setEngine(EngineTarget.BATCHES, EngineId.CUSTOM)
            rig.settings.setBatchCustomSelectedKey("c2")
        }
        drawRows()
        assertEquals(1, markers())
        runBlocking { rig.settings.setCustomKeys(settings().customKeys.reversed()) }
        compose.waitForIdle()
        assertEquals("reordering changed how many keys are marked", 1, markers())
        assertTrue("the marked entry is not the one the app uses", markedCustomEntry(settings()) == "c2")
    }

    @Test
    fun aKeyWithNoModelIsStillJustOneMarker() {
        runBlocking {
            rig.settings.setCustomKeys(listOf(CustomAiEntry("c1", "https://api.openai.com/v1", "", 1)))
            rig.settings.setEngine(EngineTarget.BATCHES, EngineId.CUSTOM)
            rig.settings.setBatchCustomSelectedKey("c1")
        }
        drawRows()
        assertEquals("a key with no model broke the marker rule", 1, markers())
    }

    @Test
    fun theOrderSheetMarksNoEntryWhileAnotherEngineTranslates() {
        threeKeys()
        runBlocking { rig.settings.setEngine(EngineTarget.BATCHES, EngineId.GEMINI) }
        drawOrderSheet()
        assertEquals("the order sheet still says a key is in use while Gemini translates", 0, chips())
    }

    @Test
    fun theOrderSheetMarksTheKeyInUseOnce() {
        threeKeys()
        runBlocking {
            rig.settings.setEngine(EngineTarget.BATCHES, EngineId.CUSTOM)
            rig.settings.setBatchCustomSelectedKey("c2")
        }
        drawOrderSheet()
        assertEquals("the order sheet does not mark exactly one key", 1, chips())
    }
}
