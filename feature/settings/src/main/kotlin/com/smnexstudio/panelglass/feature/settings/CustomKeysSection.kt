package com.smnexstudio.panelglass.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.EngineTarget
import com.smnexstudio.panelglass.core.model.Settings
import com.smnexstudio.panelglass.core.ui.CardDivider
import com.smnexstudio.panelglass.core.ui.CheckDisc
import com.smnexstudio.panelglass.core.ui.Jakarta
import com.smnexstudio.panelglass.core.ui.PrimaryPill
import com.smnexstudio.panelglass.core.ui.StickerCard
import com.smnexstudio.panelglass.core.ui.StickerDialog
import com.smnexstudio.panelglass.core.ui.TextAction
import com.smnexstudio.panelglass.core.ui.ToggleCardRow
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.ValueRow
import com.smnexstudio.panelglass.core.ui.headingFont
import com.smnexstudio.panelglass.core.ui.modelLabel
import com.smnexstudio.panelglass.core.ui.numberedPlural
import com.smnexstudio.panelglass.core.ui.R as UiR

/** Which of his Custom AI entries a key sheet was opened for; a null [entryId] is the sheet that adds one. */
internal data class CustomKeyTarget(val entryId: String?)

/**
 * Custom AI's keys as rows of the engine list itself: one row per entry, at the same level as Gemini, and then the add
 * button, the switch and the order row, all directly on the page. Nothing here opens a panel; the only thing that opens
 * is an entry's key sheet, from its key button.
 *
 * Picking an entry picks Custom AI with that key, so the page never shows two things chosen at once: either Gemini or
 * one entry. With auto-switch on the discs are read-only and mark the head of his order, which is what the app follows.
 */
/**
 * Which of his Custom AI entries reads as in use, or null.
 *
 * One rule for every place that draws a marker - the flat rows here and the order sheet below - so two markers can
 * never light up at once. An entry reads as in use only while Custom AI is the engine that translates: choose Gemini
 * and every Custom AI row goes unmarked, while the row that would be used says so in words instead of with a tick.
 */
internal fun markedCustomEntry(s: Settings): String? =
    if (s.batchEngineId == EngineId.CUSTOM) s.batchCustomKeyInUse()?.id else null

@Composable
internal fun CustomKeyRows(vm: SettingsViewModel, sheets: SettingsSheets, s: Settings) {
    val keyed by vm.customKeysWithKey.collectAsStateWithLifecycle()
    // Two different questions, and they are not the same one: which entry the app would translate with, which the muted
    // note below names, and which entry a batch translates with, which is what the tick shows - this list is where a
    // batch's entry is chosen, and the reader's key is not what it moves.
    val wouldUse = s.customKeyInUse()
    val picked = s.batchCustomKeyInUse()
    val customOn = s.batchEngineId == EngineId.CUSTOM
    val full = s.customKeys.size >= CustomAiEntry.MAX
    var deleting by remember { mutableStateOf<CustomAiEntry?>(null) }

    s.customKeys.forEachIndexed { index, entry ->
        if (index > 0) CardDivider()
        CustomKeyRow(
            label = CustomAiEntry.label(entry.number),
            subtitle = modelLabel(entry.model.ifBlank { entry.baseUrl }),
            inUse = entry.id == picked?.id,
            wouldUse = entry.id == wouldUse?.id,
            customOn = customOn,
            hasKey = entry.id in keyed,
            // Auto-switch drives the pointer along the order. The disc stays tappable while it is on, so a tap says why
            // it changed nothing instead of doing nothing in silence.
            pickable = true,
            onPick = {
                vm.selectCustomEntry(entry.id)
                vm.selectEngine(EngineTarget.BATCHES, EngineId.CUSTOM)
            },
            onKey = { sheets.customKeyFor = CustomKeyTarget(entry.id) },
            onDelete = { deleting = entry },
        )
    }

    val locked by vm.selectionLocked.collectAsStateWithLifecycle()
    if (locked && s.autoSwitchCustomKeys) {
        Text(
            stringResource(UiR.string.set_custom_selection_locked),
            fontFamily = Jakarta, fontWeight = FontWeight.W600, fontSize = 11.5.sp, lineHeight = 15.sp, color = Tokens.Ink,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)
                .clip(RoundedCornerShape(10.dp)).background(Tokens.YellowTint)
                .border(1.dp, Tokens.YellowDeep, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 8.dp)
                .clickable { vm.clearSelectionLocked() },
        )
    }
    if (s.customKeys.isNotEmpty()) CardDivider()
    if (full) {
        // At the cap the row stays, saying why it cannot be used: a row that vanished would read as a bug.
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(UiR.string.set_custom_full, CustomAiEntry.MAX),
                style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft,
            )
        }
    } else {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), horizontalArrangement = Arrangement.End) {
            TextAction(stringResource(UiR.string.set_custom_add)) { sheets.customKeyFor = CustomKeyTarget(null) }
        }
    }

    // With no entry yet, neither the switch nor the order means anything, so neither is drawn.
    if (s.customKeys.isNotEmpty()) {
        CardDivider()
        ToggleCardRow(
            stringResource(UiR.string.set_custom_auto),
            s.autoSwitchCustomKeys,
            secondary = stringResource(UiR.string.set_custom_auto_note),
            onChange = { vm.setAutoSwitchCustom(on = it) },
        )
        // From the first entry: with one key the order has nothing to arrange yet, and the sheet says so rather than
        // the row being missing and reading as a bug.
        run {
            CardDivider()
            // Short and true: the one key's name, or how many there are. Joining every name ended in an ellipsis and
            // read as a broken string.
            ValueRow(
                stringResource(UiR.string.set_custom_order),
                if (s.customKeys.size == 1) CustomAiEntry.label(s.customKeys.first().number)
                else numberedPlural(UiR.plurals.set_custom_order_count, s.customKeys.size, s.customKeys.size),
                onClick = { sheets.customOrder = true },
            )
        }
    }

    deleting?.let { entry ->
        val successor = s.customSuccessor(entry.id)
        CustomKeyDeleteDialog(
            label = CustomAiEntry.label(entry.number),
            // Named before he confirms, so nobody deletes the key in use without knowing what takes over.
            takesOver = successor?.let { CustomAiEntry.label(it.number) },
            onDismiss = { deleting = null },
            onConfirm = {
                deleting = null
                vm.deleteCustomEntry(entry.id)
            },
        )
    }
}

