package com.smnexstudio.panelglass.core.ocr

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A throwaway measurement, not a test of the app: every image in `assets/probe` is read at a ladder of scales, and what
 * the recogniser made of it is logged with the confidence of the line's last symbol, of its weakest symbol and of the
 * line itself. Nothing is asserted.
 *
 * The question it answers: when the last symbol of a line is read with low confidence, is a second reading at another
 * scale more often right - and how often would a line ask for one. Reading every scale for every image is deliberate: the
 * rule can then be tried at any threshold and against any pair of scales without another run.
 */
@RunWith(AndroidJUnit4::class)
class SymbolProbeTest {
    private val tag = "SymbolProbe"
    private val scales = listOf(1f, 1.5f, 2f, 2.5f, 3f, 4f)
    private val maxSide = 6000

    @Test fun dumpConfidences() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val assets = instrumentation.context.assets
        val names = assets.list("probe").orEmpty().sorted()
        Log.i(tag, "images=${names.size}")

        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        for (name in names) {
            val bitmap = assets.open("probe/$name").use { BitmapFactory.decodeStream(it) }
            for (scale in scales) {
                val w = (bitmap.width * scale).toInt()
                val h = (bitmap.height * scale).toInt()
                if (w > maxSide || h > maxSide) {
                    Log.i(tag, "IMG $name scale=$scale skipped")
                    continue
                }
                val scaled = if (scale == 1f) bitmap else Bitmap.createScaledBitmap(bitmap, w, h, true)
                val result = recognizer.process(InputImage.fromBitmap(scaled, 0)).await()
                val lines = result.textBlocks.flatMap { it.lines }
                val lastSymbol = lines.lastOrNull()?.elements?.lastOrNull()?.symbols?.lastOrNull()
                val weakest = lines.flatMap { it.elements }.flatMap { it.symbols }.minOfOrNull { it.confidence } ?: -1f
                Log.i(
                    tag,
                    "IMG $name scale=$scale conf=${lastSymbol?.confidence ?: -1f} sym=[${lastSymbol?.text.orEmpty()}] " +
                        "minSym=$weakest lineConf=${lines.lastOrNull()?.confidence ?: -1f} " +
                        "text=[${lines.joinToString(" | ") { it.text }}]",
                )
                if (scaled !== bitmap) scaled.recycle()
            }
            bitmap.recycle()
        }
        recognizer.close()
    }
}
