package com.smnexstudio.panelglass.core.model

import kotlinx.serialization.Serializable

@Serializable
data class ContextPair(val source: String, val translation: String)

@Serializable
data class TranslateConfig(
    val src: Lang,
    val tgt: Lang,
    val engineId: EngineId,
    /**
     * A request built without a [Settings] leaves sound effects as drawn ([SfxMode.SKIP]); a request built from Settings
     * carries that object's own default, which is Replace. Both statements are true of their own default, and the
     * difference is documented here rather than removed, because changing either one changes what the app draws.
     */
    val sfxMode: SfxMode = SfxMode.SKIP,
    /** A bare request overlays free text; a request built from [Settings] erases and redraws it. */
    val freeTextMode: FreeTextMode = FreeTextMode.OVERLAY,
    /** The lettering font, a Studio font id; null is the target language's default ([Settings.readerFontId]). */
    val fontId: String? = null,
    /** 0..100; 100 means lossless WEBP patches. */
    val patchQuality: Int = 100,
    /** How many pixels a page may decode to before it is halved; the chapter's run reads it once, at its start. */
    val pagePixelBudget: Int = 18_000_000,
    val seriesKey: String = "",
    val glossary: Map<String, String> = emptyMap(),
    val contextMode: ContextMode = ContextMode.BATCHED,
    /** How many lines before the page a prompt carries; [Settings.CONTEXT_LINES], 0 for none. */
    val contextLines: Int = Settings.CONTEXT_LINES_DEFAULT,
    /** The user's notes for the AI engines: Settings' notes until the pipeline adds the series' ([TranslationNotes]). */
    val notes: String = "",
    /**
     * Whether this request sends pictures instead of text to an engine that can read them.
     *
     * Off by default, and off means what every engine already did: the on-device OCR reads the lettering and the engine
     * is sent the lines. On, and only for an engine that reads crops ([EngineId.readsCrops]), the OCR is skipped and the
     * engine is sent a crop per bubble - Settings › Engine › the images switch, which is Gemini's alone.
     */
    val imageInput: Boolean = false,
    /**
     * The Custom AI entry this work must go through, when the caller has one in mind.
     *
     * A Studio batch picks its own entry, and its pages belong to that entry rather than to whatever the reader last
     * chose. Null leaves the choice to the ring, which reads the one selection the app keeps for reading.
     */
    val customEntryId: String? = null,
    /**
     * The entry the page's cache key is built from, when it is not the one answering now.
     *
     * A chapter's ladder moves off a model by itself when that model stops answering, and the pages after the move are
     * answered by another entry. Keyed by the one answering, every entry written before the move is lost to the pages
     * after it - a fallback would burn the chapter's cache. A run pins this to the entry it started on, which is the one
     * he chose; a change he makes himself starts a new run on the new entry and does draw the pages again.
     */
    val cacheEntryId: String? = null,
) {
    /** Whether this request's lettering is read by the engine from crops, rather than by the on-device OCR. */
    val readsCrops: Boolean get() = imageInput && engineId.readsCrops
}

/** Where the pipeline gets its pixels: a platform bitmap (the reader's viewport snapshot) the pipeline module unwraps. */
sealed class ImageSource {
    class Native(val handle: Any) : ImageSource()
}

/**
 * A rendered region as a percentage-positioned WEBP overlay. Never a whole image.
 *
 * A freshly rendered patch also carries its [image] (a platform bitmap the reader shows as it is) and is encoded only
 * when [webp] is first read (the patch cache, the debug dump), off the path to the screen: encoding lossless WEBP and
 * decoding it straight back cost every patch twice before it could be shown. One read from the cache has bytes only.
 */
class Patch private constructor(
    val xPct: Float,
    val yPct: Float,
    val wPct: Float,
    val hPct: Float,
    /** The rendered pixels, never recycled (the reader may still draw them); null for a patch read from the cache. */
    val image: Any?,
    encoded: Lazy<ByteArray>,
) {
    /** From WEBP bytes (the patch cache). */
    constructor(xPct: Float, yPct: Float, wPct: Float, hPct: Float, webp: ByteArray) :
        this(xPct, yPct, wPct, hPct, null, lazyOf(webp))

    /** From rendered pixels; [encode] runs once, when [webp] is first read. */
    constructor(xPct: Float, yPct: Float, wPct: Float, hPct: Float, image: Any, encode: () -> ByteArray) :
        this(xPct, yPct, wPct, hPct, image, lazy(encode))

    val webp: ByteArray by encoded
}

