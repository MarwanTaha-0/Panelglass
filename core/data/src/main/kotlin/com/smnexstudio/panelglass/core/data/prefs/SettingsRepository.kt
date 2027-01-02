package com.smnexstudio.panelglass.core.data.prefs

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.smnexstudio.panelglass.core.model.noFetchEntry
import com.smnexstudio.panelglass.core.model.offscreenEntry
import com.smnexstudio.panelglass.core.model.prefetchEntry
import com.smnexstudio.panelglass.core.model.prefetchScaleKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.smnexstudio.panelglass.core.data.backup.RestoredFont
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.model.PrivateWindowTint
import com.smnexstudio.panelglass.core.model.BubbleFont
import com.smnexstudio.panelglass.core.model.BatchProblem
import com.smnexstudio.panelglass.core.model.StudioCovers
import com.smnexstudio.panelglass.core.model.StudioIgnoredPages
import com.smnexstudio.panelglass.core.model.BatchQueue
import com.smnexstudio.panelglass.core.model.ContextMode
import com.smnexstudio.panelglass.core.model.CpuThreads
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.CustomAuth
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.EngineTarget
import com.smnexstudio.panelglass.core.model.FreeTextMode
import com.smnexstudio.panelglass.core.model.FontRole
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.QwenBackend
import com.smnexstudio.panelglass.core.model.SaveFormat
import com.smnexstudio.panelglass.core.model.Settings
import com.smnexstudio.panelglass.core.model.SfxMode
import com.smnexstudio.panelglass.core.model.TranslationNotes
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/** The page pixel budget the app offers: 8 MP at the floor, 24 MP at the ceiling, 18 MP by default. */
const val PAGE_BUDGET_MIN = 8_000_000
const val PAGE_BUDGET_MAX = 24_000_000

/** Prepare-ahead budget in screens: the row offers 0 to 40, and 0 is off. */
const val READER_PREFETCH_MAX = 40

/**
 * How many prepare-ahead verdicts one site and engine may keep. Each zoom level files its own record, and a reader who
 * pinches through a chapter writes a new one every few percent; without a cap the set grows for the life of the install
 * and every site he ever opened is checked again forever.
 */
private const val MAX_PREFETCH_CHECKS_PER_HOST_ENGINE = 6

/**
 * How many unfinishable chapters the Studio keeps a record of. They are kept until he answers them, and a long series
 * of failures could otherwise grow the list without limit.
 */
private const val MAX_STUDIO_PROBLEMS = 50

/**
 * What older versions wrote and nothing reads any more: two verdict sets a rename replaced with [K.prefetchChecks], a
 * hidden-window switch and an update-skip flag a removed feature left behind. They are listed by name because the code
 * that could have named them is gone.
 */
private val DEAD_KEYS = listOf(
    stringSetPreferencesKey("prefetchTrustedSites"),
    stringSetPreferencesKey("prefetchRejectedSites"),
    // The hidden-window switch was stored as a boolean, and a DataStore key is its type as well as its name: the string
    // spelling of it removed nothing, and the flag below still said the sweep had run. Both spellings are listed so a
    // file that somehow holds either one is cleaned.
    booleanPreferencesKey("offscreenRender"),
    stringPreferencesKey("offscreenRender"),
    stringPreferencesKey("skippedUpdate"),
)

/** Set once the sweep below has run, so a start does not read and rewrite the whole store every time. */
private val DEAD_KEYS_PURGED = booleanPreferencesKey("deadKeysPurged")

/** Set once the one engine setting was split into the browsing and batch choices. */
private val ENGINE_SPLIT_DONE = booleanPreferencesKey("engineSplitDone")

/**
 * What a run stores for "he had picked no key": the head of his order is a real answer, and an absent value has to mean
 * "no run is holding one" instead. Entry ids are `c1`, `c2`, ... so this can never be one of them.
 */
private const val NO_CUSTOM_SELECTION = "-"
private val CUSTOM_MODEL_LISTS = stringPreferencesKey("customModelLists")

/** The capability map is plain JSON too: a map of entry id to model id to a short token. */
private val customThinkingCapsJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

/** How long a model list's capability facts are trusted before they are read as absent: a week. */
internal const val THINKING_CAPS_TTL_MS = 7L * 24 * 60 * 60 * 1000

/** The pauses between two pages of a batch that Settings › Studio offers, in seconds; 0 is off. */
val STUDIO_PAGE_GAP_SECONDS = 0..180

/**
 * The pages a batch works between two of those pauses: 1 is a pause after every page, and 500 is the longest spacing
 * the row holds. The pause is still [STUDIO_PAGE_GAP_SECONDS] long either way. The row is a slider with a number beside
 * it rather than a strip of chips, because a range wide enough for a long manhwa has no room for a chip per value.
 */
val STUDIO_PAGE_GAP_PAGES = 1..500

/** The calls a minute the per-minute limit may be set to: below 5 is slower than any provider needs, above 600 is off. */
val RATE_LIMIT_PER_MINUTE = 5..100

/** The stored words each verdict family writes; a write replaces only its own. */
private val IDENTITY_VERDICT_WORDS = setOf("pass", "fail", "nofetch")
private val OFFSCREEN_VERDICT_WORDS = setOf("offscreen-pass", "offscreen-fail")

@Singleton
class SettingsRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {
    /** Font ids never contain a space; one separates them in the stored list. */
    private val FAV_SEP = " "
    /** Language pairs Settings › Languages offers again. */
    private val MAX_RECENT_PAIRS = 4
    /** From then To picked within this time count as one change of pair. */
    private val PAIR_EDIT_WINDOW_MS = 60_000L

    private object K {
        /**
         * Every key this object defines, by name, filled as the keys are made: [reg] is what makes a key here, so the
         * registry is the list of settings the app has rather than a second list to keep in step with it. The backup
         * reads it through [SettingsRepository.everySettingName] and a test fails on a key nobody decided about.
         */
        private val registry = LinkedHashMap<String, Preferences.Key<*>>()

        private fun <T> reg(key: Preferences.Key<T>): Preferences.Key<T> {
            registry[key.name] = key
            return key
        }

        val src = reg(stringPreferencesKey("defaultSourceLang"))
        val tgt = reg(stringPreferencesKey("defaultTargetLang"))
        /** The engine the reader translates pages with. */
        val readerEngine = reg(stringPreferencesKey("readerEngineId"))
        /** The engine a Studio batch translates with. */
        val batchEngine = reg(stringPreferencesKey("batchEngineId"))
        /**
         * The one engine that served the whole app before it was split in two. It is read as the fallback for both keys
         * and to seed them once ([splitEngineChoice]); nothing writes it any more, so an update never resets what he
         * picked.
         */
        val legacyEngine = reg(stringPreferencesKey("engineId"))
        val adBlock = reg(booleanPreferencesKey("adBlockDefault"))
        /** Hiding the boxes a page draws: separate from blocking its requests. */
        val hideAdBoxes = reg(booleanPreferencesKey("hideAdBoxesDefault"))
        /** The page cache cap in MB; absent until he moves it from the 75 the app starts with. */
        val pageCacheMb = reg(intPreferencesKey("pageCacheMb"))
        /** How long the Studio's trash keeps a deleted thing, in days. */
        val studioTrashDays = reg(intPreferencesKey("studioTrashDays"))
        /** What the Studio's trash may hold in all, in MB. */
        val studioTrashCapMb = reg(intPreferencesKey("studioTrashCapMb"))
        /** Before the Studio's fonts: a [BubbleFont] name, read only while [readerFont] is unset. */
        val font = reg(stringPreferencesKey("bubbleFont"))
        /** A Studio font id; "" is Auto. */
        val readerFont = reg(stringPreferencesKey("readerFont"))
        /** The Studio's font per text type; "" is Auto, absent means never chosen. */
        val fontDialogue = reg(stringPreferencesKey("fontDialogue"))
        val fontCaption = reg(stringPreferencesKey("fontCaption"))
        val fontSfx = reg(stringPreferencesKey("fontSfx"))
        val sfx = reg(stringPreferencesKey("sfxMode"))
        val free = reg(stringPreferencesKey("freeTextMode"))
        val quality = reg(intPreferencesKey("patchQuality"))
        val pageBudget = reg(intPreferencesKey("pagePixelBudget"))
        val readerPrefetch = reg(intPreferencesKey("readerPrefetch"))
        val prefetchWifiOnly = reg(booleanPreferencesKey("prefetchWifiOnly"))
        val prefetchChecks = reg(stringSetPreferencesKey("prefetchChecks"))
        val translateOnOpen = reg(booleanPreferencesKey("translateOnOpen"))
        /** Send a vision engine the page's pictures instead of its text; off unless he turns it on. */
        val sendImages = reg(booleanPreferencesKey("sendImagesToEngine"))
        val autoGlossary = reg(booleanPreferencesKey("autoGlossary"))
        /** The seam feature: one setting, written from Settings and from the batch window alike. */
        val seams = reg(booleanPreferencesKey("seamsEnabled"))
        val blockListUpdatedAt = reg(longPreferencesKey("blockListUpdatedAt"))
        val contextMode = reg(stringPreferencesKey("contextMode"))
        /** How many lines before a page a prompt carries; [Settings.CONTEXT_LINES]. */
        val contextLines = reg(intPreferencesKey("contextLines"))
        val theme = reg(stringPreferencesKey("appTheme"))
        val themeChosen = reg(booleanPreferencesKey("themeChosen"))
        val privateTint = reg(stringPreferencesKey("privateWindowTint"))
        val pageTarget = reg(stringPreferencesKey("pageTranslateTarget"))
        val studioExportFormat = reg(stringPreferencesKey("studioExportFormat"))
        val studioExportQuality = reg(stringPreferencesKey("studioExportQuality"))
        val studioExportContent = reg(stringPreferencesKey("studioExportContent"))
        val fontFavourites = reg(stringPreferencesKey("fontFavourites"))
        /**
         * The font picks a restore could not use, as JSON: the ids the file named and the lettering each was chosen for,
         * waiting for him to download or ignore them. Empty between restores, and cleared as he decides.
         */
        val restoredFontsPending = reg(stringPreferencesKey("restoredFontsPending"))
        val qwenBackend = reg(stringPreferencesKey("qwenBackend"))
        val automaticPacks = reg(booleanPreferencesKey("automaticPacksDone"))
        val automaticModels = reg(booleanPreferencesKey("automaticModelsDone"))
        val notificationsAsked = reg(booleanPreferencesKey("notificationsAsked"))
        val downloadWifiOnly = reg(booleanPreferencesKey("downloadWifiOnly"))
        val firstDownloadsChosen = reg(booleanPreferencesKey("firstDownloadsChosen"))
        val translationNotes = reg(stringPreferencesKey("translationNotes"))
        val updateCheckedAt = reg(longPreferencesKey("updateCheckedAt"))
        val autoUpdateCheck = reg(booleanPreferencesKey("autoUpdateCheck"))
        val studioOnlyWhileCharging = reg(booleanPreferencesKey("studioOnlyWhileCharging"))
        /** Threads an on-device model may use; absent is Automatic. */
        val localCpuThreads = reg(intPreferencesKey("localCpuThreads"))
        /** How long a batch waits between two pages, in seconds; absent until he sets one. */
        val studioPageGap = reg(intPreferencesKey("studioPageGap"))
        /** How many pages a batch works between two of those waits; absent until he spaces them out. */
        val studioPageGapPages = reg(intPreferencesKey("studioPageGapPages"))
        val rateLimitPerMinuteOn = reg(booleanPreferencesKey("rateLimitPerMinuteOn"))
        val rateLimitPerMinute = reg(intPreferencesKey("rateLimitPerMinute"))
        /** Whether a run stands aside for heat and a low battery; absent until he turns it off. */
        val studioAutoPause = reg(booleanPreferencesKey("studioAutoPause"))
        val studioExportFolder = reg(stringPreferencesKey("studioExportFolder"))
        /** The Mihon library folder (a tree URI with a read-only grant). */
        val mihonTree = reg(stringPreferencesKey("mihonTreeUri"))
        /** Where a batch writes a finished chapter (a tree URI with a read and write grant). */
        val studioSaveTree = reg(stringPreferencesKey("studioSaveTreeUri"))
        /** Whether a finished chapter is a folder or one archive ([SaveFormat] name). */
        val studioSaveFormat = reg(stringPreferencesKey("studioSaveFormat"))
        val studioRunChapter = reg(longPreferencesKey("studioRunChapter"))
        /** The chapter batch being worked through; JSON, so it can grow without a schema change. */
        val studioBatch = reg(stringPreferencesKey("studioBatch"))
        /** The batches started behind a running one, in the order they wait; JSON, as the queue is. */
        val studioBatchWaiting = reg(stringPreferencesKey("studioBatchWaiting"))
        /** The chapters a batch could not finish, kept until the user deals with them; JSON, as the queue is. */
        val studioProblems = reg(stringPreferencesKey("studioProblems"))
        /** The cover picked for each series, by the series' name key; one JSON map. */
        val studioCovers = reg(stringPreferencesKey("studioCovers"))
        /** The pages the user accepted as they are, per chapter; JSON, so the page rows need no column. */
        val studioIgnoredPages = reg(stringPreferencesKey("studioIgnoredPages"))
        /** The user's own OpenAI-compatible server for the "Custom AI" engine; an address, not a secret. */
        val customBaseUrl = reg(stringPreferencesKey("customBaseUrl"))
        /** His own OpenAI-compatible servers, in his order, as JSON: the "Custom AI" engine's entries. */
        val customKeys = reg(stringPreferencesKey("customKeys"))
        val customModelLists = reg(stringPreferencesKey("customModelLists"))
        /** What each entry's model list said about thinking, per model id, and when it was read. */
        /** The addressing segment each route puts in front of its model ids, keyed by the normalised address. */
        val customRoutePrefixes = reg(stringPreferencesKey("customRoutePrefixes"))
        val customThinkingCaps = reg(stringPreferencesKey("customThinkingCaps"))
        /** What each entry learned about one model's thinking field: "<entry id>|<model id>" to the field that worked. */
        val customThinkingProfiles = reg(stringPreferencesKey("customThinkingProfiles"))
        val customThinkingCapsAt = reg(stringPreferencesKey("customThinkingCapsAt"))
        /** Which entry the app translates with, in the reader and in a batch alike; absent means the head of the order. */
        val customSelectedId = reg(stringPreferencesKey("customSelectedId"))
        /**
         * The key he had selected before a run started, so a run that moved it can put his own back when it ends.
         *
         * A key of this object like every other, not a name written beside it: the backup's coverage test reads this
         * registry, so a key made outside it is a setting no test could see and no exclusion list had to answer for.
         */
        val customSelectionBeforeRun = reg(stringPreferencesKey("customSelectionBeforeRun"))
        /** The two Custom AI selections of an older version have been merged into the one key this version uses. */
        val customSelectionMerged = reg(booleanPreferencesKey("customSelectionMerged"))
        /** The single Custom AI of an older version was written as the first entry of the list, once per install. */
        val customKeysMigrated = reg(booleanPreferencesKey("customKeysMigrated"))
        /** How many times he has picked a Custom AI key himself; a pick of his own is what frees a key that refused. */
        val customPickStamp = reg(intPreferencesKey("customPickStamp"))
        /** Whether a key that fails hands over to the next one in his order. */
        val autoSwitchCustom = reg(booleanPreferencesKey("autoSwitchCustomKeys"))
        /** The language pairs last set in Settings, newest first (`JA>EN KO>EN`). */
        val recentPairs = reg(stringPreferencesKey("recentPairs"))
        /** When From or To was last changed alone ([setSource] / [setTarget]). */
        val pairEditedAt = reg(longPreferencesKey("pairEditedAt"))
        /** A model id per engine: one key per engine, so a name that is not in [registry]. */
        fun model(id: EngineId) = stringPreferencesKey("model_" + id.name)

