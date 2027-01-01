package com.smnexstudio.panelglass.core.pipeline

import android.content.Context
import android.graphics.Bitmap
import com.smnexstudio.panelglass.core.data.cache.CachedPage
import com.smnexstudio.panelglass.core.data.cache.CachedReading
import com.smnexstudio.panelglass.core.data.cache.PatchCache
import com.smnexstudio.panelglass.core.data.repo.GlossaryRepository
import com.smnexstudio.panelglass.core.engine.BatchingTranslator
import com.smnexstudio.panelglass.core.engine.EngineRegistry
import com.smnexstudio.panelglass.core.engine.TranslateJob
import com.smnexstudio.panelglass.core.engine.SeamJob
import com.smnexstudio.panelglass.core.model.ContextPair
import com.smnexstudio.panelglass.core.model.EngineException
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.ImageSource
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.RegionSource
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.PageResult
import com.smnexstudio.panelglass.core.model.Patch
import com.smnexstudio.panelglass.core.model.RoleFonts
import com.smnexstudio.panelglass.core.model.FontRole
import com.smnexstudio.panelglass.core.render.StudioFonts
import com.smnexstudio.panelglass.core.render.letteringRole
import com.smnexstudio.panelglass.core.model.ReadState
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.RenderKey
import com.smnexstudio.panelglass.core.model.RunLog
import com.smnexstudio.panelglass.core.model.SfxMode
import com.smnexstudio.panelglass.core.model.SkipReason
import com.smnexstudio.panelglass.core.model.TextRegion
import com.smnexstudio.panelglass.core.model.TranslateConfig
import com.smnexstudio.panelglass.core.ocr.TextDetector
import com.smnexstudio.panelglass.core.ocr.raster.Gray
import com.smnexstudio.panelglass.core.ocr.seam.withSeamPair
import com.smnexstudio.panelglass.core.render.RegionRenderer
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

enum class Stage { CACHE, DECODE, PREPASS, DETECT, TRANSLATE, RENDER, DONE }

/**
 * Where comic pixels are inside a bitmap that is not itself a comic page (a viewport snapshot): detections outside
 * every [include] rect, or under any [exclude] rect (page controls floating above the art), are not translated.
 * An empty [include] means no restriction. [done] are areas already translated by an earlier, overlapping capture: a
 * detection lying (almost) entirely inside one is not read or translated again.
 */
class RegionOfInterest(
    val include: List<IntRect> = emptyList(),
    val exclude: List<IntRect> = emptyList(),
    val done: List<IntRect> = emptyList(),
) {
    fun allows(r: IntRect): Boolean {
        val cx = r.centerX.toInt(); val cy = r.centerY.toInt()
        if (exclude.any { it.contains(cx, cy) }) return false
        if (r.area > 0 && done.any { d -> (d.intersect(r)?.area ?: 0) >= r.area * DONE_COVERAGE }) return false
        return include.isEmpty() || include.any { it.contains(cx, cy) }
    }

    private companion object { const val DONE_COVERAGE = 0.8f }
}

/**
 * Per-stage concurrency. The stages bottleneck on different resources, so a single global
 * semaphore would be wrong: while image 3 waits on the API, images 4 and 5 should be detecting.
 */
@Singleton
class StageGates @Inject constructor() {
    val decode = Semaphore(2)
    val detect = Semaphore(2)
    private val translateCloud = Semaphore(6)
    /** The on-device runtime is single-session: one image in the translate stage, so nothing queues on its lock under a watchdog. */
    private val translateLocal = Semaphore(1)
    val render = Semaphore(2)

    fun translate(engineId: EngineId): Semaphore = if (engineId.isLocalLlm) translateLocal else translateCloud
}

/**
 * The one translation entry point: the reader's screen translation calls this; there is no
 * second code path. Returns patches, never a whole image, and emits each patch the moment its
 * region finishes so the first bubble appears while the rest are still working.
 */
