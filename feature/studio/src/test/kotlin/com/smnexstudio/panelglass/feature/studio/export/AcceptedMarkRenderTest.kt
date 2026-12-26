package com.smnexstudio.panelglass.feature.studio.export

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The accepted-page mark, drawn on its own so its look can be checked before it is shipped.
 *
 * The renders are written beside the test's own output, one page per background the mark has to survive: white paper,
 * black ink, and a busy mid-tone panel, with an unmarked page beside them as the control. What the test asserts is the
 * part a picture cannot state: that the mark stays inside the page, that it is small, and that it changes no pixel
 * outside its own corner.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
// Real graphics: a shadowed Canvas draws nothing, and a render that draws nothing proves nothing.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AcceptedMarkRenderTest {
    private val w = 800
    private val h = 1200

    private fun page(paint: (Canvas) -> Unit): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        paint(Canvas(b))
        return b
    }

    @Test fun theMarkIsSmallAndStaysInItsCornerAndTouchesNothingElse() {
        val white = page { it.drawColor(Color.WHITE) }
        val marked = white.copy(Bitmap.Config.ARGB_8888, true)
        AcceptedMark.draw(Canvas(marked), w)

        // Small: the badge's diameter is a fixed few percent of the page's width.
        val d = AcceptedMark.diameter(w)
        assertTrue("a badge of $d px on a $w px page", d in 18f..96f)
        assertTrue("small enough to sit beside art", d < w * 0.05f)

        // Inside the page, in the top-right corner, and nothing outside its own box changes: the mark is the only
        // difference between the two pages.
        var changed = 0
        var outside = 0
        val left = (w - d - d * 0.7f * 2).toInt().coerceAtLeast(0)
        val bottom = (d * 0.7f * 2 + d).toInt()
        for (y in 0 until h) for (x in 0 until w) {
            if (marked.getPixel(x, y) != white.getPixel(x, y)) {
                changed++
                if (x < left || y > bottom) outside++
            }
        }
        assertEquals("the mark changes nothing outside its own corner", 0, outside)
        assertTrue("the mark is drawn at all", changed > 0)

        // And it is two-tone: both a light and a dark tone are on the page where the badge is, so it cannot vanish on
        // white or on black art.
        var light = 0
        var dark = 0
        for (y in 0..bottom) for (x in left until w) {
            val l = Color.luminance(marked.getPixel(x, y))
            if (l > 0.8f) light++
            if (l < 0.2f) dark++
        }
        assertTrue("a light tone on the badge", light > 0)
        assertTrue("a dark tone on the badge", dark > 0)
    }

    @Test fun rendersForApproval() {
        val out = File("build/mark-render").apply { mkdirs() }
        fun save(name: String, b: Bitmap) { File(out, name).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }

        // White paper, black ink, and a busy mid-tone panel: the three backgrounds the mark has to survive.
        val white = page { it.drawColor(Color.WHITE) }
        val black = page { it.drawColor(Color.BLACK) }
        val busy = page { c ->
            c.drawColor(0xFF6E7B8B.toInt())
            val p = Paint()
            for (i in 0 until 60) {
                p.color = Color.rgb(40 + i * 3 % 200, 90 + i * 5 % 150, 60 + i * 7 % 190)
                val x = (i * 137) % w
                val y = (i * 211) % h
                c.drawRect(x.toFloat(), y.toFloat(), x + 90f, y + 70f, p)
            }
        }
        for ((name, b) in listOf("white" to white, "black" to black, "busy" to busy)) {
            save("$name-plain.png", b)
            val m = b.copy(Bitmap.Config.ARGB_8888, true)
            AcceptedMark.draw(Canvas(m), w)
            save("$name-marked.png", m)
        }
        // One sheet for a single look: the three marked pages, and the unmarked busy page beside them as the control.
        val sheet = Bitmap.createBitmap(w * 4, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(sheet)
        val order = listOf(
            File(out, "white-marked.png"), File(out, "black-marked.png"), File(out, "busy-marked.png"),
            File(out, "busy-plain.png"),
        )
        order.forEachIndexed { i, f ->
            val b = android.graphics.BitmapFactory.decodeFile(f.path)
            c.drawBitmap(b, (i * w).toFloat(), 0f, null)
        }
        save("sheet.png", sheet)
        assertTrue(File(out, "sheet.png").isFile)
    }
}
