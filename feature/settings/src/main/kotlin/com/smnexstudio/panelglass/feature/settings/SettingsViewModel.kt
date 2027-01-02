package com.smnexstudio.panelglass.feature.settings

import androidx.lifecycle.ViewModel
import com.smnexstudio.panelglass.core.model.ModelChoice
import com.smnexstudio.panelglass.core.model.TranslationNotes
import com.smnexstudio.panelglass.core.data.backup.AppBackup
import com.smnexstudio.panelglass.core.data.backup.BackupStopped
import com.smnexstudio.panelglass.core.data.backup.BackupException
import com.smnexstudio.panelglass.core.data.backup.BackupFile
import com.smnexstudio.panelglass.core.data.backup.BackupProblem
import com.smnexstudio.panelglass.core.data.backup.BackupSummary
import com.smnexstudio.panelglass.core.data.backup.RestoredFont
import com.smnexstudio.panelglass.core.data.block.BlockListOutcome
import com.smnexstudio.panelglass.core.data.block.BlockListUpdater
import com.smnexstudio.panelglass.core.data.browser.BrowsingData
import com.smnexstudio.panelglass.core.data.work.StopSignal
import com.smnexstudio.panelglass.core.data.db.GlossarySummary
import com.smnexstudio.panelglass.core.data.repo.GlossaryRepository
import com.smnexstudio.panelglass.core.data.cache.PatchCache
import androidx.lifecycle.viewModelScope
import com.smnexstudio.panelglass.core.data.prefs.NavigationAllowList
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.CatalogueFontRepository
import com.smnexstudio.panelglass.core.data.repo.HistoryRepository
import com.smnexstudio.panelglass.core.data.repo.UserFontRepository
import com.smnexstudio.panelglass.core.data.repo.MangaStorage
import com.smnexstudio.panelglass.core.data.repo.SfxCacheRepository
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.data.repo.StudioDeleteRefused
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.engine.EngineRegistry
import com.smnexstudio.panelglass.core.engine.EngineResolution
import com.smnexstudio.panelglass.core.engine.llm.GeminiEngine
import com.smnexstudio.panelglass.core.render.StudioFonts
import com.smnexstudio.panelglass.core.ui.headerLabel
import com.smnexstudio.panelglass.core.ui.message
import com.smnexstudio.panelglass.core.ui.bidiIsolated
import com.smnexstudio.panelglass.core.ui.reasonFor
import com.smnexstudio.panelglass.core.ui.R as UiR
import com.smnexstudio.panelglass.core.model.ModelState
import com.smnexstudio.panelglass.core.model.SfxMode
import com.smnexstudio.panelglass.core.data.update.AppUpdates
import android.content.Context
import com.smnexstudio.panelglass.core.engine.local.DeviceMemory
import com.smnexstudio.panelglass.core.engine.local.LocalModel
import com.smnexstudio.panelglass.core.engine.local.ModelStores
import dagger.hilt.android.qualifiers.ApplicationContext
import com.smnexstudio.panelglass.core.engine.mt.LanguagePackStore
import com.smnexstudio.panelglass.core.ocr.MangaOcrStore
import com.smnexstudio.panelglass.core.ocr.LamaStore
import com.smnexstudio.panelglass.core.engine.mt.PackState
import com.smnexstudio.panelglass.core.model.CatalogueFontDownload
import com.smnexstudio.panelglass.core.model.CatalogueFontState
import com.smnexstudio.panelglass.core.model.EngineException
import com.smnexstudio.panelglass.core.model.FontId
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.ServerReply
import com.smnexstudio.panelglass.core.model.EngineTarget
import com.smnexstudio.panelglass.core.model.NetworkKind
import com.smnexstudio.panelglass.core.engine.llm.CustomOpenAiEngine
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.CustomAuth
import com.smnexstudio.panelglass.core.model.CustomEndpoint
import com.smnexstudio.panelglass.core.model.RoutePrefix
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.QwenBackend
import com.smnexstudio.panelglass.core.model.RegionItem
import com.smnexstudio.panelglass.core.model.SaveFormat
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.Settings
import com.smnexstudio.panelglass.core.model.TranslateRequest
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import android.net.Uri
import android.content.Intent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.smnexstudio.panelglass.core.data.export.ExportFolders
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import com.smnexstudio.panelglass.core.ui.uiName
import javax.inject.Inject

/** "Hello, how are you?" in [this] language: the Try box's starting text for that source language. */
val Lang.trySample: String
    get() = when (this) {
        Lang.JA -> "こんにちは、お元気ですか？"
        Lang.KO -> "안녕하세요, 어떻게 지내세요?"
        Lang.ZH -> "你好，你好吗？"
        Lang.ZH_TW -> "你好，你好嗎？"
        Lang.EN -> "Hello, how are you?"
        Lang.ES -> "Hola, ¿cómo estás?"
        Lang.FR -> "Bonjour, comment allez-vous ?"
        Lang.DE -> "Hallo, wie geht es dir?"
        Lang.IT -> "Ciao, come stai?"
        Lang.PT -> "Olá, como vai você?"
        Lang.RU -> "Привет, как дела?"
        Lang.ID -> "Halo, apa kabar?"
        Lang.VI -> "Xin chào, bạn khỏe không?"
        Lang.TH -> "สวัสดี คุณสบายดีไหม"
        Lang.AR -> "مرحبًا، كيف حالك؟"
        Lang.HI -> "नमस्ते, आप कैसे हैं?"
    }

/** State of the "Try a translation" box. */
data class TryState(
    val input: String = Lang.JA.trySample,
    val running: Boolean = false,
    val output: String? = null,
    val via: String? = null,
    val failure: EngineFailure? = null,
)

/**
 * Where Panelglass's space goes (Settings › Storage, Models). Read from the phone, except [packs] (an estimate); the
 * summary itself is null until the Studio, the cache and the browsing data are first measured.
 */
data class StorageSummary(
    /** Downloaded models: the on-device translators, manga-ocr and LaMa. */
    val models: Long = 0,
    /** ML Kit language packs: ML Kit keeps their files, so this is ~30 MB per pack, not a measurement. */
    val packs: Long = 0,
    val packCount: Int = 0,
    val studio: Long = 0,
    val cache: Long = 0,
    /**
     * What the reader's WebView keeps for the pages he read: cookies, site storage, the HTTP cache and saved form
     * entries. It used to be left out of every number on this screen, which made the total read low by however much
     * browsing had put there.
     */
    val browsing: Long = 0,
    /** Visits the history keeps: a count, not bytes - the history is rows, and it holds its own limits. */
    val historyCount: Int = 0,
    /** Sound-effect translations the cache keeps: rows too, with the same limits of their own. */
    val sfxCount: Int = 0,
    /**
     * The fonts he downloaded from the catalogue and the fonts he added himself, with the leftovers of downloads that
     * never finished. The bundled families are the app, not his storage, so they are not counted here.
     */
    val fonts: Long = 0,
    /** How many font families those bytes are, leftovers excluded: they belong to no family he can use. */
    val fontCount: Int = 0,
    /** Free space on the phone's storage; null when it cannot be read. */
    val free: Long? = null,
) {
    val total: Long get() = models + packs + studio + cache + browsing + fonts

    companion object {
        /** What one ML Kit language pack takes, roughly (the ML Kit documentation's figure). */
        const val PACK_BYTES = 30L * 1024 * 1024
    }
}

/**
 * One font pick a restore could not use, as the Backup page's list shows it.
 *
 * [name] is the family's name on this phone, or null for a font he added on the other phone, which this install has no
 * record of. [download] is the catalogue's pinned transfer, and null for that font: it cannot be fetched here, so the row
 * offers the one answer left.
 */
data class PendingFontRow(
    val font: RestoredFont,
    val name: String?,
    val size: Long,
    val download: CatalogueFontDownload?,
)

/** What one row of the Storage page's font list is: a family he downloaded, a font he added, or a download that never finished. */
enum class FontStorageKind { FAMILY, MINE, LEFTOVER }

/** One row of that list: what it is called, the bytes it takes, and what deleting it has to go through. */
data class FontStorageRow(val id: String, val title: String, val bytes: Long, val kind: FontStorageKind)

/** Settings › Backup & restore: what the page shows under its two rows. */
sealed interface BackupUi {
    data object Idle : BackupUi
    data object Working : BackupUi
    /** A file was read and checked; nothing is applied until the user confirms. */
    data class Confirm(val file: BackupFile, val summary: BackupSummary) : BackupUi
    data class Saved(val summary: BackupSummary) : BackupUi
    data class Restored(val summary: BackupSummary) : BackupUi
    data class Failed(val problem: BackupFailure) : BackupUi

    /**
     * He stopped it. Told apart from [Failed] for the same reason the block lists are: nothing broke, and a backup
     * stopped halfway is deleted rather than left looking finished.
     */
    data object Stopped : BackupUi
}

/**
 * Why a backup or a restore did not happen: the file could not be written ([WRITE]), is not a backup or is damaged
 * ([UNREADABLE]), is from a newer version ([NEWER]), or was fine but could not be saved into the app ([RESTORE]).
 */
enum class BackupFailure { WRITE, UNREADABLE, NEWER, RESTORE, TOO_LARGE }

/**
 * Settings > Reader > Block lists > Update. [STOPPED] is the user's own tap, so it is told apart from [FAILED]: the
 * sentence after a stop says the lists he had are still in use, which is a different thing from a fetch that broke.
 */
enum class BlockListUpdate { IDLE, RUNNING, DONE, FAILED, STOPPED }

/**
 * Settings › Storage › Browsing data. [PARTIAL] is the phone keeping a surface the wipe asked it to clear - the cookie
 * jar while a page is loading is the usual one - and it is told apart from [CLEARED] so the row cannot claim a wipe it
 * did not get.
 */
enum class BrowsingWipe { IDLE, RUNNING, CLEARED, PARTIAL }

/** A cloud Try that has not answered in this long is stopped as "took too long". */
internal const val TRY_TIMEOUT_MS = 45_000L

