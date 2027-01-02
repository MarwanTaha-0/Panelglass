package com.smnexstudio.panelglass.feature.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.room.Room
import com.smnexstudio.panelglass.core.data.backup.AppBackup
import com.smnexstudio.panelglass.core.data.block.BlockListOutcome
import com.smnexstudio.panelglass.core.data.block.BlockListUpdater
import com.smnexstudio.panelglass.core.data.browser.BrowsingData
import com.smnexstudio.panelglass.core.data.work.StopSignal
import com.smnexstudio.panelglass.core.data.cache.PatchCache
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.repo.CatalogueFontRepository
import com.smnexstudio.panelglass.core.data.repo.GlossaryRepository
import com.smnexstudio.panelglass.core.data.download.SystemDownloads
import com.smnexstudio.panelglass.core.data.prefs.NavigationAllowList
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.HistoryRepository
import com.smnexstudio.panelglass.core.data.repo.SfxCacheRepository
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.data.repo.UserFontRepository
import com.smnexstudio.panelglass.core.data.secure.BlobCrypto
import com.smnexstudio.panelglass.core.data.secure.SecureKeyStore
import com.smnexstudio.panelglass.core.data.studio.StudioFiles
import com.smnexstudio.panelglass.core.data.update.AppUpdates
import com.smnexstudio.panelglass.core.engine.EngineRegistry
import com.smnexstudio.panelglass.core.engine.http.HttpEngineSupport
import com.smnexstudio.panelglass.core.engine.llm.GeminiEngine
import com.smnexstudio.panelglass.core.engine.llm.OpenRouterEngine
import com.smnexstudio.panelglass.core.engine.local.LocalEngines
import com.smnexstudio.panelglass.core.engine.local.ModelStores
import com.smnexstudio.panelglass.core.engine.mt.DeepLEngine
import com.smnexstudio.panelglass.core.engine.mt.GoogleTranslateEngine
import com.smnexstudio.panelglass.core.engine.mt.LanguagePackStore
import com.smnexstudio.panelglass.core.engine.mt.PackManager
import com.smnexstudio.panelglass.core.engine.mt.PairTranslator
import com.smnexstudio.panelglass.core.ocr.LamaStore
import com.smnexstudio.panelglass.core.ocr.MangaOcrStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.File
import java.io.IOException

/**
 * A real [SettingsViewModel] over an in-memory database and DataStore. Every HTTP request fails at once (and is
 * recorded in [attempted]) unless [replies] holds an answer for it, Google Translate answers `EN(<text>)` on the
 * device, and language packs never download, so nothing here reaches the internet.
 *
 * [store] is the settings' own store. The default answers at once; a test that is about what a screen draws *before* the
 * store has answered passes a store it opens by hand.
 */
internal class SettingsRig(private val context: Context, store: DataStore<Preferences> = MemoryDataStore()) {
    val root = File(context.filesDir, "settings-rig").apply { deleteRecursively(); mkdirs() }
    val db: PanelglassDb = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
    val settings = SettingsRepository(store)
    val history = HistoryRepository(db)
    val studio = StudioRepository(db, StudioFiles(File(root, "studio")))
    val attempted = mutableListOf<String>()
    /**
     * Answers handed back instead of failing at once, one per request in the order they are asked: a status and a body.
     * Empty, which is what every other test in this module wants, means the request fails at once.
     */
    val replies = mutableListOf<Pair<Int, String>>()

    /**
     * Set to hold every answered request open until it completes: the real probe is a network walk, and a fake that
     * answers at once would finish before a test could close the screen under it.
     */
    var holdRequests: CompletableDeferred<Unit>? = null
    val glossary = GlossaryRepository(db)
    val patchCache = PatchCache(File(root, "patches"))
    /** Settings › Reader › Block lists › Update: answers [blockListsUpdate] and counts the calls. */
    var blockListsUpdate = true
    var blockListUpdates = 0

    /**
     * Settings › Storage › Browsing data: how many surfaces the wipe says it could not clear, and how often it was asked.
     * The real one is the reader's WebView store, which no rig can empty; what the row turns into a sentence is the
     * number, so that is what a fake here answers.
     */
    var browsingKept = 0
    var browsingWipes = 0

    /** What the row's size reads: the real one walks the WebView's files, which a rig has none of. */
    var browsingBytes = 0L

    /** The stop the last update was handed, so a test can check that Cancel reaches the fetch that is running. */
    var lastStop: StopSignal? = null
        private set

    /**
     * Set to hold the fetch open, so a test has a running update to cancel; the real one is a download, and a fake
     * that answers at once would finish before the Cancel could be tapped. Completing it lets the fetch return.
     */
    var blockListHold: CompletableDeferred<Unit>? = null
    lateinit var registry: EngineRegistry
        private set
    private val models = TestViewModels()

