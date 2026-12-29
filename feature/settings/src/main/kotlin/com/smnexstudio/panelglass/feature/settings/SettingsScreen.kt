package com.smnexstudio.panelglass.feature.settings

import com.smnexstudio.panelglass.core.ui.numberedString
import com.smnexstudio.panelglass.core.ui.numberedPlural
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.runtime.saveable.rememberSaveable
import com.smnexstudio.panelglass.core.ui.WidthClass
import com.smnexstudio.panelglass.core.ui.widthClass
import com.smnexstudio.panelglass.core.model.ModelChoice
import com.smnexstudio.panelglass.core.model.FontRole
import com.smnexstudio.panelglass.core.ui.fonts.FontChoices
import com.smnexstudio.panelglass.core.ui.fonts.FontBrowserSheet
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import com.smnexstudio.panelglass.core.ui.AppLocale
import com.smnexstudio.panelglass.core.ui.languageName
import java.util.Locale
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.smnexstudio.panelglass.core.ui.R as UiR
import com.smnexstudio.panelglass.core.ui.uiName
import com.smnexstudio.panelglass.core.ui.message
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smnexstudio.panelglass.core.data.download.SystemDownloads
import com.smnexstudio.panelglass.core.data.repo.MangaStorage
import com.smnexstudio.panelglass.core.ui.DeleteRefusedDialog
import com.smnexstudio.panelglass.core.engine.mt.GoogleTranslateEngine
import com.smnexstudio.panelglass.core.engine.mt.LanguagePackStore
import com.smnexstudio.panelglass.core.engine.mt.PackState
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.EngineTarget
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.ModelState
import com.smnexstudio.panelglass.core.model.Settings
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.smnexstudio.panelglass.core.ui.ActionRow
import com.smnexstudio.panelglass.core.ui.ApiKeyDialog
import com.smnexstudio.panelglass.core.ui.CardDivider
import com.smnexstudio.panelglass.core.ui.ChoiceSheet
import com.smnexstudio.panelglass.core.ui.headingFont
import com.smnexstudio.panelglass.core.ui.PrimaryPill
import com.smnexstudio.panelglass.core.ui.SectionLabel
import com.smnexstudio.panelglass.core.ui.StickerDialog
import com.smnexstudio.panelglass.core.ui.TextAction
import com.smnexstudio.panelglass.core.ui.TokenCard
import com.smnexstudio.panelglass.core.ui.ThemeChoiceGrid
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.westernFileSize

import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.ui.LocalAppTheme
import com.smnexstudio.panelglass.core.ui.themeBackground
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow


/** Every sheet and dialog Settings opens, shared by the hub and its pages so each one is drawn once. */
internal class SettingsSheets {
    var keyFor by mutableStateOf<EngineId?>(null)
    var src by mutableStateOf(false)
    var tgt by mutableStateOf(false)
    var appLang by mutableStateOf(false)
    var packs by mutableStateOf(false)
    var font by mutableStateOf(false)
    /** The tokens window: what every model has cost over a period. */
    var tokenUsage by mutableStateOf(false)
    var pageTarget by mutableStateOf(false)
    var deleting by mutableStateOf<MangaStorage?>(null)

    /** Settings › Storage › Browsing data › Clear: the question the wipe waits for. */
    var browsingConfirm by mutableStateOf(false)

    /** Settings › Storage › Fonts: the list of every font byte the app keeps. */
    var fontStorage by mutableStateOf(false)

    /** Custom AI's own key sheet: one of his entries, or the one that adds another. */
    var customKeyFor by mutableStateOf<CustomKeyTarget?>(null)

    /** Custom AI's order: the list he arranges, with the entry in use marked. */
    var customOrder by mutableStateOf(false)
}

/**
 * Opens the key sheet a provider needs: Custom AI's own entry sheet - the key, address and model of one of his entries -
 * for Custom AI, and the engine's single key sheet for every other provider.
 */
internal fun SettingsSheets.openKey(engine: EngineId, s: Settings) {
    // Custom AI's row is the batch's engine, so its key sheet opens the entry a batch translates with - the same entry
    // the list marks.
    if (engine == EngineId.CUSTOM) customKeyFor = CustomKeyTarget(s.batchCustomKeyInUse()?.id) else keyFor = engine
}

