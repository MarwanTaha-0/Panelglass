package com.smnexstudio.panelglass.core.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.TextLine
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.LongBuffer
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Two-tier page detection: a comic text-and-bubble detector finds the containers, a crop
 * recogniser reads each one, and a full-page ML Kit pass catches what the detector missed.
 *
 * The detector is `ogkalu/comic-text-and-bubble-detector` (RT-DETR-v2, INT8 ONNX, Apache-2.0, 11 MB,
 * bundled): input `images` 1×3×640×640 in 0..1 RGB, `orig_target_sizes` [w, h]; outputs `labels`
 * (0 bubble, 1 text_bubble, 2 text_free), `boxes` xyxy in original pixels, `scores`. No anchors, no NMS —
 * near-duplicates are collapsed by IoU. If the model cannot be loaded the page falls back to ML Kit alone.
 *
 * Recognition targets are the text boxes; a balloon with no text box inside is read whole. Japanese
 * crops go to manga-ocr when it is installed, ML Kit otherwise.
 */
@Singleton
class ComicTextDetector @Inject constructor(
    @ApplicationContext private val context: Context,
    private val mlKit: MlKitTextDetector,
    private val mlKitCrops: MlKitCropRecognizer,
    private val mangaOcr: MangaOcrRecognizer,
    private val missed: MissedTextDetector,
) : TextDetector {

    private val mutex = Mutex()
    private var env: OrtEnvironment? = null
    private var session: OrtSession? = null
    /** When the last load was tried: a failure is retried on a later page ([RetryGate]), never on every one. */
    private var lastLoadAttempt = 0L

    private fun ensureSession() {
        if (session != null) return
        val now = System.currentTimeMillis()
        if (!RetryGate.shouldAttempt(now, lastLoadAttempt)) return
        lastLoadAttempt = now
        runCatching {
            val e = OrtEnvironment.getEnvironment().also { env = it }
            val model = extractedModel() ?: return
            session = e.createSession(model.absolutePath, OrtCpu.options(xnnpack = false))
        }.onFailure { android.util.Log.w(TAG, "Detector unavailable: ${it::class.simpleName}") }
    }

    /** ORT opens models by path, so the asset is copied once into app storage and pinned by size. */
    private fun extractedModel(): File? {
        val dir = File(context.filesDir, "models")
        val target = File(dir, MODEL_ASSET)
        // A detector an earlier release copied under another name is never opened again: 11 MB that no screen can
        // reach, beside the one in use. Removed here, where the directory is about to be written anyway.
        dir.listFiles { f -> f.isFile && f.name.startsWith(DETECTOR_PREFIX) && f.name.endsWith(DETECTOR_SUFFIX) && f.name != MODEL_ASSET }
            ?.forEach { it.delete() }
        if (target.isFile && target.length() == MODEL_BYTES) return target
        return runCatching {
            target.parentFile?.mkdirs()
            context.assets.open(MODEL_ASSET).use { input -> FileOutputStream(target).use { input.copyTo(it) } }
            target.takeIf { it.length() == MODEL_BYTES }
        }.getOrNull()
    }

    override suspend fun warmUp(lang: Lang) = warmUp(lang, recognizers = true)

    override suspend fun warmUp(lang: Lang, recognizers: Boolean) {
        withContext(Dispatchers.Default) {
            // Debug: `files/debug-ortbench` present -> time the ONNX models per session-option variant (OrtBench).
            if (File(context.filesDir, "debug-ortbench").exists()) {
                val m = File(File(context.filesDir, "models"), "manga-ocr")
                runCatching { extractedModel()?.let { OrtBench.run(it, File(m, "encoder_model.onnx").takeIf { f -> f.isFile }, File(m, "decoder_model.onnx").takeIf { f -> f.isFile }) } }
            }
            mutex.withLock { ensureSession() }
            missed.warmUp()
            if (!recognizers) return@withContext
            mlKit.warmUp(lang)
            if (lang == Lang.JA) mangaOcr.warmUp()
        }
    }

    override suspend fun detect(bitmap: Bitmap, lang: Lang): List<TextLine> = detectPage(bitmap, lang).lines

    override suspend fun detectPage(bitmap: Bitmap, lang: Lang): PageDetection = detectPage(bitmap, lang) { false }

    override suspend fun detectPage(bitmap: Bitmap, lang: Lang, skipRead: (TextBox) -> Boolean): PageDetection =
        detectPage(bitmap, lang, skipRead, read = true)

    override suspend fun detectPage(bitmap: Bitmap, lang: Lang, skipRead: (TextBox) -> Boolean, read: Boolean): PageDetection = withContext(Dispatchers.Default) {
        // Second pass: text the comic detector missed (sound effects above all) joins as free-text boxes, so it is read,
        // handed to an engine that reads crops, or — unreadable — erased when sound effects are replaced. The two
        // models are independent (own sessions and locks, the bitmap only read), so they run side by side.
        val detectStart = System.currentTimeMillis()
        val second = async { missed.detect(bitmap) to System.currentTimeMillis() - detectStart }
        val primary = mutex.withLock {
            ensureSession()
            val s = session; val e = env
            if (s == null || e == null) emptyList()
            else runCatching { infer(bitmap, s, e) }.getOrElse { android.util.Log.w(TAG, "Detector failed: ${it::class.simpleName}"); emptyList() }
        }
        val primaryMs = System.currentTimeMillis() - detectStart
        val (missedBoxes, missedMs) = second.await()
        // Both passes, wall clock: with the two overlapping it is near the slower one, not their sum.
        val detectMs = System.currentTimeMillis() - detectStart
        val extra = MissedTextDetector.outside(missedBoxes, primary, bitmap.width, bitmap.height)
        val boxes = primary + extra
        if (boxes.isEmpty()) return@withContext PageDetection(mlKit.detect(bitmap, lang))

        if (!read) {
            // The engine reads the crops: one placeholder line per target, and no full-page backstop (text the detector
            // missed stays untranslated; the engine only sees what it is sent).
            val targets = recognitionTargets(boxes).filterNot(skipRead)
            val lines = targets.map { t ->
                TextLine.unread(t.bbox, vertical = lang.isCjk && lang != Lang.KO && t.bbox.height > t.bbox.width)
            }
            android.util.Log.i(TAG, "boxes=${boxes.size} (+${extra.size} missed in ${missedMs}ms; detect ${detectMs}ms, first pass ${primaryMs}ms) targets=${targets.size} unread (engine reads the crops)")
            return@withContext PageDetection(lines, boxes)
        }

        val lines = ArrayList<TextLine>()
        val recognizer: CropRecognizer = if (lang == Lang.JA && mangaOcr.isAvailable) mangaOcr else mlKitCrops
        // The full-page pass does not depend on the crops: it runs while they are read (manga-ocr is on ORT, so the
        // two genuinely overlap; with ML Kit crops it merely queues on the same recognizer).
        val backstop = async { mlKit.detect(bitmap, lang) }
        val ocrStart = System.currentTimeMillis()
        // Targets are chosen from every box first (a balloon whose text box is skipped must not become a "lone"
        // balloon and be read whole), then the ones the caller will discard are left unread.
        val targets = recognitionTargets(boxes).filterNot(skipRead)
        val rejected = ArrayList<TextBox>()
        var attempted = 0
        var failed = 0
        for (target in targets) {
            val box = target.bbox
            val pad = (maxOf(box.width, box.height) * CROP_PAD).toInt().coerceAtLeast(2)
            val r = box.inflate(pad).clamp(bitmap.width, bitmap.height)
            if (r.width < 4 || r.height < 4) continue
            val crop = Bitmap.createBitmap(bitmap, r.left, r.top, r.width, r.height)
            try {
                attempted++
                val read = readCrop(recognizer, crop, lang)
                if (read == null) {
                    failed++
                    continue
                }
                // manga-ocr writes Japanese for any crop. A free-text box it is unsure of is speed lines, art or small
                // print read as words (かかし, ン!! as sound effects): the box goes, so nothing is translated or erased
                // there. Balloon text is always kept (every real balloon measured ≥ 0.87).
                if (recognizer === mangaOcr && unsureFreeText(target, read)) {
                    rejected += target
                    continue
                }
                for (l in read) {
                    // Back to page space, trimmed to the unpadded box: a line that spans the whole crop (manga-ocr
                    // reads the crop as one unit) must not carry the padding into the erase rectangle.
                    val inPage = l.bbox.offset(r.left, r.top).clamp(bitmap.width, bitmap.height)
                    lines += l.copy(bbox = inPage.intersect(box)?.takeIf { !it.isEmpty } ?: inPage)
                }
            } finally { crop.recycle() }
        }

        // A page whose crops could not be read at all is not a translated page. It used to come back with no bubbles,
        // be stamped done and be exported with its source lettering still on it, with no problem row and nothing said.
        // One failed crop is still just one crop: the rest of the page is translated and only that balloon is left.
        if (attempted > 0 && failed == attempted) {
            throw IllegalStateException("every crop on this page could not be read")
        }
        val fromCrops = lines.size
        val ocrMs = System.currentTimeMillis() - ocrStart
        val kept = if (rejected.isEmpty()) boxes else boxes - rejected.toSet()
        // Recall backstop: anything ML Kit sees on the full page outside every container. In a rejected box only what ML
        // Kit is sure of counts: it reads nothing in art, but small print (credits, a watermark) it reads garbled, and
        // says so (0.41–0.49 on a chapter's title page).
        for (line in backstop.await()) {
            val cx = line.bbox.centerX.toInt(); val cy = line.bbox.centerY.toInt()
            val inRejected = rejected.any { it.bbox.contains(cx, cy) || it.bbox.overlapFraction(line.bbox) >= BACKSTOP_OVERLAP }
            if (inRejected && line.confidence < MIN_FREE_CONFIDENCE) continue
            val covered = kept.any { it.bbox.contains(cx, cy) || it.bbox.overlapFraction(line.bbox) >= BACKSTOP_OVERLAP }
            if (!covered) lines += line
        }
        android.util.Log.i(
            TAG, "boxes=${boxes.size} (bubble=${boxes.count { it.kind == BoxKind.BUBBLE }} text=${boxes.count { it.kind == BoxKind.TEXT_BUBBLE }} " +
                "free=${boxes.count { it.kind == BoxKind.TEXT_FREE }}, +${extra.size} missed in ${missedMs}ms; detect ${detectMs}ms, first pass ${primaryMs}ms) read=${targets.size} lines=$fromCrops via ${if (recognizer === mangaOcr) "manga-ocr" else "mlkit"} " +
                "in ${ocrMs}ms +${lines.size - fromCrops} backstop, ${rejected.size} unsure free-text read dropped",
        )
        PageDetection(lines, kept)
    }

    /**
     * One crop's lines. A recogniser that throws - a model whose files are gone, a vocab that is not the one this build
     * expects, a recogniser the platform refused - used to take the whole page with it: every bubble on it stayed as
     * drawn and the page came back as one failure. It now costs that crop its manga-ocr reading and falls back to ML Kit.
     */
    private suspend fun readCrop(recognizer: CropRecognizer, crop: Bitmap, lang: Lang): List<TextLine>? = try {
        recognizer.recognize(crop, lang)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        android.util.Log.w(TAG, "crop read failed (${e::class.simpleName}); reading it with ML Kit")
        // Null rather than an empty list: "this crop could not be read" and "this crop holds no text" are different
        // answers, and the page needs to be able to tell them apart to know whether it read anything at all.
        if (recognizer === mlKitCrops) null else runCatching { mlKitCrops.recognize(crop, lang) }.getOrNull()
    }

    /** Text boxes, plus any balloon that has no text box of its own. */
    private fun recognitionTargets(boxes: List<TextBox>): List<TextBox> {
        val text = boxes.filter { it.kind != BoxKind.BUBBLE }
        val loneBubbles = boxes.filter { b ->
            b.kind == BoxKind.BUBBLE && text.none { t -> b.bbox.contains(t.bbox.centerX.toInt(), t.bbox.centerY.toInt()) }
        }
        return text + loneBubbles
    }

    private fun infer(bitmap: Bitmap, session: OrtSession, env: OrtEnvironment): List<TextBox> {
        val w = bitmap.width; val h = bitmap.height
        if (w <= 0 || h <= 0) return emptyList()
        // The model takes a plain 640×640 squash; orig_target_sizes maps its boxes back to source pixels.
        val squashed = Bitmap.createBitmap(INPUT, INPUT, Bitmap.Config.ARGB_8888).also { out ->
            Canvas(out).drawBitmap(bitmap, null, Rect(0, 0, INPUT, INPUT), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        val pixels = IntArray(INPUT * INPUT)
        squashed.getPixels(pixels, 0, INPUT, 0, 0, INPUT, INPUT)
        squashed.recycle()
        val plane = INPUT * INPUT
        val input = ByteBuffer.allocateDirect(3 * plane * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        for (i in 0 until plane) {
            val c = pixels[i]
            input.put(i, ((c shr 16) and 0xFF) / 255f)
            input.put(plane + i, ((c shr 8) and 0xFF) / 255f)
            input.put(2 * plane + i, (c and 0xFF) / 255f)
        }
        val sizes = LongBuffer.wrap(longArrayOf(w.toLong(), h.toLong()))
        val images = OnnxTensor.createTensor(env, input, longArrayOf(1, 3, INPUT.toLong(), INPUT.toLong()))
        val target = OnnxTensor.createTensor(env, sizes, longArrayOf(1, 2))
        val out = ArrayList<TextBox>()
        try {
            session.run(mapOf(IMAGES to images, SIZES to target)).use { result ->
                @Suppress("UNCHECKED_CAST")
                val labels = (result.get(LABELS).get().value as Array<LongArray>)[0]
                @Suppress("UNCHECKED_CAST")
                val boxes = (result.get(BOXES).get().value as Array<Array<FloatArray>>)[0]
                @Suppress("UNCHECKED_CAST")
                val scores = (result.get(SCORES).get().value as Array<FloatArray>)[0]
                val n = minOf(labels.size, boxes.size, scores.size)
                for (i in 0 until n) {
                    val score = scores[i]
                    if (!score.isFinite() || score < CONFIDENCE) continue
                    val kind = when (labels[i]) { 0L -> BoxKind.BUBBLE; 1L -> BoxKind.TEXT_BUBBLE; 2L -> BoxKind.TEXT_FREE; else -> continue }
                    val b = boxes[i]
                    val rect = IntRect(b[0].toInt(), b[1].toInt(), b[2].toInt(), b[3].toInt()).clamp(w, h)
                    if (rect.width < MIN_SIDE || rect.height < MIN_SIDE) continue
                    out += TextBox(rect, kind, score)
                }
            }
        } finally { images.close(); target.close() }
        return collapseDuplicates(out)
    }

    /** Same-kind boxes that almost coincide are one detection; the higher score is kept. */
    private fun collapseDuplicates(boxes: List<TextBox>): List<TextBox> {
        val kept = ArrayList<TextBox>()
        for (b in boxes.sortedByDescending { it.confidence }) {
            if (kept.none { k -> k.kind == b.kind && iou(k.bbox, b.bbox) >= DUPLICATE_IOU }) kept += b
        }
        return kept
    }

    private fun iou(a: IntRect, b: IntRect): Float {
        val inter = a.intersect(b)?.area ?: 0
        val union = a.area + b.area - inter
        return if (union <= 0) 0f else inter.toFloat() / union
    }

    override fun close() {
        runCatching { session?.close() }; session = null; lastLoadAttempt = 0L
        mlKit.close(); mangaOcr.close(); missed.close()
    }

    companion object {
        private const val TAG = "ComicTextDetector"
        const val MODEL_ASSET = "detector-v4-s_int8.onnx"
        const val MODEL_BYTES = 11_120_765L
        /** Every release's copy of the detector in `files/models` is named this way; only [MODEL_ASSET] is opened. */
        private const val DETECTOR_PREFIX = "detector-"
        private const val DETECTOR_SUFFIX = ".onnx"
        private const val INPUT = 640
        private const val IMAGES = "images"
        private const val SIZES = "orig_target_sizes"
        private const val LABELS = "labels"
        private const val BOXES = "boxes"
        private const val SCORES = "scores"
        private const val CONFIDENCE = 0.30f
        private const val DUPLICATE_IOU = 0.90f
        private const val MIN_SIDE = 4
        private const val CROP_PAD = 0.06f
        private const val BACKSTOP_OVERLAP = 0.35f

        /**
         * manga-ocr's confidence (geometric mean of its token probabilities) below which a free-text box's reading is
         * taken for speed lines, art or small print. On a chapter's debug dumps (2026-10-17) every real balloon and free
         * line scored 0.87–1.00, and the false readings 0.62–0.73.
         */
        const val MIN_FREE_CONFIDENCE = 0.80f

        /** A free-text box whose every line manga-ocr read with less than [MIN_FREE_CONFIDENCE]: not text. */
        internal fun unsureFreeText(box: TextBox, read: List<TextLine>): Boolean =
            box.kind == BoxKind.TEXT_FREE && read.isNotEmpty() && read.all { it.confidence < MIN_FREE_CONFIDENCE }
    }
}