        /** A profile per engine and model: one key per pair, so a name that is not in [registry]. */
        fun profile(id: EngineId, model: String) = stringPreferencesKey("profile_" + id.name + "_" + model)

        /** Every setting this object stores, by name, with the key it is stored under. */
        fun every(): Map<String, Preferences.Key<*>> = registry
    }

    val settings: Flow<Settings> = dataStore.data.map { p ->
        val d = Settings()
        Settings(
            defaultSourceLang = p[K.src]?.let { enumOrNull<Lang>(it) } ?: d.defaultSourceLang,
            defaultTargetLang = p[K.tgt]?.let { enumOrNull<Lang>(it) } ?: d.defaultTargetLang,
            // The old single key is the fallback for both, so the first read after the update - before the one-time
            // split below has run - still answers with the engine he chose, never with the default.
            readerEngineId = p[K.readerEngine]?.let { enumOrNull<EngineId>(it) }
                ?: p[K.legacyEngine]?.let { enumOrNull<EngineId>(it) } ?: d.readerEngineId,
            batchEngineId = p[K.batchEngine]?.let { enumOrNull<EngineId>(it) }
                ?: p[K.legacyEngine]?.let { enumOrNull<EngineId>(it) } ?: d.batchEngineId,
            models = EngineId.entries.mapNotNull { id -> p[K.model(id)]?.let { id to it } }.toMap(),
            contextMode = p[K.contextMode]?.let { enumOrNull<ContextMode>(it) } ?: d.contextMode,
            contextLines = (p[K.contextLines] ?: d.contextLines).coerceIn(Settings.CONTEXT_LINES),
            adBlockDefault = p[K.adBlock] ?: d.adBlockDefault,
            hideAdBoxesDefault = p[K.hideAdBoxes] ?: d.hideAdBoxesDefault,
            pageCacheMb = p[K.pageCacheMb] ?: d.pageCacheMb,
            trashDays = (p[K.studioTrashDays] ?: d.trashDays).coerceIn(TRASH_DAYS),
            trashCapMb = (p[K.studioTrashCapMb] ?: d.trashCapMb).coerceIn(TRASH_CAP_MB),
            // "" is Auto, a choice like any other: only a phone that never chose (no key) reads the font saved before.
            readerFontId = when (val id = p[K.readerFont]) {
                null -> p[K.font]?.let { BubbleFont.fromName(it)?.fontId } ?: d.readerFontId
                else -> id.ifEmpty { null }
            },
            fontDialogue = p[K.fontDialogue]?.ifEmpty { null },
            fontCaption = p[K.fontCaption]?.ifEmpty { null },
            fontSfx = p[K.fontSfx]?.ifEmpty { null },
            sfxMode = p[K.sfx]?.let { enumOrNull<SfxMode>(it) } ?: d.sfxMode,
            freeTextMode = p[K.free]?.let { enumOrNull<FreeTextMode>(it) } ?: d.freeTextMode,
            patchQuality = p[K.quality] ?: d.patchQuality,
            pagePixelBudget = (p[K.pageBudget] ?: d.pagePixelBudget).coerceIn(PAGE_BUDGET_MIN, PAGE_BUDGET_MAX),
            readerPrefetch = (p[K.readerPrefetch] ?: d.readerPrefetch).coerceIn(0, READER_PREFETCH_MAX),
            prefetchWifiOnly = p[K.prefetchWifiOnly] ?: d.prefetchWifiOnly,
            prefetchChecks = p[K.prefetchChecks] ?: d.prefetchChecks,
            translateOnOpen = p[K.translateOnOpen] ?: d.translateOnOpen,
            sendImagesToEngine = p[K.sendImages] ?: d.sendImagesToEngine,
            autoGlossary = p[K.autoGlossary] ?: d.autoGlossary,
            seamsEnabled = p[K.seams] ?: d.seamsEnabled,
            blockListUpdatedAt = p[K.blockListUpdatedAt] ?: d.blockListUpdatedAt,
            appTheme = p[K.theme]?.let { AppTheme.fromId(it) } ?: d.appTheme,
            privateWindowTint = p[K.privateTint]?.let { PrivateWindowTint.fromId(it) } ?: d.privateWindowTint,
            // A theme stored before the first-run question existed is a choice already made: an update must not ask
            // someone who has been using Paper & Ink for months.
            themeChosen = p[K.themeChosen] ?: (p[K.theme] != null),
            qwenBackend = p[K.qwenBackend]?.let { enumOrNull<QwenBackend>(it) } ?: d.qwenBackend,
            localCpuThreads = CpuThreads.stored(p[K.localCpuThreads]),
            // A phone that stored the old default as a value is moved to the new one; a note he wrote himself is his.
            translationNotes = TranslationNotes.current(p[K.translationNotes]),
            autoUpdateCheck = p[K.autoUpdateCheck] ?: d.autoUpdateCheck,
            studioOnlyWhileCharging = p[K.studioOnlyWhileCharging] ?: d.studioOnlyWhileCharging,
            studioPageGapSeconds = (p[K.studioPageGap] ?: d.studioPageGapSeconds).coerceIn(STUDIO_PAGE_GAP_SECONDS),
            studioPageGapPages = (p[K.studioPageGapPages] ?: d.studioPageGapPages).coerceIn(STUDIO_PAGE_GAP_PAGES),
            rateLimitPerMinuteOn = p[K.rateLimitPerMinuteOn] ?: d.rateLimitPerMinuteOn,
            rateLimitPerMinute = (p[K.rateLimitPerMinute] ?: d.rateLimitPerMinute).coerceIn(RATE_LIMIT_PER_MINUTE),
            studioAutoPause = p[K.studioAutoPause] ?: d.studioAutoPause,
            studioExportFolder = p[K.studioExportFolder]?.takeIf { it.isNotBlank() },
            mihonTreeUri = p[K.mihonTree]?.takeIf { it.isNotBlank() },
            studioSaveTreeUri = p[K.studioSaveTree]?.takeIf { it.isNotBlank() },
            studioSaveFormat = p[K.studioSaveFormat]?.let { enumOrNull<SaveFormat>(it) } ?: d.studioSaveFormat,
            downloadWifiOnly = p[K.downloadWifiOnly] ?: d.downloadWifiOnly,
            customBaseUrl = p[K.customBaseUrl] ?: d.customBaseUrl,
            customKeys = customKeysOf(p[K.customKeys]),
            customPickStamp = p[K.customPickStamp] ?: 0,
            customModels = customModelsOf(p[K.customModelLists]),
            customThinkingCaps = customThinkingCapsOf(p[K.customThinkingCaps]),
            customRoutePrefixes = customRoutePrefixesOf(p[K.customRoutePrefixes]),
            customThinkingCapsAt = customThinkingCapsAtOf(p[K.customThinkingCapsAt]),
            customThinkingProfiles = stringMapOf(p[K.customThinkingProfiles]),
            customSelectedId = p[K.customSelectedId]?.takeIf { it.isNotBlank() },
            autoSwitchCustomKeys = p[K.autoSwitchCustom] ?: d.autoSwitchCustomKeys,
        )
    }

    /**
     * The entries as stored, or none when the write cannot be read (an older or corrupt value): an unreadable list must
     * not take the app down, and the engine falls back to the single address an older version left behind.
     */
    /** The last model list each entry answered with; a value this version cannot read is no list, never a crash. */
    private fun customRoutePrefixesOf(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching { customThinkingCapsJson.decodeFromString<Map<String, String>>(raw) }.getOrDefault(emptyMap())
    }

    /**
     * Keeps the addressing segment a route taught us, and - the first time that route teaches one - rewrites the ids
     * already saved for that route into their base form, so stored, displayed and sent agree from then on.
     *
     * A route that taught nothing never reaches here, and an entry saved for a different address is not touched: the
     * shape is a fact about one route, not about the app.
     */
    suspend fun setCustomRoutePrefix(route: String, prefix: String, routeTemplate: String? = null) {
        if (route.isBlank() || prefix.isBlank()) return
        // Ids already saved are rewritten only where the route's own template puts the segment back, so a rewrite can
        // never change which model is called. A compatible route has no template and keeps every id as it was.
        val rewrite = routeTemplate != null && com.smnexstudio.panelglass.core.model.RoutePrefix.fromTemplate(routeTemplate) == prefix
        dataStore.edit { p ->
            val all = customRoutePrefixesOf(p[K.customRoutePrefixes]).toMutableMap()
            if (all[route] == prefix) return@edit
            all[route] = prefix
            p[K.customRoutePrefixes] = customThinkingCapsJson.encodeToString(all)
            if (!rewrite) return@edit
            val list = customKeysOf(p[K.customKeys])
            val base = list.map { entry ->
                if (entry.baseUrl == route) entry.copy(model = com.smnexstudio.panelglass.core.model.RoutePrefix.base(entry.model, prefix)) else entry
            }
            if (base != list) p[K.customKeys] = customKeysJson.encodeToString(base)
        }
    }