/**
 * Settings: a hub (search, then one row per page) and the page it opens. On a phone the page replaces the hub and
 * Back returns to it; on a wide window the page sits beside the hub.
 *
 * @param openKeyFor an `EngineId` name whose key dialog opens on arrival (the reader hands off here); the Engine page
 *   opens with it.
 * @param onManageFonts the Studio's My fonts screen, where the user adds their own (the font picker's Add).
 * @param onOpenTrash the Studio's trash, where a deleted series, chapter or page waits to be restored.
 */
@Composable
fun SettingsScreen(
    openKeyFor: String? = null,
    onManageFonts: () -> Unit = {},
    onOpenTrash: () -> Unit = {},
    vm: SettingsViewModel = hiltViewModel(),
) {
    val needsKey by vm.needsKey.collectAsStateWithLifecycle()
    val sheets = remember { SettingsSheets() }
    var page by rememberSaveable { mutableStateOf(if (openKeyFor != null) SettingsPage.ENGINE else SettingsPage.HUB) }
    val wide = widthClass() == WidthClass.EXPANDED

    // Picking a keyed engine without a key routes here: open the dialog, and the selection completes on save.
    LaunchedEffect(needsKey) { needsKey?.let { sheets.openKey(it, vm.settings.value) } }
    LaunchedEffect(openKeyFor) {
        openKeyFor?.let { name -> runCatching { EngineId.valueOf(name) }.getOrNull()?.let { page = SettingsPage.ENGINE; vm.selectEngine(EngineTarget.BROWSING, it) } }
    }
    LaunchedEffect(Unit) { vm.loadStorage() }
    BackHandler(enabled = page != SettingsPage.HUB && (!wide || page.parent != SettingsPage.HUB)) { page = page.parent }
    // A search in progress: Back clears it first, and stays in Settings (registered last, so it is asked first).
    var query by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    BackHandler(enabled = query.isNotEmpty() && (wide || page == SettingsPage.HUB)) { query = ""; focus.clearFocus() }

    Box(Modifier.fillMaxSize().themeBackground(LocalAppTheme.current)) {
        if (wide) {
            val shown = if (page == SettingsPage.HUB) SettingsPage.ENGINE else page
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.width(380.dp).fillMaxHeight()) { SettingsHub(vm, selected = shown.top, query = query, onQuery = { query = it }, onOpen = { page = it }) }
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    // Beside the hub only a page opened from another page (About's documents) has a Back arrow.
                    val back = if (shown.parent != SettingsPage.HUB) ({ page = shown.parent }) else null
                    SettingsPageContent(shown, vm, sheets, onBack = back, onOpen = { page = it }, onManageFonts = onManageFonts, onOpenTrash = onOpenTrash)
                }
            }
        } else if (page == SettingsPage.HUB) {
            SettingsHub(vm, selected = null, query = query, onQuery = { query = it }, onOpen = { page = it })
        } else {
            SettingsPageContent(page, vm, sheets, onBack = { page = page.parent }, onOpen = { page = it }, onManageFonts = onManageFonts, onOpenTrash = onOpenTrash)
        }
    }
    SettingsSheetsHost(vm, sheets, onManageFonts)
}

