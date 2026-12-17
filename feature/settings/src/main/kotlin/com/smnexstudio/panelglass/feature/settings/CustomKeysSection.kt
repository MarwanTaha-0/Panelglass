package com.smnexstudio.panelglass.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smnexstudio.panelglass.core.model.CustomAiEntry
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
import com.smnexstudio.panelglass.core.ui.R as UiR

/** Which of his Custom AI entries a key sheet was opened for; a null [entryId] is the sheet that adds one. */
internal data class CustomKeyTarget(val entryId: String?)

/**
 * The Custom AI engine's own keys: the one in use, every entry in his order, the row that adds another, the switch that
 * lets a refused key hand over, and the way into the order.
 *
 * Two things are shown as two things, because they are: the check disc marks the key the app translates with, and the
 * order is a separate list he arranges in [CustomOrderSheet]. With auto-switch off he taps a disc to pick; with it on the
 * discs are read-only and say so, because the pointer then follows his order on its own.
 */
@Composable
internal fun CustomKeysSection(vm: SettingsViewModel, sheets: SettingsSheets, s: Settings) {
    val keyed by vm.customKeysWithKey.collectAsStateWithLifecycle()
    val inUse = s.customKeyInUse()
    val full = s.customKeys.size >= CustomAiEntry.MAX
    var deleting by remember { mutableStateOf<CustomAiEntry?>(null) }

    // The card draws no padding of its own, and the note is the section's first line: without this its top sat against
    // the border and the rounded corner cut it.
    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Text(
            stringResource(if (s.autoSwitchCustomKeys) UiR.string.set_custom_auto_on_note else UiR.string.set_custom_pick_note),
            style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft,
            modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 8.dp),
        )
        s.customKeys.forEachIndexed { index, entry ->
            if (index > 0) CardDivider()
            CustomKeyRow(
                label = CustomAiEntry.label(index),
                subtitle = entry.model.ifBlank { entry.baseUrl },
                inUse = entry.id == inUse?.id,
                hasKey = entry.id in keyed,
                // Auto-switch drives the pointer along the order; off, this is how he picks.
                pickable = !s.autoSwitchCustomKeys,
                onPick = { vm.selectCustomEntry(entry.id) },
                onKey = { sheets.customKeyFor = CustomKeyTarget(entry.id) },
                onDelete = { deleting = entry },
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
        CardDivider()
        ToggleCardRow(
            stringResource(UiR.string.set_custom_auto),
            s.autoSwitchCustomKeys,
            secondary = stringResource(UiR.string.set_custom_auto_note),
            onChange = { vm.setAutoSwitchCustom(on = it) },
        )
        if (s.customKeys.size > 1) {
            CardDivider()
            ValueRow(
                stringResource(UiR.string.set_custom_order),
                s.customKeys.mapIndexed { i, e -> CustomAiEntry.label(i) }.joinToString(" · "),
                onClick = { sheets.customOrder = true },
            )
        }
    }

    deleting?.let { entry ->
        val successor = s.customSuccessor(entry.id)
        val label = CustomAiEntry.label(s.customKeyIndex(entry.id))
        CustomKeyDeleteDialog(
            label = label,
            // Named before he confirms, so nobody deletes the key in use without knowing what takes over.
            takesOver = successor?.let { CustomAiEntry.label(s.customKeys.indexOf(it)) },
            onDismiss = { deleting = null },
            onConfirm = {
                deleting = null
                vm.deleteCustomEntry(entry.id)
            },
        )
    }
}

/** One entry: the disc that marks the key in use, its name by position, its model or address, its key, and delete. */
@Composable
private fun CustomKeyRow(
    label: String,
    subtitle: String,
    inUse: Boolean,
    hasKey: Boolean,
    pickable: Boolean,
    onPick: () -> Unit,
    onKey: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(48.dp).clip(CircleShape)
                .selectable(selected = inUse, enabled = pickable, role = Role.RadioButton, onClick = onPick)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) { CheckDisc(inUse) }
        Column(Modifier.weight(1f).padding(start = 2.dp, top = 6.dp, bottom = 6.dp)) {
            // One line each, as the engine row above: a name that wraps reads as a broken row.
            Text(
                label, fontFamily = Jakarta, fontWeight = FontWeight.W700,
                fontSize = 15.sp, color = Tokens.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                subtitle, style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp),
            )
        }
        Box(Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onKey).padding(4.dp)) {
            StatusChip(
                stringResource(if (hasKey) UiR.string.set_key_saved else UiR.string.set_key_missing),
                good = hasKey,
            )
        }
        IconButton(onClick = onDelete, modifier = Modifier.size(44.dp)) {
            Icon(
                Icons.Outlined.DeleteOutline,
                contentDescription = stringResource(UiR.string.set_custom_delete_cd, label),
                tint = Tokens.InkFaint, modifier = Modifier.size(22.dp),
            )
        }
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
        Spacer(Modifier.height(16.dp))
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
    val inUse = s.customKeyInUse()
    StickerCard {
        Text(
            stringResource(UiR.string.set_custom_order),
            fontFamily = headingFont(), fontWeight = FontWeight.W800, fontSize = 20.sp, color = Tokens.Ink,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(UiR.string.set_custom_order_note),
            style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft,
        )
        Spacer(Modifier.height(8.dp))
        Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
            s.customKeys.forEachIndexed { index, entry ->
                if (index > 0) CardDivider()
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        CustomAiEntry.label(index), fontFamily = Jakarta,
                        fontWeight = FontWeight.W700, fontSize = 15.sp, color = Tokens.Ink,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                    if (entry.id == inUse?.id) {
                        Spacer(Modifier.width(8.dp))
                        StatusChip(stringResource(UiR.string.set_custom_in_use))
                    }
                    IconButton(onClick = { vm.moveCustomEntry(entry.id, up = true) }, enabled = index > 0) {
                        Icon(
                            Icons.Filled.KeyboardArrowUp,
                            contentDescription = stringResource(UiR.string.set_custom_move_up, CustomAiEntry.label(index)),
                            tint = if (index > 0) Tokens.Ink else Tokens.InkFaint, modifier = Modifier.size(22.dp),
                        )
                    }
                    IconButton(
                        onClick = { vm.moveCustomEntry(entry.id, up = false) },
                        enabled = index < s.customKeys.lastIndex,
                    ) {
                        Icon(
                            Icons.Filled.KeyboardArrowDown,
                            contentDescription = stringResource(UiR.string.set_custom_move_down, CustomAiEntry.label(index)),
                            tint = if (index < s.customKeys.lastIndex) Tokens.Ink else Tokens.InkFaint,
                            modifier = Modifier.size(22.dp),
                        )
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
