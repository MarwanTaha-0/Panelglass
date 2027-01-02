package com.smnexstudio.panelglass.feature.settings

import com.smnexstudio.panelglass.core.ui.languagePair
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.border
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.outlined.BatterySaver
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smnexstudio.panelglass.core.data.update.ReleaseInfo
import com.smnexstudio.panelglass.core.engine.local.DeviceMemory
import com.smnexstudio.panelglass.core.engine.local.LocalModel
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.widthIn
import com.smnexstudio.panelglass.core.ui.ChoiceSheet
import com.smnexstudio.panelglass.core.ui.EnginePickerSheet
import com.smnexstudio.panelglass.core.ui.KeyedEngineState
import com.smnexstudio.panelglass.core.data.export.ExportFolders
import com.smnexstudio.panelglass.core.engine.PromptParts
import com.smnexstudio.panelglass.core.model.CpuThreads
import com.smnexstudio.panelglass.core.model.CustomProvider
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.EngineTarget
import com.smnexstudio.panelglass.core.model.CatalogueFontState
import com.smnexstudio.panelglass.core.model.FontRole
import com.smnexstudio.panelglass.core.model.ModelState
import com.smnexstudio.panelglass.core.model.QwenBackend
import com.smnexstudio.panelglass.core.model.RunLog
import com.smnexstudio.panelglass.core.model.SaveFormat
import com.smnexstudio.panelglass.core.model.Settings
import com.smnexstudio.panelglass.core.model.SfxMode
import com.smnexstudio.panelglass.core.model.TranslationNotes
import com.smnexstudio.panelglass.core.ui.ActionRow
import com.smnexstudio.panelglass.core.ui.AppLocale
import com.smnexstudio.panelglass.core.ui.CardDivider
import com.smnexstudio.panelglass.core.ui.CheckDisc
import com.smnexstudio.panelglass.core.ui.PrivateTintChoice
import com.smnexstudio.panelglass.core.ui.Jakarta
import com.smnexstudio.panelglass.core.ui.headingFont
import com.smnexstudio.panelglass.core.ui.PrimaryPill
import com.smnexstudio.panelglass.core.ui.SectionLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.smnexstudio.panelglass.core.ui.TextAction
import com.smnexstudio.panelglass.core.ui.StickerDialog
import com.smnexstudio.panelglass.core.data.backup.BackupSummary
import com.smnexstudio.panelglass.core.ui.ToggleCardRow
import com.smnexstudio.panelglass.core.ui.TokenCard
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.westernFileSize
import com.smnexstudio.panelglass.core.ui.ValueRow
import com.smnexstudio.panelglass.core.ui.fonts.FontField
import com.smnexstudio.panelglass.core.ui.fonts.roleName
import com.smnexstudio.panelglass.core.ui.languageName
import com.smnexstudio.panelglass.core.ui.shortName
import com.smnexstudio.panelglass.core.ui.tileTint
import com.smnexstudio.panelglass.core.ui.uiName
import kotlinx.coroutines.delay
import com.smnexstudio.panelglass.core.ui.bidiIsolated
import com.smnexstudio.panelglass.core.ui.numberedPlural
import com.smnexstudio.panelglass.core.ui.numberedString
import com.smnexstudio.panelglass.core.ui.R as UiR
import com.smnexstudio.panelglass.core.data.prefs.READER_PREFETCH_MAX
import com.smnexstudio.panelglass.core.data.prefs.RATE_LIMIT_PER_MINUTE
import com.smnexstudio.panelglass.core.data.prefs.STUDIO_PAGE_GAP_PAGES
import com.smnexstudio.panelglass.core.ui.NumberRow
import com.smnexstudio.panelglass.core.ui.RepeatingNumberStepper
import com.smnexstudio.panelglass.core.data.prefs.STUDIO_PAGE_GAP_SECONDS

/** One page of Settings, by [page]; [onBack] is null beside the hub on a wide window. */
@Composable
internal fun SettingsPageContent(
    page: SettingsPage, vm: SettingsViewModel, sheets: SettingsSheets, onBack: (() -> Unit)?, onOpen: (SettingsPage) -> Unit,
    onManageFonts: () -> Unit,
    onOpenTrash: () -> Unit = {},
) {
    val context = LocalContext.current
    when (page) {
        SettingsPage.HUB -> Unit
        SettingsPage.ENGINE -> EnginePage(vm, sheets, onBack)
        SettingsPage.LANGUAGES -> LanguagesPage(vm, sheets, onBack)
        SettingsPage.MODELS -> ModelsPage(vm, sheets, onBack)
        SettingsPage.READER -> ReaderPage(vm, sheets, onBack)
        SettingsPage.STUDIO -> StudioPage(vm, onBack, onManageFonts)
        SettingsPage.STORAGE -> StoragePage(vm, sheets, onBack, onOpen, onOpenTrash)
        SettingsPage.APPEARANCE -> AppearancePage(vm, sheets, onBack)
        SettingsPage.BACKUP -> BackupPage(vm, onBack)
        SettingsPage.ABOUT -> AboutPage(vm, onBack, onOpen)
        SettingsPage.LICENCES -> LegalPage(pageTitle(page), LegalDoc.LICENCES, onBack) { openUrl(context, it) }
        SettingsPage.PRIVACY -> LegalPage(pageTitle(page), LegalDoc.PRIVACY, onBack) { openUrl(context, it) }
    }
}

// ---- engine & keys ---------------------------------------------------------------------------

/**
 * Every engine as a row: the free ones on this phone first, then the cloud ones with the user's key. Only the check
 * disc selects. Tapping a cloud engine's tile or name opens its setup below it (one at a time) without selecting it:
 * its model and Custom AI's address, read-only; Edit opens the key sheet, which checks the address and asks before a
 * saved key goes to a new host.
 *
 * Two engines are chosen here, each with its own row and its own picker above the list: the one the reader translates
 * pages with, and the one a Studio batch translates with. The discs below select the batch one - a list of engines is
 * picked for a batch - and the engine a page he opens is read with moves only from its own row, by his own pick.
 */
@Composable
private fun EnginePage(vm: SettingsViewModel, sheets: SettingsSheets, onBack: (() -> Unit)?) {
    val s by vm.settings.collectAsStateWithLifecycle()
    // Nothing is marked as his pick until the store has answered: until then [Settings]'s own default (GOOGLE) is all
    // there is, and drawing it as a choice is the flash he saw.
    val read by vm.settingsRead.collectAsStateWithLifecycle()
    // The batch choice as the rows below mark it: null until the read lands, so no row is marked with a default.
    val chosen = chosenEngine(s, EngineTarget.BATCHES, read)
    val keys by vm.keys.collectAsStateWithLifecycle()
    val packs by vm.packState.collectAsStateWithLifecycle()
    val tryState by vm.tryState.collectAsStateWithLifecycle()
    var openCloud by rememberSaveable { mutableStateOf<EngineId?>(null) }
    // Which of the two choices is being picked; null while no picker is open.
    var picking by remember { mutableStateOf<EngineTarget?>(null) }
    val ready = vm.localModels.mapNotNull { m -> m.engineId.takeIf { vm.modelStates[m]?.value is ModelState.Ready } }.toSet()
    SettingsPageFrame(pageTitle(SettingsPage.ENGINE), onBack) {
        SectionLabel(stringResource(UiR.string.settings_translation_model))
        TokenCard(Modifier.padding(horizontal = 16.dp)) {
            ValueRow(
                stringResource(UiR.string.set_engine_browsing), engineValue(s, EngineTarget.BROWSING, read),
                onClick = { picking = EngineTarget.BROWSING },
            )
            CardDivider()
            ValueRow(
                stringResource(UiR.string.set_engine_batches), engineValue(s, EngineTarget.BATCHES, read),
                onClick = { picking = EngineTarget.BATCHES },
            )
            // Only an engine that can read a crop uses this; for the on-device and text-only engines it would change
            // nothing, so it is not shown at all. One switch for both paths: the reader and a Studio batch read it.
            if (s.readerEngineId.readsCrops || s.batchEngineId.readsCrops) {
                CardDivider()
                ToggleCardRow(
                    stringResource(UiR.string.set_engine_send_images), s.sendImagesToEngine,
                    secondary = stringResource(UiR.string.set_engine_send_images_note),
                ) { vm.setSendImagesToEngine(it) }
            }
            CardDivider()
            // The automatic glossary, on unless he turns it off. It stops the build that runs after a finished chapter
            // and nothing else: no stored term is deleted, an entry he wrote stays his, and the Studio's own build is a
            // press he makes and is never gated by this.
            ToggleCardRow(
                stringResource(UiR.string.set_auto_glossary), s.autoGlossary,
                secondary = stringResource(UiR.string.set_auto_glossary_note),
            ) { vm.setAutoGlossary(it) }
            CardDivider()
            // Reading a page that was sliced in two as one page. One stored setting, also shown where a batch starts,
            // so the two places can only agree. Off is exactly the behaviour before the feature.
            ToggleCardRow(
                stringResource(UiR.string.set_seams), s.seamsEnabled,
                secondary = stringResource(UiR.string.set_seams_note),
            ) { vm.setSeamsEnabled(it) }
        }

        // The discs below are the batch choice: a batch is what a list of engines is picked for, and the engine a page
        // is read with stays where it is until he moves it in its own row above. Marwan's rule: nothing here may change
        // the browsing engine, and no failure, migration or fallback may either.
        SectionLabel(stringResource(UiR.string.set_engines_device))
        TokenCard(Modifier.padding(horizontal = 16.dp)) {
            val all = com.smnexstudio.panelglass.core.engine.mt.LanguagePackStore.ALL_TAGS
            EngineOption(EngineId.GOOGLE, chosen == EngineId.GOOGLE,
                numberedString(UiR.string.packs_count, all.count { packs.has(it) }, all.size), onSelect = { vm.selectEngine(EngineTarget.BATCHES, EngineId.GOOGLE) },
                trailing = { TextAction(stringResource(UiR.string.packs_manage)) { sheets.packs = true } })
            for (m in vm.localModels) {
                val state by vm.modelStates.getValue(m).collectAsStateWithLifecycle()
                CardDivider()
                EngineOption(m.engineId, chosen == m.engineId, localSubtitle(m, state), onSelect = { vm.selectEngine(EngineTarget.BATCHES, m.engineId) },
                    trailing = {
                        when (state) {
                            ModelState.Missing -> TextAction(stringResource(UiR.string.action_download)) { vm.downloadModel(m) }
                            is ModelState.Failed -> TextAction(stringResource(UiR.string.action_retry)) { vm.downloadModel(m) }
                            is ModelState.Downloading -> TextAction(stringResource(UiR.string.action_cancel), Tokens.InkSoft) { vm.cancelDownload(m) }
                            is ModelState.Ready -> StatusChip(stringResource(UiR.string.set_ready))
                        }
                    },
                    below = if (state is ModelState.Downloading) ({
                        val d = state as ModelState.Downloading
                        val fraction = if (d.total > 0) (d.bytes.toFloat() / d.total).coerceIn(0f, 1f) else 0f
                        LinearProgressIndicator(progress = { fraction }, color = Tokens.Yellow, trackColor = Tokens.Border, modifier = Modifier.fillMaxWidth().padding(top = 10.dp))
                    }) else null)
            }
        }

        SectionLabel(stringResource(UiR.string.set_engines_cloud))
        // Above the engines, because it is about all of them: what each model has cost him, over a period he picks.
        TokenCard(Modifier.padding(horizontal = 16.dp)) {
            ValueRow(stringResource(UiR.string.set_tokens), "", onClick = { sheets.tokenUsage = true })
        }
        Spacer(Modifier.height(10.dp))
        TokenCard(Modifier.padding(horizontal = 16.dp)) {
            val cloud = vm.engines.filter { it.needsKey }
            cloud.forEachIndexed { i, e ->
                if (i > 0) CardDivider()
                // Custom AI is not one row that opens a panel: each of his keys is a row of its own here, at the same
                // level as Gemini, followed by the add button, the switch and the order.
                if (e == EngineId.CUSTOM) {
                    CustomKeyRows(vm, sheets, s)
                    return@forEachIndexed
                }
                val selected = chosen == e
                val hasKey = e in keys
                val open = openCloud == e
                val toggleDetails = { openCloud = if (open) null else e }
                EngineOption(e, selected,
                    when (e) {
                        EngineId.GEMINI -> stringResource(UiR.string.set_engine_gemini_sub)
                        else -> s.modelFor(e)
                    },
                    onSelect = { vm.selectEngine(EngineTarget.BATCHES, e) },
                    onOpen = toggleDetails,
                    trailing = {
                        // The mark, not the "Key saved" chip: the chip took the width the engine's own name needed and
                        // the row read "Custom...", which names nothing.
                        KeyMark(hasKey) { sheets.openKey(e, s) }
                        IconButton(onClick = toggleDetails) {
                            Icon(
                                if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                contentDescription = stringResource(if (open) UiR.string.cd_hide_details else UiR.string.cd_show_details, e.uiName()),
                                tint = Tokens.InkFaint, modifier = Modifier.size(22.dp),
                            )
                        }
                    },
                    // Every other cloud provider keeps its read-only details and its one key.
                    below = if (!open) null else ({ CloudDetails(e, s, hasKey) { sheets.keyFor = e } }),
                )
            }
        }

        SectionLabel(stringResource(UiR.string.settings_try))
        TokenCard(Modifier.padding(horizontal = 16.dp)) {
            TryBox(
                tryState, onInput = { vm.setTryInput(it) }, onRun = { vm.tryTranslate() }, onCancel = { vm.cancelTry() }, onAddKey = { sheets.openKey(it, s) },
                onUseOnDevice = { vm.selectEngine(vm.tryTarget, EngineId.GOOGLE) }, onDownloadPacks = { vm.downloadPacksAndTry(it) },
            )
        }
        PageNote(stringResource(UiR.string.settings_keys_note))
    }

    // The picker for whichever of the two choices was tapped. Its own sheet, so each choice is picked on its own.
    picking?.let { target ->
        EnginePickerSheet(
            selected = chosenEngine(s, target, read),
            keyed = { e -> KeyedEngineState(hasKey = e in keys, model = engineModelFor(s, e)) },
            onSelect = { e -> vm.selectEngine(target, e) },
            onNeedsKey = { e -> vm.selectEngine(target, e) },
            onDismiss = { picking = null },
            onConfigure = { e -> picking = null; sheets.openKey(e, s) },
            hidden = vm.hiddenEngines,
            ready = ready,
        )
    }
}