/**
 * The slot a sheet that has not been saved yet uses for its model list and its test call.
 *
 * A new entry has no id until it is saved, and its server can still be asked before that: the list is what he picks the
 * model from, so waiting for a save would ask him to type a model id to get the list of model ids.
 */
internal const val DRAFT_ENTRY = "draft"

/** The model dropdown's content for the key sheet: the key's own model list, fetched on demand. */
/** One of his entries' test call, as its sheet shows it. */
data class CustomTestState(
    val running: Boolean = false,
    val ms: Long? = null,
    val error: String? = null,
    /** What the server itself answered, under [error]: the status and the sentence it sent, never our paraphrase. */
    val detail: String? = null,
) {
    /** "Works in 1.2 s", in the sheet's own words, or the failure's sentence. */
    fun line(ok: (String) -> String): String? = when {
        running -> null
        error != null -> error
        // The time is a Latin run inside a sentence that may read right to left: isolated, or Arabic shows "s 1.2".
        ms != null -> ok(bidiIsolated(String.format(java.util.Locale.US, "%.1f s", ms / 1000.0)))
        else -> null
    }
}

data class ModelChoices(
    val loading: Boolean = false,
    val models: List<ModelChoice> = emptyList(),
    val error: String? = null,
)

/** How long a save waits for the route to teach its shape before it keeps the id exactly as typed. */
private const val PREFIX_FETCH_MS = 4_000L

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val repo: SettingsRepository,
    private val history: HistoryRepository,
    private val registry: EngineRegistry,
    private val gemini: GeminiEngine,
    private val custom: CustomOpenAiEngine,
    @ApplicationContext private val context: Context,
    private val modelStores: ModelStores,
    private val packStore: LanguagePackStore,
    private val mangaOcrStore: MangaOcrStore,
    private val lamaStore: LamaStore,
    private val studio: StudioRepository,
    private val sfx: SfxCacheRepository,
    private val updates: AppUpdates,
    private val patchCache: PatchCache,
    private val glossary: GlossaryRepository,
    private val blockLists: BlockListUpdater,
    private val backups: AppBackup,
    /** The catalogue's files: one repository, so a family downloaded here is the same download the picker shows. */
    private val fonts: CatalogueFontRepository,
    /** The fonts he added himself, which the Storage page counts beside the catalogue's. */
    private val userFonts: UserFontRepository,
    private val browsing: BrowsingData,
    /** The hosts the reader may move to by itself: the row on the Reader page is the way to take them all back. */
    private val allowedHosts: NavigationAllowList,
    /** Reads the two folders' own names for the backup's hint; the grants themselves never travel. */
    private val folders: com.smnexstudio.panelglass.core.data.source.SourceFolders,
    /** What the tokens window reads: the usage rows every paid call writes, and the models he hid. */
    private val tokenUsage: com.smnexstudio.panelglass.core.data.repo.TokenUsageRepository,
) : ViewModel() {
    /** The tokens window: the chosen period, the models that ran in it, and the period's total. */
    private val _tokenRange = MutableStateFlow(com.smnexstudio.panelglass.core.data.repo.TokenRange.ALL)
    /** Bumped after a hide or a show, so the window reads the store again instead of showing what it had. */
    private val _tokenRefresh = MutableStateFlow(0)
    val tokenUsageView: StateFlow<com.smnexstudio.panelglass.core.data.repo.TokenUsageView?> =
        combine(_tokenRange, _tokenRefresh) { range, _ -> range }
            .flatMapLatest { range -> flow { emit(tokenUsage.view(range)) } }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun setTokenRange(range: com.smnexstudio.panelglass.core.data.repo.TokenRange) { _tokenRange.value = range }

    /** Hides a model from the list; the period's total keeps what it spent. */
    fun hideTokenModel(model: String) = viewModelScope.launch {
        tokenUsage.hide(model)
        _tokenRefresh.value++
    }

    fun showTokenModel(model: String) = viewModelScope.launch {
        tokenUsage.unhide(model)
        _tokenRefresh.value++
    }
    val settings: StateFlow<Settings> = repo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, Settings())

    /**
     * The stored engine the reader translates with, and the one a batch does, each null until the store has answered.
     *
     * [settings] starts on [Settings]'s own defaults, and both choices default to GOOGLE. A screen that drew a selection
     * from it before the store answered marked GOOGLE as his pick and swapped to the engine he had really chosen a frame
     * later - the GOOGLE flash he saw on the 0.10.4 device test. A default is not a choice, so the screens ask these
     * instead: one value that is null until there is a real one. There is no separate "has been read" flag to fall out of
     * step with the value, which is what a second flow over the same cold store would have been.
     */
    val browsingEngine: StateFlow<EngineId?> = repo.settings.map { it.readerEngineId }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val batchEngine: StateFlow<EngineId?> = repo.settings.map { it.batchEngineId }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val keys: StateFlow<Set<EngineId>> = registry.observeKeys().stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())
    /** On-device models this phone can hold (Gemma 4 E2B needs 8 GB of RAM); the rest are never shown. */
    val localModels: List<LocalModel> = LocalModel.entries.filter { DeviceMemory.meets(context, it.minRamGb) }
    val modelStates: Map<LocalModel, StateFlow<ModelState>> = localModels.associateWith { modelStores[it].state }
    /** Engines of on-device models this phone cannot hold; [engines] leaves them out, so no screen offers one. */
    val hiddenEngines: Set<EngineId> = LocalModel.entries.filter { it !in localModels }.map { it.engineId }.toSet()
    val mangaOcrState: StateFlow<ModelState> = mangaOcrStore.state
    /** LaMa, the Studio's cleanup model; offered only on phones with the memory for it. */
    val lamaState: StateFlow<ModelState> = lamaStore.state
    val lamaFits: Boolean get() = lamaStore.fitsThisPhone
    val packState: StateFlow<PackState> = packStore.state
    val engines: List<EngineId> get() = EngineId.entries.filter { it.offered && it !in hiddenEngines }

    private val _tryState = MutableStateFlow(TryState())
    val tryState: StateFlow<TryState> = _tryState

    /** Set when the user picked a keyed engine that has no key yet; the screen opens the key sheet for it. */
    private val _needsKey = MutableStateFlow<EngineId?>(null)
    val needsKey: StateFlow<EngineId?> = _needsKey

    /** Which of the two choices that pick was for, so saving the key completes the choice he was making. */
    private var needsKeyTarget = EngineTarget.BROWSING

    /**
     * Which choice the Try box tests: the one he picked last on this page, browsing until he picks anything. So the
     * batch engine can be checked too, instead of a test that always answered about the reader's engine.
     */
    var tryTarget: EngineTarget = EngineTarget.BROWSING
        private set

    private var tryJob: Job? = null

    init {
        modelStores.all.forEach { it.refresh() }; packStore.refresh()
        // The Try box speaks the source language: its sample follows Settings' source language (on open and on every
        // change). Text the user typed is theirs and stays; only an empty box or another language's sample is replaced.
        // A restored font that arrives after the restore takes its pick back without being asked again; the transfers
        // are what says it arrived, and the first pass covers a file that landed before this screen was opened.
        viewModelScope.launch { fonts.state.collect { settleRestoredFonts() } }
        viewModelScope.launch { settleRestoredFonts() }
        viewModelScope.launch {
            repo.settings.map { it.defaultSourceLang }.distinctUntilChanged().collect { src ->
                _tryState.update { t ->
                    val untouched = t.input.isBlank() || Lang.entries.any { it.trySample == t.input }
                    if (untouched && t.input != src.trySample) t.copy(input = src.trySample, output = null, via = null, failure = null) else t
                }
            }
        }
    }

    // ---- browsing / storage ------------------------------------------------------------------
    fun setAdBlock(v: Boolean) = viewModelScope.launch { repo.setAdBlockDefault(v) }
    fun setHideAdBoxes(v: Boolean) = viewModelScope.launch { repo.setHideAdBoxesDefault(v) }
    /** Takes effect at Qwen's next call: a model already loaded on the other backend is reloaded then. */
    fun setQwenBackend(v: QwenBackend) = viewModelScope.launch { repo.setQwenBackend(v) }
    /** Threads an on-device model may use; null is Automatic. Read at the next load, like the backend. */
    fun setLocalCpuThreads(v: Int?) = viewModelScope.launch { repo.setLocalCpuThreads(v) }
    fun setStudioOnlyWhileCharging(v: Boolean) = viewModelScope.launch { repo.setStudioOnlyWhileCharging(v) }
    /** How long a batch waits between two pages; read at the next page, so a change lands without a restart. */
    fun setStudioPageGapSeconds(v: Int) = viewModelScope.launch { repo.setStudioPageGapSeconds(v) }
    /** How many pages a batch works between two of those waits; read at the next chapter, so a change lands without a restart. */
    fun setStudioPageGapPages(v: Int) = viewModelScope.launch { repo.setStudioPageGapPages(v) }
    /** Whether a run stands aside while the phone is too hot or the battery is low; read at the next page. */
    fun setStudioAutoPause(v: Boolean) = viewModelScope.launch { repo.setStudioAutoPause(v) }
    /** Models and language packs over Wi-Fi only; the app keeps the download code in step (`PanelglassApp`). */
    fun setDownloadWifiOnly(v: Boolean) = viewModelScope.launch { repo.setDownloadWifiOnly(v) }

    /**
     * The Studio's default export folder as the row shows it: the picked folder's own name, or null for
     * `Download/Panelglass`. A folder whose name cannot be read (permission gone) shows the last part of its path.
     */
    val exportFolderName: StateFlow<String?> = settings.map { it.studioExportFolder }.distinctUntilChanged()
        .map { uri -> uri?.let { withContext(Dispatchers.IO) { ExportFolders.name(context, it) } } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Set when the folder just picked could not be kept (the provider refused a lasting permission). */
    val exportFolderRefused = MutableStateFlow(false)

    // ---- backup & restore --------------------------------------------------------------------

    private val _backup = MutableStateFlow<BackupUi>(BackupUi.Idle)
    val backup: StateFlow<BackupUi> = _backup

    /** The stop the page's Cancel asks, for the save, the read or the restore under way; null when nothing is running. */
    private var backupStop: StopSignal? = null

    /**
     * Which save, read or restore the page's state belongs to.
     *
     * The two rows on the page stay tappable while a file is being written or read, so a second one could start before
     * the first finished: the older one then wrote its result over the newer one's, and its own `finally` cleared the
     * newer one's stop, which left the Cancel on the running work doing nothing. Only the newest operation answers.
     */
    private var backupRun = 0

    /** Writes [state] for operation [run], unless a newer save, read or restore has taken the page over since. */
    private fun show(run: Int, state: BackupUi) {
        if (run == backupRun) _backup.value = state
    }

    /**
     * A fresh stop per operation, swappable in tests the way [SettingsRepository.now] is: a test can hand in a signal it
     * has already asked and read the answer without racing the work.
     */
    internal var newStop: () -> StopSignal = { StopSignal() }

    /** The name the save dialog offers: the day's date in it. */
    fun backupFileName(): String = AppBackup.fileName(java.time.LocalDate.now())

    /**
     * Writes a backup to [target], a document the user created in the save dialog. The dialog creates the file
     * before anything is written, so a backup that fails deletes it again: no empty file is left behind.
     */
    fun saveBackup(target: Uri) {
        val stop = newStop()
        backupStop = stop
        val run = ++backupRun
        viewModelScope.launch {
            show(run, BackupUi.Working)
            val result = try {
                // The three folders travel as names: their grants are this phone's, so the file keeps what they were
                // called and restore asks for them again rather than writing a permission that does not exist.
                val now = repo.current()
                val file = backups.create(
                    appVersion,
                    mihonFolder = now.mihonTreeUri?.let { runCatching { folders.name(it) }.getOrNull() },
                    saveFolder = now.studioSaveTreeUri?.let { runCatching { folders.name(it) }.getOrNull() },
                    exportFolder = now.studioExportFolder?.let { runCatching { folders.name(it) }.getOrNull() },
                )
                // Asked once the file is built and before the target is opened: a stop here writes nothing at all,
                // where one landing between two chunks leaves a partial file that has to be deleted again.
                if (stop.asked()) {
                    discard(target)
                    BackupUi.Stopped
                } else {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(target, "wt")?.use { backups.write(file, it, stop) }
                            ?: throw java.io.IOException("no stream")
                    }
                    BackupUi.Saved(backups.summary(file))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: BackupStopped) {
                // The document the save dialog created is left with a piece of a file in it: deleted, as a failed
                // write deletes it, so nothing half-written is ever left looking like a backup.
                discard(target)
                BackupUi.Stopped
            } catch (e: BackupException) {
                // The library is bigger than a file this version can read back: nothing was written, and "could not be
                // saved" would blame the phone for a limit of the app.
                discard(target)
                BackupUi.Failed(if (e.problem == BackupProblem.TOO_LARGE) BackupFailure.TOO_LARGE else BackupFailure.WRITE)
            } catch (_: Exception) {
                discard(target)
                BackupUi.Failed(BackupFailure.WRITE)
            } finally {
                if (backupStop === stop) backupStop = null
            }
            show(run, result)
        }
    }

    /** Deletes the document a stopped or failed save was writing to. */
    private suspend fun discard(target: Uri) {
        withContext(Dispatchers.IO) {
            runCatching { android.provider.DocumentsContract.deleteDocument(context.contentResolver, target) }
        }
    }

    /** Reads and checks [source]; the restore waits for [confirmRestore]. */
    fun openBackup(source: Uri) {
        val stop = newStop()
        backupStop = stop
        val run = ++backupRun
        viewModelScope.launch {
            show(run, BackupUi.Working)
            val result = try {
                val file = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(source)?.use { backups.read(it) }
                        ?: throw BackupException(BackupProblem.UNREADABLE)
                }
                // Asked before the confirm sheet opens: a stop that lands while the file is being read leaves
                // nothing applied, so the sheet would ask him to approve a restore he has already called off.
                if (stop.asked()) BackupUi.Stopped else BackupUi.Confirm(file, backups.summary(file))
            } catch (e: CancellationException) {
                throw e
            } catch (e: BackupException) {
                BackupUi.Failed(if (e.problem == BackupProblem.NEWER) BackupFailure.NEWER else BackupFailure.UNREADABLE)
            } catch (_: Exception) {
                BackupUi.Failed(BackupFailure.UNREADABLE)
            } finally {
                if (backupStop === stop) backupStop = null
            }
            show(run, result)
        }
    }

    /**
     * Applies the backup [openBackup] read. A failure here is the phone's (its storage), never the file's.
     *
     * The stop is the page's Cancel, and it now reaches this work: asked before the transaction opens (nothing is
     * written at all) and again between the steps inside it, where the restore rolls back as a whole. Before, the
     * signal had already been cleared by the read that produced [BackupUi.Confirm], so the Cancel on a running restore
     * was a button that did nothing.
     */
    fun confirmRestore() = viewModelScope.launch {
        val pending = _backup.value as? BackupUi.Confirm ?: return@launch
        val stop = newStop()
        backupStop = stop
        val run = ++backupRun
        try {
            if (stop.asked()) {
                show(run, BackupUi.Stopped)
                return@launch
            }
            show(run, BackupUi.Working)
            val result = try {
                BackupUi.Restored(backups.restore(pending.file, stop))
            } catch (e: CancellationException) {
                throw e
            } catch (_: BackupStopped) {
                // Rolled back: the phone is as it was, and the page says stopped rather than restored.
                BackupUi.Stopped
            } catch (_: Exception) {
                BackupUi.Failed(BackupFailure.RESTORE)
            }
            show(run, result)
        } finally {
            if (backupStop === stop) backupStop = null
        }
    }

    /** Clears the message, or cancels a restore not yet confirmed. */
    fun dismissBackup() { _backup.value = BackupUi.Idle }

    /** Stops a backup being written or a file being read, at the next place the work looks. */
    fun cancelBackup() { backupStop?.ask() }

    /**
     * Exports go to [tree] (a folder the system picker returned) from now on, for every manga without its own folder;
     * null goes back to Downloads. The folder's permission is kept across restarts first; one that cannot be kept is
     * refused and the setting is left as it was. A permission given up is not released: a manga may use that folder.
     */
    fun setExportFolder(tree: Uri?) = viewModelScope.launch {
        if (tree != null) {
            val kept = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                    )
                }.isSuccess
            }
            exportFolderRefused.value = !kept
            if (!kept) return@launch
        } else exportFolderRefused.value = false
        repo.setStudioExportFolder(tree?.toString())
    }

    fun setSfxMode(v: SfxMode) = viewModelScope.launch { repo.setSfxMode(v) }

    /** How many lines before a page the engines are given ([Settings.CONTEXT_LINES]); 0 is none. */
    fun setContextLines(v: Int) = viewModelScope.launch { repo.setContextLines(v) }

    /**
     * How a finished chapter is written back into the library (Settings › Studio). Read at the moment each chapter is
     * saved, so a batch already running picks the new shape up with its next chapter.
     */
    fun setStudioSaveFormat(v: SaveFormat) = viewModelScope.launch { repo.setStudioSaveFormat(v) }

    fun setPatchQuality(v: Int) = viewModelScope.launch { repo.setPatchQuality(v) }

    fun setPagePixelBudget(v: Int) = viewModelScope.launch { repo.setPagePixelBudget(v) }
    fun setReaderPrefetch(v: Int) = viewModelScope.launch { repo.setReaderPrefetch(v) }

    /** Prepare-ahead over Wi-Fi only, or on whatever the phone is on. Never touches the page on screen. */
    fun setPrefetchWifiOnly(v: Boolean) = viewModelScope.launch { repo.setPrefetchWifiOnly(v) }

    /** Every page he opens starts translating by itself; off unless he asks for it. */
    fun setTranslateOnOpen(v: Boolean) = viewModelScope.launch { repo.setTranslateOnOpen(v) }

    /**
     * Settings › Engine: send a vision engine pictures instead of text. One switch for both paths - the reader's pages
     * and a Studio batch read it from the same place - so a choice made once applies to a whole run.
     */
    fun setSendImagesToEngine(v: Boolean) = viewModelScope.launch { repo.setSendImagesToEngine(v) }

    /** Settings › Translation: whether a finished chapter builds its series' glossary by itself. */
    fun setAutoGlossary(v: Boolean) = viewModelScope.launch { repo.setAutoGlossary(v) }

    /** The seam feature's one switch. The batch window writes the same setting, so the two can only agree. */
    fun setSeamsEnabled(v: Boolean) = viewModelScope.launch { repo.setSeamsEnabled(v) }

    /** Settings › About: the installed version, and a check for a newer release (shown by the app-wide dialog). */
    /**
     * The version the About page shows, and what a release link is built from. Production reads the installed
     * package's version; a test sets this, because a Robolectric test package has no versionName and the row then drew
     * a bare "Version" label with nothing after it and nothing failed.
     */
    internal var appVersionOverride: String? = null
    val appVersion: String get() = appVersionOverride ?: updates.currentVersion
    fun checkForUpdates() = updates.checkNow()
    fun setAutoUpdateCheck(v: Boolean) = viewModelScope.launch { repo.setAutoUpdateCheck(v) }
    /** What Automatic picks on this phone (by its RAM), shown next to the choice. */
    val qwenAutoOnCpu: Boolean = DeviceMemory.onCpu(context, LocalModel.QWEN15, QwenBackend.AUTO)
    /** The reader's font, a Studio font id; null for Auto (the target language's comic font). */
    fun setReaderFont(id: String?) = viewModelScope.launch { repo.setReaderFont(id) }
    /** Notes for the AI engines on every series. */
    fun setTranslationNotes(v: String) = viewModelScope.launch { repo.setTranslationNotes(v) }
    /** The Studio's favourite fonts, shared with the reader's font picker. */
    val fontFavourites: StateFlow<List<String>> = repo.fontFavourites.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    fun toggleFontFavourite(id: String) = viewModelScope.launch { repo.toggleFontFavourite(id) }
    fun setTheme(t: com.smnexstudio.panelglass.core.model.AppTheme) = viewModelScope.launch { repo.setAppTheme(t) }
    /** The night the private window is drawn in; its own colour, not a theme. */
    fun setPrivateWindowTint(t: com.smnexstudio.panelglass.core.model.PrivateWindowTint) =
        viewModelScope.launch { repo.setPrivateWindowTint(t) }
    fun clearHistory() = viewModelScope.launch { history.clear() }

    /** Forgets every host the reader may move to by itself, so the bar comes back for all of them. */
    fun clearAllowedHosts() = viewModelScope.launch { allowedHosts.clear() }

    /** What each Studio manga takes on the phone; null until measured (it walks the page files). */
    val studioStorage = MutableStateFlow<List<MangaStorage>?>(null)

    /** What the Studio's trash holds: the only place a delete can be undone. Kept current by the repository. */
    val trash = studio.trashEntries
    /** Deletes the manga with its chapters, pages and their files; exported files are not touched. */
    fun deleteStudioManga(m: Manga) = viewModelScope.launch {
        try {
            studio.deleteManga(m)
        } catch (e: StudioDeleteRefused) {
            // Nothing was deleted: the series stays in the list, and the dialog says what the phone refused to move.
            deleteRefused.value = e
            return@launch
        }
        storageJob?.join() // a measurement started before the delete would show the manga again
        loadStorage()
    }

    /** The delete the trash refused, or null when the last one went through. */
    val deleteRefused = MutableStateFlow<StudioDeleteRefused?>(null)

    fun dismissDeleteRefused() { deleteRefused.value = null }


    // ---- fonts a restore could not use ----------------------------------------------------------

    /**
     * The font picks a restore could not use, in the order the restore found them: a catalogue family is offered for
     * download, a font he added on the other phone for the one answer left. Empty when there is nothing to decide, which
     * is what keeps the Backup page's row off the screen.
     */
    val pendingFonts: StateFlow<List<PendingFontRow>> = repo.restoredFontsPending
        .map { list -> list.mapNotNull(::pendingFontRow) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Each pending family's transfer, for the row that shows it: the picker's own states, so one download is one. */
    val fontDownloads: StateFlow<Map<String, CatalogueFontState>> = fonts.state

    /** What the sheet draws for one pick, or null for a catalogue family the catalogue itself no longer has. */
    private fun pendingFontRow(f: RestoredFont): PendingFontRow? =
        if (f.id.startsWith(FontId.USER)) PendingFontRow(f, null, 0L, null)
        // The size the restore wrote with the pick, and the catalogue's only for an entry from before it carried one.
        else StudioFonts.find(f.id)?.let { PendingFontRow(f, it.name, f.size.takeIf { n -> n > 0 } ?: it.downloadSize, it.download) }

    /**
     * Fetches one pending family. Its row shows the transfer; [settleRestoredFonts] puts the pick back when it lands, so
     * a choice the backup made is not lost to a slow download.
     */
    fun downloadPendingFont(row: PendingFontRow) {
        val font = row.download ?: return
        fonts.download(font, row.name ?: font.id, context.getString(UiR.string.action_download))
    }

    /**
     * Fetches one pending family now, on the connection the phone is on, for the row that is waiting for Wi-Fi: the same
     * way past the switch the picker offers, so the sheet is never a place where a download looks stuck.
     */
    fun downloadPendingFontNow(row: PendingFontRow) {
        val font = row.download ?: return
        fonts.downloadNow(font, row.name ?: font.id, context.getString(UiR.string.action_download))
    }

    /**
     * Leaves that lettering on Auto for good. The restore already wrote Auto there, so this writes nothing: taking the
     * offer off the list is the whole decision, and it is not asked again.
     */
    fun ignorePendingFont(row: PendingFontRow) = viewModelScope.launch { repo.dropPendingFont(row.font) }

    /** The rows the Storage page lists, measured with the rest of the page and again after a delete. */
    private val _fontStorage = MutableStateFlow<List<FontStorageRow>>(emptyList())
    val fontStorage: StateFlow<List<FontStorageRow>> = _fontStorage

    /**
     * Deletes one row, and only through the layer that owns those bytes: a family through the catalogue's repository
     * (which forgets the picks that named it first), a font of his through the one that keeps its files, a leftover
     * through the same repository that left it. The page is measured again, so the number drops as the row goes.
     */
    /**
     * A font the page could not delete, by the name the row showed, until the sheet is closed or another delete runs.
     *
     * A tap that leaves the row exactly where it was, with nothing said, is the one outcome this page cannot have: either
     * the bytes go or the row says why they did not.
     */
    private val _fontDeleteFailed = MutableStateFlow<String?>(null)
    val fontDeleteFailed: StateFlow<String?> = _fontDeleteFailed

    fun clearFontDeleteFailure() { _fontDeleteFailed.value = null }

    /**
     * Deletes one row, and only through the layer that owns those bytes: a family through the catalogue's repository
     * (which forgets the picks that named it first), a font of his through the one that keeps its files, a leftover
     * through the same repository that left it. The page is measured again, so the number drops as the row goes - and
     * when the bytes are still there, the sheet says so by name.
     */
    fun deleteFontRow(row: FontStorageRow) = viewModelScope.launch {
        _fontDeleteFailed.value = null
        val gone = when (row.kind) {
            // A family the catalogue no longer carries has no pinned download to name its file, so the folder itself goes.
            FontStorageKind.FAMILY -> StudioFonts.find(row.id)?.download?.let { fonts.remove(it) } ?: fonts.removeFamily(row.id)
            FontStorageKind.MINE -> userFonts.all().firstOrNull { it.id == row.id }?.let { font -> userFonts.delete(font); true } ?: true
            FontStorageKind.LEFTOVER -> fonts.deleteLeftover(row.id)
        }
        if (!gone) _fontDeleteFailed.value = row.title
        loadStorage()
    }

    /**
     * The font rows, measured: the families whose files are here, his own fonts, and the leftovers of a download that
     * never finished. A family the catalogue no longer has is still listed by its id, because its bytes are real.
     */
    private suspend fun measureFonts(): List<FontStorageRow> {
        val catalogue = fonts.sizes()
        val installed = catalogue.filterNot { it.leftover }.groupBy { it.id }.map { (id, files) ->
            FontStorageRow(id, StudioFonts.find(id)?.name ?: id.removePrefix(FontId.CATALOGUE), files.sumOf { it.bytes }, FontStorageKind.FAMILY)
        }
        val leftovers = catalogue.filter { it.leftover }.map {
            FontStorageRow(it.id, StudioFonts.find(it.id)?.name ?: it.id.removePrefix(FontId.CATALOGUE), it.bytes, FontStorageKind.LEFTOVER)
        }
        val mine = userFonts.all().map { FontStorageRow(it.id, it.displayName, userFonts.bytes(it), FontStorageKind.MINE) }
        return (installed + mine + leftovers).sortedByDescending { it.bytes }
    }

    /**
     * A pick whose family is here now - the download just finished, or he added the font again - goes back to the
     * lettering it came from. A pick naming a family the catalogue no longer has leaves the list here: nothing can be
     * named, fetched or kept for it.
     */
    private suspend fun settleRestoredFonts() {
        for (f in repo.restoredFontsPending.first()) {
            val entry = StudioFonts.find(f.id)
            if (entry == null && f.id.startsWith(FontId.CATALOGUE)) {
                repo.dropPendingFont(f)
                continue
            }
            if (entry == null || !StudioFonts.canLetter(entry)) continue
            val role = f.slot.role
            if (role == null) repo.setReaderFont(f.id) else repo.setFontFor(role, f.id)
            repo.dropPendingFont(f)
        }
    }

    // ---- translation --------------------------------------------------------------------------
    /** One side, read and written in one edit (two quick picks never undo each other); see [SettingsRepository.setSource]. */
    fun setSrc(l: Lang) = viewModelScope.launch { repo.setSource(l) }
    fun setTgt(l: Lang) = viewModelScope.launch { repo.setTarget(l) }
    fun setLanguages(src: Lang, tgt: Lang) = viewModelScope.launch { repo.setLanguages(src, tgt) }

    /** The pairs set lately, newest first; Settings › Languages offers them as chips. */
    val recentPairs: StateFlow<List<Pair<Lang, Lang>>> = repo.recentPairs.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Whether From and To can trade places: the target must be a language the reader can read (a source choice). */
    fun canSwap(s: Settings): Boolean = s.defaultTargetLang in Lang.sourceChoices && s.defaultSourceLang in Lang.targetChoices

    fun swapLanguages() = viewModelScope.launch {
        val s = repo.current()
        if (canSwap(s)) repo.setLanguages(s.defaultTargetLang, s.defaultSourceLang)
    }

    /** Settings' notes back to the shipped default (register, honorifics, pronouns, short lines). */
    fun resetTranslationNotes() = viewModelScope.launch { repo.setTranslationNotes(TranslationNotes.DEFAULT) }

    /** Series with a glossary and their terms, counted together. */
    val glossarySummary: StateFlow<GlossarySummary> =
        glossary.observeSummary().stateIn(viewModelScope, SharingStarted.Eagerly, GlossarySummary(0, 0))

    /** The reader's "Translate page" target, an ML Kit tag. */
    val pageTarget: StateFlow<String> = repo.pageTranslateTargetFlow.stateIn(viewModelScope, SharingStarted.Eagerly, "en")
    fun setPageTarget(tag: String) = viewModelScope.launch { repo.setPageTranslateTarget(tag) }

    private val _blockListUpdate = MutableStateFlow(BlockListUpdate.IDLE)
    val blockListUpdate: StateFlow<BlockListUpdate> = _blockListUpdate

    /** The fetch under way, so the row's Cancel has something to ask. Null when nothing is running. */
    private var blockListStop: StopSignal? = null

    fun updateBlockLists() {
        if (_blockListUpdate.value == BlockListUpdate.RUNNING) return
        val stop = StopSignal()
        blockListStop = stop
        viewModelScope.launch {
            _blockListUpdate.value = BlockListUpdate.RUNNING
            _blockListUpdate.value = try {
                when (blockLists.updateNow(stop)) {
                    BlockListOutcome.UPDATED -> BlockListUpdate.DONE
                    BlockListOutcome.FAILED -> BlockListUpdate.FAILED
                    BlockListOutcome.STOPPED -> BlockListUpdate.STOPPED
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The update downloads a few megabytes and writes them to disk, and either can fail past the three
                // outcomes it reports. Left uncaught, the row kept its spinner and its Cancel for the rest of the
                // session, with nothing running behind them.
                BlockListUpdate.FAILED
            } finally {
                if (blockListStop === stop) blockListStop = null
            }
        }
    }

    /**
     * Stops the update at its next source, which is the only place a stop can land without leaving a half-written
     * list behind. Safe to tap when nothing is running: there is nothing to ask, and the row is already idle.
     */
    fun cancelBlockListUpdate() {
        blockListStop?.ask()
    }

    /** What [SettingsViewModel.loadStorage] measured once: sizes in bytes, and the counts of rows and font families. */
    private data class Measured(
        val studio: Long,
        val cache: Long,
        val history: Int,
        val sfx: Int,
        val browsing: Long,
        val fonts: Long,
        val fontCount: Int,
    )

    // ---- storage --------------------------------------------------------------------------------
    /** The Studio's pages, the page cache, the browsing data and the two row counts, as last measured ([loadStorage]); null until then. */
    private val measured = MutableStateFlow<Measured?>(null)
    private var storageJob: Job? = null

    private val _browsingWipe = MutableStateFlow(BrowsingWipe.IDLE)

    /** What the last browsing-data wipe did; [BrowsingWipe.IDLE] until the row is tapped. */
    val browsingWipe: StateFlow<BrowsingWipe> = _browsingWipe

    /**
     * Where the storage flow is combined. Production leaves it at [Dispatchers.IO]. A test replaces it, because a
     * StateFlow that emits from a worker thread while a Compose test is drawing makes the test's frame clock run the
     * recomposition on that worker, and Android refuses the `requestLayout` that follows from a thread that did not
     * build the view tree: `CalledFromWrongThreadException` at `ViewRootImpl.checkThread`. A phone is not exposed to
     * it, because its frame clock delivers every frame on the main thread whatever thread changed the state. Read
     * when the flow is first collected, so a test can set it after the view model is built.
     */
    internal var storageDispatcher: CoroutineDispatcher = Dispatchers.IO

    /**
     * What Panelglass takes. Models and packs follow their stores as they change (a download finishing or a model
     * deleted on the Models page shows at once); the Studio and the cache are as [loadStorage] last measured them.
     */
    val storage: StateFlow<StorageSummary?> by lazy { combine(
        measured,
        combine((modelStates.values + mangaOcrState + lamaState).toList()) { states -> states.sumOf { (it as? ModelState.Ready)?.sizeBytes ?: 0L } },
        packState,
    ) { m, models, packs ->
        m ?: return@combine null
        val packCount = packs.downloaded.count { it != LanguagePackStore.BUILT_IN }
        StorageSummary(
            models = models,
            packs = packCount * StorageSummary.PACK_BYTES,
            packCount = packCount,
            studio = m.studio,
            cache = m.cache,
            browsing = m.browsing,
            historyCount = m.history,
            sfxCount = m.sfx,
            fonts = m.fonts,
            fontCount = m.fontCount,
            free = runCatching { android.os.StatFs(context.filesDir.path).availableBytes }.getOrNull(),
        )
    }.flowOn(storageDispatcher).stateIn(viewModelScope, SharingStarted.Eagerly, null) }

    /**
     * Measures the Studio's pages (it walks every page file), the page cache and the reader's browsing data. One
     * measurement at a time: a page opened while one runs shares it, so two never race to the screen.
     */
    fun loadStorage(): Job = storageJob?.takeIf { it.isActive } ?: viewModelScope.launch {
        // The trash's own limits are applied before it is read, so the row and the screen agree on what is in there.
        orLast(Unit) { studio.sweepTrash() }
        orLast(Unit) { studio.refreshTrash() }
        // Each figure is measured on its own. One that cannot be read - a page folder the phone will not list, a count
        // the database refuses - used to take the whole measurement with it, and every number on the page then read
        // "…" until the page was opened again. What it held last is a better answer than nothing.
        val before = measured.value
        // Measured first, so the two figures on the page and the list behind them are the same measurement.
        val fontRows = orLast(_fontStorage.value) { measureFonts() }
        _fontStorage.value = fontRows
        val studioList = try {
            studio.storage()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        studioList?.let { studioStorage.value = it }
        measured.value = Measured(
            studio = studioList?.sumOf { it.bytes } ?: before?.studio ?: 0L,
            cache = orLast(before?.cache ?: 0L) { patchCache.sizeBytes() },
            history = orLast(before?.history ?: 0) { history.count() },
            sfx = orLast(before?.sfx ?: 0) { sfx.count() },
            // The WebView's own files: the only honest answer for data the platform gives no size call for.
            browsing = orLast(before?.browsing ?: 0L) { browsing.bytes() },
            // The fonts in all three places they can be: installed families, unfinished downloads, and his own.
            fonts = fontRows.sumOf { it.bytes },
            fontCount = fontRows.count { it.kind != FontStorageKind.LEFTOVER },
        )
    }.also { storageJob = it }

    /** [block]'s answer, or [last] when it cannot be read: one unreadable figure must not take the page with it. */
    private suspend inline fun <T> orLast(last: T, block: () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        last
    }

    /**
     * Moves the page cache cap. Written down and applied to the cache in the same tap, so the size readout and the
     * number he set agree before he leaves the page.
     */
    fun setPageCacheMb(mb: Int) = viewModelScope.launch {
        repo.setPageCacheMb(mb)
        patchCache.setCap(mb * 1024L * 1024L)
    }

    /** How long the Studio's trash keeps a deleted thing: the sweep reads it on its next run. */
    fun setStudioTrashDays(days: Int) = viewModelScope.launch { repo.setStudioTrashDays(days) }

    /** What the Studio's trash may hold in all: the sweep reads it on its next run. */
    fun setStudioTrashCapMb(mb: Int) = viewModelScope.launch { repo.setStudioTrashCapMb(mb) }

    /** Drops every cached translated page; the reader makes them again as pages are read. */
    fun clearPageCache() = viewModelScope.launch {
        patchCache.clear()
        storageJob?.join()
        loadStorage()
    }

    /**
     * Empties what the reader's WebView kept for the pages he read: cookies, site storage, the HTTP cache, saved form
     * entries and the HTTP auth replies.
     *
     * Nothing is cleared here. The wipe is the private window's own, reached through [BrowsingData] (the app's jar in
     * place of a window's), and this only asks for it and turns its answer into the row's state. The translated pages
     * cache is deliberately not part of it: that has its own row under this one, it costs an engine call per page to
     * rebuild, and a tap that said "browsing data" must not spend his quota.
     */
    fun clearBrowsingData() = viewModelScope.launch {
        if (_browsingWipe.value == BrowsingWipe.RUNNING) return@launch
        _browsingWipe.value = BrowsingWipe.RUNNING
        // A surface the phone would not clear, or a store that could not be built at all: both are "not everything
        // went", and neither is a crash on a tap that has already done part of the work.
        val kept = try {
            browsing.erase()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            1
        }
        _browsingWipe.value = if (kept == 0) BrowsingWipe.CLEARED else BrowsingWipe.PARTIAL
        // The screen's figure is what the wipe just changed, so it is measured again rather than left as it was.
        storageJob?.join()
        loadStorage()
    }

    /**
     * Explicit provider choice for one of the two engines: the browsing one the reader translates with, or the batch
     * one the Studio does. A keyed engine without a key is not selected; the key sheet is requested instead, and saving
     * the key there completes this same choice.
     */
    fun selectEngine(target: EngineTarget, id: EngineId): Job {
        // Set here, not inside the coroutine: a Try tapped straight after this pick must already be about it.
        tryTarget = target
        return viewModelScope.launch {
            if (id.needsKey && !registry.hasKey(id)) { needsKeyTarget = target; _needsKey.value = id; return@launch }
            repo.setEngine(target, id)
        }
    }

    /** The engine a choice is set to right now. */
    fun engineFor(target: EngineTarget, s: Settings = settings.value): EngineId = when (target) {
        EngineTarget.BROWSING -> s.readerEngineId
        EngineTarget.BATCHES -> s.batchEngineId
    }

    fun clearNeedsKey() { _needsKey.value = null }

    /**
     * Saves what the engine sheet holds: a new key (null = keep the saved one), for multi-model providers the model
     * id, and for the "Custom AI" engine its server address. Completing the sheet for the engine the user was trying
     * to select completes that selection. One coroutine, so the three values land in order and never race.
     */
    fun saveEngineConfig(id: EngineId, key: String?, model: String?, baseUrl: String? = null) {
        // Validate before changing the key, model or pending engine selection.
        val normalizedBaseUrl = if (id == EngineId.CUSTOM) {
            CustomEndpoint.normalize(baseUrl ?: return) ?: return
        } else null
        // Read the pending selection now: the sheet dismisses (and clears it) right after calling us.
        val completesSelection = _needsKey.value == id && (key != null || id in keys.value)
        _needsKey.value = null
        // A new key or model makes what a running Try is waiting on (and what it last showed) stale: stop it and leave
        // the box ready, so Translate runs the text again with what was just saved.
        if (key != null || (model != null && id.hasModel && model.trim() != settings.value.modelFor(id))) {
            cancelTry()
            _tryState.update { it.copy(output = null, via = null, failure = null) }
        }
        viewModelScope.launch {
            if (key != null) registry.setKey(id, key)
            if (model != null && id.hasModel) repo.setModel(id, model)
            if (normalizedBaseUrl != null) repo.setCustomBaseUrl(normalizedBaseUrl)
            if (completesSelection) repo.setEngine(needsKeyTarget, id)
        }
    }

    /** Removes the key; the selection is left alone and resolves to MissingKey until a key is saved again. */
    fun removeKey(id: EngineId) {
        _needsKey.value = null
        viewModelScope.launch { registry.setKey(id, null) }
    }

    // ---- Custom AI: his own keys, in his order --------------------------------------------------

    /** Which of his Custom AI entries hold a saved key, by entry id: each row's chip reads this. */
    val customKeysWithKey: StateFlow<Set<String>> =
        registry.observeCustomKeyPresence().stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    /**
     * Adds an entry ([entryId] null) or changes the one named, and saves the key typed in its sheet.
     *
     * The address is normalized first and a blank or unusable one changes nothing, as the single Custom AI's sheet
     * already did. A new entry goes at the end of his order - that is where he put it - and becomes the one in use when
     * it is the only one. His order is never rearranged here.
     */
    /**
     * What the key sheet may say about its thinking switch for this entry and model.
     *
     * The same catalogue the request itself is built from answers it, so the sheet and the call cannot disagree: a
     * documented reduction keeps the switch live and says it only reduces, a documented no-control or a refusal this
     * entry's server actually gave draws it dead with that reason, and a model nobody verified claims nothing.
     */
    suspend fun thinkingControlFor(
        entry: com.smnexstudio.panelglass.core.model.CustomAiEntry?,
    ): com.smnexstudio.panelglass.core.model.ThinkingControl {
        if (entry == null) return com.smnexstudio.panelglass.core.model.ThinkingControl.UNVERIFIED
        val refused = entry.thinkingRefused ||
            entry.thinkingMode == com.smnexstudio.panelglass.core.model.CustomAiEntry.THINKING_REFUSED
        val cap = if (entry.id.isBlank()) null else repo.customThinkingCap(entry.id, entry.model)
        val provider = if (entry.baseUrl.isBlank()) {
            com.smnexstudio.panelglass.core.model.CustomProvider.DEFAULT
        } else {
            com.smnexstudio.panelglass.core.model.CustomProvider.of(entry.baseUrl)
        }
        return com.smnexstudio.panelglass.core.engine.llm.ThinkingControls.of(
            provider,
            provider == com.smnexstudio.panelglass.core.model.CustomProvider.CLAUDE,
            entry.model,
            cap,
            refused,
        )
    }

    fun saveCustomEntry(entryId: String?, key: String?, model: String?, baseUrl: String?, allowThinking: Boolean = false) {
        val address = CustomEndpoint.normalize(baseUrl ?: return) ?: return
        val completesSelection = _needsKey.value == EngineId.CUSTOM
        _needsKey.value = null
        // A saved key or model makes what a running Try waits on stale: stop it, as saving an engine's key does.
        cancelTry()
        _tryState.update { it.copy(output = null, via = null, failure = null) }
        viewModelScope.launch {
            val s = settings.value
            val id = entryId ?: CustomAiEntry.nextId(s.customKeys)
            if (entryId == null && s.customKeys.size >= CustomAiEntry.MAX) return@launch
            val existing = s.customKeys.firstOrNull { it.id == id }
            // What this server addresses its models with, if it has told us: the id is stored in the form the route
            // actually takes, so stored, shown and sent are one value. A route that has taught nothing yet is asked
            // once, here, and the save goes ahead whatever the answer.
            val typed = model?.trim().orEmpty()
            val prefix = s.customRoutePrefixes[address] ?: learnRoutePrefix(address, id)
            // A compatible route has no path template of its own to put a segment back, so the id is stored exactly as
            // he typed it: stripping one here would change which model is called. The learned segment is used for the
            // list's display only, where hiding it costs nothing.
            val stored = if (typed.isEmpty()) typed else RoutePrefix.wireBase(typed, prefix, routeTemplate = null)
            _modelShapeUnknown.value = typed.isNotEmpty() && prefix == null
            // A new key takes the next number past the highest, and an edited one keeps the number it had: only a delete
            // ever rewrites a number. What the entry's server takes the key in travels with it, so saving a model or an
            // address again never costs the header the server taught, or the one he picked; a new address resets both in
            // the repository, which is where every other per-address fact is dropped.
            // An edited entry keeps everything the sheet had already settled on it - the two locks and what they
            // pin, the shape, the thinking mechanism and its verdict, the marker between a page's lines - and only the
            // fields this save is about are replaced. A fresh entry dropped all of it, so pressing the padlock and then
            // saving wrote the lock and immediately lost it. What a changed model or address invalidates is dropped by
            // the repository, which is where every other per-address fact is dropped.
            val entry = existing?.copy(
                baseUrl = address,
                model = stored,
                allowThinking = allowThinking,
            ) ?: CustomAiEntry(
                id, address, stored, CustomAiEntry.nextNumber(s.customKeys),
                auth = CustomAuth.BEARER,
                allowThinking = allowThinking,
            )
            val list = if (entryId == null) {
                s.customKeys + entry
            } else {
                s.customKeys.map { if (it.id == id) entry else it }
            }
            repo.setCustomKeys(list)
            // A save is his "start over on think-off": what the app had learned about this entry's model - the degree
            // that worked and the mark that every degree was refused - goes, so the next page walks the ladder again.
            // Only the learning goes; the locks, the shape and the marker between a page's lines stay.
            repo.clearCustomThinking(id)
            if (key != null) {
                registry.setCustomKey(id, key)
                // A new key can be a different account or a different gateway: what the old one took the key in says
                // nothing about this one, so the entry starts at Bearer again, a header he picked included, and the next
                // test call learns it. His lock on that header was an answer about the old key, so it opens with it -
                // Marwan's call: a new key gets its own detection - and nothing else on the entry moves.
                repo.resetCustomAuth(id)
            }
            if (completesSelection) repo.setEngine(needsKeyTarget, EngineId.CUSTOM)
            // The thinking ladder is walked here, on the key he has just saved, instead of on the first page: the walk
            // is a few small requests, and a page pays for it once and then the cost is gone for that model. Nothing
            // waits for this - a probe that fails, or never runs, leaves the page's own ladder as the last resort,
            // which is where it was.
            if (!allowThinking && stored.isNotBlank()) probeThinking(id, stored, key)
        }
    }

    /**
     * Asks a saved entry's model which degree stops its thinking, after the save has finished and without holding it.
     *
     * It runs on the app's scope, not the screen's: the sheet is usually closed before the walk is over, and a probe
     * cancelled with it wrote nothing and left the page to pay for the ladder on its first translation.
     *
     * The answer is written where the page's own walk writes it: the entry's mechanism, and the per-model record. Only
     * while the entry is still the one that was saved - a second save has its own probe, and this answer would be about
     * an address or a model that is no longer there. A probe that could not be made writes nothing at all, so the entry
     * keeps the page's own ladder as its fallback rather than being marked as a model that refuses every control.
     */
    private fun probeThinking(entryId: String, model: String, typedKey: String?) {
        // The probe outlives this screen, so the block it runs in may not hold the view model alive: the three things it
        // asks through are taken as values, and nothing inside reaches back through `this`.
        val repo = this.repo
        val registry = this.registry
        val custom = this.custom
        ThinkingProbes.scope.launch {
            // A probe runs after the screen that started it is gone, so nothing it meets there - a store that closed, a
            // key that was wiped - is worth reaching the app's uncaught handler: the page's own ladder is the fallback.
            runCatching {
                // The entry as the store has it now, not as the save built it: a new key resets the entry's header after
                // the copy is made, and the probe has to ask with the header this entry will be sent with from now on.
                val entry = repo.current().customKeys.firstOrNull { it.id == entryId } ?: return@runCatching
                if (entry.allowThinking) return@runCatching
                val key = typedKey?.takeIf { it.isNotBlank() }
                    ?: runCatching { registry.customKey(entry.id) }.getOrNull()?.takeIf { it.isNotBlank() }
                    ?: return@runCatching
                val probe = runCatching { custom.probeThinking(entry, key, model) }.getOrNull() ?: return@runCatching
                if (probe.deferred) return@runCatching
                val degree = probe.degree ?: return@runCatching
                // The entry as it is stored now, read from the repository rather than from a copy of it: a save that
                // changed the address or the model has its own probe, and this answer is about a question nobody is
                // asking any more.
                val now = repo.current().customKeys.firstOrNull { it.id == entryId } ?: return@runCatching
                if (now.allowThinking || now.baseUrl != entry.baseUrl || now.model != model) return@runCatching
                repo.setCustomThinkingMode(entryId, degree, probe.evidence)
                repo.setCustomThinkingProfile(entryId, model, degree)
            }
        }
    }

    /**
     * The key saved for one entry, for the sheet's copy button.
     *
     * Read only when he presses copy, and never held in the sheet's state: the key is masked on screen, and this is the
     * one way it leaves the entry without being shown. A keystore that cannot be read is no key to copy.
     */
    suspend fun savedCustomKey(entryId: String): String? =
        runCatching { registry.customKey(entryId) }.getOrNull()?.takeIf { it.isNotBlank() }

    /**
     * Whether the last save could not learn the route's shape, so the id was kept exactly as he typed it. The field says
     * so instead of leaving him to wonder why one server's ids look different from another's.
     */
    private val _modelShapeUnknown = MutableStateFlow(false)
    val modelShapeUnknown: StateFlow<Boolean> = _modelShapeUnknown.asStateFlow()

    /**
     * Asks the route once what it addresses its models with, and keeps the answer.
     *
     * The fetch is bounded and never fatal: no key, no connection, a server that does not answer - each of them is the
     * same answer, that the shape is not known yet, and the save goes ahead with the id as typed. It is a list read,
     * not a translation, so it is not a request the per-minute budget counts.
     */
    private suspend fun learnRoutePrefix(route: String, entryId: String): String? {
        val entry = settings.value.customKeys.firstOrNull { it.id == entryId && it.baseUrl == route } ?: return null
        val key = runCatching { registry.customKey(entryId) }.getOrNull() ?: return null
        val prefix = withTimeoutOrNull(PREFIX_FETCH_MS) {
            runCatching { custom.routePrefix(entry, key) }.getOrNull()
        } ?: return null
        repo.setCustomRoutePrefix(route, prefix)
        return prefix
    }

    /**
     * Deletes one entry and its key. When it was the one in use, the next in his order takes over (the one before it
     * when it was last), which is the entry the confirmation named; a key before the pointer leaves the pointer alone.
     */
    fun deleteCustomEntry(id: String) {
        viewModelScope.launch {
            val s = settings.value
            if (s.customKeyIndex(id) < 0) return@launch
            val wasInUse = s.customKeyInUse()?.id == id
            val successor = s.customSuccessor(id)
            // Deleting renumbers: what is left compacts in its numeric order, and his arrangement stays as he set it.
            repo.setCustomKeys(CustomAiEntry.numbered(s.customKeys.filterNot { it.id == id }))
            registry.deleteCustomKey(id)
            // Nothing about an entry outlives it, its cached model list included.
            repo.forgetCustomModelList(id)
            if (wasInUse && successor != null) repo.setCustomSelectedKey(successor.id)
        }
    }

    /** Moves an entry one place up or down his order. The key in use does not change: only the order does. */
    fun moveCustomEntry(id: String, up: Boolean) {
        viewModelScope.launch {
            val list = settings.value.customKeys.toMutableList()
            val from = list.indexOfFirst { it.id == id }
            val to = if (up) from - 1 else from + 1
            if (from < 0 || to !in list.indices) return@launch
            val entry = list.removeAt(from)
            list.add(to, entry)
            repo.setCustomKeys(list)
        }
    }

    fun setRateLimitPerMinuteOn(on: Boolean) = viewModelScope.launch { repo.setRateLimitPerMinuteOn(on) }

    /** The shape this entry's model is asked in: his pick, or the one the guard found worked. */
    fun setCustomContract(entryId: String, contract: String?) =
        viewModelScope.launch { repo.setCustomContract(entryId, contract) }

    /**
     * The lock on the shape, as he set it in the sheet: [shape] is what the sheet shows, and locking pins exactly that.
     *
     * Locked, the entry is asked in that shape and nothing else - no detection from the model's name, no move to another
     * shape when it comes back refused - and a page it cannot carry says so and says the lock can be opened.
     */
    fun setCustomContractLocked(entryId: String, locked: Boolean, shape: String?) =
        viewModelScope.launch { repo.setCustomContractLocked(entryId, locked, shape) }

    /**
     * The header this entry's key travels in, as he picked it in the sheet.
     *
     * His pick is what the entry uses from then on, and the test call stops asking the server which one it takes: only a
     * new key or a new address hands that question back, since either can be a different gateway.
     */
    fun setCustomAuth(entryId: String, auth: CustomAuth) =
        viewModelScope.launch { repo.setCustomAuth(entryId, auth, manual = true) }

    /**
     * The lock on the header, as he set it in the sheet: [header] is what the sheet shows, and locking pins exactly it.
     *
     * Locked, the key travels in that header and no other - nothing is probed and no refusal is answered by trying the
     * next one - and the test line says the header is locked and can be unlocked.
     */
    fun setCustomAuthLocked(entryId: String, locked: Boolean, header: CustomAuth) =
        viewModelScope.launch { repo.setCustomAuthLocked(entryId, locked, header) }

    fun setRateLimitPerMinute(v: Int) = viewModelScope.launch { repo.setRateLimitPerMinute(v) }

    /**
     * Picking one of his own Custom AI entries in the engines list.
     *
     * One key, for every Custom AI path: the reader's pages and a Studio batch translate with the entry he picks here,
     * so a tick on one row and an engine row naming another cannot happen. Marwan's call, after the screen did exactly
     * that. The batch engine goes to Custom AI with the pick, because a key he chose is a key he wants working; the
     * browsing engine is not touched, and stays whatever he set it to.
     */
    fun selectCustomEntry(id: String) {
        // Set here, not inside the coroutine: a Try tapped straight after this pick must already be about the batches.
        tryTarget = EngineTarget.BATCHES
        viewModelScope.launch {
            // His own pick, so it is the one the end of a run puts back if a batch is going (see the repository).
            repo.setCustomSelectedKey(id, hisOwn = true)
            // The engine follows the pick only when that entry can actually answer. A row with no key yet is a key he
            // is about to type, and moving the batches engine to Custom AI for it left the page naming an engine with
            // no key behind it and no row marked as the one that translates.
            if (registry.customKey(id) != null) repo.setEngine(EngineTarget.BATCHES, EngineId.CUSTOM)
        }
    }

    /**
     * Each entry's model list as its sheet shows it, by entry id: the list its server last answered with, or the reason
     * the list is empty. Kept beside the cached ids so the sheet opens on what it knows without asking again.
     */
    private val _customModels = MutableStateFlow<Map<String, ModelChoices>>(emptyMap())
    val customModels: StateFlow<Map<String, ModelChoices>> = _customModels

    private var customModelsJob: Job? = null

    /**
     * Asks one entry's own server for its model list, with the key typed in the sheet or the one saved for that entry.
     *
     * The address is the entry's saved one and nothing else: his key goes to the server he saved it for, never to an
     * address that was only typed. A failure leaves the field free text and says in one line why the list is empty;
     * saving the entry never waits for this.
     */
    fun loadCustomModels(entryId: String?, typedKey: String?, baseUrl: String? = null) {
        val saved = entryId?.let { id -> settings.value.customKeys.firstOrNull { it.id == id } }
        val address = saved?.baseUrl ?: CustomEndpoint.normalize(baseUrl.orEmpty()) ?: return
        val slot = saved?.id ?: DRAFT_ENTRY
        customModelsJob?.cancel()
        customModelsJob = viewModelScope.launch {
            _customModels.update { it + (slot to ModelChoices(loading = true)) }
            val key = typedKey?.trim()?.takeIf { it.isNotEmpty() } ?: saved?.let { registry.customKey(it.id) }
            if (key == null) {
                _customModels.update { it + (slot to ModelChoices(error = context.getString(UiR.string.key_models_error_key))) }
                return@launch
            }
            // A saved entry asks with the header its server taught. One that is not saved yet has taught nothing, so the
            // header is learned here exactly as the test call learns it - otherwise a gateway that refuses Bearer hands
            // over no list at all, and the button looks broken on the one screen that exists to fill the field in.
            val draft = saved ?: CustomAiEntry(DRAFT_ENTRY, address, "", 0)
            val auth = if (saved == null) {
                runCatching { custom.detectAuth(draft, key) }.getOrNull() ?: draft.auth
            } else {
                draft.auth
            }
            val next = try {
                val ids = custom.listModels(draft.copy(auth = auth), key)
                if (ids.isEmpty()) {
                    ModelChoices(error = context.getString(UiR.string.key_models_empty))
                } else {
                    // Only the ids are kept, so the next time the sheet opens the list is already there; the server's
                    // verdict on each one comes back with the list, not from the cache. A draft has no cache to write.
                    if (saved != null) repo.setCustomModelList(saved.id, ids.map { it.id })
                    ModelChoices(models = ids)
                }
            } catch (e: EngineException) {
                ModelChoices(error = modelsError(e.failure))
            }
            _customModels.update { it + (slot to next) }
        }
    }

    /**
     * One entry's test call as its sheet shows it: running, the time it took, or why it failed.
     */
    private val _customTest = MutableStateFlow<Map<String, CustomTestState>>(emptyMap())
    val customTest: StateFlow<Map<String, CustomTestState>> = _customTest

    private var customTestJob: Job? = null

    /**
     * Asks the entry's own server, with the key as it stands in the sheet, whether that key and model answer.
     *
     * One small request through the entry's own address and nothing else: it saves nothing, moves no pointer and
     * switches no key, and the failure it reports is worded by the same function the ring's per-key lines use, so the
     * two can never say different things about the same failure. A second tap while one is in flight is ignored.
     */
    fun testCustomEntry(entryId: String?, typedKey: String?, model: String?, baseUrl: String? = null) {
        val saved = entryId?.let { id -> settings.value.customKeys.firstOrNull { it.id == id } }
        val address = saved?.baseUrl ?: CustomEndpoint.normalize(baseUrl.orEmpty()) ?: return
        val slot = saved?.id ?: DRAFT_ENTRY
        if (_customTest.value[slot]?.running == true) return
        customTestJob = viewModelScope.launch {
            _customTest.update { it + (slot to CustomTestState(running = true)) }
            val entry = saved ?: CustomAiEntry(DRAFT_ENTRY, address, model?.trim().orEmpty(), 0)
            val key = typedKey?.trim()?.takeIf { it.isNotEmpty() } ?: saved?.let { registry.customKey(it.id) }
            val chosen = model?.trim()?.takeIf { it.isNotEmpty() } ?: entry.model
            // A sheet that is not saved yet has no number to name: the engine's own name is what its line can say.
            val label = if (saved != null) CustomAiEntry.label(entry.number) else EngineId.CUSTOM.uiName(context)
            val next = when {
                key == null -> CustomTestState(error = context.getString(UiR.string.key_models_error_key))
                chosen.isBlank() -> CustomTestState(error = context.getString(UiR.string.key_model_needed))
                else -> testWithTheHeaderTheServerTakes(entry, saved?.id, key, chosen, label)
            }
            _customTest.update { it + (slot to next) }
        }
    }

    /**
     * The test call, sent with the header this entry's server takes.
     *
     * The header comes first: a server that wants `x-api-key` answers 401 to the test call otherwise, and the sheet would
     * report a good key as refused. What it takes is saved on the entry, unless he picked one himself - his pick is used
     * as it stands, and a new key or a new address is what hands the question back to the server.
     *
     * A server that refuses the key anyway is the one case worth asking again: a 401 or a 403 means this gateway takes
     * the key in another header, whether the one it refused was his pick or one learned from the model list, so the
     * probe runs then, a header that answers is adopted, and the test asks again with it. When nothing answers, the line
     * names the header the key was refused in, because "needs an API key" is not what happened: a key was saved, sent,
     * and refused.
     */
    private suspend fun testWithTheHeaderTheServerTakes(
        entry: CustomAiEntry,
        entryId: String?,
        key: String,
        model: String,
        label: String,
    ): CustomTestState {
        val learned = if (entry.authManual) null else runCatching { custom.detectAuth(entry, key) }.getOrNull()
        if (entryId != null && learned != null && learned != entry.auth) repo.setCustomAuth(entryId, learned, manual = false)
        val used = learned ?: entry.auth
        return try {
            CustomTestState(ms = custom.testModel(entry.copy(auth = used), key, model))
        } catch (e: EngineException) {
            if (e.failure !is EngineFailure.MissingKey) {
                return CustomTestState(
                    error = e.failure.reasonFor(context, label, { it.joinToString() }),
                    detail = replyLine(e.failure.serverReply),
                )
            }
            // Refused. The header is the suspect, so the server is asked which one it takes before the line says
            // anything; a header that answers is kept and the test asks again with it.
            val better = runCatching { custom.detectAuth(entry, key) }.getOrNull()
            if (better != null && better != entry.auth) {
                if (entryId != null) repo.setCustomAuth(entryId, better, manual = false)
                val ms = runCatching { custom.testModel(entry.copy(auth = better), key, model) }.getOrNull()
                if (ms != null) return CustomTestState(ms = ms)
            }
            CustomTestState(
                // A locked header is not the app's to work around: the line says the key was refused in it and that the
                // lock is why no other was tried, instead of "try another header" as though the app would.
                error = if (entry.authLocked) {
                    context.getString(UiR.string.key_test_refused_locked, used.headerLabel())
                } else {
                    context.getString(UiR.string.key_test_refused, used.headerLabel())
                },
                detail = replyLine(e.failure.serverReply),
            )
        }
    }

    /**
     * The server's own answer as the sheet's second line: the status it gave and the sentence it sent, isolated so an
     * English message inside an Arabic sheet reads in its own direction. Null when nothing answered.
     */
    private fun replyLine(reply: ServerReply?): String? {
        if (reply == null) return null
        val text = "HTTP ${reply.status}" + if (reply.message.isBlank()) "" else " · ${reply.message}"
        return bidiIsolated(text)
    }

    /** The one line a sheet says when a model list could not be had, in the UI's language. */
    private fun modelsError(failure: EngineFailure): String = when (failure) {
        is EngineFailure.MissingKey -> context.getString(UiR.string.key_models_error_key)
        is EngineFailure.Network -> if (failure.kind == NetworkKind.UNREACHABLE) {
            context.getString(UiR.string.key_models_error_network, EngineId.CUSTOM.displayName)
        } else {
            failure.message(context, { it.joinToString() })
        }
        // A server with no list at all says so plainly; every other reason is worded as the rest of the app words it.
        is EngineFailure.Unavailable -> if (failure.reason.startsWith("This server has no model list")) {
            context.getString(UiR.string.key_models_empty)
        } else {
            failure.message(context, { it.joinToString() })
        }
        else -> context.getString(UiR.string.key_models_error)
    }

    /** Forgets one entry's key and keeps the entry: his address and model stay, the row says it has no key. */
    fun removeCustomEntryKey(id: String) {
        viewModelScope.launch { registry.deleteCustomKey(id) }
    }

    /** Auto-switch on or off. Turning it on puts the pointer back at the head of his order, as his spec says. */
    fun setAutoSwitchCustom(on: Boolean) {
        viewModelScope.launch { repo.setAutoSwitchCustomKeys(on) }
    }

    private val _modelChoices = MutableStateFlow(ModelChoices())
    val modelChoices: StateFlow<ModelChoices> = _modelChoices
    private var modelsJob: Job? = null

    /**
     * Fills the model dropdown from the provider's own list, with [typedKey] (a key typed but not saved yet) or the
     * saved key. Only Gemini offers a listing today; for other engines the field stays free text.
     */
    fun loadModels(engine: EngineId, typedKey: String?) {
        modelsJob?.cancel()
        if (engine != EngineId.GEMINI) { _modelChoices.value = ModelChoices(); return }
        modelsJob = viewModelScope.launch {
            _modelChoices.update { it.copy(loading = true, error = null) }
            _modelChoices.value = try {
                // Gemini's own list is already filtered to the models the key can call, so every one of them chats.
                ModelChoices(models = gemini.listModels(typedKey).map { ModelChoice(it.id, it.displayName, canChat = true) })
            } catch (e: EngineException) {
                ModelChoices(error = when (val f = e.failure) {
                    is EngineFailure.MissingKey -> context.getString(UiR.string.key_models_error_key)
                    is EngineFailure.Network -> if (f.kind == NetworkKind.UNREACHABLE) context.getString(UiR.string.key_models_error_network, EngineId.GEMINI.displayName)
                        else f.message(context, { it.joinToString() })
                    // The same words every other screen uses: a reason this app knows is said in the UI's language, and
                    // the provider's own sentence is logged rather than shown (see EngineFailure.message).
                    is EngineFailure.Unavailable -> f.message(context, { it.joinToString() })
                    else -> context.getString(UiR.string.key_models_error)
                })
            }
        }
    }

    fun downloadModel(m: LocalModel) = modelStores[m].download()
    fun cancelDownload(m: LocalModel) = modelStores[m].cancel()
    fun deleteModel(m: LocalModel) = modelStores[m].delete()

    fun downloadMangaOcr() = mangaOcrStore.download()
    fun cancelMangaOcr() = mangaOcrStore.cancel()
    fun deleteMangaOcr() = mangaOcrStore.delete()
    fun downloadLama() = lamaStore.download()
    fun cancelLama() = lamaStore.cancel()
    fun deleteLama() = lamaStore.delete()

    fun downloadPack(tag: String) = packStore.download(listOf(tag))
    fun deletePack(tag: String) = packStore.delete(tag)

    /** Stops a pack that is waiting or arriving, and drops ML Kit's own queued request with it. */
    fun cancelPack(tag: String) = packStore.cancel(tag)

    /** The Try box's "Download": fetch the missing packs, then run the same text again. */
    fun downloadPacksAndTry(tags: List<String>) {
        tryJob?.cancel()
        tryJob = viewModelScope.launch {
            _tryState.update { it.copy(running = true, failure = null) }
            val ok = packStore.downloadNow(tags)
            _tryState.update { it.copy(running = false) }
            if (ok) tryTranslate()
            else _tryState.update { it.copy(failure = EngineFailure.Unavailable(EngineId.GOOGLE, context.getString(UiR.string.pack_failed))) }
        }
    }

    fun setTryInput(s: String) = _tryState.update { it.copy(input = s) }

    /**
     * How long a Try on a cloud engine may take before it is called too slow. Retries and request step-downs can add
     * up to minutes, and a box that spins for ever tells the user nothing. On-device models have no cap (loading one
     * is slow the first time); Cancel stops either.
     */
    internal var tryTimeoutMs = TRY_TIMEOUT_MS

    /** Stops a running Try; the box is ready to Translate again at once. */
    fun cancelTry() {
        tryJob?.cancel(); tryJob = null
        _tryState.update { it.copy(running = false) }
    }

    fun tryTranslate() {
        val text = _tryState.value.input.trim()
        if (text.isEmpty()) return
        tryJob?.cancel()
        tryJob = viewModelScope.launch {
            _tryState.update { it.copy(running = true, output = null, via = null, failure = null) }
            val s = settings.value
            // The choice this box tests, and the key of that choice: the request names the selected entry, so the key
            // ring cannot answer with another one and the line under the box cannot describe a key nobody called.
            val target = tryTarget
            val id = engineFor(target, s)
            val entry = if (id == EngineId.CUSTOM) s.customKeyInUse() else null
            val engine = when (val r = registry.resolve(id)) {
                is EngineResolution.Failed -> { _tryState.update { it.copy(running = false, failure = r.failure) }; return@launch }
                is EngineResolution.Ready -> r.engine
            }
            val req = TranslateRequest(
                listOf(RegionItem(0, "try", RegionKind.ENCLOSED, text)), s.defaultSourceLang, s.defaultTargetLang,
                customEntryId = entry?.id,
            )
            try {
                val out = (if (engine.id.isLocalLlm) registry.translate(req, id) else kotlinx.coroutines.withTimeoutOrNull(tryTimeoutMs) { registry.translate(req, id) })
                    ?: run {
                        _tryState.update { it.copy(running = false, failure = EngineFailure.Network(engine.id, NetworkKind.TIMEOUT)) }
                        return@launch
                    }
                // What answered, named as the engine it is: its own name, then the key of it when the answer came from
                // one of his own, its model, and the time it took. The row he pressed used to be named here instead,
                // which read "Preferred engine for batches" about a call that Custom AI answered.
                val named = entry?.let { CustomAiEntry.label(it.number) }
                val model = entry?.model?.takeIf { it.isNotBlank() }
                    ?: s.modelFor(out.engine).takeIf { out.engine.hasModel }
                val via = tryViaLine(out.engine.uiName(context), named, model, out.elapsedMs)
                _tryState.update { it.copy(running = false, output = out.items.firstOrNull()?.text ?: "", via = via) }
            } catch (e: EngineException) {
                _tryState.update { it.copy(running = false, failure = e.failure) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _tryState.update { it.copy(running = false, failure = EngineFailure.Unavailable(id)) }
            }
        }
    }
}

/**
 * The line under the Try box: the engine that answered, the key of it when it was one of his own, its model, and the
 * time the call took.
 *
 * The engine is named once. A Custom AI key is already named after its engine ("Custom AI 2"), so the engine's own name
 * is dropped when the key's name begins with it, and kept when it says something the key's name does not (Google
 * Translate, Qwen, Gemma).
 */
internal fun tryViaLine(engineName: String, keyName: String?, model: String?, elapsedMs: Long): String {
    val head = engineName.takeUnless { name -> keyName != null && keyName.startsWith(name, ignoreCase = true) }
    return listOfNotNull(head, keyName, model, "$elapsedMs ms").joinToString(" · ")
}