data class PageResult(
    val imageId: String,
    val width: Int,
    val height: Int,
    val regionCount: Int,
    val patchCount: Int,
    val fromCache: Boolean,
    val skippedReason: SkipReason? = null,
    val timingMs: Long = 0,
    val contextPairs: List<ContextPair> = emptyList(),
    /** Text blocks left untranslated because the bitmap's edge cut them (viewport snapshots); in bitmap pixels. */
    val deferred: List<IntRect> = emptyList(),
    /** Every region the page translation read, with its box on the bitmap: what a check of the page can aim at. */
    val regionSources: List<RegionSource> = emptyList(),
)

/** A region the page translation read: where it sits on the bitmap, and the source text the engine got from it. */
data class RegionSource(val box: IntRect, val source: String)

enum class SkipReason { NO_REGIONS, TOO_SMALL }

@Serializable
data class RegionItem(val i: Int, val imageId: String, val kind: RegionKind, val text: String)

/** [source] is what the engine read, for items it was asked to read from an image ([TranslateRequest.readImages]). */
@Serializable
data class TranslatedItem(val i: Int, val text: String, val source: String? = null)

class TranslateRequest(
    val items: List<RegionItem>,
    val src: Lang,
    val tgt: Lang,
    val glossary: Map<String, String> = emptyMap(),
    val priorContext: List<ContextPair> = emptyList(),
    /** Indexed grid of SFX crops (JPEG bytes) for vision-capable engines; unused until the OCR step returns. */
    val sfxMontage: ByteArray? = null,
    /** Item indices (`i`) that appear in the montage, in cell order. */
    val sfxMontageIndices: List<Int> = emptyList(),
    /**
     * Items the engine reads itself, by `i`: JPEG crop of the region. Their `text` is empty; the reply carries the text
     * read ([TranslatedItem.source]) and its translation. Only for engines with [EngineId.readsCrops].
     */
    val readImages: Map<Int, ByteArray> = emptyMap(),
    /**
     * The user's own instructions (characters' pronouns, series notes, Settings' notes; [TranslationNotes]). Unlike
     * page text they are followed. Machine translation (ML Kit) has no prompt and ignores them.
     */
    val notes: String = "",
    /**
     * True when the text being translated is not known to be in [src]: a series description is often written in
     * English while the pages are Korean, so telling a model it is reading Korean is telling it something false.
     *
     * A prompt built for such a request asks for the target language and names no source. Routes that need an explicit
     * pair cannot honour it and must resolve their own source; they are never handed this as a hint.
     */
    val sourceAgnostic: Boolean = false,
    /** How many of [priorContext] a prompt shows; 0 sends no context block at all ([Settings.CONTEXT_LINES]). */
    val contextLines: Int = Settings.CONTEXT_LINES_DEFAULT,
    /**
     * The Custom AI entry this request must go through; null leaves it to the ring, which reads the selection the app
     * keeps for reading (see [TranslateConfig.customEntryId]).
     */
    val customEntryId: String? = null,
    /**
     * Items that ride with a page without being part of it: the seam unit's own line, which is one small item on a page
     * whose bubbles are what the call is for. A reply that misses one, or answers it twice, is still the page's reply
     * and is never sent again for it. Empty for every request that has no such item.
     */
    val optionalItems: Set<Int> = emptySet(),
) {
    /** Subset request for retries/fallbacks. The montage is dropped: its cell numbering would no longer match. */
    fun withItems(subset: List<RegionItem>): TranslateRequest {
        val ids = subset.map { it.i }.toSet()
        return TranslateRequest(
            subset, src, tgt, glossary, priorContext, null, emptyList(), readImages.filterKeys { it in ids }, notes,
            contextLines = contextLines,
            // A subset is the same page's work: the entry it belongs to travels with it, or a retry inside a batch goes
            // back to the selection the app keeps for reading.
            customEntryId = customEntryId,
            // Only the optional items the subset still carries: a retry asks for the page's missing bubbles, and an
            // optional one that is not in the subset cannot come back.
            optionalItems = optionalItems intersect ids,
        )
    }
}

/**
 * The part of the patch-cache key that says how a page is drawn, so a setting that changes the picture is not served
 * from the entry drawn under the old one. The sound-effect mode, the free-text mode and the patch quality all change
 * what a patch holds, and none of them was in the key: changing one and reopening a page showed the old rendering
 * until `TranslationPipeline.PIPELINE_VERSION` happened to be bumped.
 */
object RenderKey {
    fun of(cfg: TranslateConfig): String =
        cfg.sfxMode.name + "/" + cfg.freeTextMode.name + "/" + cfg.patchQuality
}