/**
 * One entry: the disc, its name with a light Edit and the delete at the ends of that line, then its model with the key
 * state beside it as a muted mark that is not a control. The Edit is the only way into the sheet, and both it and the
 * delete keep a 40 dp touch target without a filled pill or an accent background.
 */
@Composable
private fun CustomKeyRow(
    label: String,
    subtitle: String,
    inUse: Boolean,
    wouldUse: Boolean,
    customOn: Boolean,
    hasKey: Boolean,
    pickable: Boolean,
    onPick: () -> Unit,
    onKey: () -> Unit,
    onDelete: () -> Unit,
) {
    // The key in use reads as chosen only while Custom AI is the engine that translates.
    val chosen = inUse && customOn
    Column(Modifier.fillMaxWidth().padding(start = 2.dp, end = 4.dp, top = 4.dp, bottom = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(40.dp).clip(CircleShape)
                    .selectable(selected = chosen, enabled = pickable, role = Role.RadioButton, onClick = onPick)
                    .semantics { contentDescription = label },
                contentAlignment = Alignment.Center,
            ) { CheckDisc(chosen) }
            // The name keeps its whole line: it is the only thing that tells one key from another.
            Text(
                label, fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 15.sp, color = Tokens.Ink,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 2.dp),
            )
            TextAction(stringResource(UiR.string.action_edit), Tokens.AccentText, onKey)
            IconButton(onClick = onDelete, modifier = Modifier.size(40.dp)) {
                Icon(
                    Icons.Outlined.DeleteOutline,
                    contentDescription = stringResource(UiR.string.set_custom_delete_cd, label),
                    tint = Tokens.InkFaint, modifier = Modifier.size(20.dp),
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 42.dp, top = 1.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                subtitle, style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            KeyState(hasKey)
        }
        // The muted marker is explained in words, so a faint ring with no tick is never a mystery.
        if (wouldUse && !customOn) Text(
            stringResource(UiR.string.set_custom_would_use), fontFamily = Jakarta, fontSize = 11.sp,
            color = Tokens.InkFaint, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 42.dp, top = 2.dp),
        )
    }
}

/** "Delete Custom AI 2?" with the entry that takes over named, and nothing left to lose when it is the last one. */
@Composable
private fun CustomKeyDeleteDialog(label: String, takesOver: String?, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    StickerDialog(onDismiss) { CustomKeyDeleteCard(label, takesOver, onDismiss, onConfirm) }
}

