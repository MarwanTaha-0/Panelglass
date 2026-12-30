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
 * A throwaway measurement, not a test of the app: what ML Kit's bundled Latin recogniser returns for the balloon in
 * `balloon.png`, down to the symbol. It asserts nothing and logs every line, element and symbol with its box and its
 * confidence, at the scale the app itself would use and at 1x and 3x beside it.
 *
 * The question it answers: is the `?` at the end of "LARGE?" its own symbol with a box over that one glyph, or did the
 * recogniser fold it into "LARGEP" - and what does its box cover. Delete this and the workflow after reading the log.
 */
@RunWith(AndroidJUnit4::class)
class SymbolProbeTest {
    private val tag = "SymbolProbe"

    @Test fun dumpSymbols() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val bitmap = instrumentation.context.assets.open("balloon.png").use { BitmapFactory.decodeStream(it) }
        Log.i(tag, "source ${bitmap.width}x${bitmap.height}")

        val scales = listOf(1f, CropScalePlan.scaleFor(bitmap.width, bitmap.height), 3f)
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        for (scale in scales) {
            val w = (bitmap.width * scale).toInt().coerceAtLeast(1)
            val h = (bitmap.height * scale).toInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(bitmap, w, h, true)
            val result = recognizer.process(InputImage.fromBitmap(scaled, 0)).await()
            Log.i(tag, "=== scale $scale (${w}x$h)")
            for (block in result.textBlocks) {
                for (line in block.lines) {
                    Log.i(tag, "LINE [${line.text}] box=${line.boundingBox} conf=${line.confidence}")
                    for (element in line.elements) {
                        Log.i(tag, "  ELEMENT [${element.text}] box=${element.boundingBox}")
                        for (symbol in element.symbols) {
                            Log.i(tag, "    SYMBOL [${symbol.text}] box=${symbol.boundingBox} conf=${symbol.confidence}")
                        }
                    }
                }
            }
        }
        recognizer.close()
    }
}