@Singleton
class TranslationPipeline @Inject constructor(
    @ApplicationContext private val context: Context,
    private val detector: TextDetector,
    private val renderer: RegionRenderer,
    private val translator: BatchingTranslator,
    private val patchCache: PatchCache,
    /** Where a private window's pages are written instead of [patchCache]: deleted whole when that window closes. */
    @com.smnexstudio.panelglass.core.data.cache.PrivatePatches private val privatePatches: PatchCache,
    private val glossary: GlossaryRepository,
    private val registry: EngineRegistry,
    private val gates: StageGates,
) {
    /**
     * Told before the engine layer waits on a passing failure, with the failure and the length of the wait, so the
     * reader's bar can say it is waiting and for how long instead of spinning. Null when nobody is watching.
     */
    var onEngineWait: ((EngineFailure, Long) -> Unit)?
        get() = translator.onWait
        set(value) { translator.onWait = value }

    /**
     * Told when the per-minute budget starts holding a request back and when it lets go, so the bar can say it is
     * waiting on his own limit rather than spinning as if the page were being translated. This is the app's own limit,
     * not the provider's: [onEngineWait] is the provider asking for time, and the two are never the same line.
     */
    var onBudgetWait: ((Boolean) -> Unit)?
        get() = com.smnexstudio.panelglass.core.engine.CallThrottle.onWait
        set(value) { com.smnexstudio.panelglass.core.engine.CallThrottle.onWait = value }

    private val detection = DetectionStage(detector)
    /** Patch-cache writes: they encode every patch's WEBP, which nothing on screen waits for. */
    private val cacheWrites = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The cache writes still in flight, so a test can wait for the encoder rather than sleep on it. */
    private val writesInFlight = java.util.concurrent.CopyOnWriteArrayList<Job>()

    /** Waits for every background cache write to finish. For tests: nothing on screen waits for the encoder. */
    internal suspend fun awaitCacheWrites() = writesInFlight.toList().joinAll()

    /**
     * The key of the last page this pipeline wrote to the cache. For tests: the key is built from the font, the
     * glossary digest, the render key and the engine's own profile, so a key a test builds itself is a second
     * implementation that goes stale in silence and turns the wait into a timeout.
     */
    @Volatile
    internal var lastCacheKey: String? = null
        private set
    private val series = SeriesResolver(glossary)
    /** The reader's per-group translate cap ([STAGE_TIMEOUT_MS]); tests shorten it. */
    internal var stageTimeoutMs = STAGE_TIMEOUT_MS

    /**
     * Whether the per-minute budget is holding a request back right now. The watchdog does not charge that time. A
     * seam so a test can stand in for a wait it cannot provoke in one image.
     */
    internal var budgetWaiting: () -> Boolean = { false }

    /**
     * Whether this stage is inside a wait the provider itself asked for (its `Retry-After`). The watchdog does not charge
     * that time either: the reply already arrived, and the app is obeying the provider rather than stalling.
     *
     * Left false in the app on purpose, and not wired to the engine layer's counter: that counter is global, and another
     * surface's wait must never excuse a page that has genuinely stalled (anotherSurfacesWaitDoesNotFreezeTheReader). The
     * provider's wait is exempted by the stage's own ledger instead, which [ProviderWait.during] enters through the
     * coroutine context. This seam is for a test that cannot provoke such a wait inside one image.
     */
    internal var providerWaiting: () -> Boolean = { false }

    /** Current size and generation, not the cache keys or page contents. */
    suspend fun readerCacheReport(privateWindow: Boolean): String {
        val store = if (privateWindow) privatePatches else patchCache
        return "store=${if (privateWindow) "private" else "shared"} bytes=${store.sizeBytes()} " +
            "cap=${store.maxBytes} generation=${store.generation()} pendingWrites=${writesInFlight.size}"
    }

    suspend fun translate(
        source: ImageSource,
        cfg: TranslateConfig,
        imageId: String = "",
        priorContext: List<ContextPair> = emptyList(),
        onStage: (Stage) -> Unit = {},
        roi: RegionOfInterest? = null,
        bypassCache: Boolean = false,
        /**
         * The page is being shown in a private window: it may still be served from the normal cache, but what this run
         * writes goes to the private store, which is deleted when that window closes.
         */
        privatePage: Boolean = false,
        // The font for each text type; null keeps the single font the config names (see [RoleFonts]).
        fonts: RoleFonts? = null,
        /**
         * The cap on one engine call for this image, or null for [STAGE_TIMEOUT_MS]. The reader shortens it for a cloud
         * engine: a provider that stalls has to give up while the person is still watching, not after the HTTP read
         * timeout under it has had its say.
         */
        timeoutMs: Long? = null,
        /**
         * Parts of the image that are not the page: what the app itself drew over it (the patches already on screen, the
         * status disc). Left out of the cache key, so the same page hashes the same on every capture instead of
         * changing every time a patch lands - which is what kept the viewport cache from ever being hit.
         */
        hashIgnore: List<IntRect> = emptyList(),
        /**
         * Every per-region line this run can say - the box it used, the erase method, whether a panel covered the text -
         * handed to the caller instead of only to a dump on disk. The reader keeps the last page's lines so the page on
         * screen can be reported on demand, without paying for that page a second time.
         */
        debug: ((String) -> Unit)? = null,
        onPatch: (Patch) -> Unit,
    ): Result<PageResult> = withContext(Dispatchers.Default) {
        val started = System.currentTimeMillis()
        // A private window never translates sound effects, whatever the setting says: what the engine read off one would
        // land in the shared sfx table, which outlives the window. Every other window keeps his choice.
        val effective = if (privatePage) cfg.copy(sfxMode = SfxMode.SKIP) else cfg
        try {
            Result.success(
                run(source, effective, imageId, priorContext, onStage, onPatch, started, roi, bypassCache, fonts, privatePage, timeoutMs, hashIgnore, debug),
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: EngineException) {
            // Failure type and our own reason string only; never page text.
            android.util.Log.w(TAG, "Image failed: ${e.failure::class.simpleName} ${(e.failure as? EngineFailure.Unavailable)?.reason.orEmpty()}")
            Result.failure(e)
        } catch (e: OutOfMemoryError) {
            android.util.Log.w(TAG, "Image failed: out of memory")
            Result.failure(EngineException(EngineFailure.Unavailable(cfg.engineId, "Out of memory"), e))
        } catch (e: Exception) {
            android.util.Log.w(TAG, "Image failed: ${e::class.simpleName}")
            Result.failure(EngineException(EngineFailure.Unavailable(cfg.engineId, e::class.simpleName ?: "error"), e))
        }
    }

    /**
     * The key a page's translation is stored under.
     *
     * One definition, so the reader's path and a Studio batch ask the cache the same question. Everything that changes
     * the answer is in it: the page's own pixels (hashed, minus anything the app drew over them), the source and target
     * language, the engine, the pipeline version, the fonts the patches were rendered with, the series' glossary and
     * notes digest, the render flags, and the provider's model. A translation made for any other combination of those
     * cannot answer this request, so it is not found under this key.
     */
    internal suspend fun pageCacheKey(hash: String, cfg: TranslateConfig, fonts: RoleFonts?): String =
        pageCacheKeyForFaces(hash, cfg, resolvePageFaces(cfg, fonts))

    private fun resolvePageFaces(cfg: TranslateConfig, fonts: RoleFonts?): Map<FontRole, StudioFonts.ResolvedFace> {
        val requested = fonts ?: RoleFonts.single(cfg.fontId)
        return FontRole.entries.associateWith { role -> StudioFonts.resolveFace(requested.forRole(role), cfg.tgt, false, false, role) }
    }

    private suspend fun pageCacheKeyForFaces(
        hash: String, cfg: TranslateConfig, faces: Map<FontRole, StudioFonts.ResolvedFace>,
    ): String {
        val fontKey = FontRole.entries.joinToString("|") { faces.getValue(it).cacheId }
        return patchCache.key(
            hash, cfg.src, cfg.tgt, cfg.engineId, PIPELINE_VERSION, fontKey, SeriesResolver.digest(cfg), RenderKey.of(cfg),
            registry.profileKey(cfg.engineId, cfg.cacheEntryId),
        )
    }

    /** Completes when the most recent [warmUp] has finished, so an image's watchdog never counts warm-up time. */
    @Volatile private var warming: CompletableDeferred<Unit>? = null
    @Volatile private var warmingFor: EngineId? = null

    /** Pre-warm the recognizer and the engine (TLS session, or the on-device model's load and first inference). */
    suspend fun warmUp(cfg: TranslateConfig) {
        val done = CompletableDeferred<Unit>()
        warming = done
        warmingFor = cfg.engineId
        try {
            // An engine that reads the crops needs only the container model, not manga-ocr or ML Kit.
            runCatching { detector.warmUp(cfg.src, recognizers = !cfg.readsCrops) }
            runCatching { registry[cfg.engineId].warmUp(cfg.src, cfg.tgt) }
        } finally {
            done.complete(Unit)
        }
    }

    /** One region's lines to the dump on disk and to the caller, so a page can be reported without a second run. */
    private fun noteFor(i: Int, dump: PipelineDump?, debug: ((String) -> Unit)?): ((String) -> Unit)? {
        if (dump == null && debug == null) return null
        return { line -> dump?.note(i, line); debug?.invoke("#$i $line") }
    }

    /**
     * The seam pass's text source: the app's own detector, asked about one joined band.
     *
     * It is built here because the detector lives here, and it is a plain function rather than a constructor argument
     * because a caller that never opens the seam switch never builds one.
     */
    fun seamTextSource(lang: Lang): com.smnexstudio.panelglass.core.ocr.seam.SeamTextSource =
        DetectorSeamTextSource(detector, lang)

    /** Any caller (the reader's Start, or a one-off screen translation) gets the engine warmed before its clock starts. */
    private suspend fun awaitWarm(cfg: TranslateConfig) {
        if (warmingFor != cfg.engineId) warmUp(cfg) else warming?.join()
    }

    private suspend fun run(
        source: ImageSource, baseCfg: TranslateConfig, imageId: String, priorContext: List<ContextPair>,
        onStage: (Stage) -> Unit, onPatch: (Patch) -> Unit, started: Long,
        roi: RegionOfInterest? = null, bypassCache: Boolean = false, fonts: RoleFonts? = null,
        privatePage: Boolean = false, timeoutMs: Long? = null, hashIgnore: List<IntRect> = emptyList(),
        debug: ((String) -> Unit)? = null,
    ): PageResult {
        // ---- cache -------------------------------------------------------------------------
        onStage(Stage.CACHE)
        // Always a viewport snapshot: the reader's PixelCopy of the WebView, never a downloaded page.
        val native = (source as? ImageSource.Native)?.handle as? Bitmap ?: throw IllegalArgumentException("Unreadable image source")
        val cfg = series.resolve(baseCfg)
        // Hashed once: the same value names the entry and is the page id the engine's groups carry.
        val pageHash = nativeHash(native, hashIgnore)
        // Keep the resolved Typefaces for the whole page. A download or deletion during the engine call must not
        // change which face draws the patches already keyed here.
        val faces = resolvePageFaces(cfg, fonts)
        val cacheKey = pageCacheKeyForFaces(pageHash, cfg, faces)
        // A private window reads the normal cache too - a page cached in an ordinary window leaks nothing back - and
        // then its own store, so going back inside one private session costs no engine call. A normal window never
        // reads the private store: those pages belong to a window that may be gone.
        val cached = if (bypassCache) null
        // The window's own store first: it holds the pages this session already translated, and a shared entry is only
        // the fallback for one it has not. A normal window never reads the private store.
        else if (privatePage) privatePatches.get(cacheKey) ?: patchCache.get(cacheKey)
        else patchCache.get(cacheKey)
        // An entry with no patches is not a page that can be drawn: a Studio batch keeps the page's readings under this
        // same key and draws nothing itself, so the reader translates the page rather than serving an empty one.
        cached?.takeIf { it.patches.isNotEmpty() }?.let { hit ->
            hit.patches.forEach(onPatch)
            onStage(Stage.DONE)
            return PageResult(imageId, hit.width, hit.height, hit.regionCount, hit.patches.size, fromCache = true, timingMs = elapsed(started))
        }

        // ---- wrap + energy map ------------------------------------------------------------------
        onStage(Stage.DECODE)
        var page: PageSource? = null
        var energy: Gray? = null
        val crops = HashMap<Int, Bitmap>()
        val dump = PipelineDump.open(context)
        try {
            var width = 0; var height = 0
            gates.decode.withPermit {
                val p = PageSource.of(native)
                page = p
                width = p.width; height = p.height
                if (width < MIN_EDGE || height < MIN_EDGE) {
                    return PageResult(imageId, width, height, 0, 0, false, SkipReason.TOO_SMALL, elapsed(started))
                }
                // Free-text placement drifts toward emptier art: the page's edge energy at 1/8 scale says where that is.
                energy = p.gray8().sobelMagnitude()
            }
            val src = page!!

            // ---- detect + cluster + classify ---------------------------------------------------
            onStage(Stage.DETECT)
            // No watchdog here: detection is local CPU work that cannot hang, only run slowly under load. Nothing is cached
            // at this stage: a viewport's pixels and its region of interest change with every scroll.
            val deferred = ArrayList<IntRect>()
            // An engine that reads the crops gets boxes with unread text instead of OCR.
            val read = !cfg.readsCrops
            // TODO(seam wiring, step 2 of the plan): the reader's viewport. Its pixels are a window onto the page and a
            // seam unit's box is in the page's own rows, so the box cannot be placed here until the viewport carries
            // its page offset. The batch translates whole pages (detectStudioPage) and is where a unit is translated.
            val detected = gates.detect.withPermit {
                coroutineContext.ensureActive()
                // A viewport is a window onto a page: containers cut by its edge are partial and are dropped.
                detection.detectAll(
                    src, cfg.src, dropEdgeCut = true, roi = roi, deferred = deferred, read = read,
                    keepUnreadable = cfg.sfxMode == SfxMode.REPLACE,
                )
            }
            val regions = detected.filter { it.text.isNotBlank() && it.bbox.area >= 16 }.toMutableList()
            val detectedAt = elapsed(started)
            dump?.page(native)
            if (regions.isEmpty()) {
                return PageResult(imageId, width, height, 0, 0, false, SkipReason.NO_REGIONS, elapsed(started), deferred = deferred)
            }
            for ((i, r) in regions.withIndex()) {
                if (r.unread) crops[i] = readCrop(src, r.bbox)
                else if (r.kind == RegionKind.SFX && !r.unreadable) crops[i] = sfxCrop(src, r.bbox)
            }

            // ---- translate + render --------------------------------------------------------------
            val patches = ArrayList<Patch>()
            var renderMs = 0L
            // Each region's own boxes, once: a region's layout keeps out of every other region's, and building that
            // list per region inside the loop below made the render pass quadratic in the bubbles on the page.
            val boxesByRegion = regions.map { listOfNotNull(it.bbox, it.container) }
            val outcome = translateGroups(
                regions, crops, cfg, priorContext, started, onStage, timeoutMs = timeoutMs ?: stageTimeoutMs,
                pageId = pageHash.take(PAGE_ID_CHARS),
            ) { group, translated ->
                // ---- render + encode: the engine call is spent, so this group is finished even if cancelled --
                val renderStart = elapsed(started)
                withContext(NonCancellable) {
                    onStage(Stage.RENDER)
                    gates.render.withPermit {
                        val canvas = src
                        for (i in group) {
                            val region = regions[i]
                            val text = translated[i]
                            dump?.region(i, region, null, text)
                            if (text == null) {
                                // A sound effect nothing could read: with Replace on, the original still goes.
                                if (region.unreadable && cfg.sfxMode == SfxMode.REPLACE) {
                                    val patch = renderer.eraseOnly(canvas, region, cfg, debug = noteFor(i, dump, debug)) ?: continue
                                    dump?.patch(i, patch)
                                    patches += patch
                                    onPatch(patch)
                                }
                                continue
                            }
                            val avoid = boxesByRegion.filterIndexed { j, _ -> j != i }.flatten()
                            val patch = renderer.render(
                                canvas, region, text, cfg, energy, avoid,
                                debug = noteFor(i, dump, debug),
                                faceOverride = faces.getValue(region.kind.letteringRole()),
                            ) ?: continue
                            dump?.patch(i, patch)
                            patches += patch
                            onPatch(patch)
                        }
                    }
                }
                renderMs += elapsed(started) - renderStart
            }
            val translated = outcome.translated
            val translateStart = outcome.translateStart
            val translateMs = outcome.translateMs
            val groups = outcome.groups

            return withContext(NonCancellable) {
                // Every patch is on screen already; encoding them for the cache happens after this image is done.
                // The text each region was given rides with the patches: the patches answer what the page looks
                // like, and the readings answer what each bubble says, which is what lets a Studio batch skip this
                // page next time instead of paying for it again.
                val readings = regions.mapIndexedNotNull { idx, region ->
                    val text = translated[idx]?.takeIf { it.isNotBlank() } ?: return@mapIndexedNotNull null
                    CachedReading(region.bbox, region.text, text)
                }
                val page = CachedPage(width, height, regions.size, patches.toList(), readings)
                // A private window's page goes to its own store: the cache file is the page itself, so where it lands
                // decides whether it outlives the window. Bypassing the cache still means no file at all.
                val store = if (privatePage) privatePatches else patchCache
                // The generation this page was prepared under: a wipe that lands before the write does drops it, so a
                // private page can never come back to disk after the window closed.
                val preparedAt = store.generation()
                if (!bypassCache) {
                    lastCacheKey = cacheKey
                    // Pruned when the write lands. A reading session translates hundreds of pages; the list is what
                    // awaitCacheWrites() joins, so it only needs the writes still running, and keeping a finished Job
                    // for every page of the session grows it without limit.
                    val job = cacheWrites.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                        try { runCatching { store.put(cacheKey, page, preparedAt) } } finally {
                            writesInFlight.remove(coroutineContext[Job])
                        }
                    }
                    writesInFlight += job
                    job.start()
                }
                onStage(Stage.DONE)
                // Durations only (no text, no URLs): where a slow page spent its time.
                android.util.Log.i(
                    TAG, "timing ${cfg.engineId.name}: decode+detect+ocr=${detectedAt}ms wait=${translateStart - detectedAt}ms " +
                        "translate=${translateMs}ms render=${renderMs}ms total=${elapsed(started)}ms regions=${regions.size} groups=$groups",
                )
                val contextPairs = regions.mapIndexedNotNull { idx, region ->
                    val text = translated[idx]
                    if (!text.isNullOrBlank()) ContextPair(region.text, text) else null
                }
                val regionSources = regions.map { region -> RegionSource(region.bbox, region.text) }
                PageResult(imageId, width, height, regions.size, patches.size, false, timingMs = elapsed(started), contextPairs = contextPairs, deferred = deferred, regionSources = regionSources)
            }
        } finally {
            dump?.close()
            crops.values.forEach { it.recycle() }
        }
    }

    /** What [translateGroups] did: one translation per region (null = none) and where the time went. */
    private class GroupsOutcome(val translated: Array<String?>, val translateStart: Long, val translateMs: Long, val groups: Int, val context: List<ContextPair>)

    /**
     * The translate stage both entry points share. One engine call per image, except on the device: there a page of
     * bubbles is one long generation (or, on ML Kit, a local call), so it runs in reading-order groups of
     * [LOCAL_GROUP], each with its own watchdog and the previous group's last lines as continuity context. [onGroup]
     * runs as each group returns, which is how the reader draws the first bubbles while the rest are still being read.
     * Unread regions are swapped in [regions] for what the engine read. [cfg] is already resolved by
     * [SeriesResolver.resolve].
     */
    private suspend fun translateGroups(
        regions: MutableList<TextRegion>, crops: Map<Int, Bitmap>, cfg: TranslateConfig, priorContext: List<ContextPair>,
        started: Long, onStage: (Stage) -> Unit, timeoutMs: Long = stageTimeoutMs,
        /** The Studio chapter this page belongs to: what the cache is asked to forget when that chapter goes. */
        chapterId: Long? = null,
        /**
         * Which page these regions come from. A cloud call folds several pages' bubbles into one request, and the
         * prompt tells the model that one page's items share an id and come in reading order: without it every page
         * of a batch arrived as the same page.
         */
        pageId: String = "",
        /**
         * The seam unit this page carries, sent as the last item of the page's **last** group: the unit is the page's
         * last line, and a group before the last one would put it in the middle of the page. Null for a page with none.
         */
        seam: SeamJob? = null,
        onGroup: suspend (group: List<Int>, translated: Array<String?>) -> Unit,
    ): GroupsOutcome {
        // A bubble too short to be worth a request is not put in front of the engine at all: it keeps its null in
        // [translated], which is the same answer a bubble nothing legible came back for gets, and the renderer reads
        // that as "leave this region as the page drew it". The rule is [TextRegion.tooShortToAsk], one place for the
        // reader and for a batch.
        val groups = regionGroups(cfg.engineId, regions.size)
            .map { group -> group.filterNot { regions[it].tooShortToAsk() } }
            .filter { it.isNotEmpty() }
        val translated = arrayOfNulls<String>(regions.size)
        // Every region was too short to be worth a request, and the unit is not: it goes on its own, because a line of
        // the chapter that is never sent is a hole at the join. This is the one case where the unit is the whole call.
        if (groups.isEmpty() && seam != null) {
            val alone = TranslateJob(
                pageId, cfg, emptyList(), emptyMap(), priorContext, immediate = true, chapterId = chapterId, seam = seam,
            )
            gates.translate(cfg.engineId).withPermit {
                awaitWarm(cfg)
                watchdog(Stage.TRANSLATE, cfg.engineId, timeoutMs) { translator.translateReading(alone) }
            }
            return GroupsOutcome(translated, elapsed(started), 0L, 1, priorContext)
        }
        var context = priorContext
        var translateStart = -1L; var translateMs = 0L
        for ((groupIndex, group) in groups.withIndex()) {
            val groupCrops = group.withIndex().mapNotNull { (k, idx) -> crops[idx]?.let { k to it } }.toMap()
            val job = TranslateJob(
                pageId, cfg, group.map { regions[it] }, groupCrops, context, immediate = true, chapterId = chapterId,
                seam = if (groupIndex == groups.lastIndex) seam else null,
            )
            // The stage flips, and the clock starts, only once this image holds a permit and the warm-up is over:
            // an image still queued has spent nothing, so Stop and engine changes may still cancel it.
            var groupStart = 0L
            val out = gates.translate(cfg.engineId).withPermit {
                awaitWarm(cfg)
                groupStart = elapsed(started)
                if (translateStart < 0) translateStart = groupStart
                onStage(Stage.TRANSLATE)
                watchdog(Stage.TRANSLATE, cfg.engineId, timeoutMs) { translator.translateReading(job) }
            }
            translateMs += elapsed(started) - groupStart
            group.forEachIndexed { k, idx ->
                translated[idx] = out[k]?.text?.takeIf { it.isNotBlank() }
                // What the engine read replaces the placeholder: continuity context, the dump, and the glyph size.
                if (regions[idx].unread) regions[idx] = withReading(regions[idx], out[k]?.source, cfg.src)
            }
            onGroup(group, translated)
            context = (context + group.mapNotNull { idx -> translated[idx]?.takeIf { it.isNotBlank() }?.let { ContextPair(regions[idx].text, it) } })
                .takeLast(cfg.contextLines.coerceAtLeast(0))
        }
        return GroupsOutcome(translated, translateStart, translateMs, groups.size, context)
    }

    /**
     * A page's translations from the cache, when this exact request was made before, or null when it was not.
     *
     * The batch used to pay for every page it translated, every time: [translateRegions] never looked at the cache
     * the reader writes. A page is answered here only when every region on it has a reading in the entry, matched
     * by the region's box on the page; a partly matching entry is a miss, so no page is ever half-served.
     */
    suspend fun cachedPageTranslation(bitmap: Bitmap, regions: List<TextRegion>, cfg: TranslateConfig): List<String?>? =
        readingsAt(studioPageKey(bitmap, cfg), regions)

    /**
     * The one key a Studio page is kept under, and the one it is looked up by: the reader's own page key for this
     * page's pixels and this request, so a batch can only ever reuse a translation made for the same page, engine,
     * language pair, glossary and notes, fonts and render flags.
     */
    private suspend fun studioPageKey(bitmap: Bitmap, cfg: TranslateConfig): String =
        pageCacheKey(nativeHash(bitmap, emptyList()), series.resolve(cfg), null)

    /**
     * The translations a kept page already holds, one per region, or null when this page was not kept.
     *
     * A region too short to ask about counts as answered with null - the same "leave it as the page drew it" the run
     * itself produces - so a page with one short bubble and ten long ones is still a page the cache can answer. Without
     * that the short region could never have a reading, the entry never matched, and every run of a mixed page paid for
     * its long bubbles again.
     */
    private suspend fun readingsAt(key: String, regions: List<TextRegion>): List<String?>? {
        if (regions.isEmpty()) return null
        val page = patchCache.get(key) ?: return null
        if (page.readings.isEmpty()) return null
        val byBox = page.readings.associateBy { it.box }
        return regions.map { region ->
            if (region.tooShortToAsk()) null else byBox[region.bbox]?.translation ?: return null
        }
    }

    // ---- the Studio: whole pages, no viewport, no rendering, no patch cache ------------------------------------

    /**
     * Detects and reads a whole Studio page: nothing is dropped for touching an edge (a page is whole) and there is no
     * region of interest. An engine that reads the crops gets unread regions. A page taller than
     * [TileDetection.TALL_ASPECT] widths is detected in overlapping tiles. Regions come in reading order.
     */
    suspend fun detectStudioPage(
        bitmap: Bitmap, cfg: TranslateConfig,
        /**
         * Boxes a seam unit owns on this page, in the page's own pixels: the page gives them up and the unit carries
         * their text. Empty is every page today, and the detection is then exactly what it was.
         */
        ignore: List<IntRect> = emptyList(),
        /**
         * Where a region the seam's text was merged into is reported. The page keeps it; the caller drops the unit for
         * that boundary, so the same line is never sent with the page and with the unit.
         */
        seamBailedOut: MutableList<IntRect>? = null,
        /**
         * Where every region the reader found is reported, in reading order, before the seam's exclusion took the unit's
         * ones out: the list a boundary that is not a cut gives back to the page.
         */
        seamAll: MutableList<TextRegion>? = null,
    ): List<TextRegion> = withContext(Dispatchers.Default) {
        val src = PageSource.of(bitmap)
        if (src.width < MIN_EDGE || src.height < MIN_EDGE) return@withContext emptyList()
        val read = !cfg.readsCrops
        // The detector and recognizers only: reading a chapter should not load a translation model.
        runCatching { detector.warmUp(cfg.src, recognizers = read) }
        gates.detect.withPermit {
            coroutineContext.ensureActive()
            if (TileDetection.isTall(src.width, src.height)) {
                detection.detectTiled(src, cfg.src, read, ignore, seamBailedOut, seamAll)
            } else {
                detection.detectAll(src, cfg.src, read = read, ignore = ignore, seamBailedOut = seamBailedOut, seamAll = seamAll)
            }
        }.filter { it.text.isNotBlank() && it.bbox.area >= 16 }
    }

    /** The Studio's translation of one page's regions (what [detectStudioPage] returned, maybe edited since). */
    class StudioTranslation(
        val regions: List<TextRegion>,
        val translations: List<String?>,
        val contextPairs: List<ContextPair>,
        /** True when the page came from the translated-pages cache: it was not paid for again. */
        val fromCache: Boolean = false,
    )

    /**
     * Translates a page's regions with [cfg]'s engine: the same grouped calls, watchdog and gates as the reader, crops
     * cut from [bitmap] for unread regions and sound effects. [priorContext] is the end of the previous page; the
     * result's [StudioTranslation.contextPairs] is this page's end, for the next one. Throws [EngineException] on an
     * engine failure (never switches engines).
     */
    suspend fun translateRegions(
        bitmap: Bitmap, regions: List<TextRegion>, cfg: TranslateConfig, priorContext: List<ContextPair> = emptyList(),
        /** The chapter this page belongs to, so the sound-effect keys this page caches are recorded against it. */
        chapterId: Long? = null,
        /**
         * The line a seam unit carries off this page's bottom edge, already translated, with the text the engine read.
         * It joins this page's context pairs at the end, which is where the line sits in the chapter: the next page reads
         * it as continuity, and the glossary files it once, between this page's lines and the next page's. Null for a
         * page with no seam, which is every page today.
         */
        seamPair: ContextPair? = null,
        /**
         * The seam unit this page carries: its band's crop, read by the engine as the page's last item. Its reading comes
         * back in its own deferred and never in this page's list. Null for a page with no seam, which is every page today.
         */
        seam: SeamJob? = null,
    ): StudioTranslation = withContext(Dispatchers.Default) {
        // A page with no regions and no unit has nothing to ask: it is answered as it came. A page that carries a unit
        // still asks, because the unit is a line of the chapter that nothing else will read.
        if (regions.isEmpty() && seam == null) return@withContext StudioTranslation(emptyList(), emptyList(), priorContext)
        val src = PageSource.of(bitmap)
        val work = regions.toMutableList()
        // One key for the lookup and for the write below, so a page this run keeps is a page the next run finds.
        val cacheKey = studioPageKey(bitmap, cfg)
        // A page this exact request already translated costs nothing. The lookup is the same key the reader's own
        // cache uses, so a hit can only be a translation made for this page's pixels, this engine, this language
        // pair, this glossary and notes state, these fonts and these render flags; anything else pays as before.
        // The unit is part of the page's own request - its last item - so it is part of the page's own entry: a page the
        // cache answers has its unit answered with it, and nothing is asked for the unit a second time.
        val asked = regions + listOfNotNull(unitRegion) + carriedRegions
        readingsAt(cacheKey, asked)?.let { texts ->
            val own = texts.take(work.size)
            val pairs = work.mapIndexedNotNull { i, r -> own[i]?.let { ContextPair(r.text, it) } }
            val chain = pairs.ifEmpty { priorContext }
            // The cache answered the page, so nothing is asked of the engine: the unit's deferred is completed from the
            // same entry - or with nothing, on an entry written before the unit was kept in it, which is what leaves the
            // unit to a call of its own as it always did.
            val line = if (unitRegion != null) texts.getOrNull(work.size)?.takeIf { it.isNotBlank() } else null
            seam?.result?.complete(line?.let { Reading(it, unitRegion?.text?.takeIf { s -> s.isNotBlank() }) })
            return@withContext StudioTranslation(work, own, withSeamPair(chain, seamPair, chain.size), fromCache = true)
        }
        // Why this page is paid for again, beside the page it is about: the model the key carries. A run that moved off
        // a model mid-chapter loses every entry written under the one it left, and this line is how that is measured
        // instead of guessed.
        RunLog.add(
            "cache: miss page ${nativeHash(bitmap).take(PAGE_ID_CHARS)} profile=" +
                registry.profileKey(cfg.engineId, cfg.cacheEntryId),
        )
        val crops = HashMap<Int, Bitmap>()
        try {
            for ((i, r) in work.withIndex()) {
                if (r.unread) crops[i] = readCrop(src, r.bbox)
                else if (r.kind == RegionKind.SFX && !r.unreadable) crops[i] = sfxCrop(src, r.bbox)
            }
            val started = System.currentTimeMillis()
            // A Studio run is a batch nobody watches page by page: a slow on-device model (the CPU on a small phone) may
            // take minutes for a group, which is still progress. The reader keeps its tight cap.
            val out = translateGroups(
                work, crops, series.resolve(cfg), priorContext, started, onStage = {}, timeoutMs = studioTranslationTimeoutMs(cfg.engineId),
                onGroup = { _, _ -> }, chapterId = chapterId, pageId = nativeHash(bitmap).take(PAGE_ID_CHARS), seam = seam,
            )
            // Durations only (no text).
            android.util.Log.i(TAG, "studio ${cfg.engineId.name}: translate=${out.translateMs}ms regions=${work.size} groups=${out.groups}")
            val texts = out.translated.toList()
            // The page this run paid for is kept where the next run looks for it, under the key it was looked up by.
            // Readings only and no patches: a batch draws nothing, and the reader treats an entry it cannot draw as a
            // miss, so this can never hand the reader an empty page.
            // The page's own lines, and the unit's when this call carried one: kept together so the next run finds the
            // unit where it finds the page.
            val answered = seam?.result?.takeIf { job -> job.isCompleted }
                ?.let { job -> runCatching { job.getCompleted() }.getOrNull() } as? Reading
            val unitReading = answered?.takeIf { reading -> reading.text.isNotBlank() }
            val readings = work.mapIndexedNotNull { i, r ->
                val text = texts[i]?.takeIf { it.isNotBlank() } ?: return@mapIndexedNotNull null
                CachedReading(r.bbox, r.text, text)
            } + listOfNotNull(
                unitReading?.let { reading ->
                    unitRegion?.let { region -> CachedReading(region.bbox, reading.source.orEmpty(), reading.text) }
                },
            )
            if (readings.isNotEmpty()) {
                val preparedAt = patchCache.generation()
                val page = CachedPage(bitmap.width, bitmap.height, work.size, emptyList(), readings)
                val job = cacheWrites.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                    try { runCatching { patchCache.put(cacheKey, page, preparedAt) } } finally {
                        writesInFlight.remove(coroutineContext[Job])
                    }
                }
                writesInFlight += job
                job.start()
            }
            StudioTranslation(work, texts, withSeamPair(out.context, seamPair, out.context.size))
        } finally {
            crops.values.forEach { it.recycle() }
        }
    }

    /**
     * The text inside [rect] (page pixels) as one region: what the user boxed on a page because detection missed it.
     * The crop is read like a page and everything found joins in reading order; an engine that reads the crops gets an
     * unread region instead. [kind] is what the user drew (a bubble, a sound effect).
     */
    suspend fun readStudioRegion(bitmap: Bitmap, rect: IntRect, cfg: TranslateConfig, kind: RegionKind): TextRegion = withContext(Dispatchers.Default) {
        val r = rect.clamp(bitmap.width, bitmap.height)
        if (cfg.readsCrops || r.width < 8 || r.height < 8) {
            return@withContext TextRegion.unread(r, kind)
        }
        runCatching { detector.warmUp(cfg.src, recognizers = true) }
        val crop = Bitmap.createBitmap(bitmap, r.left, r.top, r.width, r.height)
        val found = try {
            gates.detect.withPermit { detection.detectAll(PageSource.of(crop), cfg.src) }
        } finally {
            if (crop !== bitmap) crop.recycle()
        }
        val lines = found.flatMap { it.lines }.map { it.copy(bbox = it.bbox.offset(r.left, r.top)) }
        val text = found.joinToString(if (cfg.src.isCjk) "" else " ") { it.text }.trim()
        TextRegion(
            bbox = r, kind = kind, text = text, lines = lines, container = r,
            vertical = found.any { it.vertical },
            bgColor = found.firstOrNull()?.bgColor ?: 0xFFFFFFFF.toInt(),
            fgColor = found.firstOrNull()?.fgColor ?: 0xFF000000.toInt(),
        )
    }

    // Not called by the app: the Studio runs detectStudioPage and translateRegions itself. Kept as the one-call form.
    /** A whole page read and translated in one go: [detectStudioPage] then [translateRegions]. */
    suspend fun analyze(bitmap: Bitmap, cfg: TranslateConfig, priorContext: List<ContextPair> = emptyList()): StudioTranslation =
        translateRegions(bitmap, detectStudioPage(bitmap, cfg), cfg, priorContext)

    /** 10%-padded crop of an SFX region, shrunk to ~160 px for the montage. */
    private fun sfxCrop(src: PageSource, bbox: IntRect): Bitmap {
        val pad = (maxOf(bbox.width, bbox.height) * 0.1f).toInt().coerceAtLeast(2)
        val r = bbox.inflate(pad).clamp(src.width, src.height)
        val raster = src.crop(r)
        val crop = Bitmap.createBitmap(raster.argb, raster.width.coerceAtLeast(1), raster.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val longest = maxOf(crop.width, crop.height)
        if (longest <= 160) return crop
        val s = 160f / longest
        val scaled = Bitmap.createScaledBitmap(crop, (crop.width * s).toInt().coerceAtLeast(1), (crop.height * s).toInt().coerceAtLeast(1), true)
        if (scaled !== crop) crop.recycle()
        return scaled
    }

    /** 6%-padded full-resolution crop of a region the engine reads itself (the engine layer scales it for sending). */
    private fun readCrop(src: PageSource, bbox: IntRect): Bitmap {
        val pad = (maxOf(bbox.width, bbox.height) * 0.06f).toInt().coerceAtLeast(2)
        val r = bbox.inflate(pad).clamp(src.width, src.height)
        val raster = src.crop(r)
        return Bitmap.createBitmap(raster.argb, raster.width.coerceAtLeast(1), raster.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    }

    private fun elapsed(started: Long) = System.currentTimeMillis() - started

    /**
     * Per-stage hard cap. Wrapping the whole image instead would count time spent waiting for a
     * permit or for the single-session on-device runtime, and one slow call would then fail every image
     * queued behind it. A timeout surfaces as a typed failure for this image only; the stage's work is
     * cancelled, which the engines honour.
     *
     * A wait on the per-minute budget is not counted against the cap: it is the app holding its own request back, and a
     * spent minute must pause the page, not fail it.
     */
    private suspend fun <T> watchdog(stage: Stage, engineId: EngineId, timeoutMs: Long = STAGE_TIMEOUT_MS, block: suspend () -> T): T =
        coroutineScope {
            // This stage's own waits: a wait inside it is given back to the cap, a wait in another coroutine is not.
            val ledger = com.smnexstudio.panelglass.core.engine.WaitLedger()
            val work = async {
                kotlinx.coroutines.withContext(com.smnexstudio.panelglass.core.engine.WaitScope(ledger)) { block() }
            }
            val expired = java.util.concurrent.atomic.AtomicBoolean(false)
            val guard = launch {
                var left = timeoutMs
                while (isActive) {
                    delay(WATCHDOG_TICK_MS)
                    // A wait on the per-minute budget is the app holding its own request back, not an engine that has
                    // stalled: that time is not charged, so a spent minute pauses the page instead of failing it.
                    if (ledger.isWaiting || budgetWaiting() || providerWaiting()) continue
                    left -= WATCHDOG_TICK_MS
                    if (left <= 0) { expired.set(true); work.cancel(); return@launch }
                }
            }
            try {
                work.await()
            } catch (e: CancellationException) {
                if (!expired.get()) throw e
                android.util.Log.w(TAG, "Watchdog: ${stage.name.lowercase()} exceeded ${timeoutMs} ms")
                throw EngineException(EngineFailure.Unavailable(engineId, "Watchdog: ${stage.name.lowercase()} ${timeoutMs / 1000}s"), e)
            } finally {
                guard.cancel()
            }
        }

    companion object {
        /**
         * An unread region once the engine has read it: the text it read, and a glyph size from area per character, as
         * manga-ocr gives for a whole-bubble reading (a Latin letter is about half as wide as it is tall).
         */
        internal fun withReading(region: TextRegion, source: String?, lang: Lang): TextRegion {
            val text = source?.trim().orEmpty()
            val read = ReadState.READ
            if (text.isEmpty()) return region.copy(text = "", state = read, lines = region.lines.map { it.copy(text = "", state = read) })
            val chars = text.count { !it.isWhitespace() }.coerceAtLeast(1)
            val b = region.bbox
            val perChar = if (lang.isCjk) 1f else 0.6f
            val glyph = kotlin.math.sqrt(b.width.toFloat() * b.height / (chars * perChar)).coerceIn(8f, maxOf(8f, minOf(b.width, b.height).toFloat()))
            return region.copy(text = text, state = read, lines = region.lines.map { it.copy(text = text, fontSizePx = glyph, state = read) })
        }

        /**
         * Bump whenever rendering changes so stale patches are not served from the disk cache.
         *
         * It covers the translation as well as the drawing, because a cached page carries both. 17 is the short-bubble
         * rule: a page kept by 16 may hold a translation for a bubble of one or two characters that the app no longer
         * asks about, and serving it would put text on a bubble the rule leaves as drawn.
         * 18 is the seam verdict: whether a boundary with more than one crossing carries a unit is decided from the two
         * pages' own balloons now, so a page kept by 17 may have been drawn without a unit this rule builds - and the
         * key holds the page's bytes, not the verdict, so nothing else would tell the two apart.
         * [PatchCache.sweepOldVersions] deletes what this bump leaves behind at the next start.
         */
        const val PIPELINE_VERSION = 18
        const val MIN_EDGE = 96
        /** Bubbles per on-device call on a viewport: small enough that the first patches come early. */
        const val LOCAL_GROUP = 4
        /**
         * How one image's regions are sent: on the device in groups of [LOCAL_GROUP], each rendered the moment it comes
         * back, so the first bubbles are on screen while the rest are still being read. A paid engine gets one call for
         * the whole image, because there each call is billed: a page of N bubbles would cost ceil(N/[LOCAL_GROUP])
         * calls for the same page.
         */
        internal fun regionGroups(engineId: EngineId, count: Int): List<List<Int>> =
            if (!engineId.needsKey && count > LOCAL_GROUP) (0 until count).chunked(LOCAL_GROUP)
            else listOf((0 until count).toList())

        /** Characters of a page's hash used as its id in a batched call: enough to tell two pages apart, cheap to send. */
        private const val PAGE_ID_CHARS = 16
        private const val TAG = "TranslationPipeline"
        const val STAGE_TIMEOUT_MS = 50_000L
        /** How often the watchdog checks its cap and whether a budget wait is in progress. */
        private const val WATCHDOG_TICK_MS = 100L
        /** The unchanged cap for Studio groups handled by engines other than the local LLMs. */
        const val STUDIO_TIMEOUT_MS = 240_000L
        private const val STUDIO_LOCAL_TIMEOUT_MS = 420_000L

        /** Applies after acquiring the translate permit and warming up, separately to each Studio group. */
        internal fun studioTranslationTimeoutMs(engineId: EngineId): Long =
            if (engineId.isLocalLlm) STUDIO_LOCAL_TIMEOUT_MS else STUDIO_TIMEOUT_MS


        /** Rows of a page the hash reads in full; the rows between them are stepped over. */
        private const val HASH_ROWS = 128

        /**
         * Bitmaps given directly have no byte stream; hash dimensions plus a sample of whole rows. Whole rows read in one
         * call each are both denser and cheaper than a per-pixel walk, and the old grid (every 64th pixel both ways)
         * stepped over a page's art often enough for two pages of one size to hash alike, which served one page's
         * patches on the other.
         */
        fun nativeHash(bmp: Bitmap, ignore: List<IntRect> = emptyList()): String {
            val md = MessageDigest.getInstance("SHA-256")
            md.update(bmp.width.toString().toByteArray()); md.update(bmp.height.toString().toByteArray())
            val step = maxOf(1, bmp.height / HASH_ROWS)
            val row = IntArray(bmp.width)
            var y = 0
            while (y < bmp.height) {
                bmp.getPixels(row, 0, bmp.width, 0, y, bmp.width, 1)
                md.update(rowBytes(row, y, ignore))
                y += step
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }

        /**
         * One sampled row as the bytes the hash reads, with everything inside [ignore] written as [IGNORED_PIXEL].
         *
         * The ignored parts are the app's own drawing over the page. Leaving them in made one viewport hash differently
         * on every capture - the patches and the status disc differ each time - so the patch cache, which is keyed by
         * this hash, could never serve a viewport it had already translated. What the page itself draws is still hashed
         * in full, so two different pages still hash apart.
         */
        internal fun rowBytes(row: IntArray, y: Int, ignore: List<IntRect>): ByteArray {
            val covered = if (ignore.isEmpty()) emptyList() else ignore.filter { y >= it.top && y < it.bottom }
            val bytes = ByteArray(row.size * 4)
            for (k in row.indices) {
                val p = if (covered.any { k >= it.left && k < it.right }) IGNORED_PIXEL else row[k]
                bytes[k * 4] = (p shr 16).toByte(); bytes[k * 4 + 1] = (p shr 8).toByte()
                bytes[k * 4 + 2] = p.toByte(); bytes[k * 4 + 3] = (p ushr 24).toByte()
            }
            return bytes
        }

        /** What an ignored pixel reads as in the hash: a constant, so nothing drawn there can change it. */
        private const val IGNORED_PIXEL = 0
    }
}