/**
 * The engine a row marks as the choice, or null while the stored settings have not been read.
 *
 * [Settings] names GOOGLE for both choices by default, so the value this reads before the store answers is a default and
 * not a decision. Marking it is what drew GOOGLE for a frame and then swapped to the engine he had picked; null draws
 * nothing, and the row fills in when the read lands.
 */
internal fun chosenEngine(s: Settings, target: EngineTarget, read: Boolean): EngineId? = if (!read) null else when (target) {
    EngineTarget.BROWSING -> s.readerEngineId
    EngineTarget.BATCHES -> s.batchEngineId
}

/**
 * One of the two engine choices as its row shows it: the engine's name, and the model it runs when it has one. The row
 * is the picker's door, so what it says is what a page (or a batch) will translate with. Empty until the store has
 * answered: a name there would be the default's, which is the flash this removes.
 */
@Composable
private fun engineValue(s: Settings, target: EngineTarget, read: Boolean): String {
    val id = chosenEngine(s, target, read) ?: return ""
    val model = if (id.hasModel) engineModelFor(s, id).takeIf { it.isNotBlank() } else null
    return listOfNotNull(id.uiName(), model).joinToString(" · ")
}

/**
 * The model an engine's line names.
 *
 * Every other engine keeps [Settings.modelFor]. Custom AI names the entry the app translates with, because the model an
 * engine carries is one stored string and Custom AI's is mirrored from that entry alone - so a row or a sheet read that
 * mirror and named a key the choice beside it did not use. He saw the list tick Custom AI 13 while both sheets said
 * nemotron: one of them was reading a field nothing writes for the choice it belonged to.
 *
 * The entry is the same for both choices, which is the point of one selection: a row drawn for the batches and one drawn
 * for browsing cannot disagree about which key the app would use.
 */
internal fun engineModelFor(s: Settings, e: EngineId): String =
    if (e != EngineId.CUSTOM) s.modelFor(e) else s.customKeyInUse()?.let { entry -> entry.model.ifBlank { entry.baseUrl } }.orEmpty()

/** An on-device model's line under its name, by its download state. */
@Composable
private fun localSubtitle(m: LocalModel, state: ModelState): String = when (state) {
    ModelState.Missing -> numberedString(UiR.string.set_engine_local_missing, mb((m.bytes)))
    is ModelState.Downloading -> numberedString(
        UiR.string.set_engine_local_downloading,
        if (state.total > 0) (state.bytes * 100 / state.total).toInt() else 0,
    )
    is ModelState.Ready -> stringResource(UiR.string.picker_local_ready)
    is ModelState.Failed -> numberedString(UiR.string.model_failed, "LiteRT-LM", downloadText(state.reason))
}

/**
 * One engine: the check disc (the only thing that selects it, labelled with the engine's name for TalkBack), its tile,
 * its name and line, a [trailing] action, and [below] when it is open. With [onOpen], tile and name open or close
 * [below]; without, they do nothing.
 */
@Composable
private fun EngineOption(
    e: EngineId, selected: Boolean, subtitle: String, onSelect: () -> Unit, onOpen: (() -> Unit)? = null,
    trailing: @Composable () -> Unit = {}, below: (@Composable () -> Unit)? = null,
) {
    val name = e.uiName()
    Column(Modifier.fillMaxWidth().background(if (below != null) Tokens.YellowTint.copy(alpha = 0.45f) else Color.Transparent)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 4.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(48.dp).clip(CircleShape)
                    .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
                    .semantics { contentDescription = name },
                contentAlignment = Alignment.Center,
            ) { CheckDisc(selected) }
            Row(
                Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                    .then(if (onOpen != null) Modifier.clickable(onClick = onOpen) else Modifier)
                    .padding(start = 2.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val tint = e.tileTint
                Box(Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(tint), contentAlignment = Alignment.Center) {
                    Text(
                        e.shortName, fontFamily = Jakarta, fontWeight = FontWeight.W800, fontSize = 13.sp,
                        color = if (tint.luminance() > 0.5f) Tokens.OnAccent else Color.White,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    // One line each, ending in an ellipsis when there is no room: a name that wraps ("Custom" over "AI")
                    // and a model id split mid-token ("gpt-4.1-mi" over "ni") read as a broken row, and neither is
                    // information the row needs to give twice - the sheet has both in full.
                    Text(
                        name, fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 15.sp, color = Tokens.Ink,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        subtitle, style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
            trailing()
        }
        if (below != null) Box(Modifier.fillMaxWidth().padding(start = 62.dp, end = 14.dp, bottom = 14.dp)) { below() }
    }
}

/** A cloud engine's setup, read-only; [onEdit] opens the key sheet, where it is changed and checked. */
@Composable
private fun CloudDetails(e: EngineId, s: com.smnexstudio.panelglass.core.model.Settings, hasKey: Boolean, onEdit: () -> Unit) {
    val notSet = stringResource(UiR.string.set_not_set)
    Column(Modifier.fillMaxWidth()) {
        if (e == EngineId.CUSTOM && s.customBaseUrl.isNotBlank()) {
            val p = CustomProvider.of(s.customBaseUrl)
            DetailLine(stringResource(UiR.string.key_provider), if (p.isPreset) p.displayName else stringResource(UiR.string.key_provider_custom))
        }
        if (e == EngineId.CUSTOM) DetailLine(stringResource(UiR.string.key_base_url), s.customBaseUrl.ifBlank { notSet })
        if (e.hasModel) DetailLine(stringResource(UiR.string.key_model), s.modelFor(e).ifBlank { notSet })
        DetailLine(stringResource(UiR.string.set_api_key), stringResource(if (hasKey) UiR.string.set_key_saved else UiR.string.set_key_missing))
        if (e == EngineId.CUSTOM) Text(
            stringResource(UiR.string.set_engine_custom_note), style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft,
            modifier = Modifier.padding(top = 8.dp),
        )
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.End) {
            TextAction(stringResource(UiR.string.action_edit), onClick = onEdit)
        }
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.W600, color = Tokens.InkSoft)
        Text(
            value, style = MaterialTheme.typography.bodyMedium, color = Tokens.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp).clip(RoundedCornerShape(12.dp)).background(Tokens.Card)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        )
    }
}

