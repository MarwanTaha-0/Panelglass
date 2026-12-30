package com.smnexstudio.panelglass.core.ocr

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.smnexstudio.panelglass.core.model.Lang
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A throwaway measurement, not a test of the app: every image in `assets/probe` is read at a ladder of scales by the app's
 * own detector, and what it made of it is logged. Nothing is asserted. Reading through [MlKitTextDetector] rather than the
 * recogniser directly is what makes a second run of this an after-the-change measurement.
 *
 * The names say what is on the image: `<font>-q-<size>` is a line ending in a question mark, `<font>-p-<size>` the same
 * line ending in a real P, so a run of this log says at which scale the recogniser starts reading one as the other.
 */
@RunWith(AndroidJUnit4::class)
class SymbolProbeTest {
    private val tag = "SymbolProbe"
    private val scales = listOf(1f, 1.5f, 2f, 2.5f, 3f, 4f)
    private val maxSide = 6000

    @Test fun dumpScales() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val assets = instrumentation.context.assets
        val names = assets.list("probe").orEmpty().sorted()
        Log.i(tag, "images=${names.size}")

        val detector = MlKitTextDetector()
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
                val lines = detector.detect(scaled, Lang.EN).joinToString(" | ") { it.text }
                Log.i(tag, "IMG $name scale=$scale text=[$lines]")
                if (scaled !== bitmap) scaled.recycle()
            }
            bitmap.recycle()
        }
        detector.close()
    }
}