/** The sheets and dialogs [SettingsSheets] asks for. */
@Composable
private fun SettingsSheetsHost(vm: SettingsViewModel, sheets: SettingsSheets, onManageFonts: () -> Unit) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val keys by vm.keys.collectAsStateWithLifecycle()
    val packs by vm.packState.collectAsStateWithLifecycle()
    val pageTarget by vm.pageTarget.collectAsStateWithLifecycle()
    val favourites by vm.fontFavourites.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val appLang = remember { AppLocale.current(context) }

    if (sheets.tokenUsage) TokenUsageSheet(vm, onDismiss = { sheets.tokenUsage = false })
    if (sheets.font) FontBrowserSheet(
        s.readerFontId, s.defaultTargetLang, FontRole.DIALOGUE,
        FontChoices(
            favourites = favourites, userFontsKey = null, onFavourite = vm::toggleFontFavourite,
            onManage = { sheets.font = false; onManageFonts() },
        ),
        onFont = vm::setReaderFont, onDismiss = { sheets.font = false },
    )
    sheets.deleting?.let { m ->
        DeleteMangaDialog(m, s.trashDays, onDismiss = { sheets.deleting = null }) { vm.deleteStudioManga(m.manga); sheets.deleting = null }
    }
    if (sheets.browsingConfirm) {
        ClearBrowsingDialog(onDismiss = { sheets.browsingConfirm = false }) {
            vm.clearBrowsingData()
            sheets.browsingConfirm = false
        }
    }
    // A delete the trash refused: the series is still here, and this is the only thing that says so.
    vm.deleteRefused.collectAsStateWithLifecycle().value?.let { refused ->
        DeleteRefusedDialog(refused.dirs.size, refused.unreadable, onDismiss = vm::dismissDeleteRefused)
    }
    if (sheets.packs) PacksSheet(
        packs, onDownload = { vm.downloadPack(it) }, onDelete = { vm.deletePack(it) }, onCancel = vm::cancelPack,
        onDismiss = { sheets.packs = false },
    )
    if (sheets.src) ChoiceSheet(stringResource(UiR.string.lang_source), Lang.sourceChoices, s.defaultSourceLang, { it.uiName() }, onPick = { vm.setSrc(it) }, onDismiss = { sheets.src = false })
    if (sheets.tgt) ChoiceSheet(stringResource(UiR.string.lang_target), Lang.targetChoices, s.defaultTargetLang, { it.uiName() }, onPick = { vm.setTgt(it) }, onDismiss = { sheets.tgt = false })
    if (sheets.pageTarget) ChoiceSheet(
        stringResource(UiR.string.set_page_translate_into), LanguagePackStore.ALL_TAGS, pageTarget, { packName(it) },
        onPick = { vm.setPageTarget(it) }, onDismiss = { sheets.pageTarget = false },
    )
    // Each language in its own name (as the system's picker does), the UI language's name for it underneath.
    if (sheets.appLang) ChoiceSheet(
        stringResource(UiR.string.app_language), AppLocale.tags, appLang, { nativeName(it) },
        onPick = { tag -> setAppLanguage(context, tag, appLang) },
        onDismiss = { sheets.appLang = false },
        subtitle = { tag -> languageName(tag).takeIf { it != nativeName(tag) } },
    )
    sheets.keyFor?.let { engine ->
        // Only Gemini has a model listing; every other engine's sheet gets none, never a list loaded for Gemini.
        val listed by vm.modelChoices.collectAsStateWithLifecycle()
        val choices = if (engine == EngineId.GEMINI) listed else ModelChoices()
        ApiKeyDialog(
            engine = engine,
            hasKey = engine in keys,
            currentModel = s.modelFor(engine),
            onSave = { key, model, baseUrl, _ -> vm.saveEngineConfig(engine, key, model, baseUrl) },
            onRemove = if (engine in keys) ({ vm.removeKey(engine) }) else null,
            onDismiss = { sheets.keyFor = null; vm.clearNeedsKey() },
            modelChoices = choices.models,
            modelsLoading = choices.loading,
            modelsError = choices.error,
            onLoadModels = if (engine == EngineId.GEMINI) ({ typed, _ -> vm.loadModels(engine, typed) }) else null,
            currentBaseUrl = s.customBaseUrl,
        )
    }
    // Custom AI's own sheet: one of his entries (key, address, model), or a new one. Nothing here touches the single
    // address an older version stored; the entry is the thing that holds a key.
    sheets.customKeyFor?.let { target ->
        val keyed by vm.customKeysWithKey.collectAsStateWithLifecycle()
        val loaded by vm.customModels.collectAsStateWithLifecycle()
        val entry = target.entryId?.let { id -> s.customKeys.firstOrNull { it.id == id } }
        // The list it last answered with, from the cache; the button asks the server again. A new entry has no address
        // to ask yet, so its field stays free text until it is saved.
        // A sheet that has not been saved yet keeps its list and its test under one slot of their own: it has no id
        // until it is saved, and both actions are offered before that - the list is what the model is picked from.
        val slot = entry?.id ?: DRAFT_ENTRY
        val list = loaded[slot]
        val tested = vm.customTest.collectAsStateWithLifecycle().value[slot]
        // The sheet and the request read the same catalogue, so the switch cannot promise an off the call will not send.
        val thinkingControl by produceState(
            com.smnexstudio.panelglass.core.model.ThinkingControl.UNVERIFIED,
            entry?.id, entry?.model, entry?.thinkingMode, entry?.thinkingRefused,
        ) { value = vm.thinkingControlFor(entry) }
        val cached = entry?.id?.let { s.customModels[it] }.orEmpty()
        val shapeUnknown by vm.modelShapeUnknown.collectAsStateWithLifecycle()
        // The shape the sheet shows: what the entry settled on, or the family table's answer for its model. The lock
        // pins this one, so locking can never store a shape the sheet is not showing.
        val shape = com.smnexstudio.panelglass.core.model.TranslationContract.named(
            entry?.contract ?: com.smnexstudio.panelglass.core.model.TranslationContract
                .known(entry?.model.orEmpty())?.name,
        )
        ApiKeyDialog(
            engine = EngineId.CUSTOM,
            hasKey = entry != null && entry.id in keyed,
            currentModel = entry?.model.orEmpty(),
            onSave = { key, model, baseUrl, think -> vm.saveCustomEntry(entry?.id, key, model, baseUrl, think) },
            onRemove = if (entry != null && entry.id in keyed) ({ vm.removeCustomEntryKey(entry.id) }) else null,
            // His key can be copied out of the sheet without ever being shown: the saved one, or what he has typed.
            onCopyKey = entry?.id?.let { id -> suspend { vm.savedCustomKey(id) } },
            onDismiss = { sheets.customKeyFor = null; vm.clearNeedsKey() },
            currentBaseUrl = entry?.baseUrl.orEmpty(),
            allowThinking = entry?.allowThinking == true,
            // A model that was sent every mechanism and thought anyway is drawn the same way as one that refused the
            // field: the switch would do nothing, and the sheet says so with the reason.
            contract = shape,
            onContract = { picked -> entry?.id?.let { id -> vm.setCustomContract(id, picked.name) } },
            // The lock on that shape: his answer that the app must stop choosing for him. Locking pins the shape the
            // sheet is showing, so what he sees is exactly what every later page is asked in.
            contractLocked = entry?.contractLocked == true,
            onLockContract = { locked ->
                entry?.id?.let { id -> vm.setCustomContractLocked(id, locked, shape.name) }
            },
            // The header this entry's key travels in: what its server's answer taught, shown here so he can see it, and
            // his to change. A new entry has no server yet, so the row states Bearer and offers no choice.
            auth = entry?.auth ?: com.smnexstudio.panelglass.core.model.CustomAuth.BEARER,
            onAuth = { picked -> entry?.id?.let { id -> vm.setCustomAuth(id, picked) } },
            // The lock on the header: his answer that the app must stop probing for one. Locking pins the header the
            // sheet is showing, so what he sees is what every later request sends the key in.
            authLocked = entry?.authLocked == true,
            onLockAuth = { locked ->
                entry?.let { e -> vm.setCustomAuthLocked(e.id, locked, e.auth) }
            },
            thinkingEvidence = entry?.thinkingEvidence,
            thinkingControl = thinkingControl,
            modelChoices = list?.models ?: cached.map { ModelChoice(it, it) },
            modelsLoading = list?.loading == true,
            modelsError = list?.error,
            onLoadModels = { typed, typedAddress -> vm.loadCustomModels(entry?.id, typed, typedAddress) },
            entryKey = entry?.id,
            // A cached list opens on what the server last said; the button is how it is asked again.
            autoLoadModels = false,
            testing = tested?.running == true,
            testResult = tested?.line { context.getString(UiR.string.key_test_ok, it) },
            testFailed = tested?.error != null,
            testDetail = tested?.detail,
            onTest = { typed, model, typedAddress -> vm.testCustomEntry(entry?.id, typed, model, typedAddress) },
            // What this entry's server addresses its models with, once it has told us, and whether the last save
            // could not find out.
            routePrefix = entry?.baseUrl?.let { s.customRoutePrefixes[it] },
            shapeUnknown = shapeUnknown,
        )
    }
    if (sheets.customOrder) CustomOrderSheet(vm, s, onDismiss = { sheets.customOrder = false })
}