// ---- languages, notes & sound effects --------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LanguagesPage(vm: SettingsViewModel, sheets: SettingsSheets, onBack: (() -> Unit)?) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val recent by vm.recentPairs.collectAsStateWithLifecycle()
    val glossary by vm.glossarySummary.collectAsStateWithLifecycle()
    SettingsPageFrame(stringResource(UiR.string.set_page_languages_short), onBack) {
        SectionLabel(stringResource(UiR.string.set_languages))
        TokenCard(Modifier.padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                LanguageButton(stringResource(UiR.string.lang_translate_from), s.defaultSourceLang.uiName(), Modifier.weight(1f)) { sheets.src = true }
                val canSwap = vm.canSwap(s)
                IconButton(onClick = { vm.swapLanguages() }, enabled = canSwap, modifier = Modifier.padding(horizontal = 4.dp)) {
                    Box(Modifier.size(44.dp).clip(RoundedCornerShape(22.dp)).background(if (canSwap) Tokens.Yellow else Tokens.Border), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.SwapHoriz, contentDescription = stringResource(UiR.string.set_swap), tint = Tokens.Ink)
                    }
                }
                LanguageButton(stringResource(UiR.string.lang_translate_to), s.defaultTargetLang.uiName(), Modifier.weight(1f)) { sheets.tgt = true }
            }
            if (recent.isNotEmpty()) {
                CardDivider()
                Column(Modifier.fillMaxWidth().padding(14.dp)) {
                    Text(stringResource(UiR.string.set_recent_pairs), style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft)
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((src, tgt) in recent) {
                            val current = src == s.defaultSourceLang && tgt == s.defaultTargetLang
                            Text(
                                languagePair(src.uiName(), tgt.uiName()), fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 13.sp,
                                color = if (current) Tokens.Card else Tokens.Ink,
                                modifier = Modifier.clip(RoundedCornerShape(16.dp)).background(if (current) Tokens.Ink else Tokens.Bg)
                                    .selectable(selected = current, role = Role.RadioButton) { vm.setLanguages(src, tgt) }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
            }
        }
        PageNote(stringResource(UiR.string.set_auto_detect_note))

        SectionLabel(stringResource(UiR.string.settings_notes))
        TokenCard(Modifier.padding(horizontal = 16.dp)) { NotesEditor(s.translationNotes, vm) }
        Spacer(Modifier.height(10.dp))
        TokenCard(Modifier.padding(horizontal = 16.dp)) {
            ActionRow(
                stringResource(UiR.string.set_glossary_title),
                numberedString(UiR.string.set_glossary_summary, glossary.series, glossary.terms), action = null,
                // What the engines are told is capped, and the cap was silent: a glossary of 120 terms went with a page
                // as 80 and nothing said so. The numbers are the whole point, so they are the sentence.
                below = if (glossary.terms > PromptParts.MAX_TERMS) {
                    {
                        Text(
                            numberedString(UiR.string.set_glossary_cut, PromptParts.MAX_TERMS, glossary.terms),
                            style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                } else null,
            )
        }
        Spacer(Modifier.height(10.dp))
        TokenCard(Modifier.padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(UiR.string.set_context_lines_title),
                    style = MaterialTheme.typography.bodyLarge, color = Tokens.Ink, modifier = Modifier.weight(1f),
                )
                CapButton("-", s.contextLines > Settings.CONTEXT_LINES.first) { vm.setContextLines(s.contextLines - 1) }
                Text(
                    numberedString(UiR.string.set_context_lines_value, s.contextLines),
                    fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 14.sp, color = Tokens.Ink,
                    textAlign = TextAlign.Center, modifier = Modifier.widthIn(min = 44.dp),
                )
                CapButton("+", s.contextLines < Settings.CONTEXT_LINES.last) { vm.setContextLines(s.contextLines + 1) }
            }
            // What the number costs: the lines ride on every call of every page, and 0 is a real choice (no continuity).
            Text(
                stringResource(UiR.string.set_context_lines_note),
                style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft,
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 12.dp),
            )
        }
        PageNote(stringResource(UiR.string.settings_notes_note))

        SectionLabel(stringResource(UiR.string.studio_role_sfx))
        TokenCard(Modifier.padding(horizontal = 16.dp)) {
            Column(Modifier.fillMaxWidth().padding(14.dp)) {
                SegmentedChoice(
                    listOf(SfxMode.SKIP, SfxMode.REPLACE), s.sfxMode,
                    label = { stringResource(if (it == SfxMode.SKIP) UiR.string.studio_sfx_keep else UiR.string.studio_sfx_replace) },
                    onPick = { vm.setSfxMode(it) },
                )
                Text(
                    stringResource(if (s.sfxMode == SfxMode.SKIP) UiR.string.studio_sfx_keep_note else UiR.string.set_sfx_replace_note),
                    style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft, modifier = Modifier.padding(top = 10.dp),
                )
                // The reader forces Skip whatever this says, so the row has to say where it applies or it promises
                // something the reader will not do.
                Text(
                    stringResource(UiR.string.studio_sfx_studio_only),
                    style = MaterialTheme.typography.bodySmall, color = Tokens.MutedText, modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        SectionLabel(stringResource(UiR.string.set_patch_quality_title))
        TokenCard(Modifier.padding(horizontal = 16.dp)) {
            Column(Modifier.fillMaxWidth().padding(14.dp)) {
                val qualities = listOf(100, 90, 75, 60)
                // A stored value the row does not offer (an older build, a hand-set value) shows as the nearest choice.
                val shown = qualities.minByOrNull { kotlin.math.abs(it - s.patchQuality) } ?: 100
                SegmentedChoice(qualities, shown, label = { "$it" }, onPick = { vm.setPatchQuality(it) })
                Text(
                    stringResource(UiR.string.set_patch_quality_note),
                    style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft, modifier = Modifier.padding(top = 10.dp),
                )
            }
        }

        SectionLabel(stringResource(UiR.string.set_page_budget_title))
        TokenCard(Modifier.padding(horizontal = 16.dp)) {
            Column(Modifier.fillMaxWidth().padding(14.dp)) {
                val budgets = listOf(8, 12, 18, 24)
                val shown = budgets.minByOrNull { kotlin.math.abs(it - s.pagePixelBudget / 1_000_000) } ?: 18
                SegmentedChoice(
                    budgets, shown,
                    label = { numberedString(UiR.string.set_megapixels, it) },
                    onPick = { vm.setPagePixelBudget(it * 1_000_000) },
                )
                Text(
                    stringResource(UiR.string.set_page_budget_note),
                    style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft, modifier = Modifier.padding(top = 10.dp),
                )
            }
        }
    }
}

@Composable
private fun LanguageButton(label: String, value: String, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.heightIn(min = 64.dp).clip(RoundedCornerShape(14.dp)).background(Tokens.Bg).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(label, fontSize = 12.sp, color = Tokens.InkSoft)
        Text(value, fontFamily = Jakarta, fontWeight = FontWeight.W800, fontSize = 16.sp, color = Tokens.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Settings' notes, edited in place: saved half a second after typing stops and when the page closes; Reset puts the
 * shipped default back.
 */
@Composable
private fun NotesEditor(saved: String, vm: SettingsViewModel) {
    var draft by rememberSaveable { mutableStateOf<String?>(null) }
    val text = draft ?: saved
    LaunchedEffect(draft) {
        val d = draft ?: return@LaunchedEffect
        delay(500)
        vm.setTranslationNotes(d)
    }
    val latest by rememberUpdatedState(draft)
    DisposableEffect(Unit) { onDispose { latest?.let { vm.setTranslationNotes(it) } } }
    Column(Modifier.fillMaxWidth().padding(14.dp)) {
        Text(stringResource(UiR.string.set_notes_who), style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = text, onValueChange = { draft = it.take(TranslationNotes.MAX_CHARS) },
            placeholder = { Text(stringResource(UiR.string.settings_notes_hint)) }, minLines = 3, maxLines = 8,
            // What he types here is usually English instructions to the model, and an English line in an Arabic paragraph
            // put its full stop at the wrong end of every line. The field takes its direction from the text itself, so a
            // note written in Arabic still reads right to left.
            textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Content),
            shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Tokens.Ink, unfocusedBorderColor = Tokens.Border, focusedTextColor = Tokens.Ink, unfocusedTextColor = Tokens.Ink,
                cursorColor = Tokens.Ink, focusedPlaceholderColor = Tokens.MutedText, unfocusedPlaceholderColor = Tokens.MutedText,
            ),
        )
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextAction(stringResource(UiR.string.set_notes_reset)) { draft = null; vm.resetTranslationNotes() }
            Spacer(Modifier.weight(1f))
            // Two numbers and a slash are all neutral to the paragraph around them, so an Arabic page laid them out as
            // "500 / 217": the limit read first and the count second. Isolated, the pair keeps the order it was written.
            Text(
                bidiIsolated("${text.length} / ${TranslationNotes.MAX_CHARS}"),
                style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft,
            )
        }
    }
}

// ---- models & downloads ----------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelsPage(vm: SettingsViewModel, sheets: SettingsSheets, onBack: (() -> Unit)?) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val storage by vm.storage.collectAsStateWithLifecycle()
    val mangaOcr by vm.mangaOcrState.collectAsStateWithLifecycle()
    val lama by vm.lamaState.collectAsStateWithLifecycle()
    val packs by vm.packState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(Unit) { vm.loadStorage() }
    SettingsPageFrame(pageTitle(SettingsPage.MODELS), onBack) {
        storage?.let { st ->
            val sizes = vm.localModels.map { m -> m.label to ((vm.modelStates.getValue(m).collectAsStateWithLifecycle().value as? ModelState.Ready)?.sizeBytes ?: 0L) } +
                listOf(stringResource(UiR.string.model_manga_ocr) to ((mangaOcr as? ModelState.Ready)?.sizeBytes ?: 0L),
                    stringResource(UiR.string.model_lama) to ((lama as? ModelState.Ready)?.sizeBytes ?: 0L),
                    stringResource(UiR.string.packs_title) to st.packs)
            val used = st.models + st.packs
            val colors = listOf(Tokens.YellowDeep, Tokens.SkyDeep, Tokens.Orange, Tokens.Ink)
            val shown = sizes.filter { it.second > 0 }
            TokenCard(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
                Column(Modifier.fillMaxWidth().padding(14.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(UiR.string.set_on_phone), fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 15.sp, color = Tokens.Ink, modifier = Modifier.weight(1f))
                        Text(
                            st.free?.let { numberedString(UiR.string.set_used_free, westernFileSize(context, used), westernFileSize(context, it)) }
                                ?: westernFileSize(context, used),
                            fontWeight = FontWeight.W700, fontSize = 13.sp, color = Tokens.Ink,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    UsageBar(shown.mapIndexed { i, (_, b) -> (if (used > 0) b.toFloat() / used else 0f) to colors[i % colors.size] }, Tokens.Bg)
                    if (shown.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            shown.forEachIndexed { i, (name, b) -> LegendItem(colors[i % colors.size], "$name ${westernFileSize(context, b)}") }
                        }
                    }
                }
            }
        }

        // Every model and language-pack download follows it; one already queued keeps the networks it was given.
        TokenCard(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
            ToggleCardRow(
                stringResource(UiR.string.set_wifi_only), s.downloadWifiOnly,
                secondary = stringResource(UiR.string.set_wifi_only_note),
            ) { vm.setDownloadWifiOnly(it) }
        }

        SectionLabel(stringResource(UiR.string.set_models_translation))
        TokenCard(Modifier.padding(horizontal = 16.dp)) {
            vm.localModels.forEachIndexed { i, m ->
                if (i > 0) CardDivider()
                val state by vm.modelStates.getValue(m).collectAsStateWithLifecycle()
                ModelRow(
                    title = m.label, name = "LiteRT-LM", sizeMb = (m.bytes / 1_048_576).toInt(), state = state,
                    missingNote = if (m.minRamGb > 0) numberedString(UiR.string.model_needs_ram, m.minRamGb) else null,
                    onDownload = { vm.downloadModel(m) }, onCancel = { vm.cancelDownload(m) }, onDelete = { vm.deleteModel(m) },
                )
            }
            // One row for every on-device model, not one beside Qwen's: the choice is the runtime's, and two rows for the
            // same thing would disagree the moment he set them differently.
            CardDivider()
            QwenBackendChoice(s.qwenBackend, vm)
            // Keep the preference visible even when no engine is currently using the CPU. The note says when it applies.
            CardDivider()
            CpuThreadsRow(s.localCpuThreads, vm)
        }

        SectionLabel(stringResource(UiR.string.set_models_reading))
        TokenCard(Modifier.padding(horizontal = 16.dp)) {
            ModelRow(
                stringResource(UiR.string.model_manga_ocr), "manga-ocr", 140, mangaOcr,
                readyNote = stringResource(UiR.string.model_manga_ready), missingNote = stringResource(UiR.string.model_manga_missing),
                onDownload = { vm.downloadMangaOcr() }, onCancel = { vm.cancelMangaOcr() }, onDelete = { vm.deleteMangaOcr() },
            )
            CardDivider()
            // LaMa needs 4 GB of RAM: on a smaller phone the row says so instead of offering the download.
            if (vm.lamaFits) ModelRow(
                stringResource(UiR.string.model_lama), "LaMa", 208, lama,
                readyNote = stringResource(UiR.string.model_lama_ready), missingNote = stringResource(UiR.string.model_lama_missing),
                onDownload = { vm.downloadLama() }, onCancel = { vm.cancelLama() }, onDelete = { vm.deleteLama() },
            ) else ActionRow(stringResource(UiR.string.model_lama), numberedString(UiR.string.model_lama_needs_ram, 4), null)
        }

        SectionLabel(stringResource(UiR.string.packs_title))
        TokenCard(Modifier.padding(horizontal = 16.dp)) { PacksRow(packs, onManage = { sheets.packs = true }) }
        PageNote(stringResource(UiR.string.set_models_checked))
    }
}

