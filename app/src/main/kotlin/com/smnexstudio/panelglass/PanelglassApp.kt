package com.smnexstudio.panelglass

import android.app.Activity
import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.os.Bundle
import com.smnexstudio.panelglass.core.ui.AppLocale
import com.smnexstudio.panelglass.core.engine.local.LlmCompare
import com.smnexstudio.panelglass.core.engine.local.LocalEngines
import com.smnexstudio.panelglass.core.engine.local.ModelStores
import com.smnexstudio.panelglass.core.engine.local.LocalModel
import com.smnexstudio.panelglass.core.engine.mt.LanguagePackStore
import com.smnexstudio.panelglass.core.data.cache.PatchCache
import com.smnexstudio.panelglass.core.pipeline.TranslationPipeline
import com.smnexstudio.panelglass.feature.browser.PrivateBrowserStores
import com.smnexstudio.panelglass.feature.browser.block.BlockListRepository
import com.smnexstudio.panelglass.feature.browser.PrivateWipePending
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.CatalogueFontRepository
import com.smnexstudio.panelglass.core.model.ModelState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import com.smnexstudio.panelglass.core.ocr.MangaOcrRecognizer
import com.smnexstudio.panelglass.core.render.StudioFonts
import com.smnexstudio.panelglass.feature.studio.cache.StudioCaches
import com.smnexstudio.panelglass.feature.studio.fonts.UserFontStore
import com.smnexstudio.panelglass.core.data.download.DownloadNetwork
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import com.smnexstudio.panelglass.core.data.download.SystemDownloads
import com.smnexstudio.panelglass.core.ocr.LamaInpainter
import com.smnexstudio.panelglass.core.ocr.LamaStore
import com.smnexstudio.panelglass.core.ocr.MangaOcrStore
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class PanelglassApp : Application() {
    @Inject lateinit var locals: LocalEngines
    @Inject lateinit var mangaOcr: MangaOcrRecognizer
    @Inject lateinit var modelStores: ModelStores
    @Inject lateinit var packs: LanguagePackStore
    @Inject lateinit var settingsRepo: SettingsRepository
    /** The encrypted API keys: the start moves an older version's single Custom AI key onto its entry. */
    @Inject lateinit var keyStore: com.smnexstudio.panelglass.core.data.secure.SecureKeyStore
    /** The library's own state: whether the file can be opened at all, and why not when it cannot. */
    @Inject lateinit var databaseHealth: com.smnexstudio.panelglass.core.data.db.DatabaseHealth
    @Inject lateinit var patchCache: PatchCache
    /** The private window's own patch store: emptied at every start, because a kill never runs the window's close. */
    @Inject @com.smnexstudio.panelglass.core.data.cache.PrivatePatches lateinit var privatePatches: PatchCache
    @Inject lateinit var userFonts: UserFontStore
    @Inject lateinit var catalogueFonts: CatalogueFontRepository
    @Inject lateinit var lama: LamaInpainter
    @Inject lateinit var mangaOcrStore: MangaOcrStore
    @Inject lateinit var lamaStore: LamaStore
    @Inject lateinit var systemDownloads: SystemDownloads
    @Inject lateinit var blockLists: BlockListRepository
    /** Every paid call's own report of what it cost, and where those rows are kept. */
    @Inject lateinit var http: com.smnexstudio.panelglass.core.engine.http.HttpEngineSupport
    @Inject lateinit var db: com.smnexstudio.panelglass.core.data.db.PanelglassDb

    /** The UI language picked in Settings (English by default), before Android 13; [AppLocale]. */
    override fun attachBaseContext(base: Context) = super.attachBaseContext(AppLocale.wrap(base))

    /** Writes the usage rows and prunes the old ones: off the main thread, and never in the way of a call. */
    private val usageScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        // Nothing the capture dump left behind survives a start: a crash mid-capture must not keep a page picture.
        runCatching { com.smnexstudio.panelglass.feature.browser.CompareDump.cleanup(filesDir) }
        AppLocale.init(this)
        StudioFonts.init(this)
        userFonts.start()
        catalogueFonts.resume(StudioFonts.bundled.mapNotNull { it.download })
        // Debug: `files/debug-llm-compare` present -> translate fixed lines with every installed on-device model.
        if (LlmCompare.trigger(this) != null) {
            CoroutineScope(SupervisorJob() + Dispatchers.Default).launch { LlmCompare.run(this@PanelglassApp, locals, modelStores) }
        }
        // The library is opened once, here, before any screen can ask it a question: a migration that cannot run is
        // then something the app can say, rather than the first screen that reads a row crashing on it. Nothing is
        // written while it fails, and no screen that could write is reachable until it does not.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { databaseHealth.probe() }
        // What every paid call cost, when the provider says: one row per call, from the one place every engine call
        // passes through. A local engine reports nothing and writes nothing, and nothing is invented for it.
        http.onUsage = { engine, model, input, output, reasoning ->
            if (model.isNotBlank()) usageScope.launch {
                runCatching {
                    db.tokenUsage().record(
                        com.smnexstudio.panelglass.core.data.db.TokenUsageRow(
                            at = System.currentTimeMillis(), engine = engine.name, model = model,
                            inputTokens = input, outputTokens = output, reasoningTokens = reasoning,
                        ),
                    )
                }
            }
        }
        // The window's longest range is three months: rows older than that are dropped at every start.
        usageScope.launch { runCatching { db.tokenUsage().prune(System.currentTimeMillis() - USAGE_KEPT_MS) } }
        // A Mihon scan and an archive import each unpack into their own cache folder, and each clears it around the
        // work: per archive, and before and after an import. A kill runs none of that, and one import's leftovers can
        // be a gigabyte and a half that nothing else would ever have deleted. Both are swept here, before either can
        // be working.
        val cachesSwept = CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { StudioCaches.sweep(this@PanelglassApp) }
        // A private window deletes its own patch store when it closes. A crash or a swipe-kill never runs that close,
        // so the store is emptied again here, before anything can read it: the pages of a window that no longer exists
        // are gone by the time the app can show anything.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { privatePatches.clear() }
        // Both page caches live in a folder named after the pipeline version, so a bump leaves every page written
        // before it in a folder nothing reads - and nothing would ever delete, because the files in it are named after
        // a hash of a key that carries the version. The abandoned folders are found by their name and deleted whole
        // here, on IO, before a page can be written into the new one. They are the app's own cache, never his.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            // After the folder sweep above rather than beside it: three deletes at once is three times the flash the
            // first screen's own read is queued behind, and a cache nobody is waiting on can wait for a cache nobody
            // is waiting on. A start that finds nothing to delete pays one suspension for this.
            cachesSwept.join()
            PatchCache.sweepOldVersions(cacheDir, PatchCache.SHARED_PREFIX, TranslationPipeline.PIPELINE_VERSION)
            PatchCache.sweepOldVersions(cacheDir, PatchCache.PRIVATE_PREFIX, TranslationPipeline.PIPELINE_VERSION)
        }
        // The same rule for the rest of a close: if the app died while a parked session was being wiped, the marker
        // is still on disk, and the surfaces it owes are wiped again here before anything can read them. The check is
        // one stat of one file, so it stays on this thread; the wipe is a profile delete, three app-wide clears and a
        // throwaway WebView, so it runs on IO and the first frame is not held behind it.
        if (PrivateWipePending.isPending(this)) {
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                // One store for both halves of the debt, built here and only here. forDevice asks the platform which
                // kind of private window this device gets, and that answer loads the WebView provider: the one thing a
                // cold start should not do for a wipe nobody owes. The marker above is the only record a private
                // window can leave behind, so a start without it has nothing to settle and nothing to recover.
                val privateChoice = PrivateBrowserStores.forDevice(this@PanelglassApp, privatePatches)
                PrivateWipePending.settle(
                    this@PanelglassApp,
                    isolated = privateChoice.store.isolated,
                ) { CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { privatePatches.clear() } }
                // The other half of that debt: a private window whose profile is still on disk from a run that died
                // with it open is deleted whole, before anything can load it. Only the profile store runs this: the
                // shared store's recover() is its erase(), which clears the jar the user's own browsing lives in.
                if (privateChoice.store.isolated) privateChoice.store.recover()
            }
        }
        // The page cache cap follows Settings › Storage: applied at every start, and the moment he moves it. Both
        // stores follow the one number. A private window's pages are the same cache in a folder of their own, and
        // only the shared one was told the size he set: the private store kept the 75 MB it is built with, so a
        // window could fill three times the cache he allowed and nothing on the screen said so.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            settingsRepo.settings.map { it.pageCacheMb }.distinctUntilChanged()
                .collect { mb ->
                    patchCache.setCap(mb * 1024L * 1024L)
                    privatePatches.setCap(mb * 1024L * 1024L)
                }
        }
        // The reader's block lists are parsed here, on the way in, rather than inside the first reader's open: a few
        // megabytes of text per source into a host set is seconds of work, and the reader paid for it before its first
        // page. Nothing waits for it; a reader that arrives first asks for the same parse.
        blockLists.preload()
        followDownloadNetwork()
        startupDownloads()
        // Back on screen: a model busy when the UI was hidden is kept for the reader again (LocalEngines.onHidden).
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) = locals.onVisible()
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    private val startupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Google Translate is the default engine, so its Japanese, Korean and Chinese packs (~30 MB each; English is built
     * in) are fetched after the first-open setup, and retried at each start until they are all there. Every other
     * language is downloaded only when the user asks (Settings, or the Download a missing pack offers). manga-ocr
     * (~140 MB) and, on a phone with 4 GB or more, LaMa (~208 MB) are queued then too: they read Japanese bubbles and
     * clean Studio pages far better than without them. The setup ([FirstDownloads], shown by `MainActivity`) lists
     * them with their size and asks Wi-Fi only or mobile data too; [startupDownloads] runs again once it is answered.
     * [StartupTasks] also keeps Qwen for someone who was on it before the default changed.
     */
    fun startupDownloads() {
        val tasks = StartupTasks(
            settingsRepo,
            keyStore,
            // Waits for the store's first read rather than reading its placeholder: the stores fill their state on IO
            // now, and this decision is taken once, at the start of the very same launch.
            qwenOnPhone = { modelStores[LocalModel.QWEN15].awaitState() !is ModelState.Missing },
            fetchAutomaticPacks = { packs.ensureAutomatic() },
            fetchAutomaticModels = {
                // Queued, not awaited: DownloadManager carries on across restarts. Done only when each is really
                // queued or on the phone: a leftover file still being hashed queues nothing, and is retried next start.
                mangaOcrStore.download()
                if (lamaStore.fitsThisPhone) lamaStore.download()
                mangaOcrStore.queuedOrReady() && (!lamaStore.fitsThisPhone || lamaStore.queuedOrReady())
            },
        )
        startupScope.launch {
            // The network choice is in place before anything is queued, then follows the setting as it changes.
            DownloadNetwork.wifiOnly = settingsRepo.current().downloadWifiOnly
            // What the phone is on, read at each download; and the system's own list, so a pack the user cancels stops
            // waiting for Wi-Fi instead of landing later unasked.
            DownloadNetwork.bind(this@PanelglassApp)
            packs.dropWaiting = { urlPart -> systemDownloads.dropWaiting(urlPart) }
            packs.dropPackDownload = { packFile -> systemDownloads.dropMlKitPack(packFile) }
            // Mobile data allowed: an ML Kit pack request left waiting for Wi-Fi (asked before the change, the app
            // closed since) would hold the new one back, so it goes first.
            if (!DownloadNetwork.wifiOnly) systemDownloads.dropWaiting(MLKIT_PACKS_URL)
            tasks.run()
        }
    }

    /**
     * Keeps [DownloadNetwork] in step with Settings › Models & downloads › Download over Wi-Fi only. The system keeps
     * the networks a download was queued with, so a change also re-queues every download still waiting with nothing
     * received (turning Wi-Fi only off while off Wi-Fi then starts them on mobile data at once); one already receiving
     * goes on as it was queued, so no progress is thrown away.
     */
    private fun followDownloadNetwork() {
        startupScope.launch {
            var first = true
            settingsRepo.settings.map { it.downloadWifiOnly }.distinctUntilChanged().collect { wifiOnly ->
                DownloadNetwork.wifiOnly = wifiOnly
                if (first) { first = false; return@collect }
                requeueWaiting(mangaOcrStore.state.value, mangaOcrStore::cancel, mangaOcrStore::download)
                requeueWaiting(lamaStore.state.value, lamaStore::cancel, lamaStore::download)
                for (store in modelStores.all) requeueWaiting(store.state.value, store::cancel, store::download)
                // ML Kit joins a new request to its waiting one, which keeps the old networks: remove that first.
                systemDownloads.dropWaiting(MLKIT_PACKS_URL)
                packs.retryPending()
            }
        }
    }

    /** Where ML Kit's translation packs come from (its own requests, seen in the system's download list). */
    private val MLKIT_PACKS_URL = "/edgedl/translate/"

    /** Cancels and queues again a download that has received nothing yet (not one being checked or receiving). */
    private fun requeueWaiting(state: ModelState, cancel: () -> Unit, download: () -> Unit) {
        if (state !is ModelState.Downloading || state.bytes > 0 || state.note == SystemDownloads.CHECKING) return
        cancel()
        download()
    }

    /**
     * The on-device models (the LiteRT-LM translator, 1.6–2.6 GB, up to ~2.8 GB locked on the GPU; manga-ocr, ~140 MB
     * of sessions) are what put a device on the low-memory-killer threshold. Under pressure, or once the UI is hidden,
     * drop whichever is idle; both reload lazily on the next call, so nothing is lost but a few seconds. A translator
     * busy when the UI is hidden goes shortly after its last call (docs/MEMORY_USAGE.md).
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            android.util.Log.i("PanelglassApp", "onTrimMemory $level: releasing idle models")
            mangaOcr.releaseIfIdle()
            lama.releaseIfIdle()
            if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) locals.onHidden() else locals.releaseIfIdle()
        }
    }

    private companion object {
        /** How long a usage row is kept: the longest range the window offers is three months. */
        const val USAGE_KEPT_MS = 90L * 24 * 60 * 60 * 1000
    }
}