/** Switches the app's language; the activity recreates itself in it. */
internal fun setAppLanguage(context: Context, tag: String, current: String) {
    if (tag != current) context.findActivity()?.let { AppLocale.set(it, tag) }
}

internal fun nativeName(tag: String) = languageName(tag, Locale.forLanguageTag(tag))

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
internal fun blockListAge(updatedAt: Long): String {
    if (updatedAt <= 0) return stringResource(UiR.string.blocklist_none)
    val h = ((System.currentTimeMillis() - updatedAt) / 3_600_000).toInt()
    return if (h < 1) stringResource(UiR.string.blocklist_now) else numberedPlural(UiR.plurals.blocklist_hours, h, h)
}

@Composable
internal fun mb(bytes: Long): String = numberedString(UiR.string.size_mb, Math.round(bytes / 1048576.0).toInt())

/** Joins a subtitle with an optional note, " · " between them. */
private fun withNote(text: String, note: String?) = if (note == null) text else "$text · $note"

/**
 * The download layer's status notes and failure reasons ([SystemDownloads], the model stores) are English
 * constants; this shows them in the UI's language. Anything unrecognised (an HTTP code) is shown as it is.
 */
@Composable
internal fun downloadText(text: String): String = when (text) {
    SystemDownloads.CHECKING -> stringResource(UiR.string.download_checking)
    SystemDownloads.CORRUPT -> stringResource(UiR.string.download_corrupt)
    "waiting for network" -> stringResource(UiR.string.download_waiting_network)
    "connection lost, retrying" -> stringResource(UiR.string.download_retrying)
    "waiting for Wi-Fi" -> stringResource(UiR.string.download_waiting_wifi)
    "paused" -> stringResource(UiR.string.download_paused)
    "Not enough storage" -> stringResource(UiR.string.download_no_space)
    "Storage unavailable" -> stringResource(UiR.string.download_no_storage)
    "Server refused the download" -> stringResource(UiR.string.download_refused)
    "Connection failed; tap Retry" -> stringResource(UiR.string.download_connection_failed)
    "Download incomplete; tap Retry" -> stringResource(UiR.string.download_incomplete)
    "Download failed" -> stringResource(UiR.string.download_failed)
    // The download layer's own exceptions: its messages reach a model row the same way its status notes do.
    "Only HTTPS downloads are allowed" -> stringResource(UiR.string.download_https_only)
    "Download was cancelled" -> stringResource(UiR.string.download_cancelled)
    "Could not move the file into place" -> stringResource(UiR.string.download_move_failed)
    "Incomplete file" -> stringResource(UiR.string.download_incomplete)
    "No download" -> stringResource(UiR.string.download_failed)
    else -> text
}