/** Where the on-device models run, as three choices, with what the current one means on this phone. */
@Composable
private fun QwenBackendChoice(current: QwenBackend, vm: SettingsViewModel) {
    val gpu = stringResource(UiR.string.qwen_backend_gpu); val cpu = stringResource(UiR.string.qwen_backend_cpu)
    Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp)) {
        Text(stringResource(UiR.string.qwen_backend), style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft)
        Spacer(Modifier.height(6.dp))
        SegmentedChoice(
            QwenBackend.entries, current,
            label = { when (it) { QwenBackend.AUTO -> stringResource(UiR.string.set_backend_auto); QwenBackend.GPU -> gpu; QwenBackend.CPU -> cpu } },
            onPick = { vm.setQwenBackend(it) },
        )
        Text(
            when (current) {
                QwenBackend.AUTO -> numberedString(UiR.string.qwen_backend_auto, if (vm.qwenAutoOnCpu) cpu else gpu) + " · " +
                    numberedString(UiR.string.qwen_backend_auto_note, DeviceMemory.AUTO_GPU_MIN_GB)
                QwenBackend.GPU -> stringResource(UiR.string.qwen_backend_gpu_note)
                QwenBackend.CPU -> stringResource(UiR.string.qwen_backend_cpu_note)
            },
            style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft, modifier = Modifier.padding(top = 6.dp),
        )
    }
}

// ---- reader ----------------------------------------------------------------------------------

/**
 * How many CPU threads an on-device model may use, as a row that opens a list: Not specified, then the counts the phone can
 * actually run. It is a list rather than a segmented row because a phone with eight cores has six choices, which do not
 * fit across a phone's width.
 */
@Composable
private fun CpuThreadsRow(current: Int?, vm: SettingsViewModel) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    val cores = remember { Runtime.getRuntime().availableProcessors() }
    val unspecified = stringResource(UiR.string.set_cpu_threads_auto)
    val labels = CpuThreads.offered(cores).associateWith { count ->
        if (count == null) unspecified else numberedString(UiR.string.set_cpu_threads_count, count)
    }
    Column(Modifier.fillMaxWidth()) {
        ValueRow(stringResource(UiR.string.set_cpu_threads), labels[current] ?: unspecified, onClick = { choosing = true })
        Text(
            stringResource(UiR.string.set_cpu_threads_note),
            style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft,
            modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 12.dp),
        )
    }
    if (choosing) {
        ChoiceSheet(
            stringResource(UiR.string.set_cpu_threads), CpuThreads.offered(cores), current,
            render = { labels[it] ?: unspecified },
            onPick = { vm.setLocalCpuThreads(it) },
            onDismiss = { choosing = false },
        )
    }
}

@Composable
private fun ReaderPage(vm: SettingsViewModel, sheets: SettingsSheets, onBack: (() -> Unit)?) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val pageTarget by vm.pageTarget.collectAsStateWithLifecycle()
    val update by vm.blockListUpdate.collectAsStateWithLifecycle()
    val storage by vm.storage.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(Unit) { vm.loadStorage() }
    SettingsPageFrame(pageTitle(SettingsPage.READER), onBack) {
        SectionLabel(stringResource(UiR.string.set_lettering))
        TokenCard(Modifier.padding(horizontal = 16.dp)) {
            Column(Modifier.padding(16.dp)) {
                FontField(s.readerFontId, s.defaultTargetLang, FontRole.DIALOGUE) { sheets.font = true }
                Text(stringResource(UiR.string.settings_font_note), style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft, modifier = Modifier.padding(top = 8.dp))
            }
        }

        SectionLabel(stringResource(UiR.string.set_page_translate_section))
        TokenCard(Modifier.padding(horizontal = 16.dp)) {
            ValueRow(stringResource(UiR.string.set_page_translate_into), packName(pageTarget), onClick = { sheets.pageTarget = true })
            CardDivider()
            // One switch for every site, off until he asks: on, a page he opens spends tokens without a tap. The site's
            // own switch stays what it was, and either one starting a page is enough.
            ToggleCardRow(
                stringResource(UiR.string.set_translate_on_open), s.translateOnOpen,
                secondary = stringResource(UiR.string.set_translate_on_open_note),
            ) { vm.setTranslateOnOpen(it) }
        }
        PageNote(stringResource(UiR.string.set_page_translate_note))

        SectionLabel(stringResource(UiR.string.set_prefetch_title))
        TokenCard(Modifier.padding(horizontal = 16.dp)) {
            Column(Modifier.fillMaxWidth().padding(14.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(UiR.string.set_prefetch_label),
                        style = MaterialTheme.typography.bodyLarge, color = Tokens.Ink, modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(10.dp))
                    RepeatingNumberStepper(
                        value = s.readerPrefetch, range = 0..READER_PREFETCH_MAX,
                        onChange = { vm.setReaderPrefetch(it) },
                    )
                }
                // The cost line sits under the whole card, like the cache size row above it, so the sentence reads at
                // full width instead of being squeezed into the column beside the buttons.
                Text(
                    stringResource(UiR.string.set_prefetch_note),
                    style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft, modifier = Modifier.padding(top = 8.dp),
                )
            }
            CardDivider()
            // The network half of the same promise: the count above says how much is prepared, this says what it may
            // spend. Its own row in the same card, because it means nothing while the count is 0.
            ToggleCardRow(
                stringResource(UiR.string.set_prefetch_wifi_only), s.prefetchWifiOnly,
                secondary = stringResource(UiR.string.set_prefetch_wifi_only_note),
            ) { vm.setPrefetchWifiOnly(it) }
        }

        SectionLabel(stringResource(UiR.string.section_browsing))
        TokenCard(Modifier.padding(horizontal = 16.dp)) {
            ToggleCardRow(stringResource(UiR.string.block_ads), s.adBlockDefault, secondary = stringResource(UiR.string.set_block_ads_note)) { vm.setAdBlock(it) }
            CardDivider()
            ToggleCardRow(stringResource(UiR.string.set_hide_ad_boxes), s.hideAdBoxesDefault, secondary = stringResource(UiR.string.set_hide_ad_boxes_note)) { vm.setHideAdBoxes(it) }
            CardDivider()
            ActionRow(
                stringResource(UiR.string.set_block_lists),
                when (update) {
                    BlockListUpdate.RUNNING -> stringResource(UiR.string.set_updating)
                    BlockListUpdate.FAILED -> stringResource(UiR.string.set_update_failed)
                    BlockListUpdate.STOPPED -> stringResource(UiR.string.set_update_stopped)
                    else -> blockListAge(s.blockListUpdatedAt)
                },
                // Cancel while it runs: a fetch of two lists can take a while on a bad line, and the row used to offer
                // nothing at all until it finished.
                action = if (update == BlockListUpdate.RUNNING) {
                    stringResource(UiR.string.action_cancel)
                } else {
                    stringResource(UiR.string.set_update_now)
                },
                onAction = {
                    if (update == BlockListUpdate.RUNNING) vm.cancelBlockListUpdate() else vm.updateBlockLists()
                },
                below = if (update == BlockListUpdate.RUNNING) ({
                    LinearProgressIndicator(color = Tokens.Yellow, trackColor = Tokens.Border, modifier = Modifier.fillMaxWidth().padding(top = 10.dp, end = 8.dp))
                }) else null,
            )
            CardDivider()
            // The other half of the same guard: the hosts the bar has already been answered "always allow" for. Until
            // this row there was no way to see that a host was exempt, or to take the exemption back.
            ActionRow(
                stringResource(UiR.string.set_allowed_hosts), stringResource(UiR.string.set_allowed_hosts_note),
                // Its own word, not the page's plain "Clear": three rows here clear three different things.
                stringResource(UiR.string.set_allowed_hosts_forget), Tokens.ErrorText, onAction = { vm.clearAllowedHosts() },
            )
        }

        SectionLabel(stringResource(UiR.string.set_history_section))
        TokenCard(Modifier.padding(horizontal = 16.dp)) {
            ActionRow(stringResource(UiR.string.settings_history), stringResource(UiR.string.settings_history_clear), stringResource(UiR.string.action_clear), Tokens.ErrorText, onAction = { vm.clearHistory() })
            CardDivider()
            // What the history holds, beside the button that empties it: the row says how much there is to clear.
            StorageLine(
                Tokens.InkSoft, stringResource(UiR.string.set_history_kept_title),
                stringResource(UiR.string.set_history_note),
                numberedString(UiR.string.set_history_kept, storage?.historyCount ?: 0),
            )
            CardDivider()
            CacheRows(vm, storage?.cache, storage?.sfxCount)
        }
    }
}

