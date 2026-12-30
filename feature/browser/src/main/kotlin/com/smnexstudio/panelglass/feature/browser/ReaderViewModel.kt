package com.smnexstudio.panelglass.feature.browser

import android.content.Context
import android.content.MutableContextWrapper
import android.view.ViewGroup
import android.graphics.Bitmap
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smnexstudio.panelglass.core.data.prefs.NavigationAllowList
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.HistoryRepository
import com.smnexstudio.panelglass.core.data.repo.SiteRepository
import com.smnexstudio.panelglass.core.engine.EngineRegistry
import com.smnexstudio.panelglass.core.engine.llm.GeminiEngine
import com.smnexstudio.panelglass.core.ui.message
import com.smnexstudio.panelglass.core.ui.westernDigits
import com.smnexstudio.panelglass.core.engine.local.LocalModelUse
import com.smnexstudio.panelglass.core.engine.mt.LanguagePackStore
import com.smnexstudio.panelglass.core.ui.languageName
import com.smnexstudio.panelglass.core.engine.mt.PageTranslator
import com.smnexstudio.panelglass.core.model.EngineException
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.ImageSource
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Patch
import androidx.annotation.VisibleForTesting
import androidx.compose.ui.graphics.ImageBitmap
import com.smnexstudio.panelglass.core.pipeline.RegionOfInterest
import com.smnexstudio.panelglass.core.pipeline.Stage
import com.smnexstudio.panelglass.core.model.Settings
import com.smnexstudio.panelglass.core.model.Site
import com.smnexstudio.panelglass.core.model.TranslateConfig
import com.smnexstudio.panelglass.core.model.WebUrl
import com.smnexstudio.panelglass.core.pipeline.TranslationPipeline
import com.smnexstudio.panelglass.core.ui.R as UiR
import com.smnexstudio.panelglass.core.ui.uiName
import com.smnexstudio.panelglass.feature.browser.block.BlockListRepository
import com.smnexstudio.panelglass.feature.browser.web.MangaWebViewClient
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import com.smnexstudio.panelglass.core.data.repo.GlossaryRepository
import com.smnexstudio.panelglass.core.model.GlossaryEntry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.joinAll
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import org.json.JSONTokener
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import kotlin.coroutines.resume
import android.webkit.CookieManager
import com.smnexstudio.panelglass.core.model.MemoryPrefetchRecord
import com.smnexstudio.panelglass.core.model.PrefetchRecord
import com.smnexstudio.panelglass.core.model.PrefetchVerdict
import com.smnexstudio.panelglass.core.model.prefetchCannotFetch
import com.smnexstudio.panelglass.core.model.prefetchScaleKey
import com.smnexstudio.panelglass.core.model.prefetchZoomKey
import com.smnexstudio.panelglass.core.model.StoredPrefetchRecord
import okhttp3.OkHttpClient
import com.smnexstudio.panelglass.core.model.PageResult

/**
 * One viewport snapshot with the scroll state it was taken at, so its patches can be pinned to the page, plus the
 * page's own account of where its images are and which controls float over them (view pixels).
 */
class ViewportCapture(
    val bitmap: Bitmap, val scrollX: Int, val scrollY: Int, val scale: Float,
    val images: List<IntRect> = emptyList(), val overlays: List<IntRect> = emptyList(),
    /** What each of [images] is (its URL), in the same order; empty when the page could not say. */
    val imageKeys: List<String> = emptyList(),
    /** Where the page's images are now, and the scroll offset now; null when the page cannot say. */
    val layoutNow: (suspend () -> ImageLayout?)? = null,
    /** On-screen images that were still downloading when this was taken (painted partly or not at all). */
    val pending: Int = 0,
    /** How many on-screen images are still downloading now. */
    val pendingNow: (suspend () -> Int)? = null,
    /** A small picture of the viewport now (see [Thumb]). */
    val thumbNow: (suspend () -> Thumb?)? = null,
    /**
     * On-screen images with nothing drawn over them: the ones this viewport still has to read.
     *
     * Zero means there is nothing left to wait for. A follow-up capture taken over images already lettered could only
     * read the same pixels again, which is why it is not started.
     */
    val unpatched: Int = 0,
    /** Offscreen placement anchors only. Never used for viewport OCR, identity, or coverage. */
    val nearbyImages: List<Pair<IntRect, String>> = emptyList(),
)

/**
 * The on-screen page images' rects in the viewport (view pixels at [scale]) with their keys, at a given scroll
 * offset (page pixels at [scale]).
 */
class ImageLayout(val images: List<IntRect>, val keys: List<String>, val scrollX: Int, val scrollY: Int, val scale: Float = 1f)

/**
 * Where a patch stands on the page image it was made from: that image's key and the patch's offset from the
 * image's top-left corner, in CSS pixels (zoom-independent).
 */
class Anchor(val key: String, val dx: Float, val dy: Float)

/**
 * The anchor for a patch at [left],[top] (view pixels at [scale]) whose centre lies on one of [images]; null on
 * none.
 */
internal fun anchorFor(
    left: Int, top: Int, width: Int, height: Int, images: List<IntRect>, keys: List<String>, scale: Float = 1f,
): Anchor? {
    val cx = left + width / 2; val cy = top + height / 2
    val i = images.indices.firstOrNull { images[it].contains(cx, cy) && keys.getOrNull(it).orEmpty().isNotEmpty() } ?: return null
    return Anchor(keys[i], (left - images[i].left) / scale, (top - images[i].top) / scale)
}

/**
 * Position (CSS pixels) of a patch anchored to an image, from where that image is [now]; null when it is not on
 * screen. The patch stays on its art whatever moved it: a reader re-centring its page in its own layer (bilibili,
 * 11 px), scroll anchoring when a lazy image above the viewport finished loading (a Japanese reader site: the art stayed put on
 * screen while the scroll offset jumped 94 px), or a zoom.
 */
internal fun anchoredPosition(anchor: Anchor, now: ImageLayout): Pair<Float, Float>? {
    val i = now.keys.indexOf(anchor.key).takeIf { it >= 0 } ?: return null
    val img = now.images[i]
    return Pair((now.scrollX + img.left) / now.scale + anchor.dx, (now.scrollY + img.top) / now.scale + anchor.dy)
}

/**
 * A rendered, decoded patch placed in CSS pixels (page pixels / zoom), so it stays glued to the art while the page
 * scrolls and while it is zoomed: [rectAt] is where it is drawn at a given zoom. A bitmap made at one zoom is only
 * scaled at another.
 */
class ScreenPatch(
    val image: ImageBitmap, val left: Float, val top: Float, val width: Float, val height: Float,
    val anchor: Anchor? = null, val prepared: Boolean = false,
) {
    val right: Float get() = left + width
    val bottom: Float get() = top + height
    fun at(left: Float, top: Float) = ScreenPatch(image, left, top, width, height, anchor, prepared)

    /** Page (content) pixels at [scale], the WebView's zoom. */
    fun rectAt(scale: Float) = IntRect(
        (left * scale).roundToInt(), (top * scale).roundToInt(), (right * scale).roundToInt(), (bottom * scale).roundToInt(),
    )

    fun overlapFraction(o: ScreenPatch): Float {
        val w = (minOf(right, o.right) - maxOf(left, o.left)).coerceAtLeast(0f)
        val h = (minOf(bottom, o.bottom) - maxOf(top, o.top)).coerceAtLeast(0f)
        val area = width * height
        return if (area <= 0f) 0f else w * h / area
    }

    /** The same bubble seen from two viewports: mostly overlapping *and* about the same size. A big crop (a sound effect's) that merely covers a small neighbour is not its duplicate. */
    fun duplicates(o: ScreenPatch, minOverlap: Float): Boolean {
        if (overlapFraction(o) < minOverlap) return false
        val a = width * height; val b = o.width * o.height
        return maxOf(a, b) <= minOf(a, b) * DUPLICATE_SIZE_RATIO
    }

    private companion object { const val DUPLICATE_SIZE_RATIO = 2.5f }
}

/**
 * Continuous screen translation (Start in the reader): the viewport is captured whenever the page settles after a
 * scroll, run through the pipeline, and the patches are kept in page coordinates so they scroll with the content.
 * Nothing is fetched: this works on any reader, whatever it does with its images.
 */
data class ScreenSession(
    val active: Boolean = false,
    val working: Boolean = false,
    val patches: List<ScreenPatch> = emptyList(),
    val regions: Int = 0,
    val error: String? = null,
    /** The typed failure behind [error], when an engine produced it: the bottom bar offers its fix (add key, switch). */
    val failure: EngineFailure? = null,
    /** The progress of a whole-page scan; null when no scan is running. */
    val scan: ScanProgress? = null,
    /** A rate limit the scan is sitting out, so the bar can say how long is left; null when nothing is being waited for. */
    val wait: ScanWait? = null,
    /**
     * The per-minute budget is holding this page's next request back: the app's own limit, not the provider's. The bar
     * says it is waiting on the limit; the page is not failed, not skipped, and Stop stays live.
     */
    val budgetWait: Boolean = false,
    /**
     * The scroll a rate limit stopped the scan at, in page pixels. Resume starts the walk there instead of at the top,
     * so the stops already translated are not walked and captured again.
     */
    val scanStoppedAt: Int? = null,
)

data class ReaderUiState(
    val url: String = "",
    val title: String = "",
    val blockedCount: Int = 0,
    val adBlockEnabled: Boolean = true,
    /** Whether the boxes a page draws are hidden: its own switch, apart from [adBlockEnabled]. */
    val hideAdBoxes: Boolean = true,
    val stripDismissed: Boolean = false,
    /**
     * A page trying to move him somewhere else by itself, waiting for his answer: the host it wants, and the URL it
     * would load. Null when nothing is asking. The bar clears it the moment the page changes or he answers.
     */
    val navigationPrompt: NavigationPrompt? = null,
    val site: Site? = null,
    val config: TranslateConfig? = null,
    val canGoBack: Boolean = false,
    /** Page-load progress, 0..100, from the WebView; 100 when nothing is loading. */
    val progress: Int = 100,
)

/** A script's own cross-site jump, waiting for him: which host it wants, and the page it would load. */
data class NavigationPrompt(val host: String, val url: String)

