package com.smnexstudio.panelglass.feature.studio.translate

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.smnexstudio.panelglass.core.engine.EngineRegistry
import com.smnexstudio.panelglass.core.engine.EngineResolver
import com.smnexstudio.panelglass.core.model.BrushStroke
import com.smnexstudio.panelglass.core.model.Bubble
import com.smnexstudio.panelglass.core.model.ContextPair
import com.smnexstudio.panelglass.core.model.PageStrokes
import com.smnexstudio.panelglass.core.model.Pt
import com.smnexstudio.panelglass.core.render.CleanTiming
import com.smnexstudio.panelglass.core.render.PageCleaner
import com.smnexstudio.panelglass.core.engine.local.LocalEngines
import com.smnexstudio.panelglass.core.ocr.LamaInpainter
import com.smnexstudio.panelglass.core.ocr.MangaOcrRecognizer
import kotlinx.serialization.json.Json
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TextRegion
import com.smnexstudio.panelglass.core.model.TranslateConfig
import com.smnexstudio.panelglass.core.pipeline.TranslationPipeline
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

/** The two pipeline stages the Studio runs on a page. A seam, so [StudioTranslator] is tested with scripted stages. */
interface StudioStages {
    /** Detects and reads a page (regions in reading order, page pixels). */
    suspend fun detect(bitmap: Bitmap, cfg: TranslateConfig): List<TextRegion>

    /**
     * Translates a page's regions; throws [com.smnexstudio.panelglass.core.model.EngineException] on an engine failure.
     *
     * [chapterId] is the chapter the page belongs to: the sound-effect translations this call caches are recorded
     * against it, so deleting the chapter can take them. Null records nothing.
     */
    suspend fun translate(
        bitmap: Bitmap, regions: List<TextRegion>, cfg: TranslateConfig, prior: List<ContextPair>,
        chapterId: Long? = null,
    ): TranslationPipeline.StudioTranslation

    /**
     * Detects a page that carries a seam unit, giving up the boxes the unit owns.
     *
     * Its own name rather than two more parameters on [detect]: a stand-in in a test implements the plain call and
     * inherits this, so adding the seam does not touch every fake in the suite. [seamBailedOut] is where a region the
     * detector merged the seam's text into is reported: the page keeps it and the caller drops the unit.
     */
    suspend fun detectWithSeam(
        bitmap: Bitmap, cfg: TranslateConfig, ignore: List<IntRect>, seamBailedOut: MutableList<IntRect>?,
        /** Where the boxes the page gave up are reported: the regions the unit carries, which the page no longer lists. */
        seamOwned: MutableList<TextRegion>? = null,
    ): List<TextRegion> = detect(bitmap, cfg)

    /**
     * Translates a page that carries a seam unit, sent as the page's last item in its last group.
     *
     * As [detectWithSeam], the separate name keeps every stand-in working: one that does not know about seams translates
     * the page's regions exactly as before.
     */
    suspend fun translateWithSeam(
        bitmap: Bitmap, regions: List<TextRegion>, cfg: TranslateConfig, prior: List<ContextPair>,
        chapterId: Long?, seam: com.smnexstudio.panelglass.core.engine.SeamJob?,
    ): TranslationPipeline.StudioTranslation = translate(bitmap, regions, cfg, prior, chapterId)

    /**
     * The seam pass's text source, or null when this stage has no detector to offer.
     *
     * Null by default so a stand-in in a test keeps working: a stage that answers null simply has no seams, which is the
     * app as it behaves today.
     */
    fun seamTextSource(lang: com.smnexstudio.panelglass.core.model.Lang): com.smnexstudio.panelglass.core.ocr.seam.SeamTextSource? = null

    /** Reads the text inside [rect] (bitmap pixels) as one region of [kind]. */
    suspend fun read(bitmap: Bitmap, rect: IntRect, cfg: TranslateConfig, kind: RegionKind): TextRegion

    /** The clean layer of [bitmap]: the bubbles' text removed, then the strokes applied (all in bitmap pixels). */
    fun clean(bitmap: Bitmap, bubbles: List<Bubble>, strokes: List<BrushStroke>): Bitmap

    /**
     * The same, with [timing] filled as the work happens so the run can write one line for the whole page.
     *
     * A stage that does not time its own work - a stand-in in a test - inherits this and leaves [timing] at zero, which
     * is honest: nothing was measured. The real stage overrides it.
     */
    fun clean(bitmap: Bitmap, bubbles: List<Bubble>, strokes: List<BrushStroke>, timing: CleanTiming): Bitmap =
        clean(bitmap, bubbles, strokes)