// ---- studio ----------------------------------------------------------------------------------

@Composable
private fun StudioPage(vm: SettingsViewModel, onBack: (() -> Unit)?, onManageFonts: () -> Unit) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    SettingsPageFrame(pageTitle(SettingsPage.STUDIO), onBack) {
        SectionLabel(stringResource(UiR.string.set_studio_background))
        TokenCard(Modifier.padding(horizontal = 16.dp)) {
            ToggleCardRow(
                stringResource(UiR.string.studio_only_charging), s.studioOnlyWhileCharging,
                secondary = stringResource(UiR.string.studio_only_charging_note),
            ) { vm.setStudioOnlyWhileCharging(it) }
            CardDivider()
            // The phone's own strain, and his switch over it: a run that keeps going through a severe thermal state is
            // how a phone gets throttled mid-series, but whether it stands aside is his to decide.
            ToggleCardRow(
                stringResource(UiR.string.set_auto_pause), s.studioAutoPause,
                secondary = stringResource(UiR.string.set_auto_pause_note),
            ) { vm.setStudioAutoPause(it) }
            CardDivider()
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(UiR.string.set_studio_waits), fontWeight = FontWeight.W700, fontSize = 13.sp, color = Tokens.Ink)
                // The two the switch above governs are listed only while it is on: with it off a run does not wait for
                // heat or a low battery, and a list that still said so would be describing another app.
                if (s.studioAutoPause) {
                    WaitRule(Icons.Outlined.Thermostat, stringResource(UiR.string.set_wait_hot))
                    WaitRule(Icons.Outlined.BatterySaver, stringResource(UiR.string.set_wait_battery))
                }
                WaitRule(Icons.Outlined.WifiOff, stringResource(UiR.string.set_wait_network))
                WaitRule(Icons.AutoMirrored.Outlined.MenuBook, stringResource(UiR.string.set_wait_reader))
            }
            CardDivider()
            // The pause he sets himself, beside the ones the phone forces: a batch is the long run, and a breather
            // between its pages is the cheapest way to keep it from heating the phone in the first place.
            Column(Modifier.fillMaxWidth().padding(14.dp)) {
                Text(stringResource(UiR.string.set_page_gap), style = MaterialTheme.typography.bodyLarge, color = Tokens.Ink)
                Spacer(Modifier.height(10.dp))
                // Off to three minutes, in seconds: a slider and a field, because a chip per value would be a wall.
                Text(
                    if (s.studioPageGapSeconds == 0) stringResource(UiR.string.set_page_gap_off)
                    else numberedString(UiR.string.set_page_gap_seconds, s.studioPageGapSeconds),
                    style = MaterialTheme.typography.bodyMedium, color = Tokens.InkSoft,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
                NumberRow(
                    value = s.studioPageGapSeconds,
                    range = STUDIO_PAGE_GAP_SECONDS,
                    onChange = { vm.setStudioPageGapSeconds(it) },
                )
                Text(
                    stringResource(UiR.string.set_page_gap_note),
                    style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft, modifier = Modifier.padding(top = 10.dp),
                )
            }
            CardDivider()
            // How often that pause comes: five pages and a second is one breather instead of five. The row keeps its
            // place while the pause is off, because it is the pause's own spacing rather than a second feature.
            Column(Modifier.fillMaxWidth().padding(14.dp)) {
                Text(stringResource(UiR.string.set_page_gap_every), style = MaterialTheme.typography.bodyLarge, color = Tokens.Ink)
                Spacer(Modifier.height(10.dp))
                // One page to five hundred: the same pair of controls, and the number he types is the one that counts.
                NumberRow(
                    value = s.studioPageGapPages,
                    range = STUDIO_PAGE_GAP_PAGES,
                    onChange = { vm.setStudioPageGapPages(it) },
                )
                Text(
                    stringResource(UiR.string.set_page_gap_every_note),
                    style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft, modifier = Modifier.padding(top = 10.dp),
                )
            }
            CardDivider()
            // The provider's own limit, which no pause between pages answers: a batch is 40 calls a minute and more, so
            // this is the one that keeps the requests under a ceiling the provider set. Off unless he asks for it.
            Column(Modifier.fillMaxWidth().padding(14.dp)) {
                ToggleCardRow(
                    label = stringResource(UiR.string.set_rate_limit_on),
                    secondary = stringResource(UiR.string.set_rate_limit_note),
                    checked = s.rateLimitPerMinuteOn,
                    onChange = { vm.setRateLimitPerMinuteOn(it) },
                )
                if (s.rateLimitPerMinuteOn) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        numberedString(UiR.string.set_rate_limit_value, s.rateLimitPerMinute),
                        style = MaterialTheme.typography.bodyMedium, color = Tokens.InkSoft,
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                    NumberRow(
                        value = s.rateLimitPerMinute,
                        range = RATE_LIMIT_PER_MINUTE,
                        onChange = { vm.setRateLimitPerMinute(it) },
                    )
                }
            }
        }

        SectionLabel(stringResource(UiR.string.set_export))
        val folderName by vm.exportFolderName.collectAsStateWithLifecycle()
        val folderRefused by vm.exportFolderRefused.collectAsStateWithLifecycle()
        var choosingFolder by rememberSaveable { mutableStateOf(false) }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree -> if (tree != null) vm.setExportFolder(tree) }
        TokenCard(Modifier.padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth().clickable { choosingFolder = true }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(UiR.string.set_export_folder), style = MaterialTheme.typography.bodyLarge, color = Tokens.Ink)
                    Text(stringResource(UiR.string.set_export_folder_note), style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft)
                }
                // Downloads is a path on the phone, the same in every language; a picked folder shows its own name.
                Text(
                    if (s.studioExportFolder == null) ExportFolders.DOWNLOADS_DIR else folderName.orEmpty(),
                    fontFamily = Jakarta, fontWeight = FontWeight.W600, fontSize = 13.sp, color = Tokens.AccentText,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 10.dp).widthIn(max = 180.dp),
                )
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Tokens.InkFaint, modifier = Modifier.size(20.dp))
            }
            if (folderRefused) Text(
                stringResource(UiR.string.studio_export_folder_refused), style = MaterialTheme.typography.bodySmall, color = Tokens.ErrorText,
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
            )
        }
        if (choosingFolder) {
            val downloads = stringResource(UiR.string.studio_export_downloads)
            val pick = stringResource(UiR.string.studio_export_choose_folder)
            ChoiceSheet(
                stringResource(UiR.string.studio_export_change_folder), listOf(false, true), s.studioExportFolder != null,
                render = { if (it) pick else downloads },
                onPick = { picked -> if (picked) runCatching { picker.launch(null) } else vm.setExportFolder(null) },
                onDismiss = { choosingFolder = false },
            )
        }

        SectionLabel(stringResource(UiR.string.set_save_format_title))
        TokenCard(Modifier.padding(horizontal = 16.dp)) {
            Column(Modifier.fillMaxWidth().padding(14.dp)) {
                SegmentedChoice(
                    SaveFormat.entries, s.studioSaveFormat,
                    label = {
                        stringResource(
                            when (it) {
                                SaveFormat.FOLDER -> UiR.string.set_save_format_folder
                                SaveFormat.CBZ -> UiR.string.set_save_format_cbz
                                SaveFormat.ZIP -> UiR.string.set_save_format_zip
                            },
                        )
                    },
                    onPick = { vm.setStudioSaveFormat(it) },
                )
                Text(
                    stringResource(UiR.string.set_save_format_note),
                    style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft, modifier = Modifier.padding(top = 10.dp),
                )
            }
        }

        SectionLabel(stringResource(UiR.string.set_studio_trash))
        var choosingCap by rememberSaveable { mutableStateOf(false) }
        val capBytes = s.trashCapMb.toLong() * 1024L * 1024L
        TokenCard(Modifier.padding(horizontal = 16.dp)) {
            // How long a deleted thing waits: the trash is the only thing that ever destroys it, so the number is his,
            // and the row steps through the range the app offers rather than letting a typo set it.
            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(UiR.string.set_trash_days), style = MaterialTheme.typography.bodyLarge, color = Tokens.Ink, modifier = Modifier.weight(1f))
                CapButton("-", s.trashDays > SettingsRepository.TRASH_DAYS.first) { vm.setStudioTrashDays(s.trashDays - 1) }
                Text(
                    numberedPlural(UiR.plurals.studio_trash_keep_days, s.trashDays, s.trashDays),
                    fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 14.sp, color = Tokens.Ink,
                    textAlign = TextAlign.Center, modifier = Modifier.widthIn(min = 68.dp),
                )
                CapButton("+", s.trashDays < SettingsRepository.TRASH_DAYS.last) { vm.setStudioTrashDays(s.trashDays + 1) }
            }
            Text(
                stringResource(UiR.string.set_trash_days_note), style = MaterialTheme.typography.bodyMedium, color = Tokens.InkSoft,
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 12.dp),
            )
            CardDivider()
            // A size is chosen rather than stepped through: a hundred taps to reach a gigabyte is not a control.
            ValueRow(stringResource(UiR.string.set_trash_cap), westernFileSize(context, capBytes), onClick = { choosingCap = true })
            Text(
                stringResource(UiR.string.set_trash_cap_note), style = MaterialTheme.typography.bodyMedium, color = Tokens.InkSoft,
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 12.dp),
            )
        }
        if (choosingCap) {
            val sizes = listOf(100, 250, 500, 1024, 2048, 5120)
            ChoiceSheet(
                stringResource(UiR.string.set_trash_cap), sizes, s.trashCapMb,
                render = { mb -> westernFileSize(context, mb.toLong() * 1024L * 1024L) },
                onPick = { vm.setStudioTrashCapMb(it) },
                onDismiss = { choosingCap = false },
            )
        }

        SectionLabel(stringResource(UiR.string.settings_fonts))
        TokenCard(Modifier.padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth().clickable(onClick = onManageFonts).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(UiR.string.set_my_fonts), style = MaterialTheme.typography.bodyLarge, color = Tokens.Ink)
                    Text(stringResource(UiR.string.set_my_fonts_note), style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft)
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Tokens.InkFaint, modifier = Modifier.size(20.dp))
            }
        }

        // The one way a run's lines leave the phone: the app's log needs a computer, and a Studio run is the thing
        // worth reading. It writes the lines the run already keeps and opens the share sheet; no permission is asked.
        SectionLabel(stringResource(UiR.string.set_studio_help))
        var logNote by remember { mutableStateOf(0) }
        val scope = rememberCoroutineScope()
        TokenCard(Modifier.padding(horizontal = 16.dp)) {
            LinkRow(stringResource(UiR.string.set_share_log), stringResource(UiR.string.set_share_log_note), external = false) {
                val lines = RunLog.snapshot()
                if (lines.isEmpty()) {
                    logNote = UiR.string.set_share_log_empty
                } else {
                    scope.launch {
                        val text = RunLogShare.text(
                            header = listOf(
                                "Panelglass " + vm.appVersion,
                                "Android " + android.os.Build.VERSION.RELEASE +
                                    " (SDK " + android.os.Build.VERSION.SDK_INT + ")",
                                android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL,
                                "written " + java.time.LocalDateTime.now(),
                            ),
                            lines = lines,
                        )
                        val file = runCatching { withContext(Dispatchers.IO) { RunLogShare.write(context, text) } }.getOrNull()
                        if (file == null) {
                            logNote = UiR.string.set_share_log_failed
                        } else {
                            logNote = 0
                            RunLogShare.share(context, file)
                        }
                    }
                }
            }
        }
        if (logNote != 0) Text(
            stringResource(logNote), style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 6.dp),
        )
    }
}