// ---- model rows ------------------------------------------------------------------------------

/** Download / cancel / delete row for a downloadable model, with a progress bar while fetching. */
@Composable
internal fun ModelRow(
    title: String, name: String, sizeMb: Int, state: ModelState,
    readyNote: String? = null, missingNote: String? = null,
    onDownload: () -> Unit, onCancel: () -> Unit, onDelete: () -> Unit,
) {
    val subtitle = when (state) {
        ModelState.Missing -> withNote(stringResource(UiR.string.model_missing, name, numberedString(UiR.string.size_mb, sizeMb)), missingNote)
        is ModelState.Downloading -> stringResource(
            UiR.string.model_downloading, name,
            state.note?.let { downloadText(it) } ?: stringResource(UiR.string.download_downloading), mb(state.bytes), mb(state.total),
        )
        is ModelState.Ready -> withNote(stringResource(UiR.string.model_ready, name, mb(state.sizeBytes)), readyNote)
        is ModelState.Failed -> stringResource(UiR.string.model_failed, name, downloadText(state.reason))
    }
    val (action, color, handler) = when (state) {
        ModelState.Missing -> Triple(stringResource(UiR.string.action_download), Tokens.AccentText, onDownload)
        is ModelState.Failed -> Triple(stringResource(UiR.string.action_retry), Tokens.AccentText, onDownload)
        is ModelState.Downloading -> Triple(stringResource(UiR.string.action_cancel), Tokens.InkSoft, onCancel)
        is ModelState.Ready -> Triple(stringResource(UiR.string.action_delete), Tokens.Error, onDelete)
    }
    ActionRow(title, subtitle, action, color, onAction = handler, below = if (state is ModelState.Downloading) ({
        val fraction = if (state.total > 0) (state.bytes.toFloat() / state.total).coerceIn(0f, 1f) else 0f
        LinearProgressIndicator(progress = { fraction }, color = Tokens.Yellow, trackColor = Tokens.Border, modifier = Modifier.fillMaxWidth().padding(top = 10.dp, end = 8.dp))
    }) else null)
}