    /** A run's cleaning is over: whatever cleaning loaded can go. */
    fun cleaningDone() {}
}

@Singleton
class PipelineStages @Inject constructor(
    private val pipeline: TranslationPipeline,
    private val cleaner: PageCleaner,
    private val lama: LamaInpainter,
    private val locals: LocalEngines,
    private val mangaOcr: MangaOcrRecognizer,
) : StudioStages {
    /**
     * One heavy model at a time (docs/STUDIO_PLAN.md › Memory): before LaMa runs, an idle on-device translation model
     * and manga-ocr are released.
     */
    override fun clean(bitmap: Bitmap, bubbles: List<Bubble>, strokes: List<BrushStroke>, timing: CleanTiming): Bitmap {
        if (lama.available) {
            locals.releaseIfIdle()
            mangaOcr.releaseIfIdle()
        }
        return cleaner.clean(bitmap, bubbles, strokes, timing)
    }

    override fun clean(bitmap: Bitmap, bubbles: List<Bubble>, strokes: List<BrushStroke>): Bitmap =
        clean(bitmap, bubbles, strokes, CleanTiming())

    override fun cleaningDone() = lama.releaseIfIdle()
    override suspend fun read(bitmap: Bitmap, rect: IntRect, cfg: TranslateConfig, kind: RegionKind) =
        pipeline.readStudioRegion(bitmap, rect, cfg, kind)
    // TODO(seam wiring, step 3 of the plan): the boxes a seam unit owns on this page. They come from the chapter's
    // scan, which binds a unit to its host page; detectStudioPage already takes them and ignores nothing today.
    override fun seamTextSource(lang: com.smnexstudio.panelglass.core.model.Lang) = pipeline.seamTextSource(lang)

    override suspend fun detect(bitmap: Bitmap, cfg: TranslateConfig) = pipeline.detectStudioPage(bitmap, cfg)
    override suspend fun detectWithSeam(
        bitmap: Bitmap, cfg: TranslateConfig, ignore: List<IntRect>, seamBailedOut: MutableList<IntRect>?,
        seamOwned: MutableList<TextRegion>?,
    ) = pipeline.detectStudioPage(bitmap, cfg, ignore, seamBailedOut, seamOwned)
    override suspend fun translateWithSeam(
        bitmap: Bitmap, regions: List<TextRegion>, cfg: TranslateConfig, prior: List<ContextPair>,
        chapterId: Long?, seam: com.smnexstudio.panelglass.core.engine.SeamJob?,
    ) = pipeline.translateRegions(bitmap, regions, cfg, prior, chapterId = chapterId, seam = seam)
    override suspend fun translate(
        bitmap: Bitmap, regions: List<TextRegion>, cfg: TranslateConfig, prior: List<ContextPair>, chapterId: Long?,
    ) = pipeline.translateRegions(bitmap, regions, cfg, prior, chapterId = chapterId)
}

/** A page decoded for analysis, and how much it was shrunk to fit the pixel budget ([scale] ≤ 1). */
class LoadedPage(val bitmap: Bitmap, val scale: Float)

/** Decodes a page file. A seam for the same reason as [StudioStages]. */
interface PageLoader {
    /** [budgetPixels] is how much a page may decode to before it is halved: the chapter's, not a constant. */
    fun load(file: File, budgetPixels: Int = BitmapPageLoader.MAX_PIXELS.toInt()): LoadedPage?

    /**
     * The same page as [load], in a bitmap the caller may draw on.
     *
     * The default is [load] followed by a copy, which is two bitmaps alive at once: for a page near the budget that is
     * ~200 MB of pixels, and it is the export of a 40 MP page on a phone with little memory that cannot hold both. A
     * loader that can decode into a mutable bitmap overrides this and holds one; the copy stays the fallback for a
     * loader (and a bitmap) that cannot.
     */
    fun loadMutable(file: File, budgetPixels: Int = BitmapPageLoader.MAX_PIXELS.toInt()): LoadedPage? {
        val loaded = load(file, budgetPixels) ?: return null
        if (loaded.bitmap.isMutable) return loaded
        val copy = loaded.bitmap.copy(Bitmap.Config.ARGB_8888, true) ?: return loaded
        loaded.bitmap.recycle()
        return LoadedPage(copy, loaded.scale)
    }
}