@Composable
private fun WaitRule(icon: ImageVector, text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(icon, contentDescription = null, tint = Tokens.InkSoft, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text(text, fontSize = 13.sp, lineHeight = 18.sp, color = Tokens.Ink)
    }
}

// ---- storage ---------------------------------------------------------------------------------

/**
 * Settings › Storage › Browsing data: what the reader's WebView keeps for the pages he reads, and the one row that
 * empties it.
 *
 * The wipe is not new work - [SettingsViewModel.clearBrowsingData] runs the same store the private window's close runs,
 * over the app's jar - so the row's job is to say what that covers, how much of the phone it takes, and what came of a
 * tap. The subtitle names the surfaces rather than saying "browsing data" twice, because the translated pages cache is
 * the row under this one and the two are not the same thing: one is what the sites left on the phone, the other is what
 * the app paid an engine to draw.
 *
 * [bytes] is the measurement [SettingsViewModel.loadStorage] took, already written as a size; null while the screen is
 * still measuring. [onAsk] opens the question the wipe waits for ([ClearBrowsingDialog]): this row is the only way in,
 * and it is not itself the wipe.
 */
@Composable
private fun BrowsingRow(vm: SettingsViewModel, bytes: String?, onAsk: () -> Unit) {
    val wipe by vm.browsingWipe.collectAsStateWithLifecycle()
    ActionRow(
        stringResource(UiR.string.set_browsing_title),
        when (wipe) {
            BrowsingWipe.RUNNING -> stringResource(UiR.string.set_browsing_clearing)
            BrowsingWipe.CLEARED -> stringResource(UiR.string.set_browsing_cleared)
            BrowsingWipe.PARTIAL -> stringResource(UiR.string.set_browsing_partial)
            BrowsingWipe.IDLE -> numberedString(UiR.string.set_browsing_note, bytes ?: "…")
        },
        // No action while it runs: a second tap would ask for a wipe that is already going.
        if (wipe == BrowsingWipe.RUNNING) null else stringResource(UiR.string.action_clear),
        Tokens.ErrorText,
        onAction = onAsk,
    )
}

@Composable
private fun StoragePage(
    vm: SettingsViewModel,
    sheets: SettingsSheets,
    onBack: (() -> Unit)?,
    onOpen: (SettingsPage) -> Unit,
    onOpenTrash: () -> Unit,
) {
    val storage by vm.storage.collectAsStateWithLifecycle()
    val studioList by vm.studioStorage.collectAsStateWithLifecycle()
    val trash by vm.trash.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(Unit) { vm.loadStorage() }
    fun size(b: Long) = westernFileSize(context, b)
    SettingsPageFrame(pageTitle(SettingsPage.STORAGE), onBack) {
        val st = storage
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Tokens.Ink).padding(18.dp)) {
            Text(stringResource(UiR.string.set_storage_uses), fontSize = 13.sp, color = Tokens.Card.copy(alpha = 0.75f))
            Text(st?.let { size(it.total) } ?: "…", fontFamily = Jakarta, fontWeight = FontWeight.W800, fontSize = 32.sp, color = Tokens.Card)
            if (st != null && st.total > 0) {
                Spacer(Modifier.height(12.dp))
                UsageBar(
                    listOf(
                        (st.models + st.packs).toFloat() / st.total to Tokens.Yellow,
                        st.studio.toFloat() / st.total to Tokens.Sky,
                        // The sites' own data, between the library and the app's cache: it is the one part of this bar
                        // that no screen used to show at all.
                        st.browsing.toFloat() / st.total to Tokens.Orange,
                        // The fonts he downloaded or added: bytes the screen showed nowhere before step 5.
                        st.fonts.toFloat() / st.total to Tokens.YellowDeep,
                        st.cache.toFloat() / st.total to Tokens.Card,
                    ),
                    Tokens.Card.copy(alpha = 0.18f), height = 12,
                )
            }
            st?.free?.let {
                Text(numberedString(UiR.string.set_storage_free, size(it)), fontSize = 12.sp, color = Tokens.Card.copy(alpha = 0.75f), modifier = Modifier.padding(top = 10.dp))
            }
        }

        SectionLabel(stringResource(UiR.string.set_storage_breakdown))
        TokenCard(Modifier.padding(horizontal = 16.dp)) {
            StorageLine(Tokens.YellowDeep, stringResource(UiR.string.set_storage_models),
                st?.let { numberedString(UiR.string.set_storage_packs, it.packCount, size(it.packs)) } ?: "…",
                st?.let { size(it.models + it.packs) }) { onOpen(SettingsPage.MODELS) }
            CardDivider()
            StorageLine(Tokens.SkyDeep, stringResource(UiR.string.settings_studio_storage),
                studioList?.let { numberedString(UiR.string.set_storage_manga, it.size) } ?: "…", st?.let { size(it.studio) })
            CardDivider()
            // The catalogue's downloaded families and his own fonts, with the leftovers of downloads that never
            // finished: all three places the bytes can sit, so the number is never short of what is really on the phone.
            StorageLine(
                Tokens.YellowDeep, stringResource(UiR.string.set_storage_fonts),
                st?.let { numberedString(UiR.string.set_storage_fonts_sub, it.fontCount, size(it.fonts)) } ?: "…",
                st?.let { size(it.fonts) },
            ) { sheets.fontStorage = true }
            CardDivider()
            // What is waiting to be thrown away, and the way to get it back: the only place a delete can be undone.
            StorageLine(
                Tokens.InkSoft, stringResource(UiR.string.studio_trash),
                numberedPlural(UiR.plurals.studio_trash_items, trash.size, trash.size),
                size(trash.sumOf { it.bytes }), onClick = onOpenTrash,
            )
            CardDivider()
            BrowsingRow(vm, st?.let { size(it.browsing) }, onAsk = { sheets.browsingConfirm = true })
            CardDivider()
            CacheRows(vm, st?.cache, st?.sfxCount)
        }

        StudioStorage(studioList, onDelete = { sheets.deleting = it })
        PageNote(stringResource(UiR.string.set_storage_delete_note))
    }

    if (sheets.fontStorage) FontStorageSheet(vm, onDismiss = { sheets.fontStorage = false })
}

/**
 * Settings › Storage › Fonts: every font byte the app keeps that is not the app itself - the families he downloaded,
 * his own fonts, and the leftovers of a download that never finished - each with its size and a delete. Deleting goes
 * through the layer that owns the bytes, never through this screen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FontStorageSheet(vm: SettingsViewModel, onDismiss: () -> Unit) {
    val rows by vm.fontStorage.collectAsStateWithLifecycle()
    // A delete that did not happen says so, with the family's name: the row going away is the only other evidence, and a
    // row that stays where it was reads as a tap that was not heard.
    val failed by vm.fontDeleteFailed.collectAsStateWithLifecycle()
    // Opened fresh, so a failure from the last visit is not read as this one's.
    LaunchedEffect(Unit) { vm.clearFontDeleteFailure() }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = Tokens.Card,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        FontStorageList(
            rows = rows, failed = failed,
            onDelete = { row -> vm.deleteFontRow(row) }, onDone = onDismiss,
        )
    }
}

/**
 * What the sheet draws, on its own: the rows, the one that could not be deleted, and the way out.
 *
 * Apart from the sheet for the same reason the restored-fonts list is: a Robolectric capture reads the activity's window
 * and a bottom sheet is a dialog's, so the picture that proves this screen reads in all eight themes is drawn from here.
 */