@OptIn(FlowPreview::class)
@HiltViewModel
class ReaderViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val pipeline: TranslationPipeline,
    private val sites: SiteRepository,
    private val settingsRepo: SettingsRepository,
    private val blockLists: BlockListRepository,
    private val history: HistoryRepository,
    private val registry: EngineRegistry,
    private val pageTranslator: PageTranslator,
    private val packs: LanguagePackStore,
    val warmup: ReaderWarmup,
    private val glossary: GlossaryRepository,
    private val localModelUse: LocalModelUse,
    /** The private window's own patch store, emptied when that window closes and again at every app start. */
    @com.smnexstudio.panelglass.core.data.cache.PrivatePatches val privatePatches: com.smnexstudio.panelglass.core.data.cache.PatchCache,
) : ViewModel(), MangaWebViewClient.Listener {

    private val _ui = MutableStateFlow(ReaderUiState())
    val ui: StateFlow<ReaderUiState> = _ui

    // ---- the series' names, pronouns and notes (⋮ › Glossary & pronouns) ------------------------------------

    /** Whether this reader is the private window. Set once, when the screen attaches, and never remembered. */
    private var privateWindow = false

    /** The hosts allowed to move the page by themselves; see the attach for which kind of list this window gets. */
    private var allowedHosts: NavigationAllowList = NavigationAllowList.none()

    private val series = SeriesMemory(
        glossary, viewModelScope,
        seriesKey = _ui.map { it.config?.seriesKey.orEmpty() },
        keyNow = { _ui.value.config?.seriesKey.orEmpty() },
        canWrite = { !privateWindow },
    )
    val seriesTerms: StateFlow<List<GlossaryEntry>> get() = series.terms
    val seriesNotes: StateFlow<String> get() = series.notes

    fun saveTerm(entry: GlossaryEntry) = series.saveTerm(entry)
    fun deleteTerm(entry: GlossaryEntry) = series.deleteTerm(entry)
    fun useSuggestion(entry: GlossaryEntry, offered: String) = series.takeSuggestion(entry, offered)
    fun saveSeriesNotes(text: String) = series.saveNotes(text)

    /** The sheet closed: a running screen session translates the viewport again with what was edited. */
    fun seriesSheetClosed() {
        val writes = series.takeWrites()
        if (writes.isEmpty()) return
        if (_screen.value.active) viewModelScope.launch {
            writes.joinAll()
            clearScreenPatches(); translateViewport()
        }
    }

    private var web: WebView? = null

    /** "Translate page" in the menu: the page's own text, in place (ML Kit). */
    val pageText = PageTextTranslation(
        viewModelScope, pageTranslator,
        eval = { js -> evalInPage(js) },
        onTextChanged = { if (_screen.value.active) { clearScreenPatches(); translateViewport() } },
        saveTarget = { if (!privateWindow) settingsRepo.setPageTranslateTarget(it) },
        fetchPacks = { packs.downloadNow(it) },
    )

    /** Runs [js] in the page; its JSON result, or null without a page or when the reply is over [MAX_BRIDGE_REPLY]. */
    private suspend fun evalInPage(js: String): String? = withContext(Dispatchers.Main) {
        val wv = web ?: return@withContext null
        // A page that never answers must not hold its caller. A view torn down between the call and its callback never
        // calls back, and a capture waiting here waited for the rest of the session with the bar spinning, which reads
        // as "working" to the person watching it. No answer is the same as no page: the caller falls back or fails.
        val raw = withTimeoutOrNull(BRIDGE_TIMEOUT_MS) {
            suspendCancellableCoroutine<String?> { cont ->
                try { wv.evaluateJavascript(js) { v -> if (cont.isActive) cont.resume(v) } }
                catch (e: Exception) { if (cont.isActive) cont.resume(null) }
            }
        }
        raw?.takeIf { it.length <= MAX_BRIDGE_REPLY }
    }

    val settings: StateFlow<Settings> = settingsRepo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, Settings())

    /**
     * The record a private window files its prepare-ahead checks in: this object, and nothing else.
     *
     * Set when the window is attached and dropped with the window. It is what lets a private window prepare the pages
     * ahead at all without leaving a trace: every verdict it reaches lives here and dies with the reader, and nothing
     * about the session reaches the store, the settings or the disk.
     */
    private var privateRecord: PrefetchRecord? = null

    /**
     * The record this window files its prepare-ahead checks in. A normal window writes to the store, so a site checked
     * once stays checked; a private window reads and writes [privateRecord] instead.
     */
    private val storedRecord: PrefetchRecord = StoredPrefetchRecord(
        checks = { settings.value.prefetchChecks },
        // What the gate learns about a host is a write like any other, so a private window teaches the app nothing.
        save = { host, engine, scale, agrees ->
            if (!privateWindow) settingsRepo.setPrefetchVerdict(host, engine, scale, agrees)
        },
        saveOffscreen = { host, engine, scale, agrees ->
            if (!privateWindow) settingsRepo.setOffscreenVerdict(host, engine, scale, agrees)
        },
        saveNoFetch = { host, engine, scale ->
            if (!privateWindow) settingsRepo.setNoFetchVerdict(host, engine, scale)
        },
    )

    private val prefetchRecord: PrefetchRecord get() = privateRecord ?: storedRecord

    /**
     * Why prepare-ahead is not preparing anything, for the line under the reader's bar.
     *
     * A private window prepares now, and says what it is doing there like any other window: the line is how he knows it
     * is working, and a window that stayed silent about its own work was read as a broken feature.
     */
    private val prefetchWork = MutableStateFlow(PrefetchWhy.START_TRANSLATION)

    /**
     * The measured reason behind the status line, when there is one: `blob` or `data` for a page image the site hands
     * only its own scripts, `canvas` for one it draws, `HTTP 403` for a fetch it refused. Null until something has been
     * measured. Shown beside the sentence the reader already says, because that sentence is the same for all of them.
     */
    val prefetchDetail = MutableStateFlow<String?>(null)

    /**
     * What the last page on screen said about itself, one line per region, kept so the page can be reported on demand.
     * Written by the pipeline through its debug channel while the page is translated, never by a second run.
     */
    private val regionNotes = java.util.Collections.synchronizedList(ArrayList<String>())

    /**
     * The page on screen as one text file: the gate it stopped at with the numbers it stopped at, and one line per region
     * with the box, the erase method, whether a panel covered the text, and the source and translation it carried. Handed
     * to the share sheet, so a page that looks wrong can be reported without a logcat and without paying for it twice.
     */
    suspend fun writePageReport(): java.io.File? = runCatching {
        val dom = withContext(Dispatchers.Main) {
            web?.let { view -> imageSizesJson(view)?.let { domSizeLine(it, centreKey) } }
        }
        val liveScroll = withContext(Dispatchers.Main) { liveScrollNow() }
        val disk = pipeline.readerCacheReport(privateWindow)
        val dir = java.io.File(context.cacheDir, "reports").apply { mkdirs() }
        val reportAt = System.currentTimeMillis()
        val file = java.io.File(dir, "panelglass-page-$reportAt.txt")
        val ui = _ui.value
        val frame = _screen.value
        val memory = Runtime.getRuntime()
        val zoom = _zoom.value
        val dy = _scroll.value.second
        val range = protectedRange(dy, lastViewport.second)
        val proof = lastProof
        val trace = pageImages.lastTrace
        val queue = prepareAhead.report
        val held = preparedPatches.report()
        val host = runCatching { java.net.URI(ui.url).host.orEmpty() }.getOrDefault("")
        val engine = ui.config?.engineId?.name
        val settings = settings.value
        val patchBytes = frame.patches.sumOf { it.image.width.toLong() * it.image.height * 4 }
        val regionCount = synchronized(regionNotes) { regionNotes.size }
        val report = buildString {
            appendLine("panelglass page report format=2")
            appendLine("[session]")
            val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
            appendLine("timeMs=$reportAt")
            appendLine("app=${version?.versionName ?: "unknown"} code=${version?.longVersionCode ?: 0}")
            appendLine("device=${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} android=${android.os.Build.VERSION.RELEASE} sdk=${android.os.Build.VERSION.SDK_INT}")
            appendLine("url=${reportImageKey(ui.url)}")
            appendLine("engine=${engine ?: "none"} src=${ui.config?.src?.code} tgt=${ui.config?.tgt?.code} private=$privateWindow")
            // What the request carried: the on-device OCR's text, or the page's pictures for an engine that reads them.
            appendLine("input=${if (ui.config?.readsCrops == true) "images" else "text"}")
            appendLine("webView=${WebView.getCurrentWebViewPackage()?.versionName ?: "unknown"}")
            appendLine("[capture and identity]")
            appendLine("viewport=${lastViewport.first}x${lastViewport.second} zoom=$zoom")
            appendLine("captureScroll=$lastCaptureScroll bridgeScroll=${_scroll.value} liveScroll=$liveScroll")
            appendLine("captureMs=$lastCaptureMs captureAgeMs=${if (lastCaptureAt > 0) now() - lastCaptureAt else -1}")
            appendLine("identity=${reportImageKey(centreKey)} share=$identityShare mapped=$identityMapped keyed=$identityKeyed")
            appendLine("mapOverlays=$lastOverlayCount mapPending=$lastMapPending unpatched=$lastUnpatched deferred=${deferred.size}")
            lastMapImages.take(24).forEachIndexed { index, (rect, key) ->
                appendLine("map[$index] key=${reportImageKey(key)} rect=$rect")
            }
            appendLine("mapOmitted=${(lastMapImages.size - 24).coerceAtLeast(0)}")
            appendLine("domSize=${dom ?: "none"}")
            appendLine("[chapter list]")
            appendLine("lookup=$chapterLookup cachedCount=$chapterCachedCount count=$chapterCount liveFound=$chapterHasCurrent ttlMs=${ChapterKeysCache.TTL_MS}")
            appendLine("live=${reportImageKey(centreKey)} first=${reportImageKey(chapterFirst)} liveEqualsFirst=${centreKey != null && centreKey == chapterFirst}")
            chapterReportKeys.forEachIndexed { index, key -> appendLine("chapter[$index]=${reportImageKey(key)}") }
            appendLine("chapterOmitted=${(chapterCount - chapterReportKeys.size).coerceAtLeast(0)}")
            appendLine("extractor=${reportExtractor(extractorNotes)}")
            appendLine("[fetch and decode]")
            appendLine("key=${reportImageKey(trace?.url)}")
            appendLine("http=${trace?.status ?: 0} mime=${trace?.contentType?.substringBefore(';')?.take(80) ?: "none"} bytes=${trace?.bytes ?: 0}")
            appendLine("headersPresent=${pageImages.lastHeaders.joinToString(",")}")
            appendLine("refusal=${trace?.refusal ?: pageImages.refusal ?: "none"}")
            appendLine("natural=${trace?.naturalWidth ?: 0}x${trace?.naturalHeight ?: 0} sample=${trace?.sample ?: 0} decoded=${trace?.width ?: 0}x${trace?.height ?: 0}")
            appendLine("fetchMs=${trace?.fetchMs ?: 0} decodeMs=${trace?.decodeMs ?: 0} maxSide=${PageImageFetcher.MAX_SIDE} maxBytes=${PageImageFetcher.MAX_BYTES}")
            appendLine("[proof and read]")
            appendLine("proofIdentity=${reportImageKey(proof?.identity)} rect=${proof?.rect ?: "none"} regions=${proof?.regions ?: -1}")
            appendLine("proofReason=${proof?.reason ?: "none"} pass=${proof?.agrees} agreement=${proof?.agreement} threshold=${proof?.bar}")
            appendLine("proofWords visible=${proof?.visibleWords ?: 0} matched=${proof?.matchedWords ?: 0} read=${proof?.hiddenWords ?: 0}")
            appendLine("wholePath=$lastWholePath read=${lastWholeRead ?: "none"}")
            appendLine("wholeCause=${lastWholeCause ?: "none"}")
            appendLine("wholeStages=$lastWholeStages")
            appendLine("tiling minShort=${PageImageFetcher.MIN_SHORT_SIDE} tileHeight=${PageImageFetcher.TILE_PX} read=$lastTileRead")
            appendLine("tileSource=$lastTileSource")
            lastTileResults.forEach { appendLine(it) }
            appendLine("viewportRead=$lastViewportRead regionNotes=$regionCount")
            appendLine("[queue and status]")
            appendLine("budgetScreens=${settings.readerPrefetch} imageCap=${PrepareAheadQueue.MAX_PAGES} wifiOnly=${settings.prefetchWifiOnly} allowed=${prefetchNetworkAllowed.value}")
            appendLine("active=${reportImageKey(queue.active)} finishedAttempts=${queue.done} usedScreens=${queue.screens} stop=${queue.stop}")
            appendLine("pending=${queue.pending.size} wanted=${aheadWanted.value} complete=${aheadDone.value}")
            queue.pending.forEachIndexed { index, key -> appendLine("pending[$index]=${reportImageKey(key)}") }
            appendLine("prefetchHandoff quietMs=$PREFETCH_QUIET_MS unitInFlight=${prefetchUnit != null} last=$lastPrefetchHandoff")
            appendLine("status=${prefetchWhy.value} work=${prefetchWork.value} detail=${prefetchDetail.value ?: "none"}")
            appendLine("hiddenWindow=${hiddenWindowOffer().name} hiddenDraw=$lastHiddenRead")
            appendLine("[placement and memory]")
            appendLine("screenActive=${frame.active} working=${frame.working} regions=${frame.regions} patches=${frame.patches.size} prepared=${frame.patches.count { it.prepared }}")
            appendLine("placement=$lastPlacement")
            val drawn = overlayDraw.value
            appendLine("stagedEvidence=${hasPlacedBelow(readyBelow.value, frame)} belowKeys=${readyBelow.value.size} protected=${range.top}..${range.bottom}")
            appendLine("overlayDraw ageMs=${if (drawn != null) now() - lastOverlayDrawAt else -1} offset=${drawn?.offset} zoom=${drawn?.zoom} clip=${drawn?.clip} candidates=${drawn?.candidates ?: 0} intersecting=${drawn?.visible?.size ?: 0}")
            appendLine("overlayPreparedDrawn=${drawn?.visible?.count { it.prepared && it in frame.patches } ?: 0} reanchor=$lastReanchor doneCount=$lastDoneCount preparedDraw=$lastPreparedDraw")
            frame.patches.filter { it.prepared }.take(24).forEachIndexed { index, patch ->
                appendLine("overlay[$index] key=${reportImageKey(patch.anchor?.key)} rect=${patch.rectAt(zoom)}")
            }
            appendLine("overlayOmitted=${(frame.patches.count { it.prepared } - 24).coerceAtLeast(0)}")
            appendLine("heapUsed=${memory.totalMemory() - memory.freeMemory()} heapMax=${memory.maxMemory()} overlayBytes=$patchBytes scanCap=$PAGE_PATCH_BUDGET_BYTES")
            appendLine("[caches]")
            appendLine("diskPatches $disk")
            appendLine("viewportPatchCache=$lastViewportCache wholePatchCache=$lastWholeCache")
            appendLine("preparedStore pages=${held.first} bytes=${held.second} protected=${held.third} cap=${PreparedPages.BUDGET_BYTES}")
            appendLine("completeKeys=${preparedPages.size} hiddenKeys=${hiddenPrepared.size} tileProgressKeys=${tilesDone.size}")
            preparedPatches.identities().take(24).forEachIndexed { index, key ->
                appendLine("prepared[$index] key=${reportImageKey(key)} tilesDone=${tilesDone[key]?.size ?: 0}")
            }
            appendLine("verdictStore=${if (privateWindow) "memory" else "settings"} direct=${engine?.let { prefetchRecord.verdict(host, it, zoom) }} hidden=${engine?.let { prefetchRecord.offscreenVerdict(host, it, zoom) }}")
            appendLine("encodedResponseCache=none httpDiskCache=none")
        }
        file.writeText(report)
        file
    }.getOrNull()

    private fun reportExtractor(raw: String): String = runCatching {
        val info = JSONObject(raw)
        listOf("seen", "pages", "frames", "crossOrigin", "shadow", "imgTotal", "canvasTotal", "incomplete", "backgrounds")
            .joinToString(" ") { "$it=${info.optInt(it, -1)}" }
    }.getOrDefault("none")

    private val prefetchNetworkAllowed = MutableStateFlow(true)
    private var prefetchPlan: Job? = null
    private var prefetchProof: Job? = null
    private data class PrefetchSample(
        val chapter: String,
        val cfg: TranslateConfig,
        val identity: String,
        val scale: Float,
        val text: String,
        val centreRect: IntRect? = null,
        val centreRegions: Int = -1,
    )
    private var prefetchSample: PrefetchSample? = null

    /** What the last containment check measured, kept for the page report after the status line has moved on. */
    private var lastProof: PrefetchCheckResult? = null

    /** The first words the visible side read, so a report says what the screen actually held. */
    private var lastVisibleSample: String = ""

    /** What the extractor saw on a page where it found no page images: written by the gate, printed by the report. */
    private var extractorNotes: String = ""

    /** Marks a detail that belongs to an earlier verdict, so a line he reads is never mistaken for the current one. */
    private val lastDetail = "last: "

    /**
     * One line per gate the reader stops at, under the tag the verdict line already uses.
     *
     * The status line names the gate holding prepare-ahead back; this says the same to a phone log, so a report about a
     * silent or stuck reader can be read back rather than inferred. Nothing else is written.
     */
    /** Publish a prepare-ahead state only when it changes. Scroll itself does not publish a work state. */
    /**
     * This capture's busy gate, from the reader's own two facts: the scan, and whether the page is in front of him.
     *
     * Read here rather than at the call site so the reader's own answer about the screen is what the gate is given, and
     * so a test can ask the reader itself rather than a copy of its inputs.
     */
    @VisibleForTesting
    internal fun busyGateNow(scanRunning: Boolean): BusyGate =
        busyGate(scanRunning, pageText.hidden.value, _screen.value.active)

    private fun setGate(next: PrefetchWhy) {
        prefetchWork.value = next
    }

    private fun gateSays(why: PrefetchWhy, host: String) {
        prefetchWork.value = why
        noteGate("gate ${why.name} host=$host")
    }

    /**
     * One prepare-ahead line, or nothing at all in a private window.
     *
     * The log outlives the window, so a line written there is data about the private session that survives it. He asked
     * for nothing about the window to be kept, so the log path is part of that promise and not a separate nicety: in a
     * private window nothing is written, rather than written without the host.
     */
    private fun noteGate(line: String) {
        if (privateWindow) return
        android.util.Log.i(PREFETCH_LOG_TAG, line)
    }

    /** Local connectivity snapshot only; no network request. The UI calls it while the reader is visible. */
    fun refreshPrefetchNetwork() { prefetchNetworkAllowed.value = prefetchMayRunNow() }

    /** Fetches a page image by its own identity, with the cookies this WebView session would send. */
    /** Built on first use only: with the switch off, no second WebView is ever created. */
    private val offscreen by lazy { OffscreenRenderer(context) }

    /** A page image and where it came from, so the check can file the verdict for the path that drew it. */
    private class PageImage(val bitmap: Bitmap, val drawnHidden: Boolean, val fetched: PageImageFetcher.FetchedImage? = null)

    /**
     * Where a page image gets its cookies: the app's jar by default, the private window's own store while one is open.
     *
     * A private window with a profile of its own starts with no cookies at all, and reading the app's jar here would
     * hand the page's own requests the user's ordinary session - the one thing the window exists to prevent.
     */
    private var cookieSource: (String) -> String? =
        { url -> runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull() }

    /**
     * The private window's profile while one is open, so the prepare-ahead render draws on it rather than on the app's.
     *
     * Set from the same call that points image fetching at that store, and null again for an ordinary window.
     */
    private var privateStore: PrivateBrowserStore? = null

    /** Points image fetching at [store]'s cookies, or back at the app's jar when there is no private window. */
    internal fun useStoreCookies(store: PrivateBrowserStore?) {
        privateStore = store
        cookieSource = cookieSourceForWindow(store) { url ->
            runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
        }
    }

    // Unused in the app: a test's way into the cookie source, so it need not build a view model.
    /** What the image fetcher would be handed for [url]; the test's way in without building a whole view model. */
    internal fun cookieSourceFor(url: String): String? = cookieSource(url)

    /**
     * The document the WebView has at this moment: what a fetch carries as `Referer`.
     *
     * Kept here rather than read off the WebView from the fetch's own thread, which is not the thread a WebView may be
     * touched from. [onProgressUrl] is the same call that moves the address bar, and it fires for a single-page reader's
     * chapter change as well as for a page load, so this is the document and not the address the app opened.
     */
    @Volatile
    private var documentUrl: String? = null

    /** The WebView's own User-Agent, read where the window is attached: the page's, not OkHttp's. */
    @Volatile
    private var pageUserAgent: String? = null

    private val pageImages = PageImageFetcher(
        // A page image has to arrive or fail on its own. Without a deadline a site that drips a byte at a time holds
        // the fetch open for as long as it likes, and the page behind it is never prepared and never given up on.
        client = OkHttpClient.Builder().callTimeout(IMAGE_CALL_TIMEOUT_SECONDS, java.util.concurrent.TimeUnit.SECONDS).build(),
        cookiesFor = { url -> cookieSource(url) },
        refererFor = { documentUrl?.takeIf { it.isNotBlank() } },
        userAgent = { pageUserAgent?.takeIf { it.isNotBlank() } },
    )

    /**
     * Why the last whole-page run produced no text, in the words the report needs, or null when it produced some.
     *
     * Set where the fact is known - the hidden render's own numbers, the fetch's refusal, the engine's empty answer -
     * because the check that reports it runs after the image is gone and cannot tell the three apart by itself.
     */
    private var lastWholeCause: String? = null
    /** Whether [lastWholeCause] is a fault of this second rather than something the page said about itself. */
    private var lastWholeCauseIsFault = false

    /**
     * What the last whole-page run was handed and what came back: the decoded size, the regions, the characters.
     *
     * "The page image had no text" said nothing about whether the image decoded, how big it was, or whether the
     * recogniser answered at all. This is the sentence that separates those on the first report.
     */
    private var lastWholeRead: String? = null

    /** Per-stage milliseconds of the last whole-page run, in the pipeline's own stage order. */
    private var lastWholeStages: String = "none"

    /** Which path the last whole-page run took, and the pipeline's own outcome for it. */
    private var lastWholePath: String = "none"

    /** The page's own natural size for the image the check aimed at, as one report line. */
    private var lastCaptureMs = 0L
    private var lastCaptureAt = 0L
    private var lastOverlayCount = 0
    private var lastMapPending = 0
    private var lastMapImages = emptyList<Pair<IntRect, String>>()
    private var lastViewportRead = "none"
    private var lastViewportCache = "none"
    private var lastWholeCache = "none"
    private var lastTileRead = "none"
    /** Where the windows were cut from: the response's own bytes at their natural size, or the bounded decode. */
    private var lastTileSource = "none"
    private var lastTileResults = emptyList<String>()
    private var lastHiddenRead = "none"
    private var lastPlacement = "none"
    private val reportKeySalt = java.util.UUID.randomUUID().toString()

    /**
     * The page's scroll as the view itself has it now, in the same CSS pixels the patches are placed in, or null when
     * there is no view to ask.
     *
     * Called from the overlay's draw block on the UI thread. The bridged value is what the page reports, and it arrives
     * a frame late; this is what keeps the patches on their image while the page is moving.
     */
    fun liveScrollNow(): Pair<Int, Int>? {
        val view = web ?: return null
        // The capture's scrollX/Y and the scroll listener both use WebView page pixels at the current zoom.
        return view.scrollX to view.scrollY
    }

    /** The image under the middle of the screen at the last capture: the page he is standing on. */
    private var centreKey: String? = null

    /** How much of the viewport the last named identity covers, -1 when no capture has named one: how close the call was. */
    private var identityShare: Float = -1f
    private var identityMapped = 0
    private var identityKeyed = 0
    private var chapterLookup = "none"
    private var chapterFirst: String? = null
    private var chapterReportKeys = emptyList<String>()
    private var chapterCount = 0
    private var chapterCachedCount = 0
    private var chapterHasCurrent = false

    /** Report a redacted label and a session-only fingerprint so exact equality is still visible. */
    private fun reportImageKey(key: String?): String = pageReportKey(key, reportKeySalt)

    private fun noteChapterKeys(keys: List<String>, current: String, cachedCount: Int, lookup: String) {
        chapterLookup = lookup
        chapterFirst = keys.firstOrNull()
        chapterReportKeys = keys.take(64)
        chapterCount = keys.size
        chapterCachedCount = cachedCount
        chapterHasCurrent = current in keys
    }

    /**
     * Where each image sits in the page, in content pixels at the last capture.
     *
     * A prepared page can then be drawn where it belongs before he reaches it: the overlay already positions patches by
     * the live scroll offset, so all it needs is where the image is on the page.
     */
    private var imagePageRects: Map<String, IntRect> = emptyMap()

    /** Which windows of a long page have already been read, so a later pass from a new position does not pay twice. */
    private val tilesDone = HashMap<String, MutableSet<Int>>()
    /** Pages whose cached windows have already been re-read once to find out whether the engine can read them. */
    private val diagnosticReReads = HashSet<String>()

    /**
     * The part of that image the viewport covers, as fractions of the image from its top.
     *
     * A long page prepared top-down from the bottom of it translates everything he has already scrolled past. The windows
     * of the page he is on are therefore read from where he is looking: the window under the viewport first, then the ones
     * below it in reading order, and the ones above last.
     */
    private var centreVisibleFrom: Float = 0f
    private var fetchPreparedImage: suspend (String) -> PageImageFetcher.FetchAttempt? = { id ->
        pageImages.fetchAttempt(id)
    }
    private var renderPrepared: suspend (String, Int, Int) -> OffscreenRender? = { url, w, h ->
        // The same ad rules the page he is looking at runs under: a render that fetched what the visible page blocked
        // drew a different page, and comparing the two made the difference look like the site's answer.
        offscreen.render(
            url, w, h,
            adBlockEnabled = client.adBlockEnabled,
            blockList = client.blockList,
            // A private window writes no prepare-ahead line at all: the log outlives the window.
            log = !privateWindow,
            // And it draws on its own profile: a render on the app's would leave the session behind the window.
            store = privateStore,
        )
    }

    @VisibleForTesting
    internal fun setPreparedRendererForTest(render: suspend (String, Int, Int) -> OffscreenRender?) {
        renderPrepared = render
    }

    @VisibleForTesting
    internal fun setPreparedBitmapFetcherForTest(fetch: suspend (String) -> Bitmap?) {
        fetchPreparedImage = { id ->
            fetch(id)?.let {
                PageImageFetcher.FetchAttempt(from = null, image = PageImageFetcher.FetchedImage(it, ByteArray(0), ""))
            }
        }
    }

    /** Set while a first-page check runs, so one page cannot start two of them. */

    /**
     * The pages already prepared in this window, so a page is not translated twice while he scrolls back and forth.
     *
     * The patch cache is keyed by the pixels of a page, not by the identity the page gave it, so an identity cannot be
     * looked up there without fetching and decoding it first; this set is what can be asked before that cost.
     */
    private val preparedPages = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /**
     * The patches those pages produced, by identity: what the screen draws when he scrolls onto a prepared page.
     *
     * The patch cache cannot serve this. It is keyed by the pixels of the image that was translated, and the page
     * prepared ahead is the whole page image while the viewport path asks for the screen snapshot's key, so the two
     * never meet; kept here, the work already paid for is drawn instead of being paid for again.
     */
    private val preparedPatches = PreparedPages(
        // A page the budget took is not prepared any more: the mark that keeps it from being paid for again goes with
        // its patches, and so does the record of the windows it had finished.
        onEvicted = { identity ->
            preparedPages -= identity
            tilesDone.remove(identity)
        },
    )

    /**
     * How many pages the run in progress has finished, and how many it set out to prepare at the position he is at.
     *
     * "Pages ahead are ready" was said after each page, so one prepared page of four read as the whole window being
     * ready. The bar shows these two numbers while the queue works, and READY is only said when they meet.
     */
    val aheadDone = MutableStateFlow(0)
    val aheadWanted = MutableStateFlow(0)

    /** The chapter's page keys, kept across translations: the queue is re-aimed on every one of them. */
    private val chapterKeys = ChapterKeysCache()

    /** The pages prepared from an image the hidden window drew, so the bar can tell a served page from a proven one. */
    private val hiddenPrepared = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /**
     * True from the moment a page drawn in the hidden window was the page actually on screen.
     *
     * This is what makes the bar's control turn solid: the state has to mean "this is working", so it waits for a served
     * page instead of for the tap or for the proof. It is kept for the reading session rather than per site, because a
     * session is one site on one engine at one zoom in every case this reader has.
     */
    val hiddenServed = kotlinx.coroutines.flow.MutableStateFlow(false)

    /**
     * True while a prepare-ahead proof is running, so the bar's slot can show a spinner in the icon's place.
     *
     * A proof costs a render and a whole-page translation, which on a slow site is long enough that a control that looks
     * untouched reads as a tap that did nothing.
     */
    val hiddenWindowTesting = MutableStateFlow<String?>(null)

    /**
     * The sites, engines and zooms where he turned the hidden window off again after it had proven itself.
     *
     * Being proven is not the same as being on: a proven site he switches off keeps its proof, so turning it back on is
     * a tap and not another render, and nothing is drawn from a path he closed.
     */
    val hiddenWindowOff = kotlinx.coroutines.flow.MutableStateFlow<Set<String>>(emptySet())

    /**
     * Sites whose hidden-window proof failed in this window, so the control can say "not here" for the rest of the
     * visit and nowhere longer. A refusal on record from an earlier version is a measurement of an earlier page, and it
     * used to disable the control for good: an answer he cannot undo by tapping is not a verdict, it is a dead button.
     * Only this session's own failure is drawn as a refusal.
     */
    private val hiddenWindowRefused = kotlinx.coroutines.flow.MutableStateFlow<Set<String>>(emptySet())

    /** The queue starts with a validated image source and engine for this viewport. */
    private var prefetchUnit: CompletableDeferred<Unit>? = null
    private var lastPrefetchHandoff = "none"
    private var viewportWantsPriority = false

    /** One paid/expensive unit may drain. A moved viewport gets priority before a second unit can start. */
    private suspend fun <T> withPrefetchUnit(block: suspend (() -> Boolean) -> T): T {
        val firstTick = scrollTicks.value
        val done = CompletableDeferred<Unit>()
        prefetchUnit = done
        return try {
            block { scrollTicks.value != firstTick || viewportWantsPriority }
        } finally {
            if (scrollTicks.value != firstTick) lastPrefetchHandoff = "scrolled during unit; yielded after current tile or request"
            if (prefetchUnit === done) prefetchUnit = null
            done.complete(Unit)
        }
    }

    private var prepareAheadCfg: TranslateConfig? = null
    private var prepareAheadHiddenOnly = false
    private val prepareAhead = PrepareAheadQueue(
        cached = { it in preparedPages },
        allowed = {
            val allowed = prefetchMayRunNow() && settings.value.readerPrefetch > 0
            if (!allowed) refreshPrefetchNetwork()
            allowed
        },
        translate = { identity ->
            val cfg = checkNotNull(prepareAheadCfg)
            setGate(PrefetchWhy.QUEUED)
            awaitViewportQuiet()
            if (prefetchMayRunNow() && settings.value.readerPrefetch > 0) {
                setGate(PrefetchWhy.PREPARING)
                val whole = withPrefetchUnit { moved ->
                    translateWholePageWithSource(identity, cfg, hiddenOnly = prepareAheadHiddenOnly, shouldYield = moved)
                }
                if (whole.translated && whole.complete) {
                    preparedPages += identity
                    if (whole.drewHidden) hiddenPrepared += identity
                    preparedPatches.put(identity, whole.patches)
                    // Placed where he will see them, not merely translated: "ready" waits for this.
                    insertPrepared(identity)
                    aheadDone.value = aheadDone.value + 1
                }
                // A page only partly read - the windows from where he is looking downward - is left out of the prepared
                // set above, so a scroll up reads the windows above him from wherever he is looking then.
                if (!whole.translated) setGate(PrefetchWhy.PAGE_FAILED)
                // What the budget is spent on: the screens this page turned out to be.
                whole.screens
            } else {
                refreshPrefetchNetwork()
                0f
            }
        },
    )

    /**
     * Whether prepare-ahead may run on the connection the phone is on now.
     *
     * Asked again for every page and before every proof, so a chapter that started on Wi-Fi and carried on into mobile
     * data stops where it is. A phone that cannot say what it is on answers [PrefetchNetwork.UNKNOWN], which is allowed:
     * a missing answer must not cost him a feature.
     */
    private fun prefetchMayRunNow(): Boolean =
        prefetchAllowed(settings.value.prefetchWifiOnly, currentPrefetchNetwork(context))

    /** host, engine and zoom already checked again since this reader was opened, so a stored refusal is not final. */
    private val checkedThisSession = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /** Run the requested hidden proof independently of identity trust; never prove it using a direct fetch. */
    private fun prepareAfterViewport(
        cfg: TranslateConfig,
        current: String?,
        scale: Float,
        viewportText: String? = null,
        /** On-screen images still downloading when this capture was taken: a fetch of one of those proves nothing. */
        pending: Int = 0,
        /** The rect of the page image the identity names, in capture coordinates, and the regions that fell on it. */
        centreRect: IntRect? = null,
        centreRegions: Int = -1,
    ) {
        // The reader is reading the chapter for its text, or its page is off screen: prepare-ahead waits, and the bar is
        // told so rather than left with the last thing it said. The line is only said while the page is on screen: it
        // reads "reading the chapter now", which is not true of a page he has left.
        val busy = busyGateNow(scanRunning)
        if (busy.waits) {
            noteGate("gate SKIPPED scan=$scanRunning pageText=${pageText.hidden.value} onScreen=${_screen.value.active}")
            busy.why?.let { setGate(it) }
            return
        }
        refreshPrefetchNetwork()
        if (settings.value.readerPrefetch <= 0 || !prefetchNetworkAllowed.value) {
            // The bar is told which of the two it is, in the same words the plan's own early stop uses: a reader with
            // prepare-ahead off and one on a metered connection looked the same - a line that never changed - and the
            // two states that name them were only ever written by a plan that had already started.
            noteGate("gate SKIPPED pages=${settings.value.readerPrefetch} network=$prefetchNetworkAllowed")
            setGate(
                prefetchWhyAfterPlan(
                    prepareAheadOn = settings.value.readerPrefetch > 0,
                    networkAllowed = prefetchNetworkAllowed.value,
                ),
            )
            return
        }
        val view = web ?: return
        // The last verdict's detail is kept until a new verdict replaces it, marked as the last one's. Clearing it on
        // the next capture is what made a report tapped a minute later say "detail=null" while the status line had
        // already shown the ratio: the reason existed, it had simply been thrown away.
        prefetchDetail.value?.let { if (!it.startsWith(lastDetail)) prefetchDetail.value = lastDetail + it }
        val chapter = _ui.value.url
        val host = runCatching { java.net.URI(chapter).host.orEmpty() }.getOrDefault("")
        if (host.isBlank()) {
            // A page with no address is not a chapter with no images: they read the same on the status line otherwise,
            // and they have nothing to do with each other.
            prefetchDetail.value = "no page address"
            gateSays(PrefetchWhy.CANNOT_FETCH, chapter)
            return
        }
        val engine = cfg.engineId.name
        // The proof's own zoom, not its band: a pinch inside the band still means the capture it started from is stale.
        val scaleKey = prefetchZoomKey(scale)
        val key = hiddenWindowKey(host, engine, scale)
        val identity = prefetchRecord.verdict(host, engine, scale)
        val noFetch = prefetchCannotFetch(settings.value.prefetchChecks, host, engine, scale)
        val hidden = prefetchRecord.offscreenVerdict(host, engine, scale)
        val hiddenReady = hidden == PrefetchVerdict.TRUSTED && key !in hiddenWindowOff.value
        val hiddenRequested = key in hiddenWindowAsked.value && hidden == PrefetchVerdict.UNCHECKED
        val useHidden = hiddenReady && noFetch
        if (current != null && !viewportText.isNullOrBlank()) {
            prefetchSample = PrefetchSample(chapter, cfg, current, scale, viewportText, centreRect, centreRegions)
        }
        fun stillHere() = web === view && _ui.value.url == chapter && _ui.value.config == cfg &&
            prefetchZoomKey(_zoom.value) == scaleKey && _screen.value.active && !pageText.hidden.value

        if (prefetchProof?.isActive == true) {
            prefetchWork.value = PrefetchWhy.CHECK_PENDING
            return
        }
        // A stored "nothing to fetch" is not an answer about the page in front of him: it is what one earlier attempt
        // found. Read as a refusal it skipped the check for good, so the line repeated an old verdict as though it were
        // live. It is checked again here, and the live answer replaces it.
        val unchecked = identity == PrefetchVerdict.UNCHECKED || (noFetch && hidden != PrefetchVerdict.TRUSTED) ||
            // A refusal on record is a measurement too, and it can be wrong now: the page changed, the site fixed its
            // images, the fetch was refused for a reason that is gone. Once per session and config it is checked again,
            // so an old refusal can never be the last word; what it finds is written down and read from then on.
            (identity == PrefetchVerdict.REJECTED && checkedThisSession.add(hiddenWindowKey(host, engine, scale)))
        if (hiddenRequested || (unchecked && !useHidden)) {
            if (current == null) { gateSays(PrefetchWhy.NO_CURRENT_IMAGE, host); return }
            if (pageImageUrl(current) == null) {
                prefetchDetail.value = identityScheme(current)
                gateSays(PrefetchWhy.CANNOT_FETCH, host)
                return
            }
            if (viewportText.isNullOrBlank()) { gateSays(PrefetchWhy.UNCHECKED, host); return }
            prefetchWork.value = PrefetchWhy.CHECK_PENDING
            if (hiddenRequested) hiddenWindowTesting.value = key
            prefetchProof = viewModelScope.launch {
                var fetchedForProof: PageImage? = null
                // This check's own address, taken from the fetch's own result: the shared trace is written by every fetch,
                // and a page fetched beside this one would put its address in the report.
                var fetchedAddress: String? = null
                try {
                    awaitViewportQuiet()
                    if (!stillHere()) return@launch
                    val proofTick = scrollTicks.value
                    val proof = withPrefetchUnit { moved -> PrefetchCheck(
                        fetch = { id ->
                            // The address is taken from the attempt, not from the image: a fetch that was refused
                            // produced no image, and the address it was refused at is exactly what the report needs.
                            if (hiddenRequested) {
                                true
                            } else {
                                fetchPreparedImage(id).also {
                                    fetchedForProof = it?.image?.let { image ->
                                        PageImage(image.bitmap, drawnHidden = false, fetched = image)
                                    }
                                    fetchedAddress = it?.from
                                }?.image != null
                            }
                        },
                        translateWhole = { id ->
                            val image = if (hiddenRequested) hiddenPageImage(id) else fetchedForProof.also { fetchedForProof = null }
                            if (image == null) {
                                // No page image at all: a render that never finished or a fetch that failed. The check's
                                // own "no text" carries the cause, which is where that fact belongs.
                                emptyList()
                            } else {
                                val whole = translatePageImage(id, cfg, image, proofOnly = true, shouldYield = moved)
                                when {
                                    // The engine could not translate the page image: a spent key, a rate limit. The
                                    // check names it as a fault and files nothing, instead of reading it as no text.
                                    whole.engineFailed -> null
                                    // The strip read stopped early, so what came back is part of the page and not a
                                    // comparison of it: the cause line already says where it stopped.
                                    !whole.translated -> emptyList()
                                    else -> whole.sources
                                }
                            }
                        },
                        // The comparison's own numbers, through the one logger that writes nothing in a private window.
                        log = { line -> noteGate(line) },
                        // Why the hidden side read nothing, so the report names the fact instead of one sentence for three.
                        noTextCause = { lastWholeCause },
                    ).run(
                        host, current, viewportText, rect = centreRect, regions = centreRegions,
                        // The address the bytes came from, which a redirect can make another host's: asked after the check's
                        // own fetch, so it names this page and not whatever was fetched before it. A hidden render
                        // fetches nothing, so it has no address to name.
                        fetchedUrl = { fetchedAddress },
                    ) }
                    if (scrollTicks.value != proofTick) return@launch
                    lastProof = proof
                    CompareDump.numbers(
                        "\nidentity=${proof.identity}\nfetchedUrl=${proof.fetchedUrl ?: "none"}" +
                            "\ncontainment visible=${proof.visibleWords} matched=${proof.matchedWords} " +
                            "hidden=${proof.hiddenWords} ratio=${"%.3f".format(proof.agreement)} " +
                            "reason=${proof.reason} agrees=${proof.agrees}\n" +
                            "hiddenSaid=${proof.hiddenSample}\n",
                    )
                    CompareDump.close()
                    if (!stillHere()) return@launch
                    // Nothing about the site was measured when the answer came from a fault of this second: a fetch that
                    // failed while the page's images were still arriving, an engine that could not translate the page
                    // image, or a "no text" a broken render or a cache-only read produced. A verdict is a fact about a
                    // site that outlives the page, so none of those may write one.
                    val unmeasured = unmeasuredReason(proof.reason, pending, lastWholeCauseIsFault)
                    // One answer, filed once: the check's own answer about the site, or nothing because the answer was
                    // this second's. The rule lives in prefetchFiling so a spent key cannot file a refusal on either
                    // path - the ordinary one or the hidden window's.
                    when (
                        prefetchFiling(
                            proof.reason, pending, lastWholeCauseIsFault, hiddenRequested,
                            renderFailed = hiddenRequested && prefetchDetail.value == "render-failed",
                        )
                    ) {
                        PrefetchFiling.OFFSCREEN -> {
                            prefetchRecord.recordOffscreen(host, engine, scale, proof.agrees)
                            // This window's own answer, drawn as the refusal and dropped when he asks again.
                            if (!proof.agrees) hiddenWindowRefused.update { it + key }
                        }
                        PrefetchFiling.NOTHING -> if (!hiddenRequested && unmeasured != null) {
                            // Nothing about the site was measured: what happened is this second's fault and not the
                            // site's, so nothing is filed against it. The check runs again on the next page, and the
                            // line under the bar says what happened instead of telling him the site cannot prepare
                            // ahead.
                            noteGate("gate unmeasured host=$host reason=${proof.reason} why=$unmeasured")
                            prefetchDetail.value = when (unmeasured) {
                                "image-still-arriving" -> "the page's image was still arriving"
                                "engine-could-not-translate" -> "the engine could not translate the page image"
                                else -> lastWholeCause ?: "the page image read nothing this time"
                            }
                        }
                        PrefetchFiling.NO_FETCH -> prefetchRecord.recordNoFetch(host, engine, scale)
                        PrefetchFiling.AGREEMENT -> prefetchRecord.record(host, engine, scale, proof.agrees)
                    }
                    if (hiddenRequested) _hiddenWindowAsked.update { it - key }
                    logPrefetchVerdict(host, engine, scale, proof.agrees, proof.agreement, 1)
                    if (!stillHere()) return@launch
                    if (proof.agrees) {
                        planAhead(view, chapter, cfg, current, hiddenOnly = hiddenRequested)
                    } else {
                        // The number it failed at, not only that it failed: the line under the bar already prints
                        // [prefetchDetail] in brackets, and "the images do not match" cannot be acted on while
                        // "containment 74/120=0.62<0.90" can.
                        if (proof.reason == "no-text") {
                            // Three different facts used to arrive as one sentence. Only the last is about the site.
                            prefetchDetail.value = when {
                                proof.noTextCause == null -> "the page image had no text"
                                else -> "no text read: " + proof.noTextCause
                            }
                        }
                        if (proof.reason == "centre-empty") {
                            // In words: a "0/0" under the bar tells him nothing about why nothing was prepared.
                            prefetchDetail.value = "the centre of the screen is not on the page image"
                        }
                        if (proof.reason == "compared") {
                            prefetchDetail.value = "containment " + proof.matchedWords + "/" + proof.visibleWords +
                                "=" + "%.2f".format(proof.agreement) + "<" + "%.2f".format(proof.bar)
                            noteGate(
                                "gate containment host=$host visible=${proof.visibleWords} matched=${proof.matchedWords} " +
                                    "ratio=${"%.3f".format(proof.agreement)} bar=${proof.bar} -> refused",
                            )
                        }
                        prefetchWork.value = prefetchWhyAfterCheck(proof.reason, hiddenRequested, unmeasured)
                    }
                } finally {
                    fetchedForProof?.bitmap?.recycle()
                    if (hiddenRequested) hiddenWindowTesting.value = null
                }
            }
            return
        }
        if (identity == PrefetchVerdict.TRUSTED || useHidden) {
            if (current == null) { prefetchWork.value = PrefetchWhy.NO_CURRENT_IMAGE; return }
            planAhead(view, chapter, cfg, current, hiddenOnly = useHidden)
            return
        }
        prefetchWork.value = when {
            noFetch && hidden == PrefetchVerdict.REJECTED -> PrefetchWhy.HIDDEN_FAILED
            // A site whose images cannot be fetched is not a site that disagreed: its answer is the one that offers the
            // hidden window, and losing this line here is what left that path with nothing to offer and nothing to say.
            noFetch -> PrefetchWhy.CANNOT_FETCH
            else -> PrefetchWhy.REJECTED
        }
    }

    private fun planAhead(view: WebView, chapter: String, cfg: TranslateConfig, current: String, hiddenOnly: Boolean) {
        prefetchPlan?.cancel()
        // Remembered so a scroll too small to capture can re-aim the window from the page image the app last knew.
        lastPlannedIdentity = current
        val scrollAt = lastScrollAt
        prefetchPlan = viewModelScope.launch {
            // Reading the chapter's page list is work the reader can see: without a line here the bar kept whatever the
            // last scroll said while this was happening, and READING_CHAPTER was a state nothing ever set.
            setGate(PrefetchWhy.READING_CHAPTER)
            val pages = chapterPageKeysFor(view, current)
            if (web !== view || _ui.value.url != chapter || _ui.value.config != cfg || lastScrollAt != scrollAt ||
                !_screen.value.active || pageText.hidden.value) {
                // The plan stopped where it started, and the line it wrote must not stay "reading the chapter" for the
                // rest of the chapter: nothing is pending, and the reader's next scroll says its own line.
                setGate(PrefetchWhy.IDLE)
                return@launch
            }
            refreshPrefetchNetwork()
            val limit = settings.value.readerPrefetch
            if (limit <= 0 || !prefetchNetworkAllowed.value) {
                // What stopped it, in its own words: the setting, or the connection.
                setGate(prefetchWhyAfterPlan(prepareAheadOn = limit > 0, networkAllowed = prefetchNetworkAllowed.value))
                return@launch
            }
            val at = pages.indexOf(current)
            // Nothing found is the one answer that needs the extractor's own account: what it saw, and what it could
            // not look into. Without it the gate says "no images" and the cause is left to guesswork.
            if (pages.isEmpty()) extractorNotes = chapterPagesVerbose(view).orEmpty()
            val below = if (at >= 0) pages.drop(at + 1).take(PrepareAheadQueue.MAX_PAGES).toSet() else emptySet()
            for (identity in below) insertPrepared(identity)
            if (web !== view || _ui.value.url != chapter || lastScrollAt != scrollAt) {
                setGate(PrefetchWhy.IDLE)
                return@launch
            }
            readyBelow.value = below
            // Cached work does not restart the queue. It is not evidence that the bubbles were placed, either, so
            // leave an existing ready line alone or show no work status.
            val window = if (at >= 0) prepareAhead.pagesFrom(pages, current, limit) else emptyList()
            // One line for this scroll, decided before it is written, so a settled window publishes nothing at all.
            setGate(
                when {
                    pages.isEmpty() -> PrefetchWhy.NO_CHAPTER_IMAGES
                    at < 0 -> PrefetchWhy.NO_CURRENT_IMAGE
                    // The page he is on counts: only when there is nothing to prepare from here on is it the end.
                    window.isEmpty() -> when {
                        at == pages.lastIndex -> PrefetchWhy.NO_PAGES_LEFT
                        hasPlacedBelow(below) -> PrefetchWhy.READY
                        else -> PrefetchWhy.IDLE
                    }
                    // Work is genuinely about to start: the queue begins on the first of these pages now.
                    else -> PrefetchWhy.QUEUED
                },
            )
            if (window.isNotEmpty()) {
                prepareAheadCfg = cfg
                prepareAheadHiddenOnly = hiddenOnly
                // The count is against the position he is at now, so a scroll that re-aims the queue restarts it: what
                // was prepared further down is kept, and the number he sees is about the pages in front of him.
                aheadWanted.value = window.size
                aheadDone.value = 0
                // The setting is a budget in screens: four screens is several short pages on one site and one or two
                // long ones on another. It gates starting a page, never finishing one.
                prepareAhead.start(
                    viewModelScope, chapter, pages, current, limit,
                    budgetScreens = limit,
                    onFinished = {
                        setGate(when {
                            at == pages.lastIndex && current in preparedPages -> PrefetchWhy.NO_PAGES_LEFT
                            prefetchWork.value == PrefetchWhy.PAGE_FAILED -> PrefetchWhy.PAGE_FAILED
                            hasPlacedBelow(below) -> PrefetchWhy.READY
                            else -> PrefetchWhy.IDLE
                        })
                    },
                )
            }
        }
    }

    private fun hasPlacedBelow(below: Set<String>, screen: ScreenSession = _screen.value): Boolean {
        val (scrollX, scrollY) = _scroll.value
        val (viewportW, viewportH) = lastViewport
        if (viewportW <= 0 || viewportH <= 0) return false
        val range = protectedRange(scrollY, viewportH)
        return screen.patches.any { patch ->
            if (!patch.prepared) return@any false
            val key = patch.anchor?.key
            val rect = patch.rectAt(_zoom.value)
            screen.active && key != null && key in below && rect.bottom > scrollY && rect.top < range.bottom &&
                rect.right > scrollX && rect.left < scrollX + viewportW
        }
    }

    private fun cancelPrefetch() {
        prepareAhead.cancel()
        prefetchPlan?.cancel(); prefetchPlan = null
        prefetchProof?.cancel(); prefetchProof = null
        prefetchSample = null
        readyBelow.value = emptySet()
        overlayDraw.value = null
    }

    /**
     * The chapter's page keys: the ones read for this page when they are still fresh, so a translation does not walk
     * the whole document again to re-aim the queue at the same list.
     */
    private suspend fun chapterPageKeysFor(view: WebView, current: String): List<String> {
        val url = _ui.value.url
        val cached = chapterKeys.get(url, now())
        if (cached != null && current in cached) {
            noteChapterKeys(cached, current, cached.size, "cache-hit")
            return cached
        }
        // A lazy-loaded image can already be in the fresh viewport map but not in the cached chapter list. Re-read
        // only on the mismatch; never substitute another visible or previous image to make the gate pass.
        val keys = if (cached == null) chapterPageKeysWaiting(view) else chapterPageKeys(view)
        if (web !== view || _ui.value.url != url) return emptyList()
        noteChapterKeys(keys, current, cached?.size ?: 0, when {
            cached != null && current in keys -> "refreshed-match"
            cached != null && keys.isEmpty() -> "refreshed-empty"
            cached != null -> "refreshed-still-missing"
            current in keys -> "live-match"
            keys.isEmpty() -> "live-empty"
            else -> "live-missing-current"
        })
        if (keys.isNotEmpty()) chapterKeys.put(url, keys, now())
        return keys
    }

    /**
     * The one quiet line a site says when prepare-ahead is off there, or null when it is not off.
     *
     * It is deliberately the same slot as the engine label rather than a third line: the bar keeps one height, so the
     * reader's art cannot move under patches already made.
     */
    fun prefetchNote(): String? {
        val host = runCatching { java.net.URI(_ui.value.url).host.orEmpty() }.getOrDefault("")
        if (host.isBlank()) return null
        val engine = _ui.value.config?.engineId?.name ?: return null
        if (prefetchRecord.verdict(host, engine, _zoom.value) != PrefetchVerdict.REJECTED) return null
        return context.getString(UiR.string.reader_prefetch_off_here)
    }

    /**
     * Asks this site's question again now, instead of living with the answer on record.
     *
     * Everything prepare-ahead knows about a site is a measurement of a page: that its image could not be fetched, that
     * two translations disagreed, that the hidden window did not work. Each is true of one moment, and each was being
     * read as true for good. The reader is offered this action exactly while one of those answers is what is holding
     * prepare-ahead back here; it forgets this config's answers and runs the check again on the page in front of him.
     */
    fun checkAgain() {
        val host = runCatching { java.net.URI(_ui.value.url).host.orEmpty() }.getOrDefault("")
        val engine = _ui.value.config?.engineId?.name
        if (host.isBlank() || engine == null) return
        val scale = _zoom.value
        val key = hiddenWindowKey(host, engine, scale)
        // The session's one automatic re-check is spent by hand here, and a refused hidden window is offered again: the
        // action exists to ask a second time, so nothing it would re-ask may stay shut.
        checkedThisSession.remove(key)
        hiddenWindowOff.update { it - key }
        hiddenWindowRefused.update { it - key }
        prefetchDetail.value = null
        val sample = prefetchSample
        if (sample == null) {
            // Nothing measured on this page yet, so nothing to re-measure: the next capture asks the question anyway.
            prefetchWork.value = PrefetchWhy.UNCHECKED
            return
        }
        prefetchWork.value = PrefetchWhy.CHECK_PENDING
        viewModelScope.launch {
            if (!privateWindow) settingsRepo.forgetVerdictsHere(host, engine, scale)
            prepareAfterViewport(
                sample.cfg, sample.identity, sample.scale, sample.text,
                centreRect = sample.centreRect, centreRegions = sample.centreRegions,
            )
        }
    }

    /**
     * A page image and where it sits in the capture: the identity the hidden render fetches, its rectangle, and how
     * much of the viewport it covers - the number that says how close the call between two images was.
     */
    private class CentreImage(val key: String, val rect: IntRect, val share: Float = 0f)

    /** The identity of the page image taking up most of the screen, or null when no image is on it. */
    private fun identityOnScreen(c: ViewportCapture): String? = imageMostOnScreen(c)?.key

    /**
     * The page image taking up most of the screen with its rect, or null when no image is on it.
     *
     * Most of the screen, not the point under the middle of it: a long strip is a stack of images with gaps between
     * them, so the exact middle of the viewport lands in a gap and a single point then names no image at all - which is
     * the page he was reading going unidentified while prepare-ahead had worked a moment earlier. The image covering the
     * largest part of the viewport is the one he is looking at; the middle of the screen only decides between two that
     * cover the same amount, and when nothing overlaps the viewport the middle is tried as the last resort.
     *
     * The rect is what makes the containment check mean something: the viewport is a window over several page images,
     * so only the regions whose boxes fall on this one are the picture the hidden render fetches.
     */
    private fun imageMostOnScreen(c: ViewportCapture): CentreImage? {
        val vw = c.bitmap.width
        val vh = c.bitmap.height
        if (vw <= 0 || vh <= 0) return null
        val cx = vw / 2
        val cy = vh / 2
        val area = DoubleArray(c.images.size) { i ->
            val r = c.images[i]
            if (c.imageKeys.getOrNull(i).isNullOrBlank()) return@DoubleArray -1.0
            val w = minOf(r.right, vw) - maxOf(r.left, 0)
            val h = minOf(r.bottom, vh) - maxOf(r.top, 0)
            if (w <= 0 || h <= 0) 0.0 else w.toDouble() * h.toDouble()
        }
        val viewport = vw.toDouble() * vh.toDouble()
        // The largest overlap wins; a tie goes to the image the middle of the screen is actually on.
        var best = -1
        for (i in area.indices) {
            if (area[i] <= 0.0) continue
            if (best < 0 || area[i] > area[best] ||
                (area[i] == area[best] && c.images[i].contains(cx, cy) && !c.images[best].contains(cx, cy))
            ) {
                best = i
            }
        }
        if (best < 0) {
            // Nothing overlaps the viewport: fall back to the point, which is what this used to do on its own.
            val at = c.images.indexOfFirst { it.contains(cx, cy) }
            val key = c.imageKeys.getOrNull(at)?.takeIf { it.isNotBlank() } ?: return null
            return CentreImage(key, c.images[at], 0f)
        }
        val key = c.imageKeys[best].takeIf { it.isNotBlank() } ?: return null
        return CentreImage(key, c.images[best], (area[best] / viewport).toFloat().coerceIn(0f, 1f))
    }

    /**
     * One page translated whole: the lines it produced in reading order, whether its image was drawn in a hidden
     * window, the patches it rendered (in whole-image percentages, what the screen draws for the visible part), and
     * whether the translation really came back.
     */
    private class WholePage(
        val lines: List<String>,
        /** The source text the engine read, in the same order: what the containment check compares, because it is the
         *  one thing both sides of it can agree on word for word. */
        val sources: List<String>,
        val drewHidden: Boolean,
        val patches: List<Patch>,
        /** False when the engine failed: nothing was prepared, and the screen must translate that page itself. */
        val translated: Boolean,
        /**
         * True when the engine itself could not translate at all - a spent key, a rate limit, a timeout.
         *
         * Its own fact because an empty [sources] is what a page with no text looks like: the check files the first as a
         * fault of this second and files nothing, and reads the second as the page's own answer.
         */
        val engineFailed: Boolean = false,
        /**
         * False when only part of a long page was read - the windows from where he was looking downward, with the ones
         * above him left for a scroll up. The page is not marked prepared, so a later pass can finish it from wherever he
         * is looking then.
         */
        val complete: Boolean = true,
        /** How many screens of this page were read: what the prepare-ahead budget is measured in. */
        val screens: Float = 1f,
    )

    /** Proof and queue use the same full-width windows and combine the same source lines in reading order. */
    private suspend fun translateWholeTiles(
        identity: String, cfg: TranslateConfig, strip: PageImageFetcher.Strip, proofOnly: Boolean, shouldYield: () -> Boolean,
    ): WholePage {
        val lines = ArrayList<String>()
        val sources = ArrayList<String>()
        var timing = 0L
        var translated = true
        val kept = ArrayList<Patch>()
        val windowsDone = if (proofOnly) HashSet<Int>() else tilesDone.getOrPut(identity) { HashSet() }
        if (!proofOnly) {
            preparedPatches.protect(identity)
            preparedPatches.get(identity)?.let(kept::addAll)
        }
        val firstVisible = if (identity == centreKey) {
            ((centreVisibleFrom * strip.height) / PageImageFetcher.TILE_PX).toInt().coerceIn(0, strip.count - 1)
        } else 0
        var read = 0
        var hits = 0
        val tileFacts = ArrayList<String>()
        lastTileRead = "start=$firstVisible count=${strip.count} proof=$proofOnly"
        lastTileResults = emptyList()
        try {
            for (index in firstVisible until strip.count) {
                if (shouldYield()) break
                if (index in windowsDone) continue
                // Own one tile at a time. If this window fails to decode, nothing marks it done or changes page height.
                val tileStarted = now()
                val tile = withContext(Dispatchers.IO) { strip.read(index) }
                val tileDecode = now() - tileStarted
                if (tile == null) {
                    tileFacts += "tile[$index] decode-failed ms=$tileDecode"
                    translated = false
                    break
                }
                try {
                    val tilePatches = ArrayList<Patch>()
                    // What the engine itself said for this window, kept beside what the cache replayed for it: a cache hit
                    // never reaches the engine, so it can never answer the question of whether the engine can read this
                    // page. Without this the report said "the engine read no lines" for a window the engine never saw.
                    val tileNotes = ArrayList<String>()
                    val result = pipeline.translate(
                        ImageSource.Native(tile), cfg, imageId = "$identity#tile$index", privatePage = privateWindow,
                        debug = { line -> if (tileNotes.size < 6) tileNotes += line },
                    ) { patch ->
                        if (!proofOnly) {
                            val ny = (strip.top(index) * 100f + patch.yPct * tile.height) / strip.height
                            val nh = patch.hPct * tile.height / strip.height
                            val pixels = patch.image
                            val made = if (pixels == null) {
                                Patch(patch.xPct, ny, patch.wPct, nh, patch.webp)
                            } else Patch(patch.xPct, ny, patch.wPct, nh, pixels) { patch.webp }
                            tilePatches += made
                            // Drawn the moment its own text lands, not when this window's last region comes back: the
                            // engine already answers region by region, and holding them until the window finished meant
                            // a tall page showed its first bubbles only after the whole window had been translated.
                            // This draws what was already paid for; it asks the engine for nothing new.
                            kept += made
                            preparedPatches.put(identity, kept.toList())
                            viewModelScope.launch { insertPrepared(identity) }
                        }
                    }.getOrNull()
                    if (result == null) {
                        tileFacts += "tile[$index] translation-failed decodeMs=$tileDecode"
                        translated = false
                        break
                    }
                    read++
                    if (result.fromCache) hits++
                    if (tileFacts.size < 40) {
                        // The window's own pixels, the answer the engine gave for them, and whether it was asked at all.
                        // The text is cut short: the report leaves the phone, and a page's lines are his reading.
                        val readText = result.regionSources.map { it.source }.filter { it.isNotBlank() }
                        val sample = readText.joinToString(" | ").replace('\n', ' ').trim()
                        tileFacts += "tile[$index] y=${strip.top(index)} size=${tile.width}x${tile.height} " +
                            "engine=${if (result.fromCache) "cache" else "read"} lines=${result.contextPairs.size} " +
                            "chars=${readText.sumOf { it.length }} regions=${result.regionCount} patches=${result.patchCount} " +
                            "decodeMs=$tileDecode workMs=${result.timingMs} skip=${result.skippedReason}" +
                            (if (sample.isNotEmpty()) " text=\"${sample.take(TILE_TEXT_SAMPLE)}\"" else "") +
                            (if (tileNotes.isNotEmpty()) " notes=${tileNotes.size}" else "")
                    }
                    timing += result.timingMs
                    result.contextPairs.forEach { lines += it.translation; sources += it.source }
                    windowsDone += index
                    // The window's patches were placed one by one as they arrived; there is nothing left to publish here
                    // beyond the window being done, so the page is not re-placed with the same patches a second time.
                    if (!proofOnly && tilePatches.isNotEmpty()) insertPrepared(identity)
                } finally {
                    tile.recycle()
                }
            }
            // A page whose windows all came back from the patch cache says nothing about whether the engine can read it:
            // the cache replays patches and keeps no text. On-device engines pay for one window to answer that, once per
            // page, so the report can say what the engine read instead of that it read nothing. The read bypasses the
            // cache, which also means it writes nothing, so the entry that answered above is left exactly as it was.
            if (!proofOnly && read > 0 && hits == read && !cfg.engineId.needsKey && diagnosticReReads.add(identity)) {
                val index = firstVisible
                val tile = withContext(Dispatchers.IO) { strip.read(index) }
                if (tile != null) {
                    try {
                        val notes = ArrayList<String>()
                        val fresh = pipeline.translate(
                            ImageSource.Native(tile), cfg, imageId = "$identity#tile$index#reread",
                            privatePage = privateWindow, bypassCache = true,
                            debug = { line -> if (notes.size < 6) notes += line },
                        ) { }.getOrNull()
                        val readText = fresh?.regionSources?.map { it.source }?.filter { it.isNotBlank() }.orEmpty()
                        val sample = readText.joinToString(" | ").replace('\n', ' ').trim()
                        if (tileFacts.size < 40) {
                            tileFacts += "reread[$index] y=${strip.top(index)} size=${tile.width}x${tile.height} " +
                                "engine=${if (fresh == null) "failed" else "read"} lines=${fresh?.contextPairs?.size ?: 0} " +
                                "chars=${readText.sumOf { it.length }} regions=${fresh?.regionCount ?: 0} " +
                                "patches=${fresh?.patchCount ?: 0} workMs=${fresh?.timingMs ?: 0} " +
                                "skip=${fresh?.skippedReason}" +
                                (if (sample.isNotEmpty()) " text=\"${sample.take(TILE_TEXT_SAMPLE)}\"" else "") +
                                (if (notes.isNotEmpty()) " notes=${notes.size}" else "")
                        }
                    } finally {
                        tile.recycle()
                    }
                }
            }
        } finally {
            if (!proofOnly) preparedPatches.release(identity)
        }
        lastTileResults = tileFacts.toList()
        lastTileRead += " read=$read alreadyDone=${windowsDone.size - read} omitted=${(read - 40).coerceAtLeast(0)} yielded=${shouldYield()}"
        lastWholeCache = "tileHits=$hits tileMisses=${read - hits}"
        lastWholeRead = "strip tiles=${strip.count} width=${strip.width} height=${strip.height} lines=${lines.size} chars=${sources.sumOf { it.length }}"
        lastWholePath = "direct-fetch-tiled"
        val moved = shouldYield()
        val blank = sources.none { it.isNotBlank() }
        // A window the cache replayed kept no text, so a blank read that had one is a page the check only half read: not
        // a measurement of the site, whether every window came from the cache or only some of them.
        val cached = readFromCache(hits, read)
        val cacheOnly = blank && readOnlyFromCache(hits, read)
        lastWholeCause = when {
            moved -> "the reader moved; paused after $read full-width windows"
            !translated -> "the full-width strip read stopped at window ${firstVisible + read + 1}"
            blank && strip.width < PageImageFetcher.MIN_SHORT_SIDE ->
                "the full-width strip is too small to read (${strip.width}px wide)"
            cacheOnly ->
                "all $read full-width windows came from the patch cache; the engine was not asked and the cache keeps no text"
            blank && cached ->
                "$hits of $read full-width windows came from the patch cache, which keeps no text"
            blank -> "the engine read no lines from $read full-width windows"
            else -> null
        }
        // Which of those is this second's fault and which is the page's own answer: a strip whose lettering is gone at
        // its own width, and a page the engine found no lines on, are answers about the site. Counted as faults along
        // with the rest, they meant a check of a page with no text filed nothing every time, so the site was never
        // judged at all.
        lastWholeCauseIsFault = stripReadIsFault(moved, translated, blank, cached)
        lastWholeStages = "tiles=${strip.count} read=$read total=$timing"
        return WholePage(lines, sources, false, kept, translated, complete = windowsDone.size == strip.count,
            screens = strip.height.toFloat() / lastViewport.second.coerceAtLeast(1))
    }

    /** The identity's own entry in the page's image sizes, as one line: what the page says it drew. */
    private fun domSizeLine(json: String, identity: String?): String {
        val arr = runCatching { JSONArray(json) }.getOrNull() ?: return "none"
        var fallback: String? = null
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val src = o.optString("src")
            val size = o.optInt("nw").toString() + "x" + o.optInt("nh")
            val drawn = o.optInt("w").toString() + "x" + o.optInt("h")
            if (identity != null && (src == identity || identity.startsWith(src) || src.startsWith(identity.take(120)))) {
                return "$size drawn=$drawn matched=true images=${arr.length()}"
            }
            if (fallback == null && o.optInt("nw") > 0) fallback = "$size drawn=$drawn matched=false images=${arr.length()}"
        }
        return fallback ?: "none"
    }

    private suspend fun translateWholePageWithSource(
        identity: String, cfg: TranslateConfig, hiddenOnly: Boolean = false, shouldYield: () -> Boolean,
    ): WholePage {
        val image = (if (hiddenOnly) hiddenPageImage(identity) else pageImage(identity))
            ?: return WholePage(emptyList(), emptyList(), false, emptyList(), false)
        return translatePageImage(identity, cfg, image, proofOnly = false, shouldYield = shouldYield)
    }

    private suspend fun translatePageImage(
        identity: String, cfg: TranslateConfig, image: PageImage, proofOnly: Boolean, shouldYield: () -> Boolean,
    ): WholePage {
        // Keep the existing single-request policy for keyed engines. Proof and queue otherwise use the same reader.
        if (!cfg.engineId.needsKey) {
            val strip = image.fetched?.let { pageImages.strip(it) }
            if (strip != null) {
                // Which pixels the engine is handed, in the report's own words: the windows are cut from the response's
                // bytes at the size the site sent, never from the bounded decode that was made to fit the memory cap.
                lastTileSource = "windows cut from the response's own bytes at ${strip.width}x${strip.height}; " +
                    "the bounded decode was ${image.bitmap.width}x${image.bitmap.height} and the engine does not get it"
                image.bitmap.recycle()
                return strip.use { translateWholeTiles(identity, cfg, it, proofOnly, shouldYield) }
            }
        }
        val bitmap = image.bitmap
        lastTileResults = emptyList()
        lastTileSource = "none"
        lastTileRead = when { image.drawnHidden -> "hidden-render"; cfg.engineId.needsKey -> "single-request-engine"; else -> "not-a-readable-strip" }
        lastWholeCache = "lookup"
        lastWholeCause = null
        lastWholeCauseIsFault = false
        lastWholeRead = "image " + bitmap.width + "x" + bitmap.height + (if (image.drawnHidden) " hidden" else " fetched")
        lastWholePath = if (image.drawnHidden) "hidden-window" else "direct-fetch"
        if (minOf(bitmap.width, bitmap.height) < PageImageFetcher.MIN_SHORT_SIDE) {
            // Its own cause, not "no text": at this width the lettering is gone before any recogniser sees it.
            // Not a fault: at this width the lettering is gone, and that is the page's own answer about itself.
            lastWholeCause = "the " + (if (image.drawnHidden) "hidden" else "fetched") + " image is too small to read (" +
                bitmap.width + "x" + bitmap.height + "; short side under " + PageImageFetcher.MIN_SHORT_SIDE + "px)"
        }
        return try {
            // The reader keeps the setting's own answer (Settings › Languages & notes › Sound effects). A private
            // window is forced to Skip inside the pipeline, so an effect is never rewritten on a page the user asked
            // not to keep.
            val kept = ArrayList<Patch>()
            val stageMs = LinkedHashMap<String, Long>()
            var lastTick = System.currentTimeMillis()
            pipeline.translate(
                ImageSource.Native(bitmap), cfg, imageId = identity,
                onStage = { stage ->
                    val now = System.currentTimeMillis()
                    stageMs[stage.name.lowercase()] = now - lastTick
                    lastTick = now
                },
                privatePage = privateWindow,
            ) { patch -> kept += patch }.fold(
                onSuccess = { result ->
                    lastWholeCache = if (result.fromCache) "hit" else "miss"
                    lastWholeStages = stageMs.entries.joinToString(" ") { it.key + "=" + it.value } +
                        " total=" + result.timingMs
                    val chars = result.regionSources.sumOf { it.source.length }
                    lastWholeRead = lastWholeRead + " regions=" + result.regionCount + " chars=" + chars +
                        " skip=" + (result.skippedReason?.name ?: "none")
                    // An engine that answered with no pairs is a different fact from a page with no text, and the check
                    // can no longer tell them apart by the time it reports: it is named here, where the answer is.
                    if (result.contextPairs.none { it.source.isNotBlank() } && lastWholeCause == null) {
                        lastWholeCause = "the engine answered with no lines from " + lastWholeRead
                        lastWholeCauseIsFault = true
                    }
                    WholePage(
                        result.contextPairs.map { it.translation },
                        result.contextPairs.map { it.source },
                        image.drawnHidden, kept, translated = true,
                    )
                },
                onFailure = {
                    lastWholeStages = stageMs.entries.joinToString(" ") { it.key + "=" + it.value } + " total=failed"
                    lastWholeRead = lastWholeRead + " engine=failed"
                    // A spent key or a rate limit is this second's fault, not the page's. Named as a fault so the bar and
                    // the report say what happened, and carried out as its own answer rather than as an empty
                    // translation, which the check could only read as a page with no text.
                    lastWholeCause = "the engine could not translate the page image"
                    lastWholeCauseIsFault = true
                    WholePage(
                        emptyList(), emptyList(), image.drawnHidden, emptyList(), translated = false, engineFailed = true,
                    )
                },
            )
        } finally {
            bitmap.recycle()
        }
    }

    /**
     * The image of the page [identity] points at: drawn in a hidden window when he has turned that on and the render
     * proved it was actually drawn, and fetched exactly as today otherwise.
     *
     * A render that cannot be used costs one fallback and nothing else, which is the whole point of the switch being
     * his: on a site where the hidden window does not help, the reader is what it is today.
     */
    private suspend fun hiddenPageImage(identity: String): PageImage? {
        val url = pageImageUrl(identity) ?: run {
            prefetchDetail.value = identityScheme(identity)
            return null
        }
        val size = lastViewport.takeIf { it.first > 0 && it.second > 0 }
            ?: withContext(Dispatchers.Main) { web?.let { it.width to it.height } } ?: return null
        if (size.first <= 0 || size.second <= 0) return null
        val renderAt = now()
        val render = renderPrepared(url, size.first, size.second) ?: run {
            lastHiddenRead = "no-frame requested=${size.first}x${size.second} ms=${now() - renderAt}"
            // The window never drew anything: a fault here, not a fact about the site, and it is named as one.
            prefetchDetail.value = "render-failed"
            lastWholeCause = "the hidden render did not finish"
            lastWholeCauseIsFault = true
            return null
        }
        lastHiddenRead = "pixels=${render.bitmap.width}x${render.bitmap.height} ms=${now() - renderAt} " +
            "visible=${render.visibility == "visible"} domChars=${render.text.length}"
        if (offscreenRenderUsable(identity, render.visibility, render.text)) return PageImage(render.bitmap, drawnHidden = true)
        // What the render actually reported, so a blank render is never read as a page with no text.
        lastWholeCause = "the hidden render drew no text (visibility=" + render.visibility +
            " text=" + render.text.length + " chars)"
        lastWholeCauseIsFault = true
        render.bitmap.recycle()
        return null
    }

    private suspend fun pageImage(identity: String): PageImage? {
        if (offscreenProvenHere()) hiddenPageImage(identity)?.let { return it }
        val image = fetchPreparedImage(identity)?.image?.let { PageImage(it.bitmap, drawnHidden = false, fetched = it) }
        if (image == null) {
            prefetchDetail.value = pageImages.refusal ?: "fetch-failed"
            lastWholeCause = "the image could not be decoded (" + (pageImages.refusal ?: "fetch-failed") + ")"
            lastWholeCauseIsFault = true
        }
        return image
    }

    /**
     * What the reader bar should offer for the hidden window on this site, engine and zoom.
     *
     * [OFFERED] only where the normal path cannot work at all - a site with nothing to fetch - because that is the one
     * place the hidden window is the difference between a prepared page and none. [DRAWN] once its proof has passed, and
     * [REFUSED] after a proof that failed, so the bar can say so instead of offering it again.
     *
     * The connection answers last: on a network prepare-ahead is refused on, the control is withheld rather than drawn
     * dead, and it comes back by itself when the phone is on Wi-Fi again ([hiddenWindowOfferOnNetwork]).
     */
    fun hiddenWindowOffer(
        served: Boolean = hiddenServed.value,
        testingKey: String? = hiddenWindowTesting.value,
        off: Set<String> = hiddenWindowOff.value,
        asked: Set<String> = hiddenWindowAsked.value,
    ): HiddenWindowOffer =
        hiddenWindowOfferOnNetwork(hiddenWindowOfferFor(served, testingKey, off, asked), prefetchMayRunNow())

    /** The offer this site, engine and zoom would get if the connection allowed prepare-ahead at all. */
    private fun hiddenWindowOfferFor(served: Boolean, testingKey: String?, off: Set<String>, asked: Set<String>): HiddenWindowOffer {
        val host = runCatching { java.net.URI(_ui.value.url).host.orEmpty() }.getOrDefault("")
        val engine = _ui.value.config?.engineId?.name ?: return HiddenWindowOffer.NONE
        if (host.isBlank()) return HiddenWindowOffer.NONE
        // A private window reads no stored answer at all: what the ordinary reader learned about a site must not be
        // visible from inside it, so the "nothing to fetch" question is asked of an empty record there and the control
        // waits for this window's own proof, which it keeps to itself.
        val checks = if (privateWindow) emptySet() else settings.value.prefetchChecks
        // His spec: the control belongs on the sites where normal prepare-ahead does not work, and that is not only a
        // site with nothing to fetch. A site whose two translations disagreed, or that read no text, is exactly what the
        // hidden window is for, and the control was missing on those - so the workaround could not be reached on the
        // pages that needed it. The stored verdict is the site's answer; the live gate is this page's.
        val cannotFetch = prefetchCannotFetch(checks, host, engine, _zoom.value)
        val refusedHere = prefetchRecord.verdict(host, engine, _zoom.value) == PrefetchVerdict.REJECTED ||
            prefetchWork.value == PrefetchWhy.REJECTED || prefetchWork.value == PrefetchWhy.CANNOT_FETCH
        if (!cannotFetch && !refusedHere) return HiddenWindowOffer.NONE
        val verdict = prefetchRecord.offscreenVerdict(host, engine, _zoom.value)
        val key = hiddenWindowKey(host, engine, _zoom.value)
        // A failure measured in this window is the only refusal, and asking again clears it.
        if (key in hiddenWindowRefused.value) return HiddenWindowOffer.REFUSED
        // Turned off after proving: the control goes back to the offer, and the proof is kept for the next tap.
        if (key in off) return HiddenWindowOffer.OFFERED
        return when (verdict) {
            // A proven path that has not served a page yet is still "off" to look at: the solid glyph is earned.
            PrefetchVerdict.TRUSTED -> if (served) HiddenWindowOffer.WORKING else HiddenWindowOffer.DRAWN
            // A refusal on record draws the offer, not a dead control: a tap asks the question again.
            PrefetchVerdict.REJECTED -> HiddenWindowOffer.OFFERED
            PrefetchVerdict.UNCHECKED -> when {
                key == testingKey -> HiddenWindowOffer.TESTING
                key in asked -> HiddenWindowOffer.QUEUED
                else -> HiddenWindowOffer.OFFERED
            }
        }
    }

    /**
     * He tapped the hidden-window control: this site, engine and zoom may now be drawn that way, and the next
     * translation runs the proof that decides it.
     *
     * Nothing is drawn from a hidden window before that proof passes, so the tap costs one render and one whole-page
     * translation and cannot put a half-drawn page on his screen.
     */
    fun askHiddenWindow() {
        val host = runCatching { java.net.URI(_ui.value.url).host.orEmpty() }.getOrDefault("")
        val engine = _ui.value.config?.engineId?.name ?: return
        if (host.isBlank()) return
        val key = hiddenWindowKey(host, engine, _zoom.value)
        val proven = prefetchRecord.offscreenVerdict(host, engine, _zoom.value) == PrefetchVerdict.TRUSTED
        val off = key in hiddenWindowOff.value
        when {
            // Proven and on: the tap turns it off here, and the queue is stopped so a page already queued from the path he
            // just closed does not land on his screen after the fact.
            proven && !off -> {
                hiddenWindowOff.value = hiddenWindowOff.value + key
                prepareAhead.cancel()
            }
            // Proven and off: back on with no second proof, because this site, engine and zoom already passed it.
            proven && off -> hiddenWindowOff.value = hiddenWindowOff.value - key
            // Nothing proven here yet: the tap is the ask, and the proof runs on the next translation.
            else -> {
                _hiddenWindowAsked.update { it + key }
                prefetchWork.value = PrefetchWhy.CHECK_PENDING
                val sample = prefetchSample?.takeIf {
                    it.chapter == _ui.value.url && it.cfg == _ui.value.config &&
                        prefetchZoomKey(it.scale) == prefetchZoomKey(_zoom.value)
                }
                if (sample != null) prepareAfterViewport(sample.cfg, sample.identity, sample.scale, sample.text)
                else if (_screen.value.active && capture != null) {
                    // Cache hits do not carry translated text, and previously drawn patches mask these regions.
                    // One fresh viewport is needed to obtain real comparison text for the requested proof.
                    retranslateScreen(checkNotNull(capture))
                }
            }
        }
    }

    /** Whether he has turned the hidden window off for this site, engine and zoom after it proved itself. */
    private fun hiddenWindowOffHere(): Boolean {
        val host = runCatching { java.net.URI(_ui.value.url).host.orEmpty() }.getOrDefault("")
        val engine = _ui.value.config?.engineId?.name ?: return false
        if (host.isBlank()) return false
        return hiddenWindowKey(host, engine, _zoom.value) in hiddenWindowOff.value
    }

    private fun hiddenWindowKey(host: String, engine: String, scale: Float) = "$host|$engine|${prefetchScaleKey(scale)}"

    /**
     * Whether this site, on this engine and at this zoom, has proven that its hidden window draws the page it shows.
     *
     * Only a proven site uses the hidden path: [PrefetchVerdict.UNCHECKED] means the proof has not run yet, and until it
     * has, the fetch is what prepares the page. That is what keeps a half-drawn render off his screen: the proof is a
     * whole translation of the hidden image compared with what he actually sees, at the same bar as the identity check.
     */
    private fun offscreenProvenHere(): Boolean = offscreenProven() && !hiddenWindowOffHere()

    /** Whether the proof passed here, whatever the switch says: a proven site keeps its proof while it is off. */
    private fun offscreenProven(): Boolean {
        val host = runCatching { java.net.URI(_ui.value.url).host.orEmpty() }.getOrDefault("")
        val engine = _ui.value.config?.engineId?.name ?: return false
        if (host.isBlank()) return false
        return prefetchRecord.offscreenVerdict(host, engine, _zoom.value) == PrefetchVerdict.TRUSTED
    }

    /** Sites, engines and zooms he asked for in this window, so the proof runs once each without a setting to hold it. */
    private val _hiddenWindowAsked = MutableStateFlow(emptySet<String>())
    val hiddenWindowAsked: StateFlow<Set<String>> = _hiddenWindowAsked

    // ---- whole-page scan: measuring and moving the page ---------------------------------------

    /** How tall the page is now, in view pixels at the current zoom; null when the page cannot say. */
    @Suppress("DEPRECATION")
    suspend fun measurePage(): PageMetrics? {
        val wv = web ?: return null
        val raw = evalInPage("(function(){var d=document,b=d.body;return JSON.stringify({h:Math.max(d.documentElement.scrollHeight,b?b.scrollHeight:0)})})()") ?: return null
        val text = runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull() ?: return null
        val h = runCatching { JSONObject(text).getDouble("h") }.getOrNull() ?: return null
        return withContext(Dispatchers.Main) { PageMetrics((h * wv.scale).toInt(), wv.height, wv.scrollY) }
    }

    /** Scrolls the page to [y] (page pixels at the current zoom). */
    private suspend fun scrollPageTo(y: Int) = withContext(Dispatchers.Main) { web?.let { it.scrollTo(it.scrollX, y) } }

    /** Where the page is scrolled to now. */
    private suspend fun currentScrollY(): Int = withContext(Dispatchers.Main) { web?.scrollY ?: 0 }

    private val _screen = MutableStateFlow(ScreenSession())
    val screen: StateFlow<ScreenSession> = _screen
    /** Current WebView scroll offset, fed from the view; the overlay subtracts it to place page-space patches. */
    private val _scroll = MutableStateFlow(Pair(0, 0))
    val scroll: StateFlow<Pair<Int, Int>> = _scroll
    /** The WebView's current zoom (`WebView.scale`); the overlay multiplies the patches' CSS pixels by it. */
    private val _zoom = MutableStateFlow(1f)
    val zoom: StateFlow<Float> = _zoom

    private val readyBelow = MutableStateFlow<Set<String>>(emptySet())
    private val overlayDraw = MutableStateFlow<OverlayDrawFrame?>(null)
    private var lastOverlayDrawAt = 0L
    fun recordOverlayDraw(frame: OverlayDrawFrame) {
        if (!_screen.value.active) return
        lastOverlayDrawAt = now()
        overlayDraw.value = frame
    }

    private val readyDrawn = combine(_screen, _scroll, _zoom, readyBelow, overlayDraw) { screen, scroll, zoom, below, frame ->
        screen.active && frame != null && frame.offset == scroll && frame.zoom == zoom &&
            frame.visible.any { patch -> patch.prepared && patch.anchor?.key in below && patch in screen.patches }
    }
    val prefetchWhy: StateFlow<PrefetchWhy?> = combine(settings, prefetchNetworkAllowed, prefetchWork, _ui, readyDrawn) { s, allowed, work, ui, drawn ->
        when {
            ui.url.isBlank() -> null
            s.readerPrefetch <= 0 -> PrefetchWhy.OFF_IN_SETTINGS
            !allowed -> PrefetchWhy.NETWORK
            work == PrefetchWhy.READY && !drawn -> PrefetchWhy.IDLE
            else -> work
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private var capture: (suspend () -> ViewportCapture?)? = null
    private var screenJob: Job? = null

    private var settleJob: Job? = null
    private var lastCaptureScroll: Pair<Int, Int>? = null
    /** How many on-screen images the last capture left with nothing drawn over them. */
    private var lastUnpatched = 0
    private var lastViewport = Pair(0, 0)
    /** When the page last scrolled: prepare-ahead stays off it for a few seconds afterwards. */
    private var lastScrollAt = 0L

    /** The page image the pages ahead were last planned from: a small scroll re-aims the plan from it. */
    private var lastPlannedIdentity: String? = null

    /**
     * Takes one viewport snapshot, with the areas the screen has already patched.
     *
     * The capture waits for images that are still downloading, and that wait is only worth taking for an image nothing
     * has been drawn over yet: one already patched has been read, and waiting on the rest of its bytes held the whole
     * translation back.
     */
    suspend fun captureScreen(webView: WebView): ViewportCapture? {
        // A new map must be read before old overlay geometry can count as coverage.
        return captureViewport(webView)
    }

    // ---- whole-page scan ---------------------------------------------------------------------
    /** The scan's own coroutine: one capture at a time, from the top of the page to the bottom. */
    private var scanJob: Job? = null
    /** True while the scan is moving the page: the scroll it makes must not start captures of its own. */
    @Volatile private var scanning = false
    /** True while the page is held (its patches are kept whole, under a memory budget instead of a screen count). */
    private var holdPage = false
    /** The page the scan is on; a page change drops the scan and its patches. */
    private var scanPageKey: String? = null
    /**
     * One scan's own state: where it started and whether it scrolls back there when it ends. Each scan has its own,
     * so cancelling a new scan cannot change what one still finishing does.
     */
    private class ScanRun {
        @Volatile var startY = 0
        /** The scroll the walk starts from: the top, or the stop a rate limit stopped the last one at. */
        @Volatile var startAt = 0
        /** On a normal end and on Cancel scan; not when a touch took over. */
        @Volatile var restore = true
    }
    /** The run [scanJob] belongs to. */
    private var scanRun: ScanRun? = null
    /** True between a tap that queued a walk and that walk starting: a second tap in that window changes nothing. */
    @Volatile private var scanPending = false
    /**
     * Blocks the last capture could not read because its edge cut them, in page pixels at [deferredScale]: they are
     * what a small scroll reveals.
     */
    private var deferred: List<IntRect> = emptyList()
    private var deferredScale = 1f

    /** Start: translate what is on screen now, then keep doing so as the reader scrolls. */
    fun startScreen(capture: suspend () -> ViewportCapture?) {
        // A scan in progress owns the page's scroll and its own captures. Starting the screen session on top of one left
        // two capture loops moving the same page and the bar showing a scan that was no longer the thing running.
        // Every other way in already stops one first (retranslateScreen, clearScreenPatches); this is the one that did
        // not, and it is reachable from a scan's own error row (an engine that failed offers "use Google Translate").
        cancelScan(restore = false)
        this.capture = capture
        _screen.value = ScreenSession(active = true)
        lastCaptureScroll = null
        translateViewport()
    }

    fun stopScreen() {
        cancelPrefetch()
        prefetchWork.value = PrefetchWhy.START_TRANSLATION
        forgetPrepared()
        cancelScan(restore = false)
        holdPage = false
        loadedJob?.cancel(); loadedJob = null
        gestureJob?.cancel(); gestureJob = null
        settleJob?.cancel(); settleJob = null
        stopSettle()
        screenJob?.cancel(); screenJob = null
        capture = null
        _screen.value = ScreenSession()
    }

    /**
     * From the WebView: every scroll step, with its zoom. Patches move with the page and scale with a zoom (they are
     * kept in CSS pixels); a settled new viewport is translated.
     */
    fun onScroll(x: Int, y: Int, scale: Float) {
        if (_scroll.value != Pair(x, y) || _zoom.value != scale) prefetchSample = null
        _scroll.value = Pair(x, y)
        lastScrollAt = now()
        val zoomed = abs(scale - _zoom.value) > ZOOM_EPSILON
        _zoom.value = scale
        if (!_screen.value.active) return
        // A scan scrolls the page itself: its captures would collide with the ones the scroll would start.
        if (scanning) return
        // A zoom keeps every patch on its art. Once it settles the viewport is captured again: the bubbles already
        // patched are skipped, so only what zooming out brought into view (or made readable) is read.
        if (zoomed) lastCaptureScroll = null
        // A settle a rotation armed gives way to this one: the scroll is the newer intent.
        settleJob?.cancel()
        armSettle()
    }

    /**
     * Scroll steps, counted. The settle waits [SETTLE_MS] after the last one, so a step only has to say "another came":
     * a WebView reports one per frame while a page is flung, and a coroutine launched and cancelled per frame is a job
     * allocated and unwound per frame for a timer that runs once the scrolling stops.
     */
    private val scrollTicks = MutableStateFlow(0L)

    /** The collector that turns those ticks into one settle, and the tick it last settled for. */
    private var scrollLoop: Job? = null
    private var settledTick = 0L

    private fun armSettle() {
        if (scrollLoop?.isActive != true) {
            scrollLoop = viewModelScope.launch {
                scrollTicks.debounce(SETTLE_MS).collect { tick ->
                    // A restarted collector replays the last tick: only one this loop has not settled for is a settle.
                    if (tick != settledTick) { settledTick = tick; settleViewport() }
                }
            }
        }
        scrollTicks.value = scrollTicks.value + 1
    }

    private fun stopSettle() {
        scrollLoop?.cancel(); scrollLoop = null
    }

    /** The viewport settled: patches back on their art, and translated again if it is worth it. */
    private suspend fun settleViewport() {
        val (x, y) = _scroll.value
        val scale = _zoom.value
        val last = lastCaptureScroll
        val (vw, vh) = lastViewport
        val moved = last == null || abs(y - last.second) >= vh * MIN_MOVE || abs(x - last.first) >= vw * MIN_MOVE
        // A block the last capture had to skip (cut by the edge) is worth a capture on its own once it is whole on screen.
        val k = scale / deferredScale
        val revealed = deferred.any {
            it.top * k >= y + EDGE_MARGIN && it.bottom * k <= y + vh - EDGE_MARGIN && it.left * k >= x && it.right * k <= x + vw
        }
        // A scroll the user did not make (scroll anchoring as images above load) leaves the art where it was on
        // screen: the patches follow their images, not the offset. A capture that is about to be taken re-anchors them
        // with the map it reads anyway, so this walk is only paid when no capture follows it.
        if (moved || revealed) {
            val view = web
            val chapter = _ui.value.url
            val tick = scrollTicks.value
            val unit = prefetchUnit
            if (unit != null) {
                viewportWantsPriority = true
                lastPrefetchHandoff = "viewport waiting for current tile or request"
                try { unit.await() } finally { viewportWantsPriority = false }
            }
            if (web === view && _ui.value.url == chapter && scrollTicks.value == tick && _screen.value.active) translateViewport()
        } else {
            reanchor()
            // A scroll too small to capture still moves the window the pages ahead are counted from, and the line under
            // the bar went on describing the window he had already left.
            replanAfterScroll()
        }
    }

    /**
     * Re-aims the pages ahead from where he is now, without a capture.
     *
     * A scroll below the capture threshold leaves the sample dropped by design (it was measured at another offset), so
     * the window is re-aimed from the page image the last plan was made from: a small scroll almost always still has
     * that image on screen, and a plan that turns out to be about the page he left is replaced by the next capture's.
     */
    private fun replanAfterScroll() {
        val view = web ?: return
        val chapter = _ui.value.url
        val cfg = _ui.value.config ?: return
        // From where he is now: the image under the middle of the screen, read off the page's own geometry and the scroll
        // offset. Re-aimed from the identity the last plan was made for, the window never moved at all.
        val current = imageAtCentre(imagePageRects, _scroll.value.second, lastViewport.second, _zoom.value)
            ?: lastPlannedIdentity ?: return
        if (scanRunning || pageText.hidden.value) return
        if (settings.value.readerPrefetch <= 0 || !prefetchMayRunNow()) return
        planAhead(view, chapter, cfg, current, hiddenOnly = false)
    }

    /** From the WebViewClient: the zoom changed (a pinch need not scroll, and scroll steps can lag the scale). */
    override fun onScaleChanged(scale: Float) = onScroll(_scroll.value.first, _scroll.value.second, scale)

    private fun translateViewport() {
        val cfg = _ui.value.config ?: return
        val cap = capture ?: return
        // Give the visible page first use of OCR and discard the old attempt to list chapter images.
        prepareAhead.cancel()
        prefetchPlan?.cancel()
        screenJob?.cancel()
        screenJob = viewModelScope.launch { translateViewportOnce(followUps = true) }
    }

    /**
     * What one viewport translation did: whether it captured at all, the failure it hit, and the follow-up the
     * caller may want (images that were still downloading).
     */
    private class StepOutcome(
        val captured: Boolean,
        val failure: EngineFailure? = null,
        val pending: Int = 0,
        val pendingNow: (suspend () -> Int)? = null,
    )

    /**
     * One viewport: capture it, run the pipeline, add the patches. [followUps] starts the two follow-up captures
     * (a page that was still loading, a canvas page with no text); a whole-page scan owns its own capturing and
     * does not want them.
     */
    private suspend fun translateViewportOnce(followUps: Boolean): StepOutcome {
        val cfg = _ui.value.config ?: return StepOutcome(false)
        val cap = capture ?: return StepOutcome(false)
        // The spinner starts before the capture, not after it: a capture waits on the page (an image still downloading,
        // the page's own reply), and time spent there looked like a translation that had not noticed the tap.
        _screen.update { it.copy(working = true, error = null, failure = null) }
        val captureStarted = now()
        val c = cap()
        lastCaptureAt = now()
        lastCaptureMs = lastCaptureAt - captureStarted
        if (c == null) {
            prefetchWork.value = PrefetchWhy.PAGE_FAILED
            _screen.update { it.copy(working = false, error = context.getString(UiR.string.reader_capture_failed)) }
            return StepOutcome(false)
        }
        lastMapPending = c.pending
        lastOverlayCount = c.overlays.size
        lastMapImages = c.images.zip(c.imageKeys) + c.nearbyImages
        lastCaptureScroll = Pair(c.scrollX, c.scrollY)
        lastViewport = Pair(c.bitmap.width, c.bitmap.height)
        lastThumb = Thumb.of(c.bitmap); thumbNow = c.thumbNow
        lastUnpatched = c.unpatched
        // The zoom the pixels were taken at is the live one (a page that never scrolled has sent no onScroll yet).
        _zoom.value = c.scale
        // Patches made for an earlier viewport go back onto their art before anything else looks at them, using the map
        // this capture already read: the walk the settle used to make for this is the one that is gone.
        val layout = captureLayout(c)
        reanchor(layout)
        // The image covering most of the screen, kept so a strip being prepared can tell whether it is the page he is
        // standing on, where on it he is looking, and redraw itself as its windows land.
        val centreImage = imageMostOnScreen(c)
        centreKey = centreImage?.key
        identityShare = centreImage?.share ?: -1f
        identityMapped = c.images.size
        identityKeyed = c.imageKeys.count { it.isNotBlank() }
        noteChapterKeys(emptyList(), "", 0, "none")
        imagePageRects = layout.images.zip(layout.keys).mapNotNull { (r, key) ->
            if (key.isBlank()) return@mapNotNull null
            key to IntRect(
                ((r.left + layout.scrollX) / layout.scale).roundToInt(),
                ((r.top + layout.scrollY) / layout.scale).roundToInt(),
                ((r.right + layout.scrollX) / layout.scale).roundToInt(),
                ((r.bottom + layout.scrollY) / layout.scale).roundToInt(),
            )
        }.toMap()
        centreVisibleFrom = centreImage?.let { img ->
            val h = img.rect.height
            if (h <= 0) 0f else ((-img.rect.top).toFloat() / h).coerceIn(0f, 1f)
        } ?: 0f
        // Everything on screen was translated ahead of him: draw what the queue kept, and pay for nothing.
        val prepared = drawPrepared(c, cfg.engineId)
        if (prepared.complete) {
            lastViewportCache = "prepared-overlay"
            lastViewportRead = "served from prepared patches"
            val identity = identityOnScreen(c)
            c.bitmap.recycle()
            _screen.update { it.copy(working = false, error = null, failure = null) }
            // The prepared page covers the whole viewport, so nothing is waiting at its edge to be read later.
            deferred = emptyList()
            layoutNow = c.layoutNow ?: layoutNow
            if (followUps && followUpWanted(c.pending, c.unpatched)) recaptureWhenLoaded(c)
            // The queue carries on from here: the page it just served is cached, so it moves to the next one.
            prepareAfterViewport(cfg, identity, c.scale, pending = c.pending)
            return StepOutcome(captured = true, pending = c.pending, pendingNow = c.pendingNow)
        }
        _screen.update { it.copy(working = true, error = null, failure = null) }
        val w = c.bitmap.width; val h = c.bitmap.height
        // Bubbles an earlier capture already patched (at any zoom) are not read or translated again (the slow
        // part of a scroll).
        val done = captureCoverage(c)
        lastDoneCount = done.size
        val disc = StatusDiscSpec.rectIn(w, context.resources.displayMetrics.density)
        val roi = RegionOfInterest(include = c.images, exclude = c.overlays + disc, done = done)
        val bypass = bypassCacheOnce; bypassCacheOnce = false
        lastViewportCache = if (bypass) "bypass" else "lookup"
        val viewportStages = linkedMapOf<String, Long>()
        var viewportStep = now()
        var failure: EngineFailure? = null
        regionNotes.clear()
        var decodedPatch = false
        try {
            val result = pipeline.translate(
                ImageSource.Native(c.bitmap), cfg, imageId = "screen", roi = roi, bypassCache = bypass,
                // A private window's page is written to its own store, which the close deletes whole.
                privatePage = privateWindow,
                onStage = { stage ->
                    val stamp = now()
                    viewportStages[stage.name.lowercase()] = stamp - viewportStep
                    viewportStep = stamp
                },
                // A cloud engine that stalls gives up here rather than after the HTTP read timeout under it.
                timeoutMs = readerEngineTimeoutMs(cfg.engineId),
                // What this app drew over the page is not the page: left out of the cache key, the same viewport hashes
                // the same with or without its patches, so scrolling back to it costs nothing.
                hashIgnore = done + disc,
                // The page on screen keeps its own lines so it can be reported on demand: one tap writes what this run
                // saw, without translating the page again on his engine to find out.
                debug = { line -> if (regionNotes.size < 600) regionNotes += line },
            ) { patch ->
                // onPatch runs on the pipeline's worker: decode here, never in composition.
                val img = decodePatch(patch) ?: return@translate
                decodedPatch = true
                val vx = (patch.xPct / 100f * w).toInt(); val vy = (patch.yPct / 100f * h).toInt()
                val pw = (patch.wPct / 100f * w).toInt().coerceAtLeast(1); val ph = (patch.hPct / 100f * h).toInt().coerceAtLeast(1)
                val sp = ScreenPatch(
                    img, left = (c.scrollX + vx) / c.scale, top = (c.scrollY + vy) / c.scale,
                    width = pw / c.scale, height = ph / c.scale,
                    anchor = anchorFor(vx, vy, pw, ph, c.images, c.imageKeys, c.scale),
                )
                _screen.update { s ->
                    // Overlapping viewports see the same bubble twice: a patch mostly covered by an existing one
                    // is a duplicate; conversely a fragment (a bubble cut by the last viewport edge) mostly
                    // covered by the new, fuller patch gives way to it.
                    val dup = s.patches.any { sp.duplicates(it, DUPLICATE_OVERLAP) }
                    android.util.Log.d("ScreenSession", "patch ${sp.left},${sp.top} ${sp.width}x${sp.height} scroll=${c.scrollX},${c.scrollY} dup=$dup")
                    if (dup) s
                    else if (s.patches.any { it.prepared && it.duplicates(sp, DUPLICATE_OVERLAP) }) s
                    else s.copy(patches = keepPatches(s.patches.filter { !it.duplicates(sp, DUPLICATE_OVERLAP) } + sp, c.scrollY, h, c.scale))
                }
            }
            layoutNow = c.layoutNow ?: layoutNow
            reanchor()
            result.fold(
                onSuccess = { page ->
                    lastViewportCache = when { bypass -> "bypass"; page.fromCache -> "hit"; else -> "miss" }
                    lastViewportRead = "ms=${page.timingMs} regions=${page.regionCount} patches=${page.patchCount} skip=${page.skippedReason} stages=$viewportStages"
                    deferred = page.deferred.map { IntRect(c.scrollX + it.left, c.scrollY + it.top, c.scrollX + it.right, c.scrollY + it.bottom) }
                    deferredScale = c.scale
                    // A corrupt prepared patch can be recovered by drawing the viewport again. If the fallback
                    // drew nothing, keep the decode error instead of showing a clean tick for this capture.
                    failure = prepared.failure.takeUnless { decodedPatch }
                    _screen.update {
                        it.copy(working = false, regions = it.regions + page.regionCount,
                            error = failure?.let(::screenError), failure = failure)
                    }
                    if (followUps) {
                        if (followUpWanted(c.pending, c.unpatched)) recaptureWhenLoaded(c)
                        else if (page.regionCount == 0 && c.imageKeys.any { it.startsWith("canvas#") }) retryEmptyCanvas(c)
                    }
                    // A prepared page from the hidden window is now the one under his eyes: flip the control here, on
                    // the capture that shows it, so he watches it happen instead of finding it changed later.
                    if (!hiddenServed.value && c.imageKeys.any { it.isNotBlank() && hiddenPrepared.contains(it) }) {
                        hiddenServed.value = true
                    }
                    // The two artifacts on disk, for every capture: the capture as it was taken, and the bytes the
                    // fetch receives. A mismatch is then looked at instead of guessed. Pruned to the newest few.
                    runCatching {
                        CompareDump.open(context.filesDir)
                        CompareDump.capture(c.bitmap)
                    }
                    val centre = imageMostOnScreen(c)
                    // Only the regions on the identity's own rect are compared. The identity names one page image; the
                    // viewport shows a window over several, so comparing the whole window against one image put two
                    // different pictures into one ratio. Null keeps the old comparison when the page gave no boxes.
                    val onCentre = centre?.takeIf { page.regionSources.isNotEmpty() }?.let { ci ->
                        page.regionSources.filter { ci.rect.contains(it.box.centerX.toInt(), it.box.centerY.toInt()) }
                    }
                    lastVisibleSample = (onCentre?.joinToString(" ") { it.source } ?: "")
                        .split(Regex("\\s+")).filter { it.isNotBlank() }.take(12).joinToString(" ")
                    CompareDump.numbers(
                        "url=${_ui.value.url}\nidentity=${centre?.key ?: "none"}\n" +
                            "identityRect=" +
                            (centre?.rect?.let { "${it.left},${it.top},${it.right},${it.bottom}" } ?: "none") + "\n" +
                            "identityShare=" + (centre?.let { "%.2f".format(it.share) } ?: "none") + "\n" +
                            "regionsInRect=${onCentre?.size ?: -1}\n" +
                            "capture=${c.bitmap.width}x${c.bitmap.height} scale=${c.scale}\n" +
                            "visibleText=" + (onCentre?.joinToString(" ") { it.source } ?: "") + "\n",
                    )
                    prepareAfterViewport(cfg, centre?.key, c.scale,
                        onCentre?.joinToString(" ") { it.source }
                            ?: page.contextPairs.joinToString(" ") { it.source },
                        pending = c.pending,
                        centreRect = centre?.rect,
                        centreRegions = onCentre?.size ?: -1,
                    )
                },
                onFailure = { e ->
                    lastViewportRead = "failure=${e.javaClass.simpleName} stages=$viewportStages"
                    val f = (e as? EngineException)?.failure
                    failure = f
                    prefetchWork.value = PrefetchWhy.PAGE_FAILED
                    _screen.update { it.copy(working = false, error = screenError(f), failure = f) }
                },
            )
        } finally { c.bitmap.recycle() }
        return StepOutcome(captured = true, failure = failure, pending = c.pending, pendingNow = c.pendingNow)
    }

    /** Where the page's images were when [c] was taken: the re-anchor's input, without a second walk of the document. */
    private fun captureLayout(c: ViewportCapture) = ImageLayout(
        c.images + c.nearbyImages.map { it.first }, c.imageKeys + c.nearbyImages.map { it.second },
        c.scrollX, c.scrollY, c.scale,
    )

    private data class PreparedDraw(val complete: Boolean, val failure: EngineFailure? = null)

    /**
     * Draws what prepare-ahead already translated for the images on screen, and says whether they covered all of them.
     *
     * Each kept patch is placed inside its own image's on-screen rect (whole-image percentages, so it lands on its art
     * at any zoom), and one whose centre sits under a floating control of the page's own is left out. True means every
     * image on screen was prepared: the pipeline then has nothing left to read, which is the point of the whole queue.
     */
    private suspend fun drawPrepared(c: ViewportCapture, engineId: EngineId): PreparedDraw = withContext(Dispatchers.Default) {
        val keys = c.imageKeys
        val onScreen = keys.indices.filter { keys[it].isNotBlank() }
        if (onScreen.isEmpty()) return@withContext PreparedDraw(complete = false)
        // What is prepared is drawn even when the rest is not: a strip is published a window at a time, so the top of a
        // page is ready long before the bottom. What is drawn here is handed to the pipeline as already-patched areas,
        // so the bubbles it covers are not translated a second time.
        val prepared = onScreen.map { preparedPatches.get(keys[it]) }
        val allPrepared = onScreen.all { keys[it] in preparedPages } && prepared.none { it == null }
        val added = ArrayList<ScreenPatch>()
        // A patch whose bytes no decoder can turn into pixels draws nothing. Counting it as drawn would tell the caller
        // the page was prepared and leave the reader with no patches, no work in flight and no error - a page in the
        // source language wearing the tick that says the translation is done.
        var undecodable = 0
        for ((slot, i) in onScreen.withIndex()) {
            val image = c.images.getOrNull(i) ?: continue
            val key = keys[i]
            for (patch in prepared[slot] ?: continue) {
                val rect = preparedRect(patch, image)
                if (!rect.intersects(IntRect(0, 0, c.bitmap.width, c.bitmap.height)) || preparedUnderControl(rect, c.overlays)) continue
                val pixels = decodePatch(patch)
                if (pixels == null) {
                    undecodable++
                    continue
                }
                added += ScreenPatch(
                    pixels,
                    left = (c.scrollX + rect.left) / c.scale,
                    top = (c.scrollY + rect.top) / c.scale,
                    width = rect.width / c.scale,
                    height = rect.height / c.scale,
                    anchor = Anchor(key, (rect.left - image.left) / c.scale, (rect.top - image.top) / c.scale),
                    prepared = true,
                )
            }
        }
        if (added.isNotEmpty()) {
            val h = c.bitmap.height
            _screen.update { s ->
                // A bubble an earlier capture already lettered is not lettered twice.
                val fresh = added.filter { a -> s.patches.none { it.duplicates(a, DUPLICATE_OVERLAP) } }
                s.copy(patches = keepPatches(s.patches + fresh, c.scrollY, h, c.scale))
            }
        }
        android.util.Log.d(
            "ScreenSession",
            "prepared page drawn: ${added.size} patch(es) over ${onScreen.size} image(s), $undecodable undecodable",
        )
        // An empty list is an answer (a prepared page with nothing to letter). An undecodable patch is not,
        // and the caller keeps its error until a fallback actually produces pixels.
        val retained = _screen.value.patches
        val missing = added.count { candidate -> retained.none { it.anchor?.key == candidate.anchor?.key && it.duplicates(candidate, DUPLICATE_OVERLAP) } }
        lastPreparedDraw = "completePages=$allPrepared candidates=${added.size} missing=$missing undecodable=$undecodable"
        if (allPrepared && undecodable == 0 && missing == 0) PreparedDraw(complete = true)
        else PreparedDraw(complete = false, failure = if (undecodable > 0) EngineFailure.Malformed(engineId) else null)
    }

    /**
     * Waits until the viewport is quiet: nothing queued or running for it, and no scroll for [PREFETCH_QUIET_MS].
     *
     * Prepare-ahead and the screen share one OCR recognizer and one engine gate, so a page prepared below the screen
     * was taking throughput from the page he is reading. Every new run waits its turn; a moving viewport stops a strip
     * at the tile boundary and takes over as soon as that tile finishes.
     */
    private suspend fun awaitViewportQuiet() {
        while (true) {
            // A whole-page scan is the same work on the same recognizer, page after page: the queue waits for it too.
            val busy = screenJob?.isActive == true || scanRunning || viewportWantsPriority || prefetchUnit != null
            if (!busy && now() - lastScrollAt >= PREFETCH_QUIET_MS) return
            delay((PREFETCH_QUIET_MS - (now() - lastScrollAt)).coerceIn(1L, PREFETCH_QUIET_STEP_MS))
        }
    }

    /** Forgets the pages prepared ahead: they belong to the page that was on screen, which is no longer the page here. */
    private fun forgetPrepared() {
        preparedPages.clear()
        tilesDone.clear()
        preparedPatches.clear()
        diagnosticReReads.clear()
    }

    // ---- whole-page scan ------------------------------------------------------------------------

    /**
     * Translates the whole page: the page is scrolled from the top to the bottom and every stop is translated
     * with the same machinery as the continuous mode. The patches stay while the user stays on the page.
     */
    fun startFullPage(capture: suspend () -> ViewportCapture?) {
        if (_ui.value.config == null) return
        // A walk that is genuinely running owns the page and its own controls (Cancel scan, Resume); one that has already
        // stopped and is only finishing its last block is not in the way, and a tap that lands in that window is a
        // person's intent: it is queued behind that block (the job below joins it) instead of being dropped in silence.
        if (scanRunning && _screen.value.scan != null) return
        // A second tap while a start is already queued changes nothing.
        if (scanPending) return
        // Read before anything below replaces the session: the place a rate limit stopped the last walk at.
        val resumeAt = _screen.value.scanStoppedAt ?: 0
        if (!_screen.value.active) {
            this.capture = capture
            _screen.value = ScreenSession(active = true)
            lastCaptureScroll = null
        }
        holdPage = true
        scanPageKey = PageScanPlan.pageKey(_ui.value.url)
        // The scan does its own capturing: the ones the screen would start on its own are dropped.
        settleJob?.cancel(); settleJob = null
        stopSettle()
        screenJob?.cancel(); screenJob = null
        loadedJob?.cancel(); loadedJob = null
        gestureJob?.cancel(); gestureJob = null
        // A scan cancelled a moment ago may still be scrolling back: it finishes first, so its restore cannot land
        // in the middle of this one.
        val previous = scanJob
        // Resume carries on from the stop a rate limit stopped the last walk at; a fresh Start, after a scan that ran to
        // the bottom or was cancelled, begins at the top.
        val run = ScanRun().also { it.startAt = resumeAt }
        scanRun = run
        scanPending = true
        scanJob = viewModelScope.launch {
            previous?.join()
            scanPending = false
            runScan(run)
        }
    }

    /** Whether a scan is running and has not been asked to stop. */
    private val scanRunning: Boolean get() = scanJob?.let { it.isActive && !it.isCancelled } == true

    /**
     * Stops a running scan. [restore] scrolls the page back to where the scan started (the Cancel button does;
     * a touch on the page does not, because the user took over).
     */
    fun cancelScan(restore: Boolean = true) {
        if (!scanRunning) return
        scanRun?.restore = restore
        scanJob?.cancel()
    }

    /** A touch on the page during a scan: the user took over, so the page is not scrolled back. */
    fun onUserTouch() = cancelScan(restore = false)

    /**
     * The scan itself: scroll, settle, translate, next. One capture at a time, from the top of the page to the
     * bottom, and back to where it started.
     */
    private suspend fun runScan(run: ScanRun) {
        scanning = true
        // The engine layer does the waiting; the bar is told how long, so a long wait is not a silent stall. Stop and
        // Cancel scan stay live throughout, because the wait is a plain cancellable delay.
        pipeline.onEngineWait = { failure, ms ->
            if (failure is EngineFailure.RateLimited) showWait(ms)
        }
        withContext(Dispatchers.Main) { web?.keepScreenOn = true }
        run.startY = withContext(Dispatchers.Main) { web?.scrollY ?: 0 }
        var gaps = 0
        try {
            val first = measurePage()
            if (first == null) {
                _screen.update { it.copy(error = context.getString(UiR.string.reader_capture_failed)) }
                return
            }
            // A page that does not scroll as a window: only what is on screen can be translated.
            if (PageScanPlan.maxScrollY(first.pageHeight, first.viewportHeight) == 0) {
                scanStep()
                _screen.update { it.copy(error = context.getString(UiR.string.reader_scan_no_scroll)) }
                return
            }
            // The stop the last walk gave up at, if this is a Resume: the stops above it are already lettered, and
            // walking them again would capture and read the same bubbles a second time.
            var y = run.startAt
            var step = 0
            _screen.update { it.copy(scanStoppedAt = null) }
            var metrics: PageMetrics = first
            while (step < PageScanPlan.MAX_STEPS) {
                scrollPageTo(y)
                delay(SCAN_SETTLE_MS)
                // The first move away from the top did not happen: the page scrolls inside an element, not as a
                // window. The top, already translated, is all the scan can do (without this, every stop captured
                // the same screen again).
                if (step == 1 && !PageScanPlan.moved(y, currentScrollY())) {
                    _screen.update { it.copy(error = context.getString(UiR.string.reader_scan_no_scroll)) }
                    return
                }
                metrics = measurePage() ?: metrics
                _screen.update { it.copy(scan = ScanProgress(step + 1, PageScanPlan.steps(metrics.pageHeight, metrics.viewportHeight), gaps)) }
                val outcome = scanStep()
                val f = outcome.failure
                // These end the scan at once: the bottom bar already offers their fix.
                if (PageScanPlan.endsScan(f)) return
                // A rate limit that outlived its waits stops the scan where it is and says so, with Resume in the bar to
                // carry on from this spot: the alternative was finishing with untranslated patches and no explanation.
                if (f != null && (f is EngineFailure.RateLimited || f.isRateLimitExhausted())) {
                    _screen.update {
                        it.copy(
                            scan = null, working = false, wait = null, failure = f, scanStoppedAt = y,
                            error = context.getString(UiR.string.reader_rate_limited_stopped, f.engine.uiName(context)),
                        )
                    }
                    return
                }
                // No capture at all: the app is not on screen (PixelCopy needs it).
                if (!outcome.captured) {
                    _screen.update { it.copy(error = context.getString(UiR.string.reader_scan_paused)) }
                    return
                }
                if (f != null) gaps++
                val max = PageScanPlan.maxScrollY(metrics.pageHeight, metrics.viewportHeight)
                if (y >= max) {
                    // The bottom of the page: a lazy page may still grow, so it is measured once more.
                    delay(SCAN_BOTTOM_WAIT_MS)
                    val again = measurePage()
                    val newMax = if (again == null) max else PageScanPlan.maxScrollY(again.pageHeight, again.viewportHeight)
                    if (!PageScanPlan.grew(y, newMax)) break
                    metrics = again ?: metrics
                    y = PageScanPlan.nextStop(y, newMax, metrics.viewportHeight)
                } else {
                    y = PageScanPlan.nextStop(y, max, metrics.viewportHeight)
                }
                step++
            }
            if (gaps > 0) {
                _screen.update { it.copy(error = westernDigits(context.getString(UiR.string.reader_scan_gaps, gaps))) }
            }
        } finally {
            scanning = false
            pipeline.onEngineWait = null
            withContext(NonCancellable) {
                withContext(Dispatchers.Main) { web?.keepScreenOn = false }
                _screen.update { it.copy(scan = null, working = false, wait = null) }
                // The scan is over: the pages ahead are planned again from the page he is on now, which the scan left
                // the bar describing as it was before it started.
                prefetchSample?.let { sample ->
                    web?.let { view -> planAhead(view, _ui.value.url, sample.cfg, sample.identity, hiddenOnly = false) }
                }
                // The page goes back to where the scan started: on a normal end, and on a cancel by the button.
                // A cancel by a touch keeps the place the user took over at (this run's restore is false then).
                if (run.restore) scrollPageTo(run.startY)
            }
        }
    }

    /**
     * One stop of the scan: capture and translate what is on screen. A capture that did not come back (the app is
     * not on screen) and a transient failure are both tried again; the rest is left to the caller.
     */
    /**
     * Whether a failure is the whole order saying "not now": every key refused with a rate limit, so the scan has
     * nothing left to try and says so instead of moving on.
     */
    private fun EngineFailure?.isRateLimitExhausted(): Boolean =
        this is EngineFailure.CustomKeysExhausted && keys.isNotEmpty() &&
            keys.all { it.failure is EngineFailure.RateLimited }

    /** The bar's wait line, in whole seconds rounded up so it never says 0 while it is still waiting. */
    private fun showWait(ms: Long) {
        val seconds = ((ms + 999L) / 1000L).toInt()
        // The deadline, so the line can count down from the clock instead of from a number frozen when the wait began.
        _screen.update { it.copy(wait = ScanWait(seconds, until = System.currentTimeMillis() + ms), error = null) }
    }

    private fun clearWait() = _screen.update { it.copy(wait = null) }

    private suspend fun scanStep(): StepOutcome {
        var o = translateViewportOnce(followUps = false)
        var tries = 0
        while (!o.captured && tries < 2) { delay(1_000L); o = translateViewportOnce(false); tries++ }
        tries = 0
        // A stop that failed for a passing reason is tried again. A rate limit has already been waited out by the engine
        // layer for the number the provider gave, so the stop is tried again at once; the bar showed that wait while it
        // was being taken.
        while (PageScanPlan.isTransient(o.failure) && tries < SCAN_TRANSIENT_TRIES) {
            val f = o.failure ?: break
            val wait = PageScanPlan.retryWaitMs(f, tries + 1)
            if (wait > 0) delay(wait)
            clearWait()
            o = translateViewportOnce(false)
            tries++
        }
        clearWait()
        if (o.captured && o.failure == null && o.pending > 0) {
            // Images were still downloading: wait for them (bounded), then capture the same place again (the
            // bubbles already patched are skipped).
            val until = now() + SCAN_LOAD_WAIT_MS
            while (now() < until && (o.pendingNow?.invoke() ?: 0) > 0) delay(500L)
            o = translateViewportOnce(false)
        }
        return o
    }

    /** The clock of the scan's waits; a seam for tests. */
    internal var now: () -> Long = System::currentTimeMillis

    private var loadedJob: Job? = null

    /**
     * The screen went away: nothing here keeps asking the page anything.
     *
     * ON_STOP is the reader's only "he is not looking" signal, and it reaches the view model through the page-text
     * translation, which owns the poll. The follow-up watch on a page still loading and the prepare-ahead queue are the
     * other two things that keep working a page nobody is looking at, so they read the same flag rather than being told
     * separately - one answer to "is he looking", not three.
     */
    private fun watchScreenGone() {
        viewModelScope.launch {
            pageText.hidden.collect { hidden ->
                if (!hidden) return@collect
                loadedJob?.cancel()
                loadedJob = null
                cancelPrefetch()
            }
        }
    }

    /**
     * A capture that went ahead while pages were still downloading (a slow image host) read only what was painted.
     * Once those pages finish, the same viewport is captured again; the bubbles already patched are skipped, so
     * only what appeared since is read. A scroll in the meantime starts its own capture and ends this wait.
     */
    private fun recaptureWhenLoaded(c: ViewportCapture) {
        val pendingNow = c.pendingNow ?: return
        loadedJob?.cancel()
        loadedJob = viewModelScope.launch {
            val startedAt = System.currentTimeMillis()
            val deadline = startedAt + LOAD_FOLLOW_UP_MS
            while (System.currentTimeMillis() < deadline) {
                // Nothing on screen is left to read: a later capture lettered everything, so the rest of this page's
                // images cannot add a bubble.
                if (lastUnpatched == 0) return@launch
                // Asked closely while a slow host is still expected to deliver, then less often. A page still unfinished
                // after LOAD_POLL_CLOSE_MS is a lazy or a broken image, and asking it every second for three minutes is
                // a JS round trip a second on the renderer's thread for an answer that is not going to change.
                val waited = System.currentTimeMillis() - startedAt
                delay(if (waited < LOAD_POLL_CLOSE_MS) LOAD_POLL_MS else LOAD_POLL_LATE_MS)
                if (lastCaptureScroll != Pair(c.scrollX, c.scrollY) || !_screen.value.active) return@launch
                if (pendingNow() == 0) {
                    android.util.Log.d("ScreenSession", "pages finished loading: capturing again")
                    translateViewport(); return@launch
                }
            }
        }
    }

    private var lastThumb: Thumb? = null
    private var thumbNow: (suspend () -> Thumb?)? = null
    private var gestureJob: Job? = null

    /**
     * From the WebView: a touch gesture ended. A scroll is handled by [onScroll]; this catches the gesture that
     * changed the page without scrolling it — a paged reader turning its page (bilibili), whose old patches would
     * otherwise stay over the new page. The viewport is compared with the last capture outside the patches; if it
     * shows something else, the patches on screen are dropped and it is translated again.
     */
    fun onGestureEnd() {
        // A scan moves the page itself: a gesture of its own would be compared against the wrong viewport.
        if (scanning) return
        if (!_screen.value.active) return
        gestureJob?.cancel()
        gestureJob = viewModelScope.launch {
            delay(GESTURE_SETTLE_MS)
            val at = lastCaptureScroll ?: return@launch
            if (_scroll.value != at) return@launch
            val before = lastThumb ?: return@launch
            val now = thumbNow?.invoke() ?: return@launch
            val (vw, vh) = lastViewport
            val view = IntRect(at.first, at.second, at.first + vw, at.second + vh)
            val zoom = _zoom.value
            val patched = _screen.value.patches.map { it.rectAt(zoom).offset(-at.first, -at.second) }
            if (contentChanged(before, now, patched) != true) return@launch
            android.util.Log.d("ScreenSession", "page changed without a scroll: translating it again")
            _screen.update { s -> s.copy(patches = s.patches.filterNot { it.rectAt(zoom).intersects(view) }) }
            emptyRetriedAt = null
            translateViewport()
        }
    }

    /** From the WebView: its width changed (rotation). The page is laid out anew, so the patches are dropped and the new viewport translated once it settles. */
    fun onViewportResized() {
        if (!_screen.value.active) return
        cancelScan(restore = false)
        holdPage = false
        screenJob?.cancel(); loadedJob?.cancel(); gestureJob?.cancel()
        _screen.update { it.copy(patches = emptyList(), working = false) }
        lastCaptureScroll = null; lastThumb = null; emptyRetriedAt = null
        settleJob?.cancel()
        settleJob = viewModelScope.launch { delay(RESIZE_SETTLE_MS); translateViewport() }
    }

    /** The scroll offset an empty canvas capture was already retried at: one retry per place. */
    private var emptyRetriedAt: Pair<Int, Int>? = null

    /**
     * A reader that draws its pages on a canvas (bilibili) shows a loading picture there until the page arrives,
     * and nothing in the DOM says when it has: a capture that found no text there is tried once more, shortly after.
     */
    private fun retryEmptyCanvas(c: ViewportCapture) {
        val at = Pair(c.scrollX, c.scrollY)
        if (emptyRetriedAt == at) return
        emptyRetriedAt = at
        loadedJob?.cancel()
        loadedJob = viewModelScope.launch {
            delay(EMPTY_CANVAS_RETRY_MS)
            if (lastCaptureScroll != at || !_screen.value.active) return@launch
            android.util.Log.d("ScreenSession", "canvas page had no text: capturing again")
            translateViewport()
        }
    }

    /** Asks the page where its images are now (from the latest capture's WebView). */
    private var layoutNow: (suspend () -> ImageLayout?)? = null

    private var lastReanchor = "none"
    private var lastDoneCount = 0
    private var lastPreparedDraw = "none"

    /** Old page-space rectangles cannot mask live OCR unless their image still exists and their rect is on its art. */
    private fun captureCoverage(c: ViewportCapture): List<IntRect> {
        val viewport = IntRect(0, 0, c.bitmap.width, c.bitmap.height)
        val drawn = overlayDraw.value?.takeIf { it.offset == Pair(c.scrollX, c.scrollY) && it.zoom == c.scale }
            ?.visible?.toSet().orEmpty()
        return _screen.value.patches.mapNotNull { patch ->
            if (patch !in drawn) return@mapNotNull null
            val key = patch.anchor?.key ?: return@mapNotNull null
            val image = c.images.getOrNull(c.imageKeys.indexOf(key)) ?: return@mapNotNull null
            val rect = patch.rectAt(c.scale).offset(-c.scrollX, -c.scrollY)
            rect.takeIf { it.intersects(viewport) && image.contains(it.centerX.toInt(), it.centerY.toInt()) &&
                !preparedUnderControl(it, c.overlays) }
        }
    }

    /** Update anchors before drawing or taking them as coverage. Unmapped patches remain in the prepared store only. */
    private suspend fun reanchor(now: ImageLayout? = null) {
        if (_screen.value.patches.none { it.anchor != null }) return
        val layout = now ?: layoutNow?.invoke() ?: return
        var moved = 0
        var unmapped = 0
        _screen.update { s ->
            s.copy(patches = s.patches.mapNotNull { p ->
                val anchor = p.anchor ?: return@mapNotNull p
                val pos = anchoredPosition(anchor, layout)
                if (pos == null) { unmapped++; return@mapNotNull null }
                if (abs(pos.first - p.left) * layout.scale < 1f && abs(pos.second - p.top) * layout.scale < 1f) p
                else { moved++; p.at(pos.first, pos.second) }
            })
        }
        lastReanchor = "moved=$moved unmapped=$unmapped"
    }

    /** The status line for a failed viewport: say what went wrong, not just which engine. */
    private fun screenError(f: EngineFailure?): String =
        f?.message(context, ::packNames, inReader = true) ?: context.getString(UiR.string.error_translation_failed)

    /** The bar's failure line, same words as the status line but with the actions beside it (so no "scroll to retry"). */
    fun failureMessage(f: EngineFailure): String = f.message(context, ::packNames)

    /**
     * A Gemini model to offer instead of the one that just failed, or null. It sends no request (the key's last model
     * list and what this app's own calls saw are enough), so suggesting costs no quota.
     */
    suspend fun alternativeModel(): String? {
        val gemini = registry[EngineId.GEMINI] as? GeminiEngine ?: return null
        return gemini.alternativeTo(settingsRepo.current().modelFor(EngineId.GEMINI))
    }

    /** The bar's "Try <model>": save it as Gemini's model (the user tapped it) and translate the screen again. */
    fun useModel(model: String, capture: suspend () -> ViewportCapture?) {
        viewModelScope.launch {
            if (!privateWindow) settingsRepo.setModel(EngineId.GEMINI, model)
            knownModel = EngineId.GEMINI to model
            startScreen(capture)
        }
    }

    /** ML Kit tags named in the UI's language ("Hindi, Arabic"). */
    fun packNames(tags: List<String>): String = tags.joinToString(", ") { languageName(it) }

    /** Keep memory bounded: patches further than a few screens from the viewport are dropped (they are re-made on return). */
    private fun prune(patches: List<ScreenPatch>, scrollY: Int, viewportH: Int, scale: Float): List<ScreenPatch> {
        val keep = viewportH * KEEP_SCREENS
        return patches.filter { val r = it.rectAt(scale); r.bottom >= scrollY - keep && r.top <= scrollY + viewportH + keep }
    }

    /**
     * The part of the page whose patches may not be dropped for any reason: one screen behind him and two ahead.
     *
     * A patch inserted by prepare-ahead has to still be there when he reaches it. The separate whole-page scan keeps
     * its hard memory cap instead.
     */
    private fun protectedRange(scrollY: Int, viewportH: Int): IntRect = IntRect(
        left = 0,
        top = scrollY - viewportH * AHEAD_BEHIND_SCREENS,
        right = Int.MAX_VALUE,
        bottom = scrollY + viewportH * (1 + AHEAD_SCREENS),
    )

    /** Whether [patch] lies inside the range he is about to read, which nothing may evict. */
    private fun isProtected(patch: ScreenPatch, scrollY: Int, viewportH: Int, scale: Float): Boolean {
        val r = patch.rectAt(scale)
        val w = protectedRange(scrollY, viewportH)
        return r.bottom >= w.top && r.top <= w.bottom
    }

    /**
     * Which patches to keep. While a page is held (a whole-page scan), they are kept whole under a memory budget:
     * the ones farthest from the viewport go first. Otherwise the usual few screens are kept and the rest are
     * re-made on return.
     */
    private fun keepPatches(patches: List<ScreenPatch>, scrollY: Int, viewportH: Int, scale: Float): List<ScreenPatch> {
        if (!holdPage) {
            val (protected, rest) = patches.partition { isProtected(it, scrollY, viewportH, scale) }
            return protected + prune(rest, scrollY, viewportH, scale)
        }
        val viewportCentre = scrollY + viewportH / 2
        return PageScanPlan.evictFarthest(
            patches,
            PAGE_PATCH_BUDGET_BYTES,
            bytes = { it.image.width.toLong() * it.image.height * 4L },
            distance = { p ->
                val r = p.rectAt(scale)
                abs((r.top + r.height / 2) - viewportCentre)
            },
        )
    }

    /**
     * Draws a prepared page's patches where they belong on the page, before he reaches it.
     *
     * Only for content within the window he is heading into: two screens ahead and one behind. Anything further stays in
     * the prepared store and is inserted when he comes near it, so the screen list holds a bounded window around him
     * rather than every prepared page.
     */
    private suspend fun insertPrepared(identity: String) {
        val rect = imagePageRects[identity] ?: run { lastPlacement = "key=${reportImageKey(identity)} no-anchor"; return }
        val patches = preparedPatches.get(identity) ?: run { lastPlacement = "key=${reportImageKey(identity)} not-in-store"; return }
        if (patches.isEmpty()) { lastPlacement = "key=${reportImageKey(identity)} empty-patches"; return }
        val scrollY = _scroll.value.second
        val viewportH = lastViewport.second
        if (viewportH <= 0) return
        val scale = _zoom.value
        val range = protectedRange(scrollY, viewportH)
        val left = _scroll.value.first
        val right = left + lastViewport.first
        if (rect.bottom * scale <= range.top || rect.top * scale >= range.bottom ||
            rect.right * scale <= left || rect.left * scale >= right) {
            lastPlacement = "key=${reportImageKey(identity)} outside-window rect=$rect"
            return
        }
        val placed = _screen.value.patches.filter { it.prepared && it.anchor?.key == identity }.map { it.rectAt(scale) }.toSet()
        val chapter = _ui.value.url
        val view = web
        val added = withContext(Dispatchers.Default) {
            patches.mapNotNull { patch ->
                val box = preparedRect(patch, rect)
                if (box.bottom * scale <= range.top || box.top * scale >= range.bottom ||
                    box.right * scale <= left || box.left * scale >= right) return@mapNotNull null
                val scaledBox = IntRect((box.left * scale).roundToInt(), (box.top * scale).roundToInt(),
                    (box.right * scale).roundToInt(), (box.bottom * scale).roundToInt())
                if (scaledBox in placed) return@mapNotNull null
                val pixels = decodePatch(patch) ?: return@mapNotNull null
                ScreenPatch(pixels, box.left.toFloat(), box.top.toFloat(), box.width.toFloat(), box.height.toFloat(),
                    anchor = Anchor(identity, (box.left - rect.left).toFloat(), (box.top - rect.top).toFloat()),
                    prepared = true)
            }
        }
        val stillHere = web === view && _ui.value.url == chapter && imagePageRects[identity] == rect &&
            _scroll.value.second == scrollY && _zoom.value == scale && _screen.value.active
        if (!stillHere || added.isEmpty()) {
            lastPlacement = "key=${reportImageKey(identity)} candidates=${patches.size} decoded=${added.size} stillHere=$stillHere"
            return
        }
        _screen.update { s ->
            val fresh = added.filter { candidate -> s.patches.none { it.duplicates(candidate, DUPLICATE_OVERLAP) } }
            if (fresh.isEmpty()) s else s.copy(patches = keepPatches(s.patches + fresh, scrollY, viewportH, scale))
        }
        lastPlacement = "key=${reportImageKey(identity)} candidates=${patches.size} decoded=${added.size} " +
            "retained=${_screen.value.patches.count { it.prepared && it.anchor?.key == identity }} rect=$rect"
    }

    private var bypassCacheOnce = false

    /** Set once at attach when the site or the settings ask for translation on open; consumed by the screen. */
    private val _autoStart = MutableStateFlow(false)
    val autoStart: StateFlow<Boolean> = _autoStart
    fun consumeAutoStart() { _autoStart.value = false }

    private val languages = SessionLanguages()

    /** Languages from the launch intent (`src`/`tgt` extras): this reader session only, never saved to the site or Settings. */
    fun overrideLanguages(src: Lang?, tgt: Lang?, start: Boolean) {
        languages.override(src, tgt)
        _ui.update { s -> s.copy(config = s.config?.let { withOverride(it, s.site) }) }
        if (start) _autoStart.value = true
    }

    private fun withOverride(cfg: TranslateConfig, site: Site?): TranslateConfig = languages.apply(cfg, site, _ui.value.url)

    /**
     * After a page loads: ML Kit's language identification on its visible text (and `<html lang>`). A page in another
     * of the comic source languages than the one configured switches this session to it, unless the site or the
     * launch intent set the source; the bar's "KO → EN" shows it. The screen is translated again if it was on.
     */
    private fun detectPageLanguage(url: String) {
        if (languages.sourceOverridden) return
        viewModelScope.launch {
            val sample = evalInPage("window.__pt ? __pt.sample() : null")?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return@launch
            val tag = pageTranslator.detect(sample.optString("text"), sample.optString("lang").ifEmpty { null }) ?: return@launch
            val cfg = _ui.value.config ?: return@launch
            val lang = SessionLanguages.sourceFor(tag, cfg.src) ?: return@launch
            if (_ui.value.url != url || _ui.value.site?.sourceLang != null) return@launch
            languages.pageIs(url, lang)
            if (lang == cfg.src) return@launch
            android.util.Log.i("ReaderViewModel", "page language ${lang.name}: source ${cfg.src.name} -> ${lang.name} for this session")
            val next = cfg.copy(src = lang)
            _ui.update { it.copy(config = next) }
            prewarm(next)
            if (_screen.value.active) {
                // A scan started before the language was known starts again in the right language, rather than
                // being stopped without a word.
                val rescan = scanRunning
                clearScreenPatches()
                val cap = capture
                if (rescan && cap != null) startFullPage(cap) else translateViewport()
            }
        }
    }

    /** Re-translate what is on screen: fresh OCR and a fresh engine call (the patch cache is skipped), same engine or a new one. */
    fun retranslateScreen(capture: suspend () -> ViewportCapture?) {
        cancelScan(restore = false)
        if (!_screen.value.active) { startScreen(capture); bypassCacheOnce = true; translateViewport(); return }
        screenJob?.cancel()
        // A fresh translation is what he asked for: a page prepared ahead is not drawn over it.
        forgetPrepared()
        _screen.update { it.copy(patches = emptyList(), regions = 0, error = null, failure = null) }
        bypassCacheOnce = true
        translateViewport()
    }

    /** Layout changed underneath (new page): forget page-space patches; the next settle re-translates. */
    fun clearScreenPatches() {
        cancelPrefetch()
        prefetchWork.value = PrefetchWhy.START_TRANSLATION
        cancelScan(restore = false)
        holdPage = false
        screenJob?.cancel()
        lastCaptureScroll = null
        forgetPrepared()
        // A page that changed has its own pages, and its own images.
        chapterKeys.clear()
        centreKey = null
        identityShare = -1f
        identityMapped = 0
        identityKeyed = 0
        noteChapterKeys(emptyList(), "", 0, "none")
        _screen.update { if (it.active) it.copy(patches = emptyList(), working = false, regions = 0, error = null, failure = null) else it }
    }

    lateinit var client: MangaWebViewClient
        private set

    private var siteAdBlockOverride: Boolean? = null

    init {
        // The bar says it is waiting on his own request limit while the budget holds a request back. Told once here:
        // every translation this screen starts goes through the same pipeline.
        pipeline.onBudgetWait = { waiting -> _screen.update { it.copy(budgetWait = waiting) } }
        viewModelScope.launch { pageText.setTarget(settingsRepo.pageTranslateTarget()) }
        watchScreenGone()
        blockLists.ensureLoaded()
        viewModelScope.launch { blockLists.list.collect { list -> if (::client.isInitialized) client.blockList = list } }
        viewModelScope.launch { blockLists.cosmetic.collect { rules -> if (::client.isInitialized) client.cosmeticRules = rules } }
        // A Studio run on an on-device model waits while the screen is translated with one (one model at a time).
        viewModelScope.launch {
            combine(_screen, _ui) { screen, ui -> screen.active && ui.config?.engineId?.isLocalLlm == true }
                .distinctUntilChanged().collect { localModelUse.reader.value = it }
        }
    }

    /**
     * The library site that opened this reader. It owns the session while the page stays on its host, so chapter
     * links keep its languages even when another saved site shares the host; off the host, [SiteRepository.forUrl] decides.
     */
    private var pinnedSiteId: Long? = null

    private suspend fun siteFor(url: String): Site? {
        val pinned = pinnedSiteId?.let { sites.byId(it) }
        if (pinned != null) {
            val host = Site.hostOf(url)
            if (host == pinned.host || host.endsWith("." + pinned.host)) return pinned
        }
        return sites.forUrl(url)
    }

    /**
     * The page this reader already shows, for a composition that comes back (from Settings): the WebView lives here,
     * not in the composition, so the page, its scroll position and the patches over it survive the trip instead of
     * reloading. It sits on a [MutableContextWrapper] that is pointed at the activity hosting it now, so it never
     * keeps a destroyed activity alive. Null before [attach].
     */
    fun hostedWebView(host: Context): WebView? {
        val wv = web ?: return null
        (wv.context as? MutableContextWrapper)?.let {
            if (it.baseContext !== host) {
                (wv.webChromeClient as? ReaderChromeClient)?.clearSiteLeave(continueNavigation = true)
                it.baseContext = host
            }
        }
        (wv.parent as? ViewGroup)?.removeView(wv)
        wv.onResume()
        viewModelScope.launch { reloadConfig() }
        return wv
    }

    /**
     * The engine the session uses and the model it was last seen with (as saved), to notice a model changed in
     * Settings. Kept with its engine: a model only counts as changed for the engine it belonged to, so switching
     * engine is never mistaken for it.
     */
    @Volatile private var knownModel: Pair<EngineId, String>? = null

    /** Records [engine]'s currently saved model as the one the session knows. */
    private fun rememberModel(engine: EngineId) {
        viewModelScope.launch { knownModel = engine to settingsRepo.current().modelFor(engine) }
    }

    /**
     * The engine Settings held when this session last resolved its config.
     *
     * A session can translate with an engine Settings does not name: a private window's picker never writes to the phone,
     * and the error row's "keep reading with Google Translate" is a choice for this session. Such a pick is kept, and an
     * engine named in Settings since is the user's later word on the same question and wins.
     */
    @Volatile private var agreedEngine: EngineId? = null

    /**
     * The config for the page at [url]: Settings' languages and a saved site's own, and the engine the reader is
     * translating with.
     *
     * The engine is the session's own pick while Settings still holds the engine that pick was made under; a different
     * engine in Settings takes over. A page load and the return from Settings both come through here, so neither can
     * undo the other - they used to disagree, and a pick made in the reader was quietly dropped by one of them. The
     * engine this compares is the browsing choice: the batch choice belongs to the Studio and never reaches a page.
     */
    private fun configFor(s: Settings, site: Site?, url: String): TranslateConfig {
        val cfg = withOverride(s.resolve(site).copy(seriesKey = Site.seriesKeyFor(site, url)), site)
        val session = _ui.value.config?.engineId
        val settingsNamedAnother = agreedEngine != null && agreedEngine != s.readerEngineId
        agreedEngine = s.readerEngineId
        return if (session != null && !settingsNamedAnother) cfg.copy(engineId = session) else cfg
    }

    /**
     * Settings may have changed the engine or the languages while the reader was off screen, and there was no page
     * load to pick them up: re-resolve, and re-translate what is on screen when the result would differ.
     */
    private suspend fun reloadConfig() {
        val url = _ui.value.url
        val (s, site) = withContext(Dispatchers.IO) { settingsRepo.current() to siteFor(url) }
        val cfg = configFor(s, site, url)
        val old = _ui.value.config
        _ui.update { it.copy(site = site, config = cfg) }
        // A different model was saved in Settings for the same engine while a translation ran: what it is waiting on
        // (and what it already drew) belongs to the old model. Stop it and leave the Start button, which translates
        // with the new one. A different engine is not this: it falls through to the usual re-translate below.
        val model = s.modelFor(cfg.engineId)
        val before = knownModel
        val modelChanged = cfg.engineId.hasModel && before != null && before.first == cfg.engineId && before.second != model
        knownModel = cfg.engineId to model
        if (modelChanged && _screen.value.active) { stopScreen(); return }
        if (old == null || old == cfg) return
        if (old.engineId != cfg.engineId) prewarm(cfg)
        if (_screen.value.active) { clearScreenPatches(); translateViewport() }
    }

    /**
     * Attaches a private window: its store is emptied first, then the page loads.
     *
     * The order is the promise - a page must never open into what the last session left in the profile - and it belongs
     * to this view model rather than to the screen's composition, which is cancelled the moment he leaves.
     *
     * [resume] is the one exception to that promise, and it is not a weaker one: the window he stepped out of never
     * closed, so what the store holds is the session the page is in. Emptying it here is what logged him out of the page
     * he came back to, twice over - once on the way in, once here.
     */
    fun attachPrivate(
        webView: WebView,
        store: PrivateBrowserStore?,
        requestedUrl: String,
        siteId: Long? = null,
        external: Boolean = false,
        resume: Boolean = false,
    ) {
        // Owned from here on: whatever happens to the coroutine below, [onCleared] destroys it.
        web = webView
        viewModelScope.launch {
            if (!resume) store?.open()
            attach(webView, requestedUrl, siteId, external, privateWindow = true)
        }
    }

    /**
     * [external]: [requestedUrl] came from another app's intent. Such a page is never translated on open, whatever
     * translate-on-open says, or any installed app could spend the user's provider quota on a page of its choosing.
     */
    fun attach(
        webView: WebView,
        requestedUrl: String,
        siteId: Long? = null,
        external: Boolean = false,
        /**
         * The private window: while it is open nothing about what he reads may be written to the phone. It arrives as a
         * navigation argument rather than a remembered setting, so it dies with the window that carried it, and every
         * write below asks this one flag instead of each call site deciding for itself.
         */
        privateWindow: Boolean = false,
    ) {
        this.privateWindow = privateWindow
        // The dump writes a screenshot, the fetched bytes, a URL and the page's own text, so it is closed for the length
        // of a private window and opened again by the next ordinary one: this line runs for every attach, and an
        // ordinary window is the only thing that turns it back on.
        CompareDump.setEnabled(!privateWindow)
        // A private window files its checks in its own record, which is this object and nothing else: it prepares like
        // any window and leaves nothing behind when it closes.
        if (privateWindow) privateRecord = MemoryPrefetchRecord()
        refreshPrefetchNetwork()
        pinnedSiteId = siteId
        web?.takeIf { it !== webView }?.destroy()
        web = webView
        // The page's own identity for the requests this reader makes on its behalf: read here, on the thread a WebView
        // may be read from, because the fetch that needs it runs on another.
        pageUserAgent = runCatching { webView.settings.userAgentString }.getOrNull()
        // Ordinary windows remember an allowed host on disk; a private window's list lives in this view model only, so
        // "allow always" dies with the window and never reaches the phone.
        allowedHosts = if (privateWindow) NavigationAllowList.none() else NavigationAllowList.onDisk(context)
        client = MangaWebViewClient(context, warmup.bridgeScript, this).also {
            it.blockList = blockLists.list.value
            it.cosmeticRules = blockLists.cosmetic.value
            it.allowedHosts = allowedHosts
        }
        webView.webViewClient = client
        // The bridge goes in before any page script runs, so a page cannot define `__mt`/`__pt` first and have the
        // app talk to its fake. The onPageStarted/onPageFinished injections stay as the fallback (a no-op once there).
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            runCatching { WebViewCompat.addDocumentStartJavaScript(webView, warmup.bridgeScript, setOf("*")) }
        }

        // The URL can come from another app's intent: https pages only (http upgraded), never javascript:, file: or content:.
        val initialUrl = WebUrl.https(requestedUrl).orEmpty()
        if (initialUrl.isNotEmpty()) {
            documentUrl = initialUrl
            _ui.update { it.copy(url = initialUrl) }
        }

        viewModelScope.launch {
            // Main.immediate runs this inline until the first suspension: keep the DataStore/Room reads off the
            // composition that is building the reader.
            // The page is asked for only once both switches are set (see [readThenLoad]): the client hides a page's own
            // ad boxes as that page starts, and a load issued first ran the first page on the defaults whatever the
            // site said, so "stop hiding ad boxes here" did not hold for the page the reader opened on.
            // A settings file that cannot be read must not close the reader. readThenLoad asks for the page before it
            // rethrows, so by the time this catches, the page is already on its way: the reader opens on the switches
            // the client holds and onPageStarted resolves the site and its config for the page that arrives. Letting
            // the failure out of a viewModelScope.launch is an uncaught exception, which is the app closing on a page
            // it had just opened.
            val first = try {
                readThenLoad(
                    read = { withContext(Dispatchers.IO) { FirstPage(settingsRepo.current(), siteFor(initialUrl)) } },
                    apply = { page ->
                        client.adBlockEnabled = page.adBlock
                        client.hideAdBoxes = page.hideBoxes
                    },
                    load = { if (initialUrl.isNotEmpty()) webView.loadUrl(initialUrl) },
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("ReaderViewModel", "first page: settings unreadable (${e.javaClass.simpleName})")
                return@launch
            }
            val s = first.settings
            val site = first.site
            val adBlock = first.adBlock
            val hideBoxes = first.hideBoxes
            var cfg = configFor(s, site, initialUrl)
            pendingEngine?.let { cfg = cfg.copy(engineId = it); pendingEngine = null }
            knownModel = cfg.engineId to s.modelFor(cfg.engineId)
            _ui.update { it.copy(site = site, adBlockEnabled = adBlock, hideAdBoxes = hideBoxes, config = cfg) }
            prewarm(cfg)
            // Translate-on-open: the screen starts it (it owns the capture), once, when it sees this flag.
            if (!external && (s.translateOnOpen || site?.autoTranslate == true)) _autoStart.value = true
        }
    }

    fun load(url: String) {
        val target = normalise(url)
        _ui.update { it.copy(url = target) }
        web?.loadUrl(target)
    }

    /** A typed address as an https URL (http upgraded); anything that is not one becomes a search. */
    private fun normalise(input: String): String =
        WebUrl.https(input) ?: ("https://duckduckgo.com/?q=" + android.net.Uri.encode(input.trim()))

    fun goBack(): Boolean {
        val wv = web ?: return false
        if (wv.canGoBack()) { wv.goBack(); return true }
        return false
    }

    fun reload() { web?.reload() }

    fun toggleAdBlock() {
        val next = !_ui.value.adBlockEnabled
        siteAdBlockOverride = next
        client.adBlockEnabled = next
        _ui.update { it.copy(adBlockEnabled = next) }
        // The toggle still works for this page; it just does not become a fact about the site on disk.
        viewModelScope.launch { if (!privateWindow) _ui.value.site?.let { sites.update(it.copy(adBlockEnabled = next)) } }
        reload()
    }

    /**
     * The second switch: hide the boxes a page draws itself. Separate from [toggleAdBlock] on purpose, because a
     * stylesheet can hide something real on a site that names its own layout like an ad, and turning that off must
     * never turn the request blocker off with it. The page reloads so the sheet is there, or gone, from the first frame.
     */
    fun toggleHideAdBoxes() {
        val next = !_ui.value.hideAdBoxes
        client.hideAdBoxes = next
        _ui.update { it.copy(hideAdBoxes = next) }
        // The switch works for this page either way; only an ordinary reader makes it a fact about the site on disk.
        viewModelScope.launch { if (!privateWindow) _ui.value.site?.let { sites.update(it.copy(hideAdBoxes = next)) } }
        reload()
    }

    fun dismissStrip() = _ui.update { it.copy(stripDismissed = true) }


    /** Error-row action: keep reading with Google Translate (ML Kit, on-device, no key). Explicit user choice, never automatic. */
    /**
     * The bar's "Download" on [EngineFailure.PackMissing]: fetch the language packs the user just agreed to, then
     * translate the screen again. A failed download says so in the bar; nothing switches engines.
     */
    fun downloadPacksAndRetry(tags: List<String>, capture: suspend () -> ViewportCapture?) {
        viewModelScope.launch {
            _screen.update { it.copy(working = true, failure = null, error = context.getString(UiR.string.pack_downloading)) }
            if (packs.downloadNow(tags)) startScreen(capture)
            else _screen.update {
                it.copy(working = false, error = context.getString(UiR.string.pack_failed),
                    failure = EngineFailure.Unavailable(EngineId.GOOGLE, context.getString(UiR.string.pack_failed)))
            }
        }
    }

    fun switchToOnDevice(capture: suspend () -> ViewportCapture?) {
        val cfg = _ui.value.config?.copy(engineId = EngineId.GOOGLE) ?: return
        _ui.update { it.copy(config = cfg) }
        knownModel = EngineId.GOOGLE to ""
        startScreen(capture)
    }

    /** An engine chosen before [attach] built the config (the launch intent's `engine` extra) waits here. */
    private var pendingEngine: EngineId? = null

    fun selectEngine(id: EngineId) {
        // The browsing choice, never the batch one: this pick is the engine this page is read with.
        viewModelScope.launch { if (!privateWindow) settingsRepo.setReaderEngine(id) }
        val cfg = _ui.value.config?.copy(engineId = id)
        if (cfg == null) { pendingEngine = id; return }
        _ui.update { it.copy(config = cfg) }
        rememberModel(id)
        prewarm(cfg)
    }

    /**
     * Load the detector, the recognizers and the engine (TLS session, or the on-device model's load and first
     * generation) while the page is still loading, so the first Start is not paying for them on its own clock.
     */
    private fun prewarm(cfg: TranslateConfig) {
        viewModelScope.launch(Dispatchers.Default) { runCatching { pipeline.warmUp(cfg) } }
    }

    /**
     * The engine and its model, as the reader names them: "Gemini 2.5 Flash". The languages are the screen's own, so
     * the bar adds them through [languagePair]: an arrow built here could not follow the layout's direction.
     */
    fun engineName(): String {
        val cfg = _ui.value.config ?: return ""
        // The model too, for engines that have one: after a change in Settings this shows which one Start will use.
        // Only the model that belongs to this engine: after a switch it is never another engine's.
        val model = knownModel?.takeIf { cfg.engineId.hasModel && it.first == cfg.engineId && it.second.isNotBlank() }?.second
        return cfg.engineId.uiName(context) + (model?.let { " ($it)" } ?: "")
    }

    /** This session's two languages, named in the UI's language; null before a session has one. */
    fun languageNames(): Pair<String, String>? {
        val cfg = _ui.value.config ?: return null
        return cfg.src.uiName() to cfg.tgt.uiName()
    }


    suspend fun addCurrentSite(): Site? {
        // A private window has no site list to add to: what it read is not kept, and that includes the address of it.
        if (privateWindow) return null
        val url = _ui.value.url
        if (url.isBlank()) return null
        val host = Site.hostOf(url)
        val existing = sites.forUrl(url)
        if (existing != null) return existing
        // Read, not taken from [settings]'s placeholder: the answer is written into the site list, so a site added in
        // the reader's first moments would keep a default that was never the user's.
        val site = Site(
            name = host.substringBefore('.').replaceFirstChar { it.uppercase() }, url = "https://$host",
            adBlockEnabled = settingsRepo.current().adBlockDefault,
        )
        val id = sites.add(site)
        return site.copy(id = id).also { s -> _ui.update { it.copy(site = s) } }
    }

    // ---- MangaWebViewClient.Listener -------------------------------------------------------

    override fun onPageStarted(url: String) {
        // A new main-frame load has displaced any old before-unload request.
        (web?.webChromeClient as? ReaderChromeClient)?.clearSiteLeave(continueNavigation = false)
        clearScreenPatches()
        pageText.onPageStarted()
        _ui.update { it.copy(url = url, stripDismissed = false, canGoBack = web?.canGoBack() == true, progress = minOf(it.progress, 10)) }
        viewModelScope.launch {
            val site = siteFor(url)
            val s = settingsRepo.current()
            val adBlock = siteAdBlockOverride ?: site?.adBlockEnabled ?: s.adBlockDefault
            client.adBlockEnabled = adBlock
            // The same resolution the reader uses when it comes back from Settings: a page load must not undo a pick
            // made in the reader, and neither must that return.
            val cfg = configFor(s, site, url)
            _ui.update { it.copy(site = site, adBlockEnabled = adBlock, config = cfg) }
        }
    }

    override fun onPageFinished(url: String, title: String?) {
        _ui.update { it.copy(title = title.orEmpty(), canGoBack = web?.canGoBack() == true, progress = 100) }
        // The one write the private window exists to prevent: a page he read must leave no row behind.
        if (!privateWindow) viewModelScope.launch { history.record(url, title.orEmpty()) }
        pageText.onPageFinished()
        detectPageLanguage(url)
        if (_screen.value.active) onScroll(_scroll.value.first, _scroll.value.second, _zoom.value)
    }

    override fun onBlockedCountChanged(count: Int) = _ui.update { it.copy(blockedCount = count) }

    /** From the WebChromeClient: drives the load bar under the URL field. */
    fun onProgress(percent: Int) = _ui.update { it.copy(progress = percent.coerceIn(0, 100)) }

    override fun onProgressUrl(url: String) {
        documentUrl = url
        // A single-page-app chapter change with no page load: the patches of the old chapter are void.
        if (PageScanPlan.pageKey(url) != PageScanPlan.pageKey(_ui.value.url)) clearScreenPatches()
        // The page moved, so whatever was waiting to move it is moot.
        _ui.update { it.copy(url = url, canGoBack = web?.canGoBack() == true, navigationPrompt = null) }
    }

    override fun onNavigationNeedsPermission(url: String, host: String) {
        _ui.update { it.copy(navigationPrompt = NavigationPrompt(host, url)) }
    }

    /** He said yes once: this URL loads now, and the answer is not remembered. */
    fun allowNavigationOnce() {
        val prompt = _ui.value.navigationPrompt ?: return
        _ui.update { it.copy(navigationPrompt = null) }
        load(prompt.url)
    }

    /** He said yes for this host from now on: it goes straight through until the app (or, privately, the window) ends. */
    fun allowNavigationAlways() {
        val prompt = _ui.value.navigationPrompt ?: return
        allowedHosts.allow(prompt.host)
        _ui.update { it.copy(navigationPrompt = null) }
        load(prompt.url)
    }

    /** He closed the bar: the jump stays refused, and the next one asks again. */
    fun dismissNavigationPrompt() = _ui.update { it.copy(navigationPrompt = null) }

    override fun onCleared() {
        pipeline.onBudgetWait = null
        localModelUse.reader.value = false
        web?.let { (it.parent as? ViewGroup)?.removeView(it); it.destroy() }
        web = null
    }

    // Unused in the app: Settings formats settings.blockListUpdatedAt itself. Kept as the reader-side accessor.
    suspend fun blockListAge(): Long = settingsRepo.settings.first().blockListUpdatedAt

    private companion object {
        /** How long one page image may take, from the first byte to the last: a whole fetch, redirects included. */
        const val IMAGE_CALL_TIMEOUT_SECONDS = 30L
        /**
         * How much of a window's text the report keeps.
         *
         * Enough to see that the engine read the art and what it read, short enough that a report he shares over chat is
         * not the page he was reading: one line of one window, never the page.
         */
        const val TILE_TEXT_SAMPLE = 60
        /** How long the page has to answer a bridge call before it counts as not answering at all. */
        const val BRIDGE_TIMEOUT_MS = 3_000L
        /**
         * Quiet time after the last scroll event before the viewport counts as settled.
         *
         * 450 ms, not the 150 this briefly was: every capture is a pixel copy plus a detection pass, and a shorter settle
         * takes more of them per scroll. He would rather pay the 300 ms than the heat and the battery.
         */
        const val SETTLE_MS = 450L
        /** Zoom steps smaller than this are the same zoom (WebView reports the scale as a float). */
        const val ZOOM_EPSILON = 0.001f
        /**
         * Fraction of the viewport the page must have moved before a settled viewport is captured again.
         *
         * A fifth of the screen, as it was: a smaller move buys a capture the reader did not ask for, and each one costs
         * a pixel copy and a detection pass on the phone.
         */
        const val MIN_MOVE = 0.2f
        const val DUPLICATE_OVERLAP = 0.5f
        const val KEEP_SCREENS = 3
        /** Pixels a deferred block must clear the viewport edge by before it counts as whole (the pipeline's own cut margin plus slack). */
        const val EDGE_MARGIN = 8
        /**
         * How long a capture taken over still-downloading pages keeps watching for them, and how often it asks.
         *
         * Long, because it is no longer paid for: the watch ends on its own the moment a capture leaves nothing
         * unlettered, and it ends too if he scrolls or stops, so only a page that really is still incomplete is watched
         * to the end. It has to outlast the slow case - a chapter that requests all its pages at once can take over a
         * minute per page on mobile data (one site: 70-78 s) - because a cap under that left the sliver in the source
         * language until he scrolled, which is the case the watch exists for.
         */
        const val LOAD_FOLLOW_UP_MS = 90_000L
        const val LOAD_POLL_MS = 1_000L
        /** How long a page is watched closely before the watch slows down. */
        const val LOAD_POLL_CLOSE_MS = 15_000L
        /** The slowed watch: the same follow-up capture, found within a few seconds of the image landing. */
        const val LOAD_POLL_LATE_MS = 4_000L
        const val EMPTY_CANVAS_RETRY_MS = 2_000L
        /** After a gesture, time for a page-turn animation to finish before the viewport is compared. */
        const val GESTURE_SETTLE_MS = 800L
        /** After a rotation, time for the page to lay itself out again before it is captured. */
        const val RESIZE_SETTLE_MS = 1_200L
        /** How long after a scroll prepare-ahead leaves the page alone: his reading comes before the next page. */
        const val PREFETCH_QUIET_MS = 500L

        /** Screens of the page ahead of him whose prepared patches are inserted and may never be evicted. */
        const val AHEAD_SCREENS = 2

        /** Screens behind him kept the same way, so scrolling back finds them. */
        const val AHEAD_BEHIND_SCREENS = 1
        /** How often a prepared page asks whether the viewport is quiet again. */
        const val PREFETCH_QUIET_STEP_MS = 50L
        // ---- whole-page scan ---------------------------------------------------------------------
        /** Time the page is given to settle after a scroll before it is captured. */
        const val SCAN_SETTLE_MS = 700L
        /** How many more times a stop is tried after a passing failure: two, as the busy and dropped ones always were. */
        const val SCAN_TRANSIENT_TRIES = 2
        /** Time at the bottom of the page, to see whether a lazy page grew. */
        const val SCAN_BOTTOM_WAIT_MS = 1_500L
        /** How long a scan waits for images that were still downloading. */
        const val SCAN_LOAD_WAIT_MS = 15_000L
        /**
         * Memory the held page's patches may take; the farthest from the viewport go first.
         *
         * Twenty-four megabytes, not ninety-six. A whole-page scan of a long chapter lettered every stop it was allowed
         * and kept all of it: at 1080 × 1920 a patch bitmap is 7.9 MB, so ninety-six megabytes is twelve of them held on
         * top of the page itself, on a phone that is already holding the page, the WebView and the prepared pages.
         */
        const val PAGE_PATCH_BUDGET_BYTES = 24L * 1024 * 1024
    }
}

/**
 * Where a window's page images get their cookies.
 *
 * A private window asks its own store and nothing else: the app's jar holds the user's ordinary session, and handing
 * it to a private page is the one thing the window exists to prevent. An ordinary window asks the app's jar, which is
 * why the jar is a parameter here rather than a call inside.
 */
internal fun cookieSourceForWindow(
    store: PrivateBrowserStore?,
    appJar: (String) -> String?,
): (String) -> String? = if (store == null) appJar else { url -> store.cookiesFor(url) }