/** Google Translate (ML Kit) language packs: how many are on the phone; [onManage] opens the per-language list. */
@Composable
internal fun PacksRow(p: PackState, onManage: () -> Unit) {
    val all = LanguagePackStore.listed(p.downloaded)
    val current = p.current
    // A pack ML Kit is holding for Wi-Fi says so: "downloading" over a wait with no end in sight was the one thing this
    // row got wrong, and it is the difference between a screen that is working and one that is stuck.
    val subtitle = when {
        // A pack held for Wi-Fi is a wait, not a failure, and it is checked first: ML Kit says nothing while it waits,
        // so a request that went quiet on a metered connection read "Download failed" while it was still coming.
        p.waitingForWifi -> stringResource(UiR.string.download_waiting_wifi)
        p.stalled && p.pending.isNotEmpty() -> stringResource(UiR.string.download_failed)
        current != null -> stringResource(UiR.string.packs_downloading_one, packName(current))
        else -> numberedString(UiR.string.packs_count, all.count { p.has(it) }, all.size)
    }
    ActionRow(stringResource(UiR.string.packs_title), subtitle, stringResource(UiR.string.packs_manage), Tokens.AccentText, onAction = onManage,
        below = if (p.current != null) ({
            LinearProgressIndicator(color = Tokens.Yellow, trackColor = Tokens.Border, modifier = Modifier.fillMaxWidth().padding(top = 10.dp, end = 8.dp))
        }) else null)
}