@Composable
internal fun FontStorageList(
    rows: List<FontStorageRow>,
    failed: String?,
    onDelete: (FontStorageRow) -> Unit,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp).padding(bottom = 20.dp),
    ) {
        Text(stringResource(UiR.string.set_storage_fonts_title), fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 18.sp, color = Tokens.Ink)
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(UiR.string.set_storage_fonts_note),
            fontFamily = Jakarta, fontSize = 13.sp, lineHeight = 18.sp, color = Tokens.InkSoft,
        )
        Spacer(Modifier.height(12.dp))
        TokenCard {
            rows.forEachIndexed { i, row ->
                if (i > 0) CardDivider()
                FontStorageLine(row, westernFileSize(context, row.bytes), onDelete = { onDelete(row) })
            }
        }
        failed?.let { name ->
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(UiR.string.set_storage_fonts_delete_failed, name),
                fontFamily = Jakarta, fontSize = 12.sp, lineHeight = 16.sp, color = Tokens.ErrorText,
            )
        }
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextAction(stringResource(UiR.string.backup_fonts_done), Tokens.AccentText, onDone)
        }
    }
}

/** One font on the Storage list: its name, what it takes, and the one action that applies to it. */
@Composable
private fun FontStorageLine(row: FontStorageRow, size: String, onDelete: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            Text(
                row.title, fontFamily = Jakarta, fontWeight = FontWeight.W600, fontSize = 15.sp, color = Tokens.Ink,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (row.kind == FontStorageKind.LEFTOVER) {
                Spacer(Modifier.height(2.dp))
                Text(
                    stringResource(UiR.string.set_storage_fonts_leftover),
                    fontFamily = Jakarta, fontSize = 12.sp, lineHeight = 16.sp, color = Tokens.InkSoft,
                )
            }
        }
        Text(size, fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 14.sp, color = Tokens.Ink)
        TextAction(stringResource(UiR.string.action_delete), Tokens.Error, onDelete)
    }
}

@Composable
private fun StorageLine(color: Color, title: String, subtitle: String, size: String?, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(10.dp).clip(RoundedCornerShape(5.dp)).background(color))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = Tokens.Ink)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft)
        }
        Text(size ?: "…", fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 14.sp, color = Tokens.Ink)
        if (onClick != null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Tokens.InkFaint, modifier = Modifier.padding(start = 4.dp).size(20.dp))
    }
}

// ---- appearance & language -------------------------------------------------------------------

@Composable
private fun AppearancePage(vm: SettingsViewModel, sheets: SettingsSheets, onBack: (() -> Unit)?) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val appLang = remember { AppLocale.current(context) }
    SettingsPageFrame(pageTitle(SettingsPage.APPEARANCE), onBack) {
        SectionLabel(stringResource(UiR.string.settings_theme))
        ThemeGrid(selectedTheme = s.appTheme, onSelect = { vm.setTheme(it) }, modifier = Modifier.padding(horizontal = 16.dp))

        SectionLabel(stringResource(UiR.string.set_private_tint))
        PrivateTintChoice(
            selected = s.privateWindowTint,
            onSelect = { vm.setPrivateWindowTint(it) },
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        PageNote(stringResource(UiR.string.set_private_tint_note))

        SectionLabel(stringResource(UiR.string.settings_app_language))
        TokenCard(Modifier.padding(horizontal = 16.dp)) {
            // The current language and the first few others; the rest are one tap away in the full list.
            val shown = listOf(appLang) + AppLocale.tags.filter { it != appLang }.take(3)
            shown.forEachIndexed { i, tag ->
                if (i > 0) CardDivider()
                Row(
                    Modifier.fillMaxWidth().selectable(selected = tag == appLang, role = Role.RadioButton) { setAppLanguage(context, tag, appLang) }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(nativeName(tag), style = MaterialTheme.typography.bodyLarge, color = Tokens.Ink)
                        languageName(tag).takeIf { it != nativeName(tag) }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft) }
                    }
                    CheckDisc(tag == appLang)
                }
            }
            CardDivider()
            Row(Modifier.fillMaxWidth().clickable { sheets.appLang = true }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(numberedString(UiR.string.set_all_languages, AppLocale.tags.size), fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 14.sp, color = Tokens.AccentText, modifier = Modifier.weight(1f))
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Tokens.InkFaint, modifier = Modifier.size(20.dp))
            }
        }
        PageNote(stringResource(UiR.string.set_app_language_note))
    }
}

// ---- backup & restore ------------------------------------------------------------------------

/**
 * Sites, glossaries and notes to a file and back. The files go through the system's save and open dialogs, so no
 * storage permission is needed; a restore is read and checked first, and applied only after the user confirms.
 */
@Composable
private fun BackupPage(vm: SettingsViewModel, onBack: (() -> Unit)?) {
    val state by vm.backup.collectAsStateWithLifecycle()
    val pending by vm.pendingFonts.collectAsStateWithLifecycle()
    var fontsOpen by remember { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) vm.saveBackup(uri)
    }
    // Some file providers call a .json file text or plain bytes.
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.openBackup(uri) }
    DisposableEffect(Unit) { onDispose { vm.dismissBackup() } }
    SettingsPageFrame(pageTitle(SettingsPage.BACKUP), onBack) {
        TokenCard(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
            LinkRow(stringResource(UiR.string.backup_create), stringResource(UiR.string.backup_create_note), external = false) {
                runCatching { save.launch(vm.backupFileName()) }
            }
            CardDivider()
            LinkRow(stringResource(UiR.string.backup_restore), stringResource(UiR.string.backup_restore_note), external = false) {
                runCatching { open.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }
            }
        }
        val message = when (val s = state) {
            BackupUi.Idle, is BackupUi.Confirm -> null
            BackupUi.Working -> stringResource(UiR.string.backup_working) to Tokens.InkSoft
            is BackupUi.Saved -> stringResource(UiR.string.backup_saved) + "\n" + backupCounts(s.summary) to Tokens.Ink
            is BackupUi.Restored -> {
                // The three folders' grants belong to the phone that made the file, so the restore names them instead of
                // writing a permission that does not exist here: he knows exactly which folder to pick again.
                val again = listOfNotNull(s.summary.mihonFolder, s.summary.saveFolder, s.summary.exportFolder)
                val folders = if (again.isEmpty()) "" else "\n" + stringResource(UiR.string.backup_pick_folders, again.joinToString(", "))
                // The font choices the restore had to clear, said out loud and pointed at the row below: a backup
                // carries no font files, so a pick naming one this phone does not have could not letter a page.
                val fonts = if (s.summary.fontsMissing == 0) "" else
                    "\n" + numberedString(UiR.string.backup_fonts_missing, s.summary.fontsMissing)
                // The settings a file may not set are named instead of being written: they are answers about where
                // this phone's pages go and what it may do with them, and a file from another phone - or one he was
                // sent - does not get to change them without a tap. Each one is answered back so he knows what stayed.
                val refused = if (s.summary.settingsRefused.isEmpty()) "" else
                    "\n" + stringResource(UiR.string.backup_settings_refused, s.summary.settingsRefused.joinToString(", "))
                val line = stringResource(UiR.string.backup_restored) + "\n" + backupCounts(s.summary) + folders + fonts + refused
                line to Tokens.Ink
            }
            BackupUi.Stopped -> stringResource(UiR.string.backup_stopped) to Tokens.InkSoft
            is BackupUi.Failed -> stringResource(
                when (s.problem) {
                    BackupFailure.WRITE -> UiR.string.backup_failed_write
                    BackupFailure.UNREADABLE -> UiR.string.backup_failed_read
                    BackupFailure.NEWER -> UiR.string.backup_failed_newer
                    BackupFailure.TOO_LARGE -> UiR.string.backup_failed_too_large
                    BackupFailure.RESTORE -> UiR.string.backup_failed_restore
                },
            ) to Tokens.Error
        }
        message?.let { (text, color) ->
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text, style = MaterialTheme.typography.bodyMedium, color = color, modifier = Modifier.weight(1f))
                // While a file is being written or read, the line that says so carries the way out of it: the same
                // Cancel the block-list row has, for the same reason - a spinner with nothing to do is a dead end.
                if (state == BackupUi.Working) TextAction(stringResource(UiR.string.action_cancel), Tokens.AccentText) { vm.cancelBackup() }
            }
        }
        // The fonts the file named that this phone does not have: a row while there is something to decide, and the
        // sheet behind it. It sits above the note so the decision is not buried under the explanation.
        if (pending.isNotEmpty()) {
            TokenCard(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
                LinkRow(
                    stringResource(UiR.string.backup_fonts_row, pending.size),
                    stringResource(UiR.string.backup_fonts_row_sub),
                    external = false,
                ) { fontsOpen = true }
            }
        }
        PageNote(stringResource(UiR.string.backup_note))
    }

    if (fontsOpen && pending.isNotEmpty()) RestoredFontsSheet(vm, onDismiss = { fontsOpen = false })

    (state as? BackupUi.Confirm)?.let { confirm ->
        // A file written by hand may have no date: the dialog leaves the date out rather than showing 1970.
        val day = remember(confirm.file.createdAt) {
            confirm.file.createdAt.takeIf { it > 0 }?.let {
                com.smnexstudio.panelglass.core.ui.westernDigits(
                    java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(it)),
                )
            }
        }
        val made = day?.let { numberedString(UiR.string.backup_made_on, it) + " " }.orEmpty()
        StickerDialog(onDismiss = { vm.dismissBackup() }) {
            Text(stringResource(UiR.string.backup_confirm_title), fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 17.sp, color = Tokens.Ink)
            Spacer(Modifier.height(8.dp))
            Text(
                made + stringResource(UiR.string.backup_confirm_body) + "\n\n" + backupCounts(confirm.summary),
                fontFamily = Jakarta, fontSize = 13.sp, lineHeight = 18.sp, color = Tokens.InkSoft,
            )
            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
                TextAction(stringResource(UiR.string.action_cancel), Tokens.InkSoft) { vm.dismissBackup() }
                Spacer(Modifier.width(4.dp))
                TextAction(stringResource(UiR.string.backup_confirm_action), Tokens.AccentText) { vm.confirmRestore() }
            }
        }
    }
}

/**
 * The fonts a backup named that this phone does not have: one row per pick, with the family, the lettering it was chosen
 * for and the size of the download. Downloading puts the pick back where it came from; ignoring leaves that kind of text
 * on Auto, which is what the restore already wrote, so the second answer is a decision and not a silent fallback. A font
 * he added on the other phone cannot be downloaded - the backup carries no files - so its row says so and offers that
 * second answer alone.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RestoredFontsSheet(vm: SettingsViewModel, onDismiss: () -> Unit) {
    val rows by vm.pendingFonts.collectAsStateWithLifecycle()
    val states by vm.fontDownloads.collectAsStateWithLifecycle()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = Tokens.Card,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        RestoredFontsList(
            rows, states,
            onDownload = { vm.downloadPendingFont(it) },
            onDownloadNow = { vm.downloadPendingFontNow(it) },
            onIgnore = { vm.ignorePendingFont(it) },
            onDone = onDismiss,
        )
    }
}

/**
 * What the sheet draws, on its own: the rows, their transfers and the way out.
 *
 * Apart from the sheet so a picture of it can be drawn without a dialog window, which a Robolectric capture cannot see;
 * the screen test draws this at 360 dp in both languages.
 */