    private fun customThinkingCapsOf(raw: String?): Map<String, Map<String, String>> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching { customThinkingCapsJson.decodeFromString<Map<String, Map<String, String>>>(raw) }.getOrDefault(emptyMap())
    }

    private fun customThinkingCapsAtOf(raw: String?): Map<String, Long> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching { customThinkingCapsJson.decodeFromString<Map<String, Long>>(raw) }.getOrDefault(emptyMap())
    }

    private fun customModelsOf(raw: String?): Map<String, List<String>> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching { customModelListsJson.decodeFromString<Map<String, List<String>>>(raw) }
            .getOrDefault(emptyMap())
    }

    private fun customKeysOf(raw: String?): List<CustomAiEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { CustomAiEntry.numbered(customKeysJson.decodeFromString<List<CustomAiEntry>>(raw)) }
            .getOrDefault(emptyList())
            .filter { it.id.isNotBlank() && it.baseUrl.isNotBlank() }
            .distinctBy { it.id }
            .take(CustomAiEntry.MAX)
    }

    suspend fun current(): Settings = settings.first()

    suspend fun setDefaultSourceLang(v: Lang) { dataStore.edit { it[K.src] = v.name } }
    suspend fun setDefaultTargetLang(v: Lang) { dataStore.edit { it[K.tgt] = v.name } }

    /**
     * Sets both languages in one write and remembers the pair at the front of [recentPairs] (Settings › Languages:
     * From / To, the swap button, a recent pair). A pair with the same language on both sides is not remembered.
     */
    suspend fun setLanguages(src: Lang, tgt: Lang) {
        dataStore.edit { p ->
            p[K.src] = src.name
            p[K.tgt] = tgt.name
            if (src != tgt) p[K.recentPairs] = pairsText(listOf(src to tgt) + pairs(p[K.recentPairs]).filter { it != src to tgt })
            p.remove(K.pairEditedAt) // a whole pair chosen at once: the next one-sided pick starts a new entry
        }
    }

    /** Up to [MAX_RECENT_PAIRS] language pairs, newest first; unknown or broken entries are skipped. */
    val recentPairs: Flow<List<Pair<Lang, Lang>>> = dataStore.data.map { pairs(it[K.recentPairs]) }

    /** The clock for [setSource] / [setTarget]; swapped in tests. */
    internal var now: () -> Long = System::currentTimeMillis

    /** Sets From alone; see [setOneSide]. */
    suspend fun setSource(v: Lang) = setOneSide(src = v, tgt = null)

    /** Sets To alone; see [setOneSide]. */
    suspend fun setTarget(v: Lang) = setOneSide(src = null, tgt = v)

    /**
     * One side of the pair, read and written in one edit, so two quick picks never undo each other. Changing From
     * then To (JA>EN to KO>FR) passes through KO>EN, which the user never chose: a one-sided change within
     * [PAIR_EDIT_WINDOW_MS] of the last one replaces the pair that one added instead of adding another.
     */
    private suspend fun setOneSide(src: Lang?, tgt: Lang?) {
        dataStore.edit { p ->
            val s = src ?: p[K.src]?.let { enumOrNull<Lang>(it) } ?: Settings().defaultSourceLang
            val t = tgt ?: p[K.tgt]?.let { enumOrNull<Lang>(it) } ?: Settings().defaultTargetLang
            p[K.src] = s.name
            p[K.tgt] = t.name
            val at = now()
            val recent = pairs(p[K.recentPairs])
            val continuing = at - (p[K.pairEditedAt] ?: Long.MIN_VALUE / 2) in 0..PAIR_EDIT_WINDOW_MS
            val kept = if (continuing) recent.drop(1) else recent
            if (s != t) p[K.recentPairs] = pairsText(listOf(s to t) + kept.filter { it != s to t })
            p[K.pairEditedAt] = at
        }
    }

    private fun pairs(raw: String?): List<Pair<Lang, Lang>> = raw.orEmpty().split(' ').mapNotNull { item ->
        val (a, b) = item.split('>').takeIf { it.size == 2 } ?: return@mapNotNull null
        val src = enumOrNull<Lang>(a) ?: return@mapNotNull null
        val tgt = enumOrNull<Lang>(b) ?: return@mapNotNull null
        src to tgt
    }.distinct().take(MAX_RECENT_PAIRS)

    private fun pairsText(list: List<Pair<Lang, Lang>>) = list.take(MAX_RECENT_PAIRS).joinToString(" ") { "${it.first.name}>${it.second.name}" }
    /** The engine the reader translates pages with. */
    suspend fun setReaderEngine(v: EngineId) { dataStore.edit { it[K.readerEngine] = v.name } }

    /** The engine a Studio batch translates with. */
    suspend fun setBatchEngine(v: EngineId) { dataStore.edit { it[K.batchEngine] = v.name } }

    /** The engine one of the two choices is set to; the screen names the choice it is changing. */
    suspend fun setEngine(target: EngineTarget, v: EngineId) = when (target) {
        EngineTarget.BROWSING -> setReaderEngine(v)
        EngineTarget.BATCHES -> setBatchEngine(v)
    }

    /**
     * Both choices at once, for the start-up migration that carries a choice made when there was only one (see
     * [splitEngineChoice]): what he picked before the split is what both read afterwards.
     */
    suspend fun setBothEngines(v: EngineId) {
        dataStore.edit { p ->
            p[K.readerEngine] = v.name
            p[K.batchEngine] = v.name
        }
    }
    suspend fun setAdBlockDefault(v: Boolean) { dataStore.edit { it[K.adBlock] = v } }

    /** Hiding the boxes a page draws, for every site that has no opinion of its own. */
    suspend fun setHideAdBoxesDefault(v: Boolean) { dataStore.edit { it[K.hideAdBoxes] = v } }

    /** The page cache cap he picked on Settings › Storage, kept inside what that page offers. */
    suspend fun setPageCacheMb(mb: Int) { dataStore.edit { it[K.pageCacheMb] = mb.coerceIn(PAGE_CACHE_MB) } }

    /** How long the Studio's trash keeps a deleted thing, kept inside what Settings › Studio offers. */
    suspend fun setStudioTrashDays(days: Int) { dataStore.edit { it[K.studioTrashDays] = days.coerceIn(TRASH_DAYS) } }

    /** What the Studio's trash may hold in all, in MB, kept inside what Settings › Studio offers. */
    suspend fun setStudioTrashCapMb(mb: Int) { dataStore.edit { it[K.studioTrashCapMb] = mb.coerceIn(TRASH_CAP_MB) } }
    /** The reader's font, a Studio font id; null for Auto. */
    suspend fun setReaderFont(id: String?) { dataStore.edit { it[K.readerFont] = id.orEmpty() } }
    suspend fun setBlockListUpdatedAt(v: Long) { dataStore.edit { it[K.blockListUpdatedAt] = v } }
    /** Stores the chosen theme, and remembers that a choice has been made, so the first-run question is not asked twice. */
    suspend fun setAppTheme(v: AppTheme) {
        dataStore.edit {
            it[K.theme] = v.id
            it[K.themeChosen] = true
        }
    }
    /** Stores the night the private window is drawn in; it is a colour of its own, not a theme. */
    suspend fun setPrivateWindowTint(v: PrivateWindowTint) { dataStore.edit { it[K.privateTint] = v.id } }
    suspend fun setQwenBackend(v: QwenBackend) { dataStore.edit { it[K.qwenBackend] = v.name } }

    /** Threads an on-device model may use; null is Automatic, which is the key being absent rather than a number. */
    suspend fun setLocalCpuThreads(v: Int?) {
        dataStore.edit { p ->
            val count = CpuThreads.stored(v)
            if (count == null) p.remove(K.localCpuThreads) else p[K.localCpuThreads] = count
        }
    }
    /** When GitHub was last asked for a newer release (the daily check). */
    suspend fun updateCheckedAt(): Long = dataStore.data.first()[K.updateCheckedAt] ?: 0L
    suspend fun setUpdateCheckedAt(v: Long) { dataStore.edit { it[K.updateCheckedAt] = v } }

    suspend fun setAutoUpdateCheck(v: Boolean) { dataStore.edit { it[K.autoUpdateCheck] = v } }

    /** How the reader treats sound effects; read since the start, but nothing could set it before. */
    suspend fun setSfxMode(v: SfxMode) { dataStore.edit { it[K.sfx] = v.name } }

    /** How many lines before a page the engines are given, kept inside what Settings offers (0 is none). */
    suspend fun setContextLines(lines: Int) { dataStore.edit { it[K.contextLines] = lines.coerceIn(Settings.CONTEXT_LINES) } }

    /** The Studio's font for one text type; null or blank is Auto, which the key stores as "". */
    suspend fun setFontFor(role: FontRole, id: String?) {
        val key = when (role) {
            FontRole.DIALOGUE -> K.fontDialogue
            FontRole.CAPTION -> K.fontCaption
            FontRole.SFX -> K.fontSfx
        }
        dataStore.edit { it[key] = id.orEmpty() }
    }
    suspend fun setTranslationNotes(v: String) {
        dataStore.edit { it[K.translationNotes] = v.trim().take(TranslationNotes.MAX_CHARS) }
    }

    /** The reader's "Translate page" target, an ML Kit language tag; English until the user picks another. */
    suspend fun pageTranslateTarget(): String = dataStore.data.first()[K.pageTarget] ?: "en"
    suspend fun setPageTranslateTarget(tag: String) { dataStore.edit { it[K.pageTarget] = tag } }
    /** [pageTranslateTarget] as it changes (Settings › Reader). */
    val pageTranslateTargetFlow: Flow<String> = dataStore.data.map { it[K.pageTarget] ?: "en" }

    /** The Studio's last export format (an enum name the Studio owns); null until the first choice. */
    suspend fun studioExportFormat(): String? = dataStore.data.first()[K.studioExportFormat]
    suspend fun setStudioExportFormat(name: String) { dataStore.edit { it[K.studioExportFormat] = name } }

    suspend fun studioExportQuality(): String? = dataStore.data.first()[K.studioExportQuality]
    suspend fun setStudioExportQuality(name: String) { dataStore.edit { it[K.studioExportQuality] = name } }

    /** The rendered patch quality, 0..100 (100 is lossless); the value a chapter's run reads when it starts. */
    suspend fun setPatchQuality(v: Int) { dataStore.edit { it[K.quality] = v.coerceIn(0, 100) } }

    /**
     * The page pixel budget: a page bigger than this is halved before detection. Clamped to what the app allows, so a
     * value can never be set high enough to decode a page the phone cannot hold.
     */
    suspend fun setPagePixelBudget(v: Int) { dataStore.edit { it[K.pageBudget] = v.coerceIn(PAGE_BUDGET_MIN, PAGE_BUDGET_MAX) } }

    /** Prepare-ahead budget in screens; 0 is off, and nothing above the shared ceiling is stored. */
    suspend fun setReaderPrefetch(v: Int) { dataStore.edit { it[K.readerPrefetch] = v.coerceIn(0, READER_PREFETCH_MAX) } }

    /**
     * Whether prepare-ahead may run on a metered connection ([Settings.prefetchWifiOnly]). Off is "always": it runs on
     * whatever the phone is on, which is what he picked. The page on screen is never affected either way.
     */
    suspend fun setPrefetchWifiOnly(v: Boolean) { dataStore.edit { it[K.prefetchWifiOnly] = v } }

    /**
     * Whether a page he opens starts translating by itself, for every site rather than one at a time.
     *
     * Off unless he turns it on: on, a page spends tokens the moment it is opened, which is a cost he has to ask for.
     */
    suspend fun setTranslateOnOpen(v: Boolean) { dataStore.edit { it[K.translateOnOpen] = v } }

    /**
     * Whether a vision engine is sent the page's pictures instead of its text ([Settings.sendImagesToEngine]).
     *
     * Off is the cheaper mode and the default: the on-device OCR reads the lettering and the engine is sent the lines.
     */
    suspend fun setSendImagesToEngine(v: Boolean) { dataStore.edit { it[K.sendImages] = v } }

    /**
     * Whether the automatic glossary build runs after a finished chapter ([Settings.autoGlossary]).
     *
     * Off stops the run and nothing else: the terms already stored stay, an entry he wrote stays his, and the Studio's
     * own build is a press he makes and is never gated by this.
     */
    suspend fun setAutoGlossary(v: Boolean) { dataStore.edit { it[K.autoGlossary] = v } }

    /** The seam feature's one switch: the same value whichever of the two places it is set from. */
    suspend fun setSeamsEnabled(v: Boolean) { dataStore.edit { it[K.seams] = v } }

    /**
     * Records what the prepare-ahead check found for [host] on [engineId] at [scale], replacing any earlier record for
     * that same combination and leaving other combinations alone. A site can therefore pass under one engine and still
     * be checked again under another rather than inheriting an answer it did not earn.
     */

    /**
     * Trims [checks] to the newest [MAX_PREFETCH_CHECKS_PER_HOST_ENGINE] records for one site and engine.
     *
     * A stored record carries no time of its own, so "newest" is read as "closest to the zoom just written": that is the
     * record the next page at this zoom will actually ask for, and the ones it drops are the zooms he has moved away
     * from. Records for other sites or other engines are never touched.
     */
    private fun cappedForHostEngine(checks: Set<String>, host: String, engineId: String, scale: Float): Set<String> {
        val prefix = "$host|$engineId|"
        val mine = checks.filter { it.startsWith(prefix) }
        if (mine.size <= MAX_PREFETCH_CHECKS_PER_HOST_ENGINE) return checks
        val keep = mine
            .sortedBy { entry ->
                val key = entry.split('|').getOrNull(2)
                kotlin.math.abs((key?.toFloatOrNull() ?: Float.MAX_VALUE) - scale)
            }
            .take(MAX_PREFETCH_CHECKS_PER_HOST_ENGINE)
            .toSet()
        return checks.filterNot { it.startsWith(prefix) }.toSet() + keep
    }

    suspend fun setPrefetchVerdict(host: String, engineId: String, scale: Float, agrees: Boolean) {
        if (host.isBlank()) return
        val entry = prefetchEntry(host, engineId, scale, agrees)
        val stale = "$host|$engineId|" + prefetchScaleKey(scale) + "|"
        dataStore.edit { p ->
            // Only this family's words are replaced: the hidden-window verdict is a different answer to a different
            // question and must survive an identity check landing later on the same config.
            val checks = (p[K.prefetchChecks] ?: emptySet())
                .filterNot { it.startsWith(stale) && it.substringAfterLast('|') in IDENTITY_VERDICT_WORDS }
                .toSet() + entry
            p[K.prefetchChecks] = cappedForHostEngine(checks, host, engineId, scale)
        }
    }

    /**
     * Records that this site has nothing to fetch, which replaces the identity verdict for that config: the same
     * question ("can prepare-ahead work here?") has a third answer, and only this one is offered the hidden window.
     */
    suspend fun setNoFetchVerdict(host: String, engineId: String, scale: Float) {
        if (host.isBlank()) return
        val entry = noFetchEntry(host, engineId, scale)
        val stale = "$host|$engineId|" + prefetchScaleKey(scale) + "|"
        dataStore.edit { p ->
            val checks = (p[K.prefetchChecks] ?: emptySet())
                .filterNot { it.startsWith(stale) && it.substringAfterLast('|') in IDENTITY_VERDICT_WORDS }
                .toSet() + entry
            p[K.prefetchChecks] = cappedForHostEngine(checks, host, engineId, scale)
        }
    }

    /**
     * Records what the hidden-window check found for [host] on [engineId] at [scale], replacing any earlier one for that
     * same combination and leaving the identity verdict alone.
     */
    suspend fun setOffscreenVerdict(host: String, engineId: String, scale: Float, agrees: Boolean) {
        if (host.isBlank()) return
        val entry = offscreenEntry(host, engineId, scale, agrees)
        val stale = "$host|$engineId|" + prefetchScaleKey(scale) + "|"
        dataStore.edit { p ->
            val checks = (p[K.prefetchChecks] ?: emptySet())
                .filterNot { it.startsWith(stale) && it.substringAfterLast('|') in OFFSCREEN_VERDICT_WORDS }
                .toSet() + entry
            p[K.prefetchChecks] = cappedForHostEngine(checks, host, engineId, scale)
        }
    }

    /**
     * Forgets every prepare-ahead answer recorded for one site on one engine at one zoom, so the reader can ask the
     * question again instead of living with an answer about a page that has since changed.
     *
     * All three families go, because they are the same question asked three ways - can the page image be fetched, do
     * the two translations agree, does the hidden window work here - and a reader who asks again is asking about the
     * page in front of him, not about one of the three.
     */
    suspend fun forgetVerdictsHere(host: String, engineId: String, scale: Float) {
        if (host.isBlank()) return
        val stale = "$host|$engineId|" + prefetchScaleKey(scale) + "|"
        dataStore.edit { p ->
            val checks = p[K.prefetchChecks] ?: return@edit
            val kept = checks.filterNot { it.startsWith(stale) }.toSet()
            if (kept.size == checks.size) return@edit
            if (kept.isEmpty()) p.remove(K.prefetchChecks) else p[K.prefetchChecks] = kept
        }
    }

    /**
     * Forgets every prepare-ahead verdict recorded for [host], because the site it was about is gone.
     *
     * The verdicts are answers about one host's pages - "can prepare-ahead work here?" - kept as one set of strings
     * keyed by host, engine, zoom and word. Nothing opens a deleted site's pages again, so its answers are about
     * nothing, and left behind they would keep a host the reader no longer visits in the settings for good.
     */
    suspend fun forgetPrefetchVerdicts(host: String) {
        if (host.isBlank()) return
        // A record's host is the one the page was served from, and a saved site's host drops a leading `www.`: the reader
        // writes `www.one.example` and the site says `one.example`. Matching only the site's own spelling left the answers
        // behind for every site saved with `www.`, which is most of them, so the two spellings are one site here.
        val site = NavigationAllowList.siteOf(host)
        dataStore.edit { p ->
            val checks = p[K.prefetchChecks] ?: return@edit
            val kept = checks.filterNot { NavigationAllowList.siteOf(it.substringBefore('|')) == site }.toSet()
            if (kept.size == checks.size) return@edit
            if (kept.isEmpty()) p.remove(K.prefetchChecks) else p[K.prefetchChecks] = kept
        }
    }

    suspend fun setStudioOnlyWhileCharging(v: Boolean) { dataStore.edit { it[K.studioOnlyWhileCharging] = v } }

    /** How long a batch waits between two pages, kept inside what Settings › Studio offers. */
    suspend fun setStudioPageGapSeconds(v: Int) { dataStore.edit { it[K.studioPageGap] = v.coerceIn(STUDIO_PAGE_GAP_SECONDS) } }

    /**
     * How many pages a batch works between two of those waits, kept inside what Settings › Studio offers: 0 and below
     * are a wait after every page, and so is anything past the last choice.
     */
    suspend fun setStudioPageGapPages(v: Int) { dataStore.edit { it[K.studioPageGapPages] = v.coerceIn(STUDIO_PAGE_GAP_PAGES) } }

    /** The per-minute call limit: the switch, and how many calls a minute it allows while it is on. */
    suspend fun setRateLimitPerMinuteOn(on: Boolean) { dataStore.edit { it[K.rateLimitPerMinuteOn] = on } }

    suspend fun setRateLimitPerMinute(v: Int) { dataStore.edit { it[K.rateLimitPerMinute] = v.coerceIn(RATE_LIMIT_PER_MINUTE) } }

    /** Whether a run stands aside while the phone is too hot or the battery is low. */
    suspend fun setStudioAutoPause(v: Boolean) { dataStore.edit { it[K.studioAutoPause] = v } }

    /** The Studio's default export folder (a persisted tree URI); null goes back to `Download/Panelglass`. */
    suspend fun setStudioExportFolder(uri: String?) {
        dataStore.edit { p -> if (uri.isNullOrBlank()) p.remove(K.studioExportFolder) else p[K.studioExportFolder] = uri }
    }

    /** The Mihon library folder the user picked; null forgets it (the grant is dropped separately). */
    suspend fun setMihonTreeUri(uri: String?) {
        dataStore.edit { p -> if (uri.isNullOrBlank()) p.remove(K.mihonTree) else p[K.mihonTree] = uri }
    }

    /**
     * Where a batch writes a finished chapter, as a tree URI the app holds read and write access to; null until the
     * user picks one. Kept apart from [setMihonTreeUri] because that grant is read-only, so a batch never writes into
     * a folder it was only allowed to read.
     */
    suspend fun setStudioSaveTreeUri(uri: String?) {
        dataStore.edit { p -> if (uri.isNullOrBlank()) p.remove(K.studioSaveTree) else p[K.studioSaveTree] = uri }
    }

    /** Whether a finished chapter is written as a folder or as one archive. */
    suspend fun setStudioSaveFormat(format: SaveFormat) {
        dataStore.edit { it[K.studioSaveFormat] = format.name }
    }

    /**
     * The chapter a Studio run is working on, kept until the run ends, so a run the system stopped (the app killed)
     * carries on at the next start; null when none is.
     */
    suspend fun studioRunChapter(): Long? = dataStore.data.first()[K.studioRunChapter]
    suspend fun setStudioRunChapter(id: Long?) {
        dataStore.edit { if (id == null) it.remove(K.studioRunChapter) else it[K.studioRunChapter] = id }
    }

    /**
     * Forgets the run on chapter [id], and only while the record still names that chapter.
     *
     * A run that ends clears its own record, but another chapter may have started behind it and written its own id by
     * then: clearing the key outright took that chapter's record with it, so the "continue where it stopped" prompt
     * never appeared for the run that was actually interrupted. The check and the removal are one edit, so a record
     * written between them is never dropped.
     */
    suspend fun clearStudioRunChapter(id: Long) {
        dataStore.edit { if (it[K.studioRunChapter] == id) it.remove(K.studioRunChapter) }
    }

    /**
     * The chapter batch the Studio is working through, or null when there is none. Stored as JSON in DataStore so a
     * batch outlives the process without a database schema change, and so the queue can gain fields later.
     */
    suspend fun studioBatch(): BatchQueue? = dataStore.data.first()[K.studioBatch]?.let(::batchOf)

    /** The batch record as it changes: what a chapter row reads to mark a chapter its last batch was stopped on. */
    fun studioBatchFlow(): Flow<BatchQueue?> = dataStore.data.map { it[K.studioBatch]?.let(::batchOf) }

    suspend fun setStudioBatch(queue: BatchQueue?) {
        dataStore.edit { p ->
            if (queue == null) p.remove(K.studioBatch) else p[K.studioBatch] = batchJson.encodeToString(BatchQueue.serializer(), queue)
        }
    }

    /**
     * The batches started behind a running one, oldest first, or empty when none is waiting.
     *
     * Kept beside the queue and in the same shape: a batch he started is work he asked for, and the list used to live
     * in memory alone, so a process kill dropped every one of them without a trace.
     */
    suspend fun studioBatchWaiting(): List<BatchQueue> =
        dataStore.data.first()[K.studioBatchWaiting]?.let { raw ->
            runCatching { batchJson.decodeFromString(ListSerializer(BatchQueue.serializer()), raw) }.getOrDefault(emptyList())
        }.orEmpty()

    suspend fun setStudioBatchWaiting(queues: List<BatchQueue>) {
        dataStore.edit { p ->
            if (queues.isEmpty()) p.remove(K.studioBatchWaiting)
            else p[K.studioBatchWaiting] = batchJson.encodeToString(ListSerializer(BatchQueue.serializer()), queues)
        }
    }

    /**
     * The chapters a batch could not finish, newest first, kept until the user deals with them. They outlive the batch
     * that raised them: a batch dismissed from the screen still left work that has to be seen and answered.
     */
    suspend fun studioProblems(): List<BatchProblem> = problemsOf(dataStore.data.first())

    /**
     * Replaces the whole list. For the callers that answer it in one go; a screen that adds or takes off one row uses
     * [addProblem] or [dropProblem], which read the list inside their own edit instead of before it.
     */
    suspend fun setStudioProblems(problems: List<BatchProblem>) {
        dataStore.edit { p -> putProblems(p, problems) }
    }

    /**
     * Puts [problem] at the top of the list, dropping what [replaces] says it has already been said by, in one edit.
     *
     * The decode, the filter and the encode all happen inside that one [dataStore.edit]. Read-modify-write across two
     * operations let a chapter's failure and a dismissal that landed together each start from the list the other had
     * already changed, and the later write put back what the earlier one had just taken off: a failed chapter vanished
     * from the sheet, or a row he had already answered came back.
     */
    suspend fun addProblem(problem: BatchProblem, replaces: (BatchProblem) -> Boolean = { it.sameAs(problem) }) {
        addProblems(listOf(problem), replaces)
    }

    /** [addProblem] for several rows at once, in the same single edit. */
    suspend fun addProblems(problems: List<BatchProblem>, replaces: (BatchProblem) -> Boolean) {
        if (problems.isEmpty()) return
        dataStore.edit { p -> putProblems(p, problems + problemsOf(p).filterNot(replaces)) }
    }

    /** Takes off the list every row [removes] names, in one edit; everything else on it is left as it is. */
    suspend fun dropProblem(removes: (BatchProblem) -> Boolean) {
        dataStore.edit { p ->
            val known = problemsOf(p)
            val kept = known.filterNot(removes)
            if (kept.size != known.size) putProblems(p, kept)
        }
    }

    private fun problemsOf(p: Preferences): List<BatchProblem> =
        p[K.studioProblems]?.let { json ->
            runCatching { batchJson.decodeFromString(ListSerializer(BatchProblem.serializer()), json) }.getOrDefault(emptyList())
        } ?: emptyList()

    /**
     * Writes [problems] newest first, and only the newest [MAX_STUDIO_PROBLEMS] of them: the list is answered from the
     * top, and the ones beyond that are old enough that he has already moved on from the series that raised them.
     */
    private fun putProblems(p: MutablePreferences, problems: List<BatchProblem>) {
        val kept = problems.take(MAX_STUDIO_PROBLEMS)
        if (kept.isEmpty()) p.remove(K.studioProblems)
        else p[K.studioProblems] = batchJson.encodeToString(ListSerializer(BatchProblem.serializer()), kept)
    }

    /** [studioProblems] as it changes: the Studio's screens follow it to show the item and hide it once it is dealt with. */
    val studioProblemsFlow: Flow<List<BatchProblem>> = dataStore.data.map(::problemsOf)

    /** The cover the user picked for the series whose name key is [key], or null when he has not picked one. */
    suspend fun studioCover(key: String): String? = studioCovers().byKey[key]

    private suspend fun studioCovers(): StudioCovers =
        dataStore.data.first()[K.studioCovers]?.let { json ->
            runCatching { batchJson.decodeFromString(StudioCovers.serializer(), json) }.getOrDefault(StudioCovers())
        } ?: StudioCovers()

    /** Remembers [uri] as the series' cover, or forgets it when [uri] is null; the rest of the map is left alone. */
    suspend fun setStudioCover(key: String, uri: String?) {
        dataStore.edit { p ->
            val current = p[K.studioCovers]?.let { json ->
                runCatching { batchJson.decodeFromString(StudioCovers.serializer(), json) }.getOrDefault(StudioCovers())
            } ?: StudioCovers()
            val next = if (uri == null) current.byKey - key else current.byKey + (key to uri)
            if (next.isEmpty()) p.remove(K.studioCovers)
            else p[K.studioCovers] = batchJson.encodeToString(StudioCovers.serializer(), StudioCovers(next))
        }
    }

    /**
     * The pages the user accepted as they are, per chapter: a page in here is not a page that failed, and a run that
     * only failed on pages in here finishes, so its chapter is written.
     */
    suspend fun studioIgnoredPages(): StudioIgnoredPages =
        dataStore.data.first()[K.studioIgnoredPages]?.let { json ->
            runCatching { batchJson.decodeFromString(StudioIgnoredPages.serializer(), json) }.getOrDefault(StudioIgnoredPages())
        } ?: StudioIgnoredPages()

    /** The ignored pages as they change: a chapter row reads this to mark a chapter written with pages left as they are. */
    fun studioIgnoredPagesFlow(): Flow<StudioIgnoredPages> = dataStore.data.map { p ->
        p[K.studioIgnoredPages]?.let { json ->
            runCatching { batchJson.decodeFromString(StudioIgnoredPages.serializer(), json) }.getOrDefault(StudioIgnoredPages())
        } ?: StudioIgnoredPages()
    }

    /** Accepts [pageIds] of [chapterId] as they are, on top of whatever was accepted there before. */
    suspend fun ignoreStudioPages(chapterId: Long, pageIds: Collection<Long>) {
        if (pageIds.isEmpty()) return
        dataStore.edit { p ->
            val current = p[K.studioIgnoredPages]?.let { json ->
                runCatching { batchJson.decodeFromString(StudioIgnoredPages.serializer(), json) }.getOrDefault(StudioIgnoredPages())
            } ?: StudioIgnoredPages()
            val next = current.plus(chapterId, pageIds)
            p[K.studioIgnoredPages] = batchJson.encodeToString(StudioIgnoredPages.serializer(), next)
        }
    }

    /**
     * Forgets the ignore on [pageIds] of [chapterId], or on the whole chapter when [pageIds] is null. A retry calls this
     * for the pages it is about to redo, so a page that failed once is attempted again rather than skipped for good.
     */
    suspend fun clearStudioIgnoredPages(chapterId: Long, pageIds: Collection<Long>? = null) {
        dataStore.edit { p ->
            val current = p[K.studioIgnoredPages]?.let { json ->
                runCatching { batchJson.decodeFromString(StudioIgnoredPages.serializer(), json) }.getOrDefault(StudioIgnoredPages())
            } ?: StudioIgnoredPages()
            val next = current.minus(chapterId, pageIds)
            if (next.byChapter.isEmpty()) p.remove(K.studioIgnoredPages)
            else p[K.studioIgnoredPages] = batchJson.encodeToString(StudioIgnoredPages.serializer(), next)
        }
    }

    // Unused: the run service follows StudioBatchRunner's queue, not this; kept as the read-only view of the record.
    val studioBatchFlow: Flow<BatchQueue?> = dataStore.data.map { it[K.studioBatch]?.let(::batchOf) }

    /** What the Studio last exported: the translated pages or the clean ones (`ExportContent` name). */
    suspend fun studioExportContent(): String? = dataStore.data.first()[K.studioExportContent]
    suspend fun setStudioExportContent(name: String) { dataStore.edit { it[K.studioExportContent] = name } }

    /** The Studio's favourite fonts, in the order they were starred (ids shared by bundled and user fonts). */
    val fontFavourites: Flow<List<String>> = dataStore.data.map { p -> favourites(p[K.fontFavourites]) }

    /** Stars [id], or unstars it when it is a favourite already. */
    suspend fun toggleFontFavourite(id: String) {
        dataStore.edit { p ->
            val list = favourites(p[K.fontFavourites])
            p[K.fontFavourites] = (if (id in list) list - id else list + id).joinToString(FAV_SEP)
        }
    }

    private fun favourites(raw: String?): List<String> = raw?.split(FAV_SEP)?.filter { it.isNotBlank() }.orEmpty()

    /**
     * Forgets a deleted Studio font wherever a chosen font is remembered: the favourite star, the reader's font, and the
     * font each text type was given. Left behind, the id reads as a font that exists in settings and nowhere else, so
     * the reader asks for it, gets nothing, and the row shows a choice he can no longer see.
     */
    suspend fun forgetFont(id: String) {
        if (id.isBlank()) return
        dataStore.edit { p ->
            val list = favourites(p[K.fontFavourites])
            if (id in list) p[K.fontFavourites] = (list - id).joinToString(FAV_SEP)
            // "" is Auto, a choice of its own. Removing the key would send the reader back to the font saved before the
            // catalogue existed (`bubbleFont`), so deleting a font would quietly change the lettering to an older one
            // instead of leaving it to the language's default.
            if (p[K.readerFont] == id) p[K.readerFont] = ""
            for (key in listOf(K.fontDialogue, K.fontCaption, K.fontSfx)) {
                if (p[key] == id) p.remove(key)
            }
        }
    }

    /**
     * The font picks a restore could not use, waiting for him to download or ignore each one.
     *
     * Empty when a restore found nothing missing, and cleared as he decides, so the Backup page only shows its row while
     * there is something to answer. Kept in the store rather than in the screen, because a process death between the
     * restore and his decision must not lose the offer.
     */
    val restoredFontsPending: Flow<List<RestoredFont>> = dataStore.data.map { p -> pendingFontsOf(p[K.restoredFontsPending]) }

    /** Replaces the list a restore leaves behind; an empty one clears the key. */
    suspend fun setPendingFonts(fonts: List<RestoredFont>) {
        dataStore.edit { p ->
            if (fonts.isEmpty()) p.remove(K.restoredFontsPending)
            else p[K.restoredFontsPending] = pendingFontsJson.encodeToString(ListSerializer(RestoredFont.serializer()), fonts)
        }
    }

    /** Takes one decided pick off the list: downloaded, ignored, or gone with a family the catalogue no longer has. */
    suspend fun dropPendingFont(font: RestoredFont) {
        dataStore.edit { p ->
            val left = pendingFontsOf(p[K.restoredFontsPending]).filterNot { it == font }
            if (left.isEmpty()) p.remove(K.restoredFontsPending)
            else p[K.restoredFontsPending] = pendingFontsJson.encodeToString(ListSerializer(RestoredFont.serializer()), left)
        }
    }

    /** A list written by a version that knew other fields reads as far as this one understands it. */
    private fun pendingFontsOf(raw: String?): List<RestoredFont> =
        raw?.takeIf { it.isNotBlank() }
            ?.let { runCatching { pendingFontsJson.decodeFromString(ListSerializer(RestoredFont.serializer()), it) }.getOrNull() }
            .orEmpty()

    /**
     * Removes the keys renamed or removed features left in the store, once per install.
     *
     * The request profiles are the wide one: the first ladder wrote one per model under `profile_<engine>_<model>`, the
     * ladder that replaced it appends `|v2` to the model, so every profile without that suffix is a record nothing
     * reads. The flag is written in the same edit, so a start that fails halfway runs the sweep again rather than
     * leaving half the store cleaned.
     */
    suspend fun purgeDeadKeys() {
        dataStore.edit { p ->
            if (p[DEAD_KEYS_PURGED] == true) return@edit
            DEAD_KEYS.forEach { p.remove(it) }
            p.asMap().keys
                .filter { it.name.startsWith("profile_") && !it.name.endsWith("|v2") }
                .forEach { p.remove(it) }
            p[DEAD_KEYS_PURGED] = true
        }
    }

    /**
     * Whether the user (or a launch intent) ever chose an engine; without one the default in [Settings] applies.
     *
     * Either of the two choices counts, and so does the single key they replaced: asked before [splitEngineChoice] has
     * run, that key is still the only record of a choice made on an older version.
     */
    /**
     * Whether the batch engine was ever set, by him or by an earlier version's single choice.
     *
     * The batch engine falls back to Google when neither key is written, so a build that shows Custom AI as the engine
     * can still run a batch on Google without anything saying so. This is what tells the two apart: a key that was never
     * written is not a choice, and a key that was written is.
     */
    suspend fun batchEngineWasChosen(): Boolean {
        val p = dataStore.data.first()
        return p[K.batchEngine] != null || p[K.legacyEngine] != null
    }

    /** The custom entries' keys that exist: the batch runs on Custom AI only when one of them can be used. */
    suspend fun hasEngineChoice(): Boolean {
        val p = dataStore.data.first()
        return p[K.readerEngine] != null || p[K.batchEngine] != null || p[K.legacyEngine] != null
    }

    /**
     * Splits the one engine setting into the two, once per install: both choices start as the engine that was chosen
     * before the split, so an update changes nothing until he picks one of them himself.
     *
     * Run at start, after the Qwen migration in `StartupTasks` has had its say: that one writes the old key, and it is
     * what the two new ones are seeded from. The flag is written in the same edit, so a start that fails halfway runs
     * the split again rather than leaving one of the two choices unset.
     */
    suspend fun splitEngineChoice() {
        dataStore.edit { p ->
            if (p[ENGINE_SPLIT_DONE] == true) return@edit
            p[K.legacyEngine]?.let { old ->
                if (p[K.readerEngine] == null) p[K.readerEngine] = old
                if (p[K.batchEngine] == null) p[K.batchEngine] = old
                p.remove(K.legacyEngine)
            }
            p[ENGINE_SPLIT_DONE] = true
        }
    }

    /**
     * Whether the Japanese, Korean and Chinese Google Translate packs were fetched after install. Set once they are,
     * so a pack the user deletes afterwards is not downloaded again at the next start.
     */
    suspend fun automaticPacksDone(): Boolean = dataStore.data.first()[K.automaticPacks] == true
    suspend fun setAutomaticPacksDone() { dataStore.edit { it[K.automaticPacks] = true } }

    /** manga-ocr and LaMa were queued once after install; a model the user deletes later is not fetched again. */
    suspend fun automaticModelsDone(): Boolean = dataStore.data.first()[K.automaticModels] == true
    suspend fun setAutomaticModelsDone() { dataStore.edit { it[K.automaticModels] = true } }

    /** The notification permission was asked for at first open (Android 13+); it is not asked again at every start. */
    suspend fun notificationsAsked(): Boolean = dataStore.data.first()[K.notificationsAsked] == true
    suspend fun setNotificationsAsked() { dataStore.edit { it[K.notificationsAsked] = true } }

    /** Models and language packs over Wi-Fi only ([Settings.downloadWifiOnly]). */
    suspend fun setDownloadWifiOnly(v: Boolean) { dataStore.edit { it[K.downloadWifiOnly] = v } }

    /**
     * The first-open setup was answered (what to download, over which network). Until then nothing is fetched at
     * start: the user sees the list and its size first.
     */
    suspend fun firstDownloadsChosen(): Boolean = dataStore.data.first()[K.firstDownloadsChosen] == true
    suspend fun setFirstDownloadsChosen() { dataStore.edit { it[K.firstDownloadsChosen] = true } }

    /**
     * What a provider learned about one of its models (for Gemini, the request options it accepts), kept across runs so
     * the first call after launch does not re-learn it. Opaque here; model id and option name only, never a key.
     */
    suspend fun requestProfile(id: EngineId, model: String): String? = dataStore.data.first()[K.profile(id, model)]
    suspend fun setRequestProfile(id: EngineId, model: String, profile: String) { dataStore.edit { it[K.profile(id, model)] = profile } }

    /** Model id for a provider that hosts several; blank clears it so the provider's default applies again. */
    suspend fun setModel(id: EngineId, model: String) {
        dataStore.edit { p -> model.trim().let { if (it.isEmpty()) p.remove(K.model(id)) else p[K.model(id)] = it } }
    }

    /**
     * The user's own OpenAI-compatible server for the "Custom AI" engine. An address, not a secret, so it lives here
     * and not in the key store. Blank clears it; the address is stored as given (the Settings screen normalizes it).
     */
    suspend fun setCustomBaseUrl(v: String) {
        dataStore.edit { p -> v.trim().let { if (it.isEmpty()) p.remove(K.customBaseUrl) else p[K.customBaseUrl] = it } }
    }

    /**
     * His own servers, in his order: the whole list is written at once, because the order is the list.
     *
     * The selection is kept only while it still names an entry; when it does not, the head of the order is what the app
     * uses, so a delete can never leave the engine pointing at nothing.
     */
    suspend fun setCustomKeys(entries: List<CustomAiEntry>) {
        val kept = entries.filter { it.id.isNotBlank() && it.baseUrl.isNotBlank() }.distinctBy { it.id }.take(CustomAiEntry.MAX)
        dataStore.edit { p ->
            // A remembered thinking mechanism hangs on the entry's own id, and it belongs to the address and model it was
            // found for: change either and it says nothing about the new one, so it is dropped and the entry probes once
            // more. A rename leaves both alone, so the mechanism stays with the entry it was found on.
            val before = customKeysOf(p[K.customKeys]).associateBy { it.id }
            val settled = kept.map { entry ->
                val was = before[entry.id]
                when {
                    // A model that changed leaves nothing decided: the family table answers for the new id and the
                    // guard may move it on once. The marker between a page's lines goes with it - it was probed on the
                    // old model's own behaviour, and a marker the new one drops would leave every page of that entry
                    // asked line by line for good, since a remembered marker is never probed again. The thinking
                    // mechanism goes too, with the verdict that came with it: it was found by trying fields on the old
                    // model, and what that model accepted says nothing about this one - keeping it would send the new
                    // model a field nobody ever saw it take, and a remembered refusal would leave the switch dead on a
                    // model that was never asked. A new entry keeps what it was created with, which is how a contract
                    // chosen for it survives its own creation.
                    was != null && was.model != entry.model -> entry.copy(
                        // A locked shape is his own decision about this entry, so a new model is asked in it too: the
                        // lock is what he pressed when he wanted the question to stop being answered for him.
                        contract = if (was.contractLocked) was.contract else null,
                        contractManual = if (was.contractLocked) was.contractManual else false,
                        pairSeparator = null, thinkingMode = null,
                        thinkingEvidence = null, thinkingRefused = false,
                    )
                    // A changed address alone keeps his own choice about the contract, and drops the mechanism that was
                    // found for the old address, with its verdict and its refusal. The marker goes too: a different
                    // server is a different model family, and what a page was joined with there says nothing about
                    // this one.
                    was != null && was.baseUrl != entry.baseUrl -> entry.copy(
                        thinkingMode = null, thinkingEvidence = null, thinkingRefused = false, pairSeparator = null,
                        // A different address is a different server, and what the old one took the key in says nothing
                        // about this one: the next test call learns it again from Bearer, and a header he picked by hand
                        // goes with it, since a pick is about the server it was made on.
                        // A locked header is his own decision about this entry, and a new address does not unmake it.
                        auth = if (was.authLocked) was.auth else CustomAuth.BEARER,
                        authManual = if (was.authLocked) was.authManual else false,
                        authLocked = was.authLocked,
                        // A shape the app settled on was found on the old address's model family, so it goes. A shape he
                        // picked is his own answer about how he wants the page asked, and it stays.
                        contract = if (was.contractManual || was.contractLocked) was.contract else null,
                        contractManual = was.contractManual,
                    )
                    else -> entry
                }
            }
            val keptNow = settled
            if (keptNow.isEmpty()) p.remove(K.customKeys) else p[K.customKeys] = customKeysJson.encodeToString(keptNow)
            // A list of models belongs to the entry it was fetched for, so an entry that is gone takes its list with it:
            // without this a delete leaves up to five hundred ids per deleted entry in the settings for ever, and the
            // function written for exactly this was never called from anywhere.
            // A capability fact was read from one route's list: a different address makes every one of them stale, and a
            // deleted entry takes them with it, like the list they came from.
            val movedRoute = keptNow.mapNotNull { entry -> before[entry.id]?.takeIf { it.baseUrl != entry.baseUrl }?.id }
            val caps = customThinkingCapsOf(p[K.customThinkingCaps]).toMutableMap()
            val capsAt = customThinkingCapsAtOf(p[K.customThinkingCapsAt]).toMutableMap()
            if (caps.keys.retainAll(keptNow.mapTo(HashSet()) { it.id } - movedRoute.toSet())) {
                if (caps.isEmpty()) p.remove(K.customThinkingCaps) else p[K.customThinkingCaps] = customThinkingCapsJson.encodeToString(caps)
            }
            capsAt.keys.retainAll(keptNow.mapTo(HashSet()) { it.id } - movedRoute.toSet())
            if (capsAt.isEmpty()) p.remove(K.customThinkingCapsAt) else p[K.customThinkingCapsAt] = customThinkingCapsJson.encodeToString(capsAt)
            val lists = customModelsOf(p[K.customModelLists])
            val orphaned = lists.keys - keptNow.mapTo(HashSet()) { it.id }
            if (orphaned.isNotEmpty()) {
                val left = lists - orphaned
                if (left.isEmpty()) p.remove(K.customModelLists) else p[K.customModelLists] = customModelListsJson.encodeToString(left)
            }
            val selected = p[K.customSelectedId]
            if (selected != null && keptNow.none { it.id == selected }) p.remove(K.customSelectedId)
            // Whatever the app uses after this write - the entry still selected, or the head - is the one the single
            // address of an older version describes, so a reader of that address is never left describing a deleted one.
            mirrorCustomAddress(p, keptNow, p[K.customSelectedId])
        }
    }

    /**
     * Remembers the models one entry answered with, so its sheet opens on the list it last saw.
     *
     * Only the ids are kept: no key, no reply body, nothing a server said beyond the names it offers. An empty list is
     * stored as nothing at all, so a server that has no list is asked again next time rather than remembered as empty.
     */
    suspend fun setCustomModelList(entryId: String, models: List<String>) {
        if (entryId.isBlank()) return
        dataStore.edit { p ->
            val all = customModelsOf(p[K.customModelLists]).toMutableMap()
            if (models.isEmpty()) all.remove(entryId) else all[entryId] = models.take(CustomAiEntry.MAX_MODELS)
            if (all.isEmpty()) p.remove(K.customModelLists) else p[K.customModelLists] = customModelListsJson.encodeToString(all)
        }
    }

    /**
     * Remembers what one entry's model list said about thinking, per model id, and when it was read.
     *
     * Written only from a reply the user asked for. An empty map stores nothing, so a provider that said nothing this app
     * understood leaves the settings exactly as they were - which is what keeps the feature fail-open.
     */
    suspend fun setCustomThinkingCaps(entryId: String, caps: Map<String, String>) {
        if (entryId.isBlank()) return
        dataStore.edit { p ->
            val all = customThinkingCapsOf(p[K.customThinkingCaps]).toMutableMap()
            if (caps.isEmpty()) all.remove(entryId) else all[entryId] = caps.entries.take(CustomAiEntry.MAX_MODELS).associate { it.key to it.value }
            if (all.isEmpty()) p.remove(K.customThinkingCaps) else p[K.customThinkingCaps] = customThinkingCapsJson.encodeToString(all)
            val at = customThinkingCapsAtOf(p[K.customThinkingCapsAt]).toMutableMap()
            if (caps.isEmpty()) at.remove(entryId) else at[entryId] = System.currentTimeMillis()
            if (at.isEmpty()) p.remove(K.customThinkingCapsAt) else p[K.customThinkingCapsAt] = customThinkingCapsJson.encodeToString(at)
        }
    }

    /**
     * What the entry's own model list said about this model, or null when it said nothing, the fact has expired, or it
     * is a value this app does not understand. Null means "no better evidence than the rules", never "cannot be off".
     */
    suspend fun customThinkingCap(entryId: String, model: String): String? {
        if (entryId.isBlank()) return null
        val s = current()
        val at = s.customThinkingCapsAt[entryId] ?: return null
        if (System.currentTimeMillis() - at > THINKING_CAPS_TTL_MS) return null
        return s.customThinkingCaps[entryId]?.get(model)
    }

    /**
     * What this entry learned about this model's thinking control, or null when it learned nothing yet: the field that
     * worked, or [com.smnexstudio.panelglass.core.model.CustomAiEntry.THINKING_REFUSED].
     */
    suspend fun customThinkingProfile(entryId: String, model: String): String? {
        if (entryId.isBlank() || model.isBlank()) return null
        return current().customThinkingProfiles[profileKey(entryId, model)]
    }

    /** Writes what this entry learned about this model, or forgets it when [value] is null. */
    suspend fun setCustomThinkingProfile(entryId: String, model: String, value: String?) {
        if (entryId.isBlank() || model.isBlank()) return
        val key = profileKey(entryId, model)
        dataStore.edit { p ->
            val all = stringMapOf(p[K.customThinkingProfiles]).toMutableMap()
            if (value == null) all.remove(key) else all[key] = value
            if (all.isEmpty()) p.remove(K.customThinkingProfiles) else p[K.customThinkingProfiles] = customThinkingCapsJson.encodeToString(all)
        }
    }

    private fun profileKey(entryId: String, model: String) = entryId + "|" + model

    /** A stored map of plain strings; a value this version cannot read is no map, never a crash. */
    private fun stringMapOf(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching { customThinkingCapsJson.decodeFromString<Map<String, String>>(raw) }.getOrDefault(emptyMap())
    }

    /** Forgets one entry's list, for a delete: nothing about an entry outlives the entry. */
    suspend fun forgetCustomModelList(entryId: String) {
        dataStore.edit { p ->
            val all = customModelsOf(p[K.customModelLists]).toMutableMap()
            if (all.remove(entryId) == null) return@edit
            if (all.isEmpty()) p.remove(K.customModelLists) else p[K.customModelLists] = customModelListsJson.encodeToString(all)
        }
    }

    /**
     * Remembers that one entry's server refused the thinking-off field. Written once per entry by the engine, so the
     * key sheet can say so instead of the app learning it again on every call.
     */
    suspend fun setCustomThinkingRefused(entryId: String) {
        if (entryId.isBlank()) return
        dataStore.edit { p ->
            val list = customKeysOf(p[K.customKeys])
            if (list.none { it.id == entryId && !it.thinkingRefused }) return@edit
            p[K.customKeys] = customKeysJson.encodeToString(list.map { if (it.id == entryId) it.copy(thinkingRefused = true) else it })
        }
    }

    /**
     * Records the field that turns this entry's thinking off, once: found by trying the provider's mechanisms until one
     * works, and used by every call after that without probing again.
     */
    suspend fun setCustomThinkingMode(entryId: String, mode: String, evidence: String? = null) {
        if (entryId.isBlank()) return
        dataStore.edit { p ->
            val list = customKeysOf(p[K.customKeys])
            if (list.none { it.id == entryId && (it.thinkingMode != mode || it.thinkingEvidence != evidence) }) return@edit
            p[K.customKeys] = customKeysJson.encodeToString(
                list.map { if (it.id == entryId) it.copy(thinkingMode = mode, thinkingEvidence = evidence) else it },
            )
        }
    }

    /**
     * The contract this entry is asked in: what he picked in the sheet, or the one the guard found worked. Null puts it
     * back to "the family table decides, and the guard may move it on".
     */
    /**
     * Locks the header this entry's key travels in, or gives the question back to the app.
     *
     * [header] is what the sheet is showing, and locking pins exactly that: from then on the key is sent in it and in no
     * other, nothing is probed, and a refusal is reported rather than answered by another header. Unlocking leaves the
     * header where it is and lets the app ask the server again.
     */
    suspend fun setCustomAuthLocked(entryId: String, locked: Boolean, header: CustomAuth? = null) {
        if (entryId.isBlank()) return
        dataStore.edit { p ->
            val list = customKeysOf(p[K.customKeys])
            val current = list.firstOrNull { it.id == entryId } ?: return@edit
            val auth = if (locked) header ?: current.auth else current.auth
            if (current.authLocked == locked && current.auth == auth) return@edit
            p[K.customKeys] = customKeysJson.encodeToString(
                list.map { if (it.id == entryId) it.copy(auth = auth, authLocked = locked) else it },
            )
        }
    }

    /**
     * Forgets what the app learned about turning this entry's model's thinking off.
     *
     * The degree that worked, the verdict that came with it, and the mark that every degree was refused all go, for the
     * entry and for every model on it: Marwan's call is that saving an entry means "start over on think-off", and the
     * extra first page that costs is fine. What it must never leave behind is the state that sends no field - a cleared
     * entry is the "no result yet" state, which walks the ladder and learns from its own answer.
     *
     * Only what the app found goes: the locks, the shape and the marker between a page's lines are his answers, not the
     * app's findings, and they stay.
     */
    suspend fun clearCustomThinking(entryId: String) {
        if (entryId.isBlank()) return
        dataStore.edit { p ->
            val list = customKeysOf(p[K.customKeys])
            val current = list.firstOrNull { it.id == entryId }
            if (current != null &&
                (current.thinkingMode != null || current.thinkingEvidence != null || current.thinkingRefused)
            ) {
                p[K.customKeys] = customKeysJson.encodeToString(
                    list.map {
                        if (it.id == entryId) {
                            it.copy(thinkingMode = null, thinkingEvidence = null, thinkingRefused = false)
                        } else {
                            it
                        }
                    },
                )
            }
            val all = stringMapOf(p[K.customThinkingProfiles]).toMutableMap()
            val before = all.size
            all.keys.removeAll { it.startsWith(entryId + "|") }
            if (all.size != before) {
                if (all.isEmpty()) p.remove(K.customThinkingProfiles)
                else p[K.customThinkingProfiles] = customThinkingCapsJson.encodeToString(all)
            }
        }
    }

    /**
     * Puts the header back to the default and opens its lock.
     *
     * A new key can be a different account or a different gateway, so what the old one took the key in says nothing
     * about this one - and the lock was his answer about that key, not about the entry: it goes with it, and the next
     * test call learns the header again from Bearer. Nothing else on the entry is touched.
     */
    suspend fun resetCustomAuth(entryId: String) {
        if (entryId.isBlank()) return
        dataStore.edit { p ->
            val list = customKeysOf(p[K.customKeys])
            val current = list.firstOrNull { it.id == entryId } ?: return@edit
            if (!current.authLocked && current.auth == CustomAuth.BEARER && !current.authManual) return@edit
            p[K.customKeys] = customKeysJson.encodeToString(
                list.map {
                    if (it.id == entryId) it.copy(auth = CustomAuth.BEARER, authManual = false, authLocked = false) else it
                },
            )
        }
    }

    /**
     * Records which header this entry's server takes the key in.
     *
     * [manual] says where it came from: true when he picked it in the sheet, false when the server's own answer taught
     * it. A learned header is what a server took; a picked one is his answer about his own gateway, so the test call
     * uses it as it stands and probes nothing until the key or the address changes. Bearer is what an entry starts with,
     * so nothing has to be stored for the common case.
     */
    suspend fun setCustomAuth(entryId: String, auth: CustomAuth, manual: Boolean = true) {
        if (entryId.isBlank()) return
        dataStore.edit { p ->
            val list = customKeysOf(p[K.customKeys])
            val current = list.firstOrNull { it.id == entryId } ?: return@edit
            if (current.auth == auth && current.authManual == manual) return@edit
            p[K.customKeys] = customKeysJson.encodeToString(
                list.map { if (it.id == entryId) it.copy(auth = auth, authManual = manual) else it },
            )
        }
    }

    /**
     * Records the shape this entry is asked in. [manual] says where it came from: true when he picked it in the sheet,
     * false when the app settled on it by trying the shapes after his answer came back without a translation.
     */
    suspend fun setCustomContract(entryId: String, contract: String?, manual: Boolean = true) {
        if (entryId.isBlank()) return
        dataStore.edit { p ->
            val list = customKeysOf(p[K.customKeys])
            val current = list.firstOrNull { it.id == entryId } ?: return@edit
            if (current.contract == contract && current.contractManual == manual) return@edit
            p[K.customKeys] = customKeysJson.encodeToString(
                list.map { if (it.id == entryId) it.copy(contract = contract, contractManual = manual) else it },
            )
        }
    }

    /**
     * Locks the shape this entry is asked in, or gives the question back to the app.
     *
     * [shape] is what the sheet is showing, and locking pins exactly that: the entry is asked in it from then on, and
     * nothing detects, swaps or tries another one. Unlocking leaves the shape where it is and hands the question back -
     * the family table answers for the model again, and a shape that comes back refused may be moved on.
     */
    suspend fun setCustomContractLocked(entryId: String, locked: Boolean, shape: String? = null) {
        if (entryId.isBlank()) return
        dataStore.edit { p ->
            val list = customKeysOf(p[K.customKeys])
            val current = list.firstOrNull { it.id == entryId } ?: return@edit
            val contract = if (locked) shape ?: current.contract else current.contract
            if (current.contractLocked == locked && current.contract == contract) return@edit
            p[K.customKeys] = customKeysJson.encodeToString(
                list.map { if (it.id == entryId) it.copy(contract = contract, contractLocked = locked) else it },
            )
        }
    }

    /**
     * The marker this entry's pair contract puts between a page's lines, once the probe has found one that survives.
     * Null puts it back to "the next page tries the candidates in their order again".
     */
    suspend fun setCustomPairSeparator(entryId: String, separator: String?) {
        if (entryId.isBlank()) return
        dataStore.edit { p ->
            val list = customKeysOf(p[K.customKeys])
            if (list.none { it.id == entryId && it.pairSeparator != separator }) return@edit
            p[K.customKeys] = customKeysJson.encodeToString(list.map { if (it.id == entryId) it.copy(pairSeparator = separator) else it })
        }
    }

    /**
     * The second selection an older version kept for a Studio batch, merged into [K.customSelectedId] once per install.
     *
     * Named here rather than in [K] because nothing writes it any more: it is only ever read by the merge below.
     */
    private val LEGACY_BATCH_SELECTED = stringPreferencesKey("batchCustomSelectedId")

    /**
     * The two Custom AI selections an older version kept become the one key this version translates with.
     *
     * The batch's pick wins, because it is the key the work was done with, and an install that never picked one for
     * batches keeps the key it read with. An id whose entry has gone is not written at all: the selection the reader
     * already had is left as it stands, and only when there was none does the head of his order answer. Safe to run
     * twice: the flag goes in the same edit.
     */
    suspend fun migrateCustomSelectionOnce() {
        dataStore.edit { p ->
            if (p[K.customSelectionMerged] == true) return@edit
            val entries = customKeysOf(p[K.customKeys])
            val kept = entries.mapTo(HashSet()) { it.id }
            val batchPick = p[LEGACY_BATCH_SELECTED]?.takeIf { it.isNotBlank() && it in kept }
            if (batchPick != null) p[K.customSelectedId] = batchPick
            p.remove(LEGACY_BATCH_SELECTED)
            p[K.customSelectionMerged] = true
            // The single address an older version reads describes the selection this version uses, as it does on every
            // other write of the selection.
            mirrorCustomAddress(p, entries, p[K.customSelectedId])
        }
    }

    /**
     * Keeps the key he has selected now, because a batch is about to move it.
     *
     * Written once, when a batch starts, and never overwritten while one is going: a batch of twelve chapters saves the
     * key he picked before the first of them, and that is the one it puts back. Stored rather than remembered, so a
     * process killed mid-batch still knows what his own pick was - the batch stays resumable, and the restore waits for
     * it to finish or be cancelled.
     */
    suspend fun rememberCustomSelectionForTheRun() {
        dataStore.edit { p ->
            if (p[K.customSelectionBeforeRun] != null) return@edit
            p[K.customSelectionBeforeRun] = p[K.customSelectedId] ?: NO_CUSTOM_SELECTION
        }
    }

    /**
     * Puts back the key he had selected before the batch, and forgets it.
     *
     * Called where a batch ends - its own drive, when it finishes, fails or is cancelled. Nothing calls it at start-up on
     * purpose: a batch a killed process left resumable keeps the key it was working with, so carrying on continues on
     * that key, and his own comes back when the batch does end.
     */
    suspend fun restoreCustomSelection() {
        dataStore.edit { p ->
            val saved = p[K.customSelectionBeforeRun] ?: return@edit
            p.remove(K.customSelectionBeforeRun)
            val entries = customKeysOf(p[K.customKeys])
            val kept = entries.mapTo(HashSet()) { it.id }
            when {
                saved == NO_CUSTOM_SELECTION -> p.remove(K.customSelectedId)
                // An entry that has gone puts nothing back: the key the run was on stays, which is a name a row still
                // carries, rather than a selection no row could show.
                saved in kept -> p[K.customSelectedId] = saved
            }
            mirrorCustomAddress(p, entries, p[K.customSelectedId])
        }
    }

    /**
     * Which entry the app translates with; null puts it back at the head of his order.
     *
     * [hisOwn] marks a pick he made on the screen, and his pick is the newest word on the subject: while a run holds a
     * key to put back, his own pick replaces what is held, so the run's end restores the key he last chose and not the
     * one it started from. A run's own moves pass nothing and leave the held key alone.
     */
    suspend fun setCustomSelectedKey(id: String?, hisOwn: Boolean = false) {
        dataStore.edit { p ->
            if (id.isNullOrBlank()) {
                p.remove(K.customSelectedId)
            } else {
                p[K.customSelectedId] = id
            }
            if (hisOwn) {
                // Counted, so the walk can tell his own pick from a run's own move and give every key its chance again.
                p[K.customPickStamp] = (p[K.customPickStamp] ?: 0) + 1
                if (p[K.customSelectionBeforeRun] != null) {
                    p[K.customSelectionBeforeRun] = id?.takeIf { it.isNotBlank() } ?: NO_CUSTOM_SELECTION
                }
            }
            mirrorCustomAddress(p, customKeysOf(p[K.customKeys]), p[K.customSelectedId])
        }
    }

    /**
     * Writes the entry the app uses into the single address and model an older version stored.
     *
     * Those two keys are what the rest of the app still reads for the Custom AI engine (the row's subtitle, the server
     * a page's cache key names), and with several entries they describe the one in use rather than a copy that could
     * drift. Nothing else is touched: the entries themselves stay in his order.
     */
    private fun mirrorCustomAddress(
        p: androidx.datastore.preferences.core.MutablePreferences,
        entries: List<CustomAiEntry>,
        selectedId: String?,
    ) {
        val active = entries.firstOrNull { it.id == selectedId } ?: entries.firstOrNull() ?: return
        if (active.baseUrl.isNotBlank()) p[K.customBaseUrl] = active.baseUrl
        if (active.model.isNotBlank()) p[K.model(EngineId.CUSTOM)] = active.model else p.remove(K.model(EngineId.CUSTOM))
    }

    /** Auto-switch on or off. Turning it on puts the selection back at the head of his order, as his spec says. */
    suspend fun setAutoSwitchCustomKeys(on: Boolean) {
        dataStore.edit { p ->
            p[K.autoSwitchCustom] = on
            if (on) p.remove(K.customSelectedId)
        }
    }

    /**
     * The single Custom AI of an older version becomes the first entry of the new list, once per install.
     *
     * Safe to run twice: the flag is written in the same edit as the entry, so a start that dies halfway runs it again
     * rather than leaving the list half written, and a phone that already has entries is left alone. The old address and
     * model stay where they are, so a version that does not know the list still opens on the same server.
     */
    suspend fun migrateCustomKeysOnce() {
        dataStore.edit { p ->
            if (p[K.customKeysMigrated] == true) return@edit
            if (p[K.customKeys] == null) {
                val base = p[K.customBaseUrl]?.trim().orEmpty()
                if (base.isNotEmpty()) {
                    val model = p[K.model(EngineId.CUSTOM)]?.trim().orEmpty()
                    val entry = CustomAiEntry(CustomAiEntry.FIRST_ID, base, model)
                    p[K.customKeys] = customKeysJson.encodeToString(listOf(entry))
                    p[K.customSelectedId] = entry.id
                }
            }
            p[K.customKeysMigrated] = true
        }
    }

    /** Whether the entries an older version's single Custom AI becomes have not been written yet. */
    suspend fun needsCustomKeyMigration(): Boolean = dataStore.data.first()[K.customKeysMigrated] != true

    /**
     * The settings a backup carries: every setting a user would name, as the value the app stores, so a file from
     * another version opens and a key this version does not know is ignored instead of failing the restore.
     *
     * Left out on purpose, each for its own reason, and [LEFT_OUT_SETTINGS] beside this function is that list: the
     * translation notes (their own field in the file), the two folders (a tree URI is a permission this phone granted,
     * so the file keeps their names as a hint and restore asks for them again), the API keys (SecureKeyStore), the app
     * language and the navigation allow list (their own SharedPreferences files, which this layer cannot reach), the
     * per-engine model and profile picks (the models are not in the file, so a restored pick would name one that is not
     * on the phone), the prefetch verdicts (evidence about this phone's pages, not a preference), and the batch,
     * trash-list, run and update bookkeeping.
     */
    suspend fun backupSettings(): Map<String, String> {
        val p = dataStore.data.first()
        val out = LinkedHashMap<String, String>()
        // Nothing that points the app's traffic somewhere, or widens what it may do, is written into a file: a backup
        // describes a phone, and these are answers about this one (see [NOT_FROM_A_FILE]).
        for (key in BACKUP_STRINGS.filter { it !in NOT_FROM_A_FILE }) p[key]?.let { out[key.name] = it }
        for (key in BACKUP_INTS.filter { it !in NOT_FROM_A_FILE }) p[key]?.let { out[key.name] = it.toString() }
        for (key in BACKUP_BOOLS.filter { it !in NOT_FROM_A_FILE }) p[key]?.let { out[key.name] = it.toString() }
        for (key in BACKUP_CLAMPED.filter { it !in NOT_FROM_A_FILE }) p[key]?.let { out[key.name] = it.toString() }
        return out
    }

    /**
     * Writes the settings a backup holds over the current ones.
     *
     * A key this version does not know is ignored, a value of the wrong shape is dropped rather than stored, and a
     * number outside the range its setting allows is brought into it. That is the same rule the sites and the notes
     * follow: a file from a newer version restores what this version understands and nothing else, and never leaves a
     * value behind that no screen could have set.
     */
    suspend fun restoreSettings(values: Map<String, String>): List<String> {
        if (values.isEmpty()) return emptyList()
        // A value too long for its setting is refused, not cut: a truncated JSON list of his servers is not a shorter
        // list, it is a broken one that reads back as no servers at all. What was refused is answered to the caller so
        // the restore can say so, which is the only way he finds out anything did not come back.
        //
        // A privacy setting is this phone's, not a file's: whether page images leave the phone for a provider is the
        // user's answer about his own pages, and a file from another phone - or one he was sent - must not give it
        // silently. It is taken out of the file's values here, whatever its type, and named back with the settings that
        // could not be used.
        val refused = ArrayList<String>()
        val kept = values.filterKeys { name -> NOT_FROM_A_FILE.none { it.name == name } }
        refused += values.keys.filter { name -> NOT_FROM_A_FILE.any { it.name == name } }
        dataStore.edit { p ->
            for (key in BACKUP_STRINGS) kept[key.name]?.let {
                if (it.length > MAX_SETTING_CHARS) refused += key.name else p[key] = it
            }
            // Every number comes back inside the range its own setting allows, the way its setter writes it: a file
            // from another phone, or one written by a version with a wider range, must not leave a value behind that no
            // screen could have set. A thread count that is not one this app offers comes back as Automatic, which is
            // how the setter stores "no choice" and how the reader reads one.
            for (key in BACKUP_INTS + BACKUP_CLAMPED) kept[key.name]?.toIntOrNull()?.let { v ->
                val range = INT_RANGES[key] ?: return@let
                if (key == K.localCpuThreads) {
                    val count = CpuThreads.stored(v)
                    if (count == null) p.remove(key) else p[key] = count
                } else {
                    p[key] = v.coerceIn(range)
                }
            }
            for (key in BACKUP_BOOLS) kept[key.name]?.toBooleanStrictOrNull()?.let { p[key] = it }
        }
        return refused
    }

    private val batchJson = Json { ignoreUnknownKeys = true }

    /** His own servers, written and read as JSON under one key: the order is the array's order. */
    private val customKeysJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val customModelListsJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** The list of picks a restore could not use, written and read as JSON under its own key. */
    private val pendingFontsJson = Json { ignoreUnknownKeys = true }

    /** A batch record that cannot be read (an older or corrupt write) reads as no batch rather than failing the app. */
    private fun batchOf(raw: String): BatchQueue? =
        runCatching { batchJson.decodeFromString(BatchQueue.serializer(), raw) }.getOrNull()

    private inline fun <reified T : Enum<T>> enumOrNull(name: String): T? =
        enumValues<T>().firstOrNull { it.name == name }

    companion object {
        /** The page cache cap Settings › Storage offers, in MB, and the step each tap moves it by. */
        val PAGE_CACHE_MB = 25..500
        const val PAGE_CACHE_MB_STEP = 25

        /** How long the Studio's trash may keep a deleted thing, in days, and how much room it may take, in MB. */
        val TRASH_DAYS = 1..60
        val TRASH_CAP_MB = 100..5120

        /** Longest string a restored setting may be: an address or a font id, never a document. */
        const val MAX_SETTING_CHARS = 512

        /**
         * What a backup carries, by type, because a value has to be written back as the type its setting is stored as.
         * The settings with a range of their own are handled apart from [BACKUP_INTS] so restore can clamp them.
         */
        private val BACKUP_STRINGS: List<Preferences.Key<String>> = listOf(
            K.src, K.tgt, K.readerEngine, K.batchEngine,
            K.readerFont, K.fontDialogue, K.fontCaption, K.fontSfx, K.sfx, K.free,
            K.contextMode, K.theme, K.privateTint, K.pageTarget,
            K.studioExportFormat, K.studioExportQuality, K.studioExportContent, K.studioSaveFormat,
            K.qwenBackend, K.customBaseUrl, K.fontFavourites, K.customKeys, K.customSelectedId,
        )
        /**
         * Settings a file neither carries nor sets: everything that points the app's traffic somewhere, or widens what
         * it is allowed to do.
         *
         * A backup describes a phone, and these are answers about *this* phone: which engine and which server a page is
         * sent to, which key, whether an entry may switch keys by itself, whether a page is translated as it opens,
         * whether the glossary builds itself, whether requests are blocked and whether the network is the phone's to
         * spend. A file that changed them would send this phone's pages somewhere else on the next translation, and
         * nothing on the screen would have said so. `sendImages` is the sharpest of them: whether a page's own image may
         * leave the phone at all.
         *
         * They are left out of the file on the way out and refused on the way in, and each one a file named is answered
         * back so the restore screen can say it stayed this phone's.
         */
        private val NOT_FROM_A_FILE: Set<Preferences.Key<*>> = setOf(
            K.readerEngine, K.batchEngine, K.customBaseUrl, K.customKeys, K.customSelectedId, K.customSelectionBeforeRun,
            K.autoSwitchCustom, K.translateOnOpen, K.autoGlossary, K.adBlock, K.prefetchWifiOnly,
            K.downloadWifiOnly, K.sendImages,
        )

        internal val BACKUP_INTS: List<Preferences.Key<Int>> =
            listOf(K.quality, K.pageBudget, K.localCpuThreads, K.studioPageGap, K.studioPageGapPages, K.rateLimitPerMinute)
        private val BACKUP_BOOLS: List<Preferences.Key<Boolean>> = listOf(
            K.adBlock, K.hideAdBoxes, K.themeChosen, K.prefetchWifiOnly, K.translateOnOpen, K.sendImages, K.autoUpdateCheck,
            K.downloadWifiOnly, K.studioOnlyWhileCharging, K.studioAutoPause, K.rateLimitPerMinuteOn, K.autoSwitchCustom,
            K.autoGlossary, K.seams,
        )
        /** The ones with a range of their own: written back through the same clamp each setting's own setter applies. */
        internal val BACKUP_CLAMPED: List<Preferences.Key<Int>> =
            listOf(K.pageCacheMb, K.readerPrefetch, K.studioTrashDays, K.studioTrashCapMb, K.contextLines)

        /**
         * The range each number setting allows, taken from the same constants its setter clamps to. Every key in the two
         * number lists is here; the test beside this repository fails on one that is not, so a new number cannot be
         * restored without its range being decided.
         */
        internal val INT_RANGES: Map<Preferences.Key<Int>, IntRange> = mapOf(
            K.quality to 0..100,
            K.pageBudget to PAGE_BUDGET_MIN..PAGE_BUDGET_MAX,
            K.localCpuThreads to 1..CpuThreads.MAX,
            K.studioPageGap to STUDIO_PAGE_GAP_SECONDS,
            K.studioPageGapPages to STUDIO_PAGE_GAP_PAGES,
            K.rateLimitPerMinute to RATE_LIMIT_PER_MINUTE,
            K.pageCacheMb to PAGE_CACHE_MB,
            K.readerPrefetch to 0..READER_PREFETCH_MAX,
            K.studioTrashDays to TRASH_DAYS,
            K.studioTrashCapMb to TRASH_CAP_MB,
            K.contextLines to Settings.CONTEXT_LINES,
        )

        /**
         * Every setting the app stores that a backup does not carry, and why it does not.
         *
         * The four lists above say what the file holds; this says what it leaves out, so every setting is in one or the
         * other and nothing is left out by being forgotten. [everySettingName] is the registry the key object fills as
         * its keys are made, and the test beside this repository fails on a name that is in neither place: adding a
         * setting means deciding here, not writing it and moving on.
         */
        internal val LEFT_OUT_SETTINGS: Map<String, String> = mapOf(
            "engineId" to "the one engine the app had before it was split in two; read only while the reader's and the batch's choice are unset, then migrated into them",
            "bubbleFont" to "the font name from before the Studio's fonts; read only while the reader's font is unset, and it names a font this phone has",
            "prefetchChecks" to "what this phone's pages answered when they were checked for prepare-ahead: evidence, not a preference",
            "customPickStamp" to "how many times he has picked a key himself: a counter the walk reads to give a refused key its chance again, not a preference a file should carry",
            "customSelectionBeforeRun" to "the key he had before a run started, held so the run's end can put his own back: a fact about a run on this phone, never a preference a file should carry",
            "customSelectionMerged" to "a one-time flag for merging the two Custom AI selections an older version kept",
            "customKeysMigrated" to "a one-time flag for writing an older version's single Custom AI as the first entry of his list",
            "customRoutePrefixes" to "the addressing segment each server puts in front of its model ids: learned from that server's own list and cheap to learn again, so a file from another phone must not carry one",
            "customModelLists" to "the last model list each of his own Custom AI servers answered with: a cache the sheet opens on, fetched again on demand and never a source of truth",
            "customThinkingCaps" to "what those model lists said about turning thinking off, per model: read from the same reply as the list, expired after a week, and never a source of truth",
            "customThinkingCapsAt" to "when those facts were read, so they can expire; bookkeeping",
            "customThinkingProfiles" to "what the app found about one entry's model's thinking-off field: a finding of its own, re-learned on the next page after a restore or a save",
            "blockListUpdatedAt" to "when the block lists were last fetched; bookkeeping",
            "automaticPacksDone" to "a one-time first-run flag for the language packs",
            "automaticModelsDone" to "a one-time first-run flag for the models",
            "notificationsAsked" to "a one-time flag for the notification question",
            "firstDownloadsChosen" to "a one-time first-run flag for the first downloads",
            "updateCheckedAt" to "when GitHub was last asked for a release; bookkeeping",
            "studioRunChapter" to "which chapter a run is on; bookkeeping for this phone's Studio",
            "studioBatch" to "the batch being worked through: its series and pages are ids only this phone numbers",
            "studioBatchWaiting" to "the batches waiting behind it, for the same reason",
            "studioProblems" to "the chapters a batch could not finish, for the same reason",
            "studioCovers" to "the sound-effect art picked for each series, keyed by a manga id only this phone numbers",
            "studioIgnoredPages" to "the pages he chose to keep as they are, per chapter, for the same reason",
            "mihonTreeUri" to "a folder permission this phone granted; the folder's name travels in the file's own field",
            "studioSaveTreeUri" to "a folder permission this phone granted; the folder's name travels in the file's own field",
            "studioExportFolder" to "a folder permission this phone granted; the folder's name travels in the file's own field",
            "restoredFontsPending" to "a one-time list of the picks a restore could not use; it names fonts and roles only, and it is cleared as he decides",
            "recentPairs" to "the language pairs last picked: a convenience list, not a setting",
            "pairEditedAt" to "when From or To was last changed alone; bookkeeping for that list",
        )

        /**
         * The keys the app makes at call time, so no fixed name is ever registered for them, and why they stay out.
         * A name that starts with one of these is covered by the entry.
         */
        internal val LEFT_OUT_PREFIXES: Map<String, String> = mapOf(
            "model_" to "the model picked per engine: the models themselves are not in the file, so a restored pick could name one this phone has not downloaded",
            "profile_" to "the per-model profile, for the same reason the model pick stays out",
        )

        /** The names [backupSettings] writes: the four typed lists, and the translation notes in their own field. */
        internal fun carriedSettingNames(): Set<String> =
            BACKUP_STRINGS.map { it.name }.toSet() + BACKUP_INTS.map { it.name } + BACKUP_BOOLS.map { it.name } +
                BACKUP_CLAMPED.map { it.name } + K.translationNotes.name

        /** Every setting this repository stores, by name: the registry the key object fills as its keys are made. */
        internal fun everySettingName(): Set<String> = K.every().keys.toSet()
    }
}