/**
 * One row per language: English is built in; Japanese, Korean and Chinese download by themselves; every other
 * language is downloaded here when the user wants it, and any pack can be deleted to free its ~30 MB.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PacksSheet(
    p: PackState, onDownload: (String) -> Unit, onDelete: (String) -> Unit, onCancel: (String) -> Unit, onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Tokens.Card) {
        LazyColumn(Modifier.padding(horizontal = 16.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Text(stringResource(UiR.string.packs_title), style = MaterialTheme.typography.titleLarge, color = Tokens.Ink, modifier = Modifier.padding(start = 4.dp))
                Text(stringResource(UiR.string.packs_note), style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft, modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 8.dp))
            }
            items(LanguagePackStore.listed(p.downloaded)) { tag ->
                val busy = tag == p.current || tag in p.pending
                val status = when {
                    tag == LanguagePackStore.BUILT_IN -> stringResource(UiR.string.pack_built_in)
                    p.has(tag) -> stringResource(UiR.string.pack_ready)
                    // Waiting for Wi-Fi first, for the same reason as the row above: a held pack is not a failed one.
                    busy && p.waitingForWifi -> stringResource(UiR.string.download_waiting_wifi)
                    busy && p.stalled -> stringResource(UiR.string.download_failed)
                    busy -> stringResource(UiR.string.pack_downloading)
                    p.failed == tag -> stringResource(UiR.string.pack_failed)
                    tag in LanguagePackStore.AUTOMATIC -> stringResource(UiR.string.pack_auto)
                    else -> stringResource(UiR.string.pack_missing)
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(packName(tag), style = MaterialTheme.typography.bodyLarge, color = Tokens.Ink)
                        Text(status, style = MaterialTheme.typography.bodySmall, color = if (p.failed == tag && !busy) Tokens.Error else Tokens.InkSoft)
                    }
                    when {
                        tag == LanguagePackStore.BUILT_IN -> Unit
                        // A download that has stopped moving offers the ask again instead of a spinner for ever; cancel
                        // is real either way, and removes ML Kit's own queued request from the system's download list.
                        busy && p.stalled -> TextAction(stringResource(UiR.string.action_retry), Tokens.AccentText) { onDownload(tag) }
                        busy -> TextAction(stringResource(UiR.string.action_cancel), Tokens.InkSoft) { onCancel(tag) }
                        p.has(tag) -> TextAction(stringResource(UiR.string.action_delete), Tokens.ErrorText) { onDelete(tag) }
                        p.failed == tag -> TextAction(stringResource(UiR.string.action_retry), Tokens.AccentText) { onDownload(tag) }
                        else -> TextAction(stringResource(UiR.string.action_download), Tokens.AccentText) { onDownload(tag) }
                    }
                }
            }
        }
    }
}

// ---- try box ---------------------------------------------------------------------------------

@Composable
internal fun TryBox(
    t: TryState, onInput: (String) -> Unit, onRun: () -> Unit, onAddKey: (EngineId) -> Unit, onUseOnDevice: () -> Unit,
    onDownloadPacks: (List<String>) -> Unit, onCancel: () -> Unit = {},
) {
    Column(Modifier.fillMaxWidth().padding(14.dp)) {
        OutlinedTextField(
            value = t.input, onValueChange = onInput, minLines = 2, maxLines = 5,
            label = { Text(stringResource(UiR.string.try_source_text)) }, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Tokens.Ink, unfocusedBorderColor = Tokens.Border, focusedTextColor = Tokens.Ink, unfocusedTextColor = Tokens.Ink,
                cursorColor = Tokens.Ink, focusedLabelColor = Tokens.InkSoft, unfocusedLabelColor = Tokens.MutedText,
            ),
        )
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            PrimaryPill(stringResource(UiR.string.try_translate), onClick = onRun, enabled = !t.running && t.input.isNotBlank())
            if (t.running) {
                Spacer(Modifier.width(12.dp)); CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Tokens.Ink)
                // A try that hangs (a slow model, a stuck connection) can always be stopped, then run again.
                Spacer(Modifier.width(8.dp)); TextAction(stringResource(UiR.string.action_cancel), Tokens.AccentText, onCancel)
            }
        }
        t.output?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, style = MaterialTheme.typography.bodyLarge, color = Tokens.Ink, modifier = Modifier.fillMaxWidth().background(Tokens.Bg, RoundedCornerShape(14.dp)).padding(12.dp))
            t.via?.let { via -> Text(stringResource(UiR.string.try_via, via), style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft, modifier = Modifier.padding(top = 4.dp)) }
        }
        t.failure?.let { f ->
            Spacer(Modifier.height(8.dp))
            val (msg, action) = failureText(f)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(msg, style = MaterialTheme.typography.bodySmall, color = Tokens.ErrorText, modifier = Modifier.weight(1f))
                when (action) {
                    Action.ADD_KEY -> TextAction(stringResource(UiR.string.action_add_key), Tokens.AccentText) { onAddKey(f.engine) }
                    Action.USE_ON_DEVICE -> TextAction(stringResource(UiR.string.action_use_on_device), Tokens.AccentText, onUseOnDevice)
                    Action.DOWNLOAD_PACK -> (f as? EngineFailure.PackMissing)?.let { m ->
                        TextAction(stringResource(UiR.string.action_download), Tokens.AccentText) { onDownloadPacks(m.tags) }
                    }
                    Action.NONE -> Unit
                }
            }
        }
    }
}

private enum class Action { ADD_KEY, USE_ON_DEVICE, DOWNLOAD_PACK, NONE }

/** A Google Translate pack's language, named in the UI's language. */
internal fun packName(tag: String): String =
    Lang.entries.firstOrNull { GoogleTranslateEngine.tag(it) == tag }?.uiName()
        ?: LanguagePackStore.displayName(tag).takeIf { it != tag }
        ?: languageName(tag)

@Composable
private fun failureText(f: EngineFailure): Pair<String, Action> {
    val context = androidx.compose.ui.platform.LocalContext.current
    // One wording for every screen: core:ui's EngineFailure.message (specific about busy / too slow / model not offered).
    val text = f.message(context, { tags -> tags.joinToString(", ") { packName(it) } })
    val action = when (f) {
        is EngineFailure.MissingKey -> Action.ADD_KEY
        is EngineFailure.PackMissing -> Action.DOWNLOAD_PACK
        is EngineFailure.ModelMissing, is EngineFailure.RateLimited -> Action.NONE
        // A model the key cannot use is fixed by picking another one, not by leaving Gemini.
        is EngineFailure.Unavailable -> if (f.isModelNotFound) Action.NONE else Action.USE_ON_DEVICE
        else -> Action.USE_ON_DEVICE
    }
    return text to action
}

