package com.smnexstudio.panelglass.core.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import com.smnexstudio.panelglass.core.data.repo.SfxCacheRepository
import com.smnexstudio.panelglass.core.model.ContextPair
import com.smnexstudio.panelglass.core.model.EngineException
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.RegionItem
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.Settings
import com.smnexstudio.panelglass.core.model.SfxCacheEntry
import com.smnexstudio.panelglass.core.model.SfxMode
import com.smnexstudio.panelglass.core.model.TextNorm
import com.smnexstudio.panelglass.core.model.TextRegion
import com.smnexstudio.panelglass.core.model.TranslateConfig
import com.smnexstudio.panelglass.core.model.TranslateRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.ceil
import kotlin.math.sqrt

/**
 * One image's worth of regions to translate. [crops] are padded crops by region index: for SFX regions (read by a
 * vision engine from a montage) and for every [TextRegion.unread] region (the engine reads the lettering itself).
 */
class TranslateJob(
    val imageId: String,
    val cfg: TranslateConfig,
    val regions: List<TextRegion>,
    val crops: Map<Int, Bitmap> = emptyMap(),
    val priorContext: List<ContextPair> = emptyList(),
    /**
     * Send without waiting [BatchingTranslator.WINDOW_MS] for other images to share the call: someone is watching this
     * one (the reader's viewport, a Studio page), and nothing else is coming to join it.
     */
    val immediate: Boolean = false,
    /**
     * The Studio chapter this page belongs to, when there is one: the keys this call writes to the sound-effect cache are
     * recorded against it, so deleting the chapter can take them. The reader has no chapter and leaves it null.
     */
    val chapterId: Long? = null,
    /**
     * A seam unit's own line, sent as the page's last item in the same call: the crop of the band that crosses the join,
     * read by the engine like an unread region. It is optional ([TranslateRequest.optionalItems]): a reply that misses it
     * or answers it twice is still the page's reply, and its own reading lands in [SeamJob.result] rather than in the
     * page's list. Null for every page that carries no seam, which is every page today.
     */
    val seam: SeamJob? = null,
)

/**
 * The seam item a page rides with: its own id (the unit's key, not the page's), the crop of the band it carries, and the
 * deferred the reading lands in.
 *
 * [result] completes with the unit's translation, or with null when the engine did not answer it: a seam whose line did
 * not come back is a seam with no layer, never a page failure. It completes when the page's call returns, so a caller
 * reads it after [BatchingTranslator.translateReading] and never waits for a call of its own.
 */
class SeamJob(
    /** The unit's own id, so the engine sees an item that is not the page and the reply cannot be confused with one. */
    val imageId: String,
    /** The band's crop: the element crossing the join, tight to it, never the whole page. */
    val crop: Bitmap,
    val kind: RegionKind = RegionKind.ENCLOSED,
    /**
     * The unit as an item of the page's own request: its box, and the text the app read off its crop.
     *
     * The pipeline keys a page's cache entry by its items' boxes, and the unit rides that request as its last item. Kept
     * here so the entry can hold the unit's line beside the page's: a page the cache answers then answers its unit too,
     * instead of the unit coming back as a call of its own.
     */
    val region: TextRegion? = null,
) {
    val result = kotlinx.coroutines.CompletableDeferred<Reading?>()

    companion object {
        /**
         * The reply came back and carried no line for the unit: the engine's finished answer, and the unit is dropped
         * with it. It is not the same thing as a call that failed, which answers null and leaves the page unfinished.
         */
        val EMPTY = Reading("", null)
    }
}

/** A region's translation, and what the engine read when the region was [TextRegion.unread]. */
class Reading(val text: String, val source: String?)