/**
 * The delete question without the window around it.
 *
 * Drawn on its own for the same reason [com.smnexstudio.panelglass.core.ui.StickerCard] is: a dialog is a window of its
 * own, and a capture taken in a test reaches only the activity's window, so a frame of the dialog came out blank.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CustomKeyDeleteCard(label: String, takesOver: String?, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    StickerCard {
        // Capped to the window and scrollable, like the key sheet: on a short screen with a long name this question
        // would otherwise push its own buttons off the bottom.
        Column(Modifier.fillMaxWidth().heightIn(max = sheetCap())) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
        Text(
            stringResource(UiR.string.set_custom_delete_title, label),
            fontFamily = headingFont(), fontWeight = FontWeight.W800, fontSize = 20.sp, color = Tokens.Ink,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            if (takesOver != null) {
                stringResource(UiR.string.set_custom_delete_takes_over, takesOver)
            } else {
                stringResource(UiR.string.set_custom_delete_last)
            },
            style = MaterialTheme.typography.bodyMedium, color = Tokens.InkSoft,
        )
        }
        Spacer(Modifier.height(14.dp))
        // Wrapping, not a Row: the delete is destructive and has to stay readable beside Cancel in Arabic at 320 dp.
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            TextAction(stringResource(UiR.string.action_cancel), Tokens.InkSoft, onDismiss)
            PrimaryPill(stringResource(UiR.string.action_delete).uppercase(), letterSpaced = true, onClick = onConfirm)
        }
        }
    }
}

/** One move, as its own button: a bordered 44 dp target with an arrow and the word it does, dead at its end. */
@Composable
private fun MoveButton(up: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.heightIn(min = 44.dp).clip(shape)
            .border(1.dp, if (enabled) Tokens.Border else Tokens.Bg, shape)
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (up) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, contentDescription = null,
            tint = if (enabled) Tokens.Ink else Tokens.InkFaint, modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            stringResource(if (up) UiR.string.set_custom_move_up_word else UiR.string.set_custom_move_down_word),
            fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 12.5.sp,
            color = if (enabled) Tokens.Ink else Tokens.InkFaint, maxLines = 1,
        )
    }
}

/** The order sheet's list, for the tests that prove it scrolls to its last key. */
internal const val ORDER_LIST_TAG = "custom-order-list"

/** How tall a sheet's card may grow: the window it is drawn in, less a margin, so it can never be taller than the screen. */
@Composable
private fun sheetCap(): Dp {
    val density = LocalDensity.current
    val window = LocalWindowInfo.current.containerSize
    // The keyboard is taken off too: a dialog window is not always resized for it, and a card that kept its height would
    // put its buttons under the keyboard instead of above it.
    val ime = WindowInsets.ime.getBottom(density)
    return with(density) { (window.height - ime).toDp() } * 0.92f
}

/**
 * His order, and the way to change it: one row per entry with the two moves. The entry in use is marked, and a move
 * never changes which one that is - the order decides what auto-switch walks, not what the app uses right now.
 */
@Composable
internal fun CustomOrderSheet(vm: SettingsViewModel, s: Settings, onDismiss: () -> Unit) {
    StickerDialog(onDismiss) { CustomOrderCard(vm, s, onDismiss) }
}

/** His order and its moves, drawn without the window around it, so a frame can show it (see [CustomKeyDeleteCard]). */
@Composable
internal fun CustomOrderCard(vm: SettingsViewModel, s: Settings, onDismiss: () -> Unit) {
    // The same rule as the flat rows: with another engine translating, no entry is marked here either.
    val marked = markedCustomEntry(s)
    StickerCard {
        Column(Modifier.fillMaxWidth().heightIn(max = sheetCap())) {
        Text(
            stringResource(UiR.string.set_custom_order),
            fontFamily = headingFont(), fontWeight = FontWeight.W800, fontSize = 20.sp, color = Tokens.Ink,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(UiR.string.set_custom_order_note),
            style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft,
        )
        if (s.customKeys.size < 2) {
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(UiR.string.set_custom_order_single),
                style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft,
            )
        }
        Spacer(Modifier.height(8.dp))
        Column(
            Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState())
                .testTag(ORDER_LIST_TAG),
        ) {
            s.customKeys.forEachIndexed { index, entry ->
                if (index > 0) CardDivider()
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    // The name takes the line whole: "C..." tells him nothing about what he is ordering. The in-use
                    // chip sits at the end of that line and never squeezes it.
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            CustomAiEntry.label(entry.number), fontFamily = Jakarta,
                            fontWeight = FontWeight.W700, fontSize = 15.sp, color = Tokens.Ink,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                        )
                        if (entry.id == marked) {
                            Spacer(Modifier.width(8.dp))
                            StatusChip(stringResource(UiR.string.set_custom_in_use))
                        }
                    }
                    // The model under the name, so he knows what he is arranging.
                    Text(
                        modelLabel(entry.model.ifBlank { entry.baseUrl }),
                        style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp),
                    )
                    // Two separate moves, each its own 44 dp button, each dead at its own end of the list.
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.End) {
                        MoveButton(up = true, enabled = index > 0) { vm.moveCustomEntry(entry.id, up = true) }
                        Spacer(Modifier.width(10.dp))
                        MoveButton(up = false, enabled = index < s.customKeys.lastIndex) { vm.moveCustomEntry(entry.id, up = false) }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextAction(stringResource(UiR.string.action_close), Tokens.InkSoft, onDismiss)
        }
        }
    }
}