@Composable
internal fun ThemeGrid(
    selectedTheme: AppTheme,
    onSelect: (AppTheme) -> Unit,
    modifier: Modifier = Modifier,
) = ThemeChoiceGrid(selectedTheme = selectedTheme, onSelect = onSelect, modifier = modifier)

@Composable
internal fun StudioStorage(list: List<MangaStorage>?, onDelete: (MangaStorage) -> Unit) {
    val context = LocalContext.current
    SectionLabel(stringResource(UiR.string.settings_studio_storage))
    TokenCard(Modifier.padding(horizontal = 16.dp)) {
        when {
            list == null -> Unit
            list.isEmpty() -> Text(
                stringResource(UiR.string.settings_studio_empty), style = MaterialTheme.typography.bodyMedium, color = Tokens.InkSoft,
                modifier = Modifier.padding(16.dp),
            )
            else -> {
                Text(
                    stringResource(UiR.string.settings_studio_total, westernFileSize(context, list.sumOf { it.bytes })),
                    style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
                )
                list.forEachIndexed { i, m ->
                    if (i > 0) CardDivider()
                    ActionRow(
                        m.manga.title,
                        numberedPlural(UiR.plurals.studio_chapters, m.chapters, m.chapters) + " · " +
                            westernFileSize(context, m.bytes),
                        stringResource(UiR.string.action_delete), Tokens.ErrorText, onAction = { onDelete(m) },
                    )
                }
            }
        }
    }
}

/** Says exactly what a delete removes, and what it keeps, before anything is deleted. */
@Composable
internal fun DeleteMangaDialog(m: MangaStorage, trashDays: Int, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val context = LocalContext.current
    StickerDialog(onDismiss) {
        Text(numberedString(UiR.string.settings_studio_delete_title, m.manga.title), fontFamily = headingFont(), fontWeight = FontWeight.W800, fontSize = 20.sp, color = Tokens.Ink)
        Spacer(Modifier.height(10.dp))
        Text(
            numberedString(
                UiR.string.settings_studio_delete_message,
                numberedPlural(UiR.plurals.studio_chapters, m.chapters, m.chapters),
                numberedPlural(UiR.plurals.studio_pages, m.pages, m.pages),
                westernFileSize(context, m.bytes),
                // The retention is a setting now, so the sentence cannot carry a number of its own.
                numberedPlural(UiR.plurals.studio_trash_keep_days, trashDays, trashDays),
            ),
            style = MaterialTheme.typography.bodyMedium, color = Tokens.InkSoft,
        )
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            TextAction(stringResource(UiR.string.action_cancel), Tokens.InkSoft, onDismiss)
            Spacer(Modifier.width(8.dp))
            PrimaryPill(stringResource(UiR.string.action_delete).uppercase(), letterSpaced = true, onClick = onConfirm)
        }
    }
}

/**
 * Settings › Storage › Browsing data asks before it wipes.
 *
 * The wipe clears the app's cookie jar, so every site the reader is signed in to inside the app is signed out, and
 * nothing brings the session back. A row with a Clear on it is not enough for that: the row opens this, and the button
 * here is the only tap that spends it. The sentence says what goes and what it costs, in the same words the row uses,
 * so the question cannot be answered from a word the user has not seen before.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ClearBrowsingDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    StickerDialog(onDismiss) {
        Text(stringResource(UiR.string.set_browsing_confirm_title), fontFamily = headingFont(), fontWeight = FontWeight.W800, fontSize = 20.sp, color = Tokens.Ink)
        Spacer(Modifier.height(10.dp))
        Text(
            stringResource(UiR.string.set_browsing_confirm_message),
            style = MaterialTheme.typography.bodyMedium, color = Tokens.InkSoft,
        )
        Spacer(Modifier.height(16.dp))
        // Wrapping, not a Row: the clear is destructive and has to stay readable beside Cancel, which in Arabic at
        // 320 dp with a large font left it measured into nothing.
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            TextAction(stringResource(UiR.string.action_cancel), Tokens.InkSoft, onDismiss)
            PrimaryPill(stringResource(UiR.string.action_clear).uppercase(), letterSpaced = true, onClick = onConfirm)
        }
    }
}