/**
 * The translate stage. Resolves SFX through dictionary → cache → engine, de-duplicates by
 * normalised text, and folds several images' regions into one engine call (cap [MAX_ITEMS])
 * because cloud latency is round-trip-dominated; the on-device model gets one image per call
 * because there the cost is tokens in a small cache, not round trips. Rate limits back
 * off automatically; every other failure surfaces typed — the engine the user picked is never
 * swapped for another behind their back. A caller cancelled while waiting withdraws its items, and
 * a batch nobody waits for any more is cancelled instead of running on and holding the engine.
 */
@Singleton
class BatchingTranslator @Inject constructor(
    private val registry: EngineRegistry,
    private val sfxDictionary: SfxDictionary,
    private val sfxCache: SfxCacheRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Told before each wait on a transient failure, with the failure and the length of the wait, so a screen that has a
     * bar to keep honest can say what is happening instead of spinning. Null when nothing is watching (a batch, a test).
     */
    @Volatile var onWait: ((EngineFailure, Long) -> Unit)? = null

    private class Pending(
        val item: RegionItem, val crop: Bitmap?, val src: Lang, val tgt: Lang, val glossary: Map<String, String>, val context: List<ContextPair>,
        /** The engine reads [crop] itself; [item] has no text. */
        val read: Boolean = false,
        /**
         * Whether this item's crop belongs in the sound-effect montage: only an effect the on-device OCR could not
         * read is worth 258 tokens of picture, and only when sound-effect translation is on at all.
         */
        val montage: Boolean = false,
        /** The user's notes for this series ([TranslateConfig.notes]); items with other notes never share a call. */
        val notes: String = "",
        /** How many lines of [context] a prompt carries ([TranslateConfig.contextLines]); 0 is none. */
        val contextLines: Int = Settings.CONTEXT_LINES_DEFAULT,
        /**
         * The Custom AI entry the caller is working with ([TranslateConfig.customEntryId]); null leaves it to the ring.
         * Items with different entries never share a call: a batch is one entry's pages, not two.
         */
        val customEntryId: String? = null,
        /**
         * The waits ledger of the work this item belongs to, taken from the caller's coroutine. The call itself runs in
         * the translator's own scope, so without carrying it here the waits of a page would be counted nowhere.
         */
        val ledger: WaitLedger? = null,
        /** Rides with the page without being part of it: a reply that misses it, or answers it twice, is still a reply. */
        val optional: Boolean = false,
    ) {
        val result = CompletableDeferred<Reading>()
        /** Set when the caller stopped waiting; the batch it was flushed into is cancelled once every member is. */
        @Volatile var withdrawn = false
        @Volatile var batch: Batch? = null
    }

    private class Batch(val members: List<Pending>) {
        @Volatile var job: Job? = null
        fun abandoned() = members.all { it.withdrawn }
    }

    private class Lane(val engineId: EngineId) {
        val items = ArrayList<Pending>()
        var flushJob: Job? = null
    }

    /**
     * Lanes are keyed by the full notes and the glossary, not a hash of them: two series must never share a call. The
     * glossary is per series, so a call carries one series' terms; without it two series with the same (usually empty)
     * notes shared a lane and each got the other's terms, merged by [runBatch].
     */
    private data class LaneKey(
        val engineId: EngineId,
        /** The Custom AI entry the lane's items belong to; two entries' pages never share a call. */
        val customEntryId: String?,
        val src: Lang,
        val tgt: Lang,
        val notes: String,
        val glossary: String,
    )

    private val lanes = HashMap<LaneKey, Lane>()
    private val lock = Mutex()

    // Only the tests call this wrapper; the app uses translateReading, which also carries what the engine read.
    /** Returns one translated string per region; null means "leave this region alone". */
    suspend fun translate(job: TranslateJob): List<String?> = translateReading(job).map { it?.text }

    /** As [translate], with what the engine read for [TextRegion.unread] regions. */
    suspend fun translateReading(job: TranslateJob): List<Reading?> {
        val cfg = job.cfg
        // The caller's ledger, if it has one: the batch runs in this translator's scope, so a wait inside it must be
        // carried across to be counted against the caller's stage rather than nowhere.
        val ledger = kotlin.coroutines.coroutineContext.waitLedger
        val out = arrayOfNulls<Reading>(job.regions.size)
        val pending = ArrayList<Pair<Int, Pending>>()

        // Tier 1 + 2 for SFX, and duplicate collapsing across the image.
        val sfxKeys = job.regions.mapIndexedNotNull { i, r -> if (r.kind == RegionKind.SFX) i to TextNorm.sfxKey(r.text) else null }
        val cached = sfxCache.lookup(sfxKeys.map { SfxCacheEntry.keyOf(it.second, cfg.src, cfg.tgt) }.toSet())
        val local = HashMap<String, Pending>()
        for ((i, region) in job.regions.withIndex()) {
            // Nothing could read an unreadable region: it is erased, never sent.
            if (region.text.isBlank() || region.unreadable) continue
            if (region.unread) {
                // Nothing to look up or de-duplicate: every unread region has the same placeholder text.
                val crop = job.crops[i] ?: continue
                pending += i to Pending(
                    RegionItem(0, job.imageId, region.kind, ""), crop, cfg.src, cfg.tgt, cfg.glossary, job.priorContext,
                    read = true, notes = cfg.notes, contextLines = cfg.contextLines, customEntryId = cfg.customEntryId,
                )
                continue
            }
            if (region.kind == RegionKind.SFX) {
                // The user's own sound-effect setting comes first: off means the effect is not translated at all, so
                // no crop is cut and no montage is built, whatever the OCR made of it.
                if (cfg.sfxMode == SfxMode.SKIP) continue
                val norm = TextNorm.sfxKey(region.text)
                val hit = sfxDictionary.lookup(region.text, cfg.src, cfg.tgt) ?: cached[SfxCacheEntry.keyOf(norm, cfg.src, cfg.tgt)]
                if (hit != null) { out[i] = Reading(hit, null); continue }
            }
            val dedupeKey = region.kind.name + "|" + (if (region.kind == RegionKind.SFX) TextNorm.sfxKey(region.text) else region.text.trim())
            // An effect the OCR read as letters is already in the request as text: a picture of the same lettering is
            // 258 tokens to read it a second time. Only one nothing legible came out of is worth a montage cell.
            val montage = region.kind == RegionKind.SFX && !region.unread && region.text.none { it.isLetter() }
            val p = local.getOrPut(dedupeKey) {
                Pending(
                    RegionItem(0, job.imageId, region.kind, region.text.trim()), job.crops[i], cfg.src, cfg.tgt, cfg.glossary,
                    job.priorContext, montage = montage, notes = cfg.notes, ledger = ledger, contextLines = cfg.contextLines,
                    customEntryId = cfg.customEntryId,
                )
            }
            pending += i to p
        }
        // The seam item goes in last, after every one of the page's own items: the page is what the call is for, and the
        // unit is one small item riding with it. Its reading never enters [out]: it is the unit's, not a region's.
        // A seam's band is lettering the engine has to read from a picture. An engine that does not read crops cannot
        // read it, so the seam has no layer rather than a call carrying an item with no text in it.
        val seamJob = job.seam?.takeIf { cfg.readsCrops }
        if (job.seam != null && seamJob == null) job.seam.result.complete(null)
        val seamPending = seamJob?.let { seam ->
            Pending(
                RegionItem(0, seam.imageId, seam.kind, ""), seam.crop, cfg.src, cfg.tgt, cfg.glossary, job.priorContext,
                read = true, notes = cfg.notes, contextLines = cfg.contextLines, customEntryId = cfg.customEntryId,
                optional = true,
            )
        }
        if (pending.isEmpty() && seamPending == null) return out.toList()

        val mine = pending.map { it.second }.distinct() + listOfNotNull(seamPending)
        enqueue(cfg.engineId, mine, job.immediate)
        // The seam's own reading is delivered where it belongs and never held against the page: the page's call may land
        // before the unit's if the budget split them, and the page must not wait for an item it does not depend on.
        if (seamJob != null && seamPending != null) {
            scope.launch {
                // A reply that came back and carried no line is a finished answer, not a failed call: the two used to
                // arrive here as the same null, and a unit the engine simply had nothing for was reported as a page
                // failure with the line still drawn nowhere.
                val answer = runCatching { seamPending.result.await() }
                seamJob.result.complete(
                    answer.fold(
                        onSuccess = { reading -> if (reading.text.isBlank()) SeamJob.EMPTY else reading },
                        onFailure = { null },
                    ),
                )
            }
        }
        try {
            // A blank answer is no translation, not the source: lettered, the original went back onto the page in the
            // target's font, and it was fed back as the next group's continuity context. Left null, the region stays
            // as drawn. (A region the engine read and found nothing legible in is blank for the same reason.)
            for ((i, p) in pending) out[i] = p.result.await().takeIf { it.text.isNotBlank() }
        } catch (e: CancellationException) {
            withdraw(cfg.engineId, mine)
            throw e
        }

        // Tier 3 results feed the SFX cache so the next chapter costs nothing.
        val store = HashMap<String, String>()
        for ((i, _) in pending) {
            val r = out[i] ?: continue
            if (job.regions[i].kind != RegionKind.SFX || r.text.isBlank()) continue
            val read = if (job.regions[i].unread) r.source?.takeIf { it.isNotBlank() } ?: continue else job.regions[i].text
            store[SfxCacheEntry.keyOf(TextNorm.sfxKey(read), cfg.src, cfg.tgt)] = r.text
        }
        sfxCache.store(store)
        // The key is known here and nowhere else: it is the text the engine read, which may be edited afterwards and may
        // never have been saved anywhere. A chapter that is deleted later asks for its record, not for its text.
        job.chapterId?.let { sfxCache.record(it, store.keys) }
        return out.toList()
    }

    /** One lane per engine, language pair and notes: a call carries one set of notes. */
    private fun laneKey(engineId: EngineId, first: Pending) =
        LaneKey(engineId, first.customEntryId, first.src, first.tgt, first.notes, glossaryKey(first.glossary))

    private suspend fun enqueue(engineId: EngineId, items: List<Pending>, immediate: Boolean) {
        val laneKey = laneKey(engineId, items.first())
        lock.withLock {
            val lane = lanes.getOrPut(laneKey) { Lane(engineId) }
            lane.items += items
            val images = lane.items.map { it.item.imageId }.toSet().size
            // A call carries at most MAX_ITEMS: everything that must go now goes in as many calls as it takes. Before,
            // one call went and the rest waited for a timer that had just been cancelled (a page of over 60 regions
            // hung until the watchdog).
            if (immediate || images >= imagesPerCall(engineId)) {
                while (lane.items.isNotEmpty()) flushLocked(laneKey, lane)
            } else {
                while (lane.items.size >= MAX_ITEMS) flushLocked(laneKey, lane)
                if (lane.items.isNotEmpty() && lane.flushJob == null) {
                    lane.flushJob = scope.launch {
                        delay(WINDOW_MS)
                        lock.withLock { lanes[laneKey]?.let { while (it.items.isNotEmpty()) flushLocked(laneKey, it) } }
                    }
                }
            }
        }
    }

    private fun flushLocked(laneKey: LaneKey, lane: Lane) {
        // A call carries at most MAX_ITEMS text items and at most MAX_IMAGES pictures: a crop is what the provider
        // bills per request, and every item of a page a vision engine reads carries one, so a page of 60 bubbles used
        // to go as a single call of 60 images.
        // A seam item queued behind its page joins this call when the take would otherwise stop just short of it, so
        // the unit rides with the page instead of costing a call of its own.
        val seamAt = lane.items.indexOfFirst { it.optional }.takeIf { it >= 0 }
        val take = CallBudget.take(lane.items.size, seamAt = seamAt, isImage = { lane.items[it].read })
        val members = ArrayList(lane.items.subList(0, take))
        lane.items.subList(0, take).clear()
        lane.flushJob?.cancel(); lane.flushJob = null
        if (lane.items.isEmpty()) lanes.remove(laneKey)
        val batch = Batch(members)
        members.forEach { it.batch = batch }
        // The batch runs in this translator's scope, with the page's wait ledger in its context, so a wait the engine
        // makes on that page's behalf is counted against that page's stage and nowhere else.
        val page = members.firstOrNull()?.ledger
        batch.job = scope.launch(page?.let { WaitScope(it) } ?: kotlin.coroutines.EmptyCoroutineContext) {
            runBatch(lane.engineId, members)
        }
    }

    /** The caller went away: unsent items leave the lane, and a running batch with no waiter left is cancelled. */
    private suspend fun withdraw(engineId: EngineId, items: List<Pending>) {
        val laneKey = laneKey(engineId, items.first())
        lock.withLock {
            lanes[laneKey]?.let { lane ->
                lane.items.removeAll(items.toSet())
                if (lane.items.isEmpty()) { lane.flushJob?.cancel(); lanes.remove(laneKey) }
            }
        }
        for (p in items) {
            p.withdrawn = true
            p.batch?.let { b -> if (b.abandoned()) b.job?.cancel() }
        }
    }

    /** One image per call for the on-device model: its cost is tokens in a 1280-token cache, not round trips. */
    private fun imagesPerCall(engineId: EngineId) = if (engineId.isLocalLlm) 1 else IMAGES_PER_CALL

    private suspend fun runBatch(engineId: EngineId, batch: List<Pending>) {
        val items = batch.mapIndexed { idx, p -> p.item.copy(i = idx) }
        val src = batch.first().src; val tgt = batch.first().tgt
        val glossary = HashMap<String, String>().apply { batch.forEach { putAll(it.glossary) } }
        val contextLines = batch.first().contextLines
        val context = batch.flatMap { it.context }.distinct().takeLast(contextLines.coerceAtLeast(0))
        val engine = when (val r = registry.resolve(engineId)) {
            is EngineResolution.Ready -> r.engine
            is EngineResolution.Failed -> { batch.forEach { it.result.completeExceptionally(EngineException(r.failure)) }; return }
        }
        var montage: ByteArray? = null; var montageIdx: List<Int> = emptyList()
        var readImages: Map<Int, ByteArray> = emptyMap()
        if (engine.acceptsImages) {
            readImages = batch.withIndex().filter { it.value.read }.associate { it.index to CropJpeg.encode(it.value.crop!!) }
            val crops = batch.withIndex().filter { it.value.montage && !it.value.read && it.value.crop != null }
            if (crops.isNotEmpty()) {
                montage = SfxMontage.build(crops.map { it.value.crop!! })
                montageIdx = crops.map { it.index }
            }
        }
        // An item that rides with the page is optional in the reply: it is the seam's, and a model that fumbles it must
        // not cost the page a second call.
        val optional = batch.indices.filter { batch[it].optional }.toSet()
        val req = TranslateRequest(
            items, src, tgt, glossary, context, montage, montageIdx, readImages, batch.first().notes,
            contextLines = contextLines, customEntryId = batch.first().customEntryId, optionalItems = optional,
        )

        var attempt = 0
        while (true) {
            try {
                // The per-minute budget is taken per request, down in the HTTP layer where every engine request passes,
                // so a batch's probes and per-line calls are counted too and nothing here has to remember it.
                val result = engine.translate(req).associateBy { it.i }
                batch.forEachIndexed { idx, p ->
                    val got = result[idx]
                    // Exactly what the engine wrote: an empty answer stays empty and the caller drops it.
                    p.result.complete(Reading(got?.text.orEmpty(), got?.source))
                }
                return
            } catch (e: CancellationException) {
                batch.forEach { it.result.cancel(e) }
                throw e
            } catch (e: EngineException) {
                val failure = e.failure
                val wait = EngineRetry.delayFor(failure, ++attempt)
                if (wait != null) {
                    onWait?.invoke(failure, wait)
                    // Counted, so a stage watchdog over this batch does not charge the provider's own wait against its cap.
                    ProviderWait.during(wait)
                    continue
                }
                batch.forEach { it.result.completeExceptionally(e) }
                return
            } catch (e: Exception) {
                batch.forEach { it.result.completeExceptionally(EngineException(EngineFailure.Unavailable(engineId), e)) }
                return
            }
        }
    }

    companion object {
        /** The glossary part of a lane key: one entry per line, sorted, so two spellings of the same terms agree. */
        internal fun glossaryKey(glossary: Map<String, String>): String =
            if (glossary.isEmpty()) "" else glossary.entries.sortedBy { it.key }.joinToString("\u0000") { it.key + "\u0001" + it.value }

        /** Text items one call may carry; pictures are capped separately by [CallBudget.MAX_IMAGES]. */
        const val MAX_ITEMS = CallBudget.MAX_ITEMS
        /** Pages one call may cover. */
        const val IMAGES_PER_CALL = 3
        const val WINDOW_MS = 80L
    }
}