/**
 * Decodes a page in full unless it is bigger than the budget it is given: then by powers of two until it fits, and the regions
 * found are scaled back to page pixels (a strip is read in tiles, so its text stays large enough).
 */
@Singleton
class BitmapPageLoader @Inject constructor() : PageLoader {
    override fun load(file: File, budgetPixels: Int): LoadedPage? = decode(file, budgetPixels, mutable = false)

    /** One decode, into a bitmap the export can draw on: no second copy of a page that is already near the budget. */
    override fun loadMutable(file: File, budgetPixels: Int): LoadedPage? = decode(file, budgetPixels, mutable = true)

    private fun decode(file: File, budgetPixels: Int, mutable: Boolean): LoadedPage? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth.toLong() / sample * (bounds.outHeight.toLong() / sample) > budgetPixels) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = mutable
        }
        val bmp = BitmapFactory.decodeFile(file.path, opts) ?: return null
        return LoadedPage(bmp, bmp.width.toFloat() / bounds.outWidth)
    }

    companion object {
        /** ~96 MB as ARGB: a 1000 × 24000 strip decodes whole; anything larger is halved until it fits. */
        /** The ceiling a page is ever decoded at, whatever a stored budget says. */
        const val MAX_PIXELS = 24_000_000L
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class StudioTranslateModule {
    @Binds abstract fun stages(impl: PipelineStages): StudioStages
    @Binds abstract fun loader(impl: BitmapPageLoader): PageLoader
    @Binds abstract fun resolver(impl: EngineRegistry): EngineResolver
    @Binds abstract fun gate(impl: StudioRunGate): RunGate
    @Binds abstract fun device(impl: AndroidDeviceProbe): DeviceProbe
    @Binds abstract fun host(impl: StudioRunStarter): RunHost
}

/** A page's brush strokes on disk (`strokes.json` beside the page). A missing or unreadable file is no strokes. */
object StrokeStore {
    private val json = Json { ignoreUnknownKeys = true }

    fun read(file: File): List<BrushStroke> =
        runCatching { if (file.isFile) json.decodeFromString(PageStrokes.serializer(), file.readText()).strokes else emptyList() }
            .getOrDefault(emptyList())

    /**
     * Writes [strokes], or clears the file when there are none. False when it could not be written (a full disk): the
     * caller keeps what it has on screen instead of the app going down with an uncaught IOException in a coroutine.
     */
    fun write(file: File, strokes: List<BrushStroke>): Boolean = runCatching {
        if (strokes.isEmpty()) {
            !file.exists() || file.delete()
        } else {
            // One temp name per write: two strokes added in a row are each saved on their own coroutine, and a name they
            // shared let the second writer fill the file the first was about to rename away.
            val tmp = File(file.path + "." + UUID.randomUUID() + ".part")
            try {
                tmp.writeText(json.encodeToString(PageStrokes.serializer(), PageStrokes(strokes)))
                // The rename replaces the file that is already there, so the good strokes file is never deleted first:
                // the last save wins with a whole document, and a save that cannot land leaves the previous one in place.
                if (!tmp.renameTo(file)) {
                    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
            } finally {
                tmp.delete()
            }
            true
        }
    }.getOrDefault(false)

    /** Strokes in another pixel space ([f] × page pixels). */
    fun scaled(strokes: List<BrushStroke>, f: Float): List<BrushStroke> =
        if (f == 1f) strokes else strokes.map { s -> s.copy(radius = s.radius * f, points = s.points.map { Pt(it.x * f, it.y * f) }) }
}

/** Regions between the decoded bitmap's pixels and the page's. The glyph mask does not scale and is dropped. */
internal object RegionScale {
    fun rect(x: IntRect, f: Float): IntRect =
        if (f == 1f) x else IntRect((x.left * f).roundToInt(), (x.top * f).roundToInt(), (x.right * f).roundToInt(), (x.bottom * f).roundToInt())

    fun scale(r: TextRegion, f: Float): TextRegion {
        if (f == 1f) return r
        fun rect(x: IntRect) = rect(x, f)
        return r.copy(
            bbox = rect(r.bbox),
            mask = null,
            container = r.container?.let(::rect),
            lines = r.lines.map { l -> l.copy(bbox = rect(l.bbox), fontSizePx = l.fontSizePx?.times(f)) },
        )
    }
}