    fun vm(backup: AppBackup = AppBackup(db, settings)): SettingsViewModel {
        val keys = SecureKeyStore(MemoryDataStore(), Plain)
        val offline = HttpEngineSupport(
            OkHttpClient.Builder().addInterceptor { chain ->
                synchronized(attempted) { attempted += chain.request().url.host }
                val reply = synchronized(replies) { if (replies.isEmpty()) null else replies.removeAt(0) }
                    ?: throw IOException("offline")
                // Held after the attempt is recorded and before it is answered, so a test has a request that is really
                // running - the probe, in the settings tests - while it does what it wants to test.
                holdRequests?.let { kotlinx.coroutines.runBlocking { it.await() } }
                okhttp3.Response.Builder()
                    .request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(reply.first).message("rig")
                    .body(reply.second.toResponseBody("application/json".toMediaType()))
                    .build()
            }.build(),
            Json { ignoreUnknownKeys = true },
            httpsOnly = false,
        )
        val downloads = SystemDownloads(context)
        val gemini = GeminiEngine(offline, keys, settings)
        // The Custom AI engine, so the sheet's model list and test call have something to call through.
        val custom = com.smnexstudio.panelglass.core.engine.llm.CustomOpenAiEngine(offline, keys, settings)
        val google = GoogleTranslateEngine().apply {
            translatorFactory = { _, _ -> object : PairTranslator {
                override suspend fun prepare() = Unit
                override suspend fun translate(text: String) = "EN($text)"
            } }
        }
        registry = EngineRegistry(
            LocalEngines(context, ModelStores(context, downloads)), gemini, custom,
            DeepLEngine(offline, keys),
            google, OpenRouterEngine(offline, keys, settings), keys, settings,
        )
        val packs = LanguagePackStore().apply { manager = NoPacks }
        return models.keep(SettingsViewModel(
            settings, history, registry, gemini, custom, context, ModelStores(context, downloads), packs,
            MangaOcrStore(context, downloads), LamaStore(context, downloads), studio,
            // The sound-effect cache the storage page counts and clears; the same in-memory database as the rest.
            SfxCacheRepository(db),
            AppUpdates(context, downloads, settings),
            patchCache, glossary, object : BlockListUpdater {
                override suspend fun updateNow(stop: StopSignal): BlockListOutcome {
                    blockListUpdates++
                    lastStop = stop
                    blockListHold?.await()
                    return when {
                        blockListsUpdate -> BlockListOutcome.UPDATED
                        // A stop asked for mid-fetch is what the row's Cancel does; the fake reports it as such rather
                        // than as a failure, which is the distinction the screen turns into "idle" instead of "failed".
                        stop.asked() -> BlockListOutcome.STOPPED
                        else -> BlockListOutcome.FAILED
                    }
                }
            },
            backup,
            // The catalogue's files, the same repository the picker downloads through, and his own fonts beside them.
            CatalogueFontRepository(context, downloads, settings),
            UserFontRepository(db, settings, context),
            object : BrowsingData {
                override suspend fun erase(): Int {
                    browsingWipes++
                    return browsingKept
                }

                override suspend fun bytes(): Long = browsingBytes
            },
            // The stored answer to the reader's "always allow" bar: the same file the real app reads.
            NavigationAllowList.onDisk(context),
            // The folders' own names for a backup's hint: the real reader, as the studio tests use it.
            com.smnexstudio.panelglass.core.data.source.SystemSourceFolders(context),
            com.smnexstudio.panelglass.core.data.repo.TokenUsageRepository(db)
        )).also {
            // The storage flow's own thread. Left at production's IO, a screenshot test can be drawing while a worker
            // emits into the tree, and the capture then fails with CalledFromWrongThreadException at
            // ViewRootImpl.checkThread. Main is this test's own thread, so the emission lands where the frame runs.
            it.storageDispatcher = Dispatchers.Main
            // The version the About page shows: a unit test's package has none, so the row drew a bare label and
            // nothing failed.
            it.appVersionOverride = TEST_VERSION
        }
    }

    /** Whether a view model this rig made is still finishing; the screen's tests wait on this before resetting Main. */
    fun anyRunning() = models.anyRunning()

    /**
     * Cancels the view models' scopes without closing the database, so a test can wait for them to finish before the
     * database goes: [anyRunning] says when they have.
     */
    fun cancelViewModels() = models.clear()

    /** Clears the view models first: their scopes must not outlive the database. */
    fun close() {
        models.clear()
        db.close()
        root.deleteRecursively()
    }

    private object NoPacks : PackManager {
        override suspend fun downloaded() = setOf("en", "ja")
        override suspend fun download(tag: String) = throw IOException("offline")
        override suspend fun delete(tag: String) = Unit
    }

    private object Plain : BlobCrypto {
        override fun encrypt(plain: String) = plain.reversed()
        override fun decrypt(blob: String) = blob.reversed()
    }

    companion object {
        /** The version every view model this rig builds reports: the About page's row has to show it. */
        const val TEST_VERSION = "9.9.9-test"
    }
}