/** One region crop as a JPEG for an engine to read: legible lettering at the fewest image tokens. */
object CropJpeg {
    /** Longest side. A viewport bubble is 200-500 px; Gemini bills an image up to 384 px square as one tile. */
    private const val MAX_SIDE = 512

    fun encode(crop: Bitmap): ByteArray {
        val longest = maxOf(crop.width, crop.height)
        val scaled = if (longest <= MAX_SIDE) crop else {
            val s = MAX_SIDE.toFloat() / longest
            Bitmap.createScaledBitmap(crop, (crop.width * s).toInt().coerceAtLeast(1), (crop.height * s).toInt().coerceAtLeast(1), true)
        }
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
        if (scaled !== crop) scaled.recycle()
        return out.toByteArray()
    }
}

/** Lays SFX crops into a numbered grid so a vision model can read them in the same call as the dialogue. */
object SfxMontage {
    private const val CELL = 160
    private const val PAD = 6

    fun build(crops: List<Bitmap>): ByteArray {
        val cols = ceil(sqrt(crops.size.toDouble())).toInt().coerceAtLeast(1)
        val rows = ceil(crops.size / cols.toFloat()).toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(cols * CELL, rows * CELL, Bitmap.Config.RGB_565)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)
        val border = Paint().apply { color = Color.LTGRAY; style = Paint.Style.STROKE; strokeWidth = 2f }
        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.RED; textSize = 18f; isFakeBoldText = true }
        val img = Paint(Paint.FILTER_BITMAP_FLAG)
        for ((k, crop) in crops.withIndex()) {
            val cx = (k % cols) * CELL; val cy = (k / cols) * CELL
            val inner = CELL - 2 * PAD - 18
            val scale = minOf(inner.toFloat() / crop.width, inner.toFloat() / crop.height, 1f)
            val w = (crop.width * scale).toInt().coerceAtLeast(1); val h = (crop.height * scale).toInt().coerceAtLeast(1)
            val left = cx + (CELL - w) / 2; val top = cy + 18 + (inner - h) / 2
            canvas.drawBitmap(crop, null, Rect(left, top, left + w, top + h), img)
            canvas.drawRect(cx + 1f, cy + 1f, cx + CELL - 1f, cy + CELL - 1f, border)
            canvas.drawText((k + 1).toString(), cx + 4f, cy + 16f, label)
        }
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 82, out)
        bmp.recycle()
        return out.toByteArray()
    }
}