@Composable
internal fun RestoredFontsList(
    rows: List<PendingFontRow>,
    states: Map<String, CatalogueFontState>,
    onDownload: (PendingFontRow) -> Unit,
    onDownloadNow: (PendingFontRow) -> Unit,
    onIgnore: (PendingFontRow) -> Unit,
    onDone: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp).padding(bottom = 20.dp),
    ) {
        Text(stringResource(UiR.string.backup_fonts_title), fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 18.sp, color = Tokens.Ink)
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(UiR.string.backup_fonts_note),
            fontFamily = Jakarta, fontSize = 13.sp, lineHeight = 18.sp, color = Tokens.InkSoft,
        )
        Spacer(Modifier.height(12.dp))
        TokenCard {
            rows.forEachIndexed { i, row ->
                if (i > 0) CardDivider()
                RestoredFontRow(
                    row, states[row.font.id],
                    onDownload = { onDownload(row) }, onDownloadNow = { onDownloadNow(row) }, onIgnore = { onIgnore(row) },
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextAction(stringResource(UiR.string.backup_fonts_done), Tokens.AccentText, onDone)
        }
    }
}

/** One pending pick: what it is, what it was chosen for, and the two answers. */
@Composable
private fun RestoredFontRow(
    row: PendingFontRow,
    state: CatalogueFontState?,
    onDownload: () -> Unit,
    onDownloadNow: () -> Unit,
    onIgnore: () -> Unit,
) {
    val context = LocalContext.current
    val role = row.font.slot.role
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            Text(
                row.name ?: stringResource(UiR.string.backup_fonts_local_name),
                fontFamily = Jakarta, fontWeight = FontWeight.W600, fontSize = 15.sp, color = Tokens.Ink,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                if (row.download == null) {
                    stringResource(UiR.string.backup_fonts_local_note)
                } else {
                    stringResource(
                        UiR.string.backup_fonts_row_note,
                        if (role == null) stringResource(UiR.string.backup_fonts_reader) else roleName(role),
                        westernFileSize(context, row.size),
                    )
                },
                fontFamily = Jakarta, fontSize = 12.sp, lineHeight = 16.sp, color = Tokens.InkSoft,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            when {
                row.download == null -> Unit
                state is CatalogueFontState.Downloading -> Text(
                    stringResource(UiR.string.backup_fonts_downloading),
                    fontFamily = Jakarta, fontWeight = FontWeight.W600, fontSize = 13.sp, color = Tokens.InkSoft,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                )
                state is CatalogueFontState.Failed -> TextAction(stringResource(UiR.string.backup_fonts_retry), Tokens.AccentText, onDownload)
                state is CatalogueFontState.WaitingForWifi -> {
                    Text(
                        stringResource(UiR.string.download_waiting_wifi),
                        fontFamily = Jakarta, fontWeight = FontWeight.W600, fontSize = 13.sp, color = Tokens.InkSoft,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    )
                    TextAction(stringResource(UiR.string.font_download_now), Tokens.AccentText, onDownloadNow)
                }
                else -> TextAction(stringResource(UiR.string.action_download), Tokens.AccentText, onDownload)
            }
            TextAction(stringResource(UiR.string.backup_fonts_ignore), Tokens.InkSoft, onIgnore)
        }
    }
}

/** "Sites: 4 · Glossary terms: 12 · Series: 3", with the translation notes when there are any. */
@Composable
private fun backupCounts(s: BackupSummary): String {
    val counts = numberedString(UiR.string.backup_counts, s.sites, s.terms, s.series)
    return if (s.translationNotes) counts + " · " + stringResource(UiR.string.settings_notes) else counts
}

// ---- about & updates -------------------------------------------------------------------------

/** Links the About page opens in the browser: this repository's pages (a fork's own, as updates do). */
internal object SettingsLinks {
    private val base = "https://github.com/" + ReleaseInfo.REPO
    val source: String get() = base
    fun release(version: String) = "$base/releases/tag/v$version"
    val issue: String get() = "$base/issues/new"
    /** Files on the default branch; relative links in the bundled documents resolve against it. */
    val blobBase: String get() = "$base/blob/main/"
    fun blob(path: String) = blobBase + path
}

/** Opens [url] in the browser; nothing happens when no app can. */
internal fun openUrl(context: android.content.Context, url: String) {
    try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: ActivityNotFoundException) { }
}

@Composable
private fun AboutPage(vm: SettingsViewModel, onBack: (() -> Unit)?, onOpen: (SettingsPage) -> Unit) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    fun open(url: String) = openUrl(context, url)
    SettingsPageFrame(pageTitle(SettingsPage.ABOUT), onBack) {
        TokenCard(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
            Column(Modifier.fillMaxWidth().padding(vertical = 22.dp, horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                // The app's own logo, as on the Sites screen and the navigation rail.
                Image(
                    painter = painterResource(UiR.drawable.ic_panelglass_logo),
                    contentDescription = stringResource(UiR.string.cd_logo),
                    modifier = Modifier.size(72.dp),
                )
                // The name is never translated.
                Text("Panelglass", fontFamily = headingFont(), fontWeight = FontWeight.W800, fontSize = 22.sp, color = Tokens.Ink, modifier = Modifier.padding(top = 12.dp))
                Text(numberedString(UiR.string.update_version, vm.appVersion), style = MaterialTheme.typography.bodyMedium, color = Tokens.InkSoft)
                Spacer(Modifier.height(14.dp))
                PrimaryPill(stringResource(UiR.string.update_check), onClick = { vm.checkForUpdates() })
            }
        }

        SectionLabel(stringResource(UiR.string.set_updates))
        TokenCard(Modifier.padding(horizontal = 16.dp)) {
            ToggleCardRow(stringResource(UiR.string.update_auto), s.autoUpdateCheck, secondary = stringResource(UiR.string.update_auto_note)) { vm.setAutoUpdateCheck(it) }
            CardDivider()
            LinkRow(numberedString(UiR.string.set_whats_new, vm.appVersion), stringResource(UiR.string.set_whats_new_note)) { open(SettingsLinks.release(vm.appVersion)) }
        }

        SectionLabel(stringResource(UiR.string.set_project))
        TokenCard(Modifier.padding(horizontal = 16.dp)) {
            LinkRow(stringResource(UiR.string.set_source), "github.com/" + ReleaseInfo.REPO) { open(SettingsLinks.source) }
            CardDivider()
            LinkRow(stringResource(UiR.string.set_report), stringResource(UiR.string.set_report_note)) { open(SettingsLinks.issue) }
            CardDivider()
            LinkRow(stringResource(UiR.string.set_licences), stringResource(UiR.string.set_licences_note), external = false) { onOpen(SettingsPage.LICENCES) }
            CardDivider()
            LinkRow(stringResource(UiR.string.set_privacy), stringResource(UiR.string.set_privacy_note), external = false) { onOpen(SettingsPage.PRIVACY) }
        }
    }
}

/** A row that opens a page: in the browser when [external], else inside Settings (a chevron). */
@Composable
private fun LinkRow(title: String, subtitle: String, external: Boolean = true, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = Tokens.Ink)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft)
        }
        Icon(
            if (external) Icons.AutoMirrored.Outlined.OpenInNew else Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
            tint = Tokens.InkFaint, modifier = Modifier.size(if (external) 18.dp else 20.dp),
        )
    }
}

/**
 * One end of the cache-cap stepper: a bordered circle the same weight as the switches on this page, so the two marks
 * beside the number read as the control they are. Faded and inert at the ends of the range rather than gone.
 */
@Composable
private fun CapButton(mark: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(36.dp).clip(CircleShape).border(1.dp, Tokens.Border, CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            mark, fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 17.sp,
            color = if (enabled) Tokens.Ink else Tokens.InkFaint,
        )
    }
}

/**
 * The translated-pages cache, in one place for the two pages that show it: what it takes, the cap he set, and the way to
 * clear it. One composable because both pages read the same stored cap and the same measurement - a second copy would
 * drift the first time either changed.
 */
@Composable
internal fun CacheRows(vm: SettingsViewModel, cacheBytes: Long?, sfxCount: Int?) {
    val context = LocalContext.current
    val s by vm.settings.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxWidth()) {
        ActionRow(
            stringResource(UiR.string.set_cache_title),
            numberedString(UiR.string.set_cache_note, cacheBytes?.let { westernFileSize(context, it) } ?: "…"),
            stringResource(UiR.string.action_clear), Tokens.ErrorText, onAction = { vm.clearPageCache() },
        )
        CardDivider()
        // A count, not a button: the sound-effect cache is cleared by its own limits alone, and the row says how much it
        // is holding.
        StorageLine(
            Tokens.Orange, stringResource(UiR.string.set_sfx_cache_title),
            stringResource(UiR.string.set_sfx_cache_note),
            numberedString(UiR.string.set_sfx_cache_count, sfxCount ?: 0),
        )
        CardDivider()
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(UiR.string.set_cache_cap), style = MaterialTheme.typography.bodyLarge, color = Tokens.Ink, modifier = Modifier.weight(1f))
            CapButton("-", s.pageCacheMb > SettingsRepository.PAGE_CACHE_MB.first) {
                vm.setPageCacheMb(s.pageCacheMb - SettingsRepository.PAGE_CACHE_MB_STEP)
            }
            Text(
                numberedString(UiR.string.set_cache_cap_value, s.pageCacheMb.toString()),
                fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 14.sp, color = Tokens.Ink,
                textAlign = TextAlign.Center, modifier = Modifier.widthIn(min = 68.dp),
            )
            CapButton("+", s.pageCacheMb < SettingsRepository.PAGE_CACHE_MB.last) {
                vm.setPageCacheMb(s.pageCacheMb + SettingsRepository.PAGE_CACHE_MB_STEP)
            }
        }
        Text(
            stringResource(UiR.string.set_cache_cap_note), style = MaterialTheme.typography.bodyMedium, color = Tokens.InkSoft,
            modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 12.dp),
        )
    }
}
