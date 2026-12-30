package com.smnexstudio.panelglass.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.EngineTarget
import com.smnexstudio.panelglass.core.model.Settings
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The key rows keep his order, whichever key the app is on.
 *
 * He reported a key jumping to the top of the list after the app moved to it. Every write to the list was read at the
 * tag he named and here: the rows are drawn in the stored order (CustomKeysSection.kt), the order sheet draws the same
 * list, and the only writes to the stored list are his own add, delete and move - a selection, a failover included,
 * writes the pointer and the mirrored address and never the list. So the one thing that could ever put a row above
 * another is a write of a rearranged list, and this fails the moment one appears: the rows as drawn, top row first, are
 * the stored order, before and after the pointer moves, and the list itself is byte-for-byte the same order after it.
 *
 * The marker is a separate question and [SelectionMarkerTest] owns it. Here it is only read to prove that the row the
 * tick is on is the row of the entry the app uses, wherever in his order that entry sits.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-rUS-ldltr-w411dp-h1600dp-xxhdpi")
class KeyRowOrderTest {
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

    /** The order the list is stored in: what every row must follow. */
    private fun storedOrder(): List<String> = settings().customKeys.map { it.id }

    private fun storedLabels(): List<String> = settings().customKeys.map { CustomAiEntry.label(it.number) }

    /** The rows as the screen draws them, top row first: every name that reads "Custom AI <number>". */
    private fun drawnRows(): List<String> =
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes()
            .sortedBy { it.positionInRoot.y }
            .map { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("") { it.text } }
            .filter { ROW_NAME.matches(it) }

    /**
     * The row the tick is on, which is the entry the app translates with.
     *
     * The first description is the row's name; the disc's own state adds a word of its own after it, so the name is read
     * alone rather than as one joined string.
     */
    private fun tickedRow(): String =
        compose.onAllNodes(isSelected()).fetchSemanticsNodes().single()
            .config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().firstOrNull().orEmpty()

    private fun drawRows() {
        val vm = rig.vm()
        compose.setContent {
            // The live state, not a snapshot: the test moves the pointer under the rows and has to see them again.
            val s by vm.settings.collectAsStateWithLifecycle()
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    Column(Modifier.fillMaxWidth()) { CustomKeyRows(vm, SettingsSheets(), s) }
                }
            }
        }
        compose.waitForIdle()
    }

    /** The order sheet, which draws the same list with its moves. */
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

    @Test
    fun theRowsReadInHisOrderWhateverKeyIsSelected() {
        threeKeys()
        runBlocking {
            rig.settings.setEngine(EngineTarget.BATCHES, EngineId.CUSTOM)
            rig.settings.setCustomSelectedKey("c1")
        }
        drawRows()
        assertEquals("the rows do not follow his order to begin with", storedLabels(), drawnRows())
        assertEquals("the tick is not on the entry the app uses", storedLabels().first(), tickedRow())

        // The pointer moves to the last entry in his order. A list that reordered around the selection would now read
        // "Custom AI 3, Custom AI 1, Custom AI 2"; his order says it stays as he arranged it.
        runBlocking { rig.settings.setCustomSelectedKey("c3") }
        compose.waitForIdle()
        assertEquals("selecting the last key moved it", storedLabels(), drawnRows())
        assertEquals("the tick is not on the entry that answers", storedLabels().last(), tickedRow())
        assertEquals("the selection rewrote his order", listOf("c1", "c2", "c3"), storedOrder())
    }

    @Test
    fun aFailoverThatMovesThePointerLeavesEveryRowInPlace() {
        threeKeys()
        runBlocking {
            rig.settings.setEngine(EngineTarget.BATCHES, EngineId.CUSTOM)
            rig.settings.setAutoSwitchCustomKeys(true)
            rig.settings.setCustomSelectedKey("c1")
        }
        drawRows()
        val before = drawnRows()
        assertEquals("the rows do not follow his order before the walk", storedLabels(), before)

        // What the app writes when the key it started on stops answering and the last one in his order does: the
        // pointer moves to that entry (StudioTranslator.moveOn). The rows are drawn from the list, not from the pointer,
        // so the row that now carries the tick is the last row - never the first.
        runBlocking { rig.settings.setCustomSelectedKey("c3") }
        compose.waitForIdle()
        assertEquals("the failover moved a row", before, drawnRows())
        assertEquals("the failover rewrote his order", listOf("c1", "c2", "c3"), storedOrder())
        assertEquals("the tick is on a row that is not the one that answered", storedLabels().last(), tickedRow())
    }

    @Test
    fun theOrderSheetDrawsTheSameOrderAsTheList() {
        threeKeys()
        runBlocking {
            rig.settings.setEngine(EngineTarget.BATCHES, EngineId.CUSTOM)
            rig.settings.setCustomSelectedKey("c3")
        }
        drawOrderSheet()
        assertEquals("the order sheet does not follow his order", storedLabels(), drawnRows())
    }

    private companion object {
        /** A row's name and nothing else: the sheet's title and its notes are not rows. */
        val ROW_NAME = Regex("""Custom AI \d+""")
    }
}
