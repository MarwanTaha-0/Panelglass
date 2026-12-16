package com.smnexstudio.panelglass.core.render

import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Pt
import com.smnexstudio.panelglass.core.ocr.Inpainter
import com.smnexstudio.panelglass.core.ocr.raster.Raster
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import kotlin.random.Random

/**
 * The scanline fill against the rule it replaced, pixel for pixel, on shapes the nine golden pages do not reach.
 *
 * The scanline takes each row's crossings, sorts them and paints the spans between them; the rule it replaced tested
 * every pixel of the box with [PolygonFit.contains]. The two agree where the crossings pair up, and a row whose count is
 * odd keeps the old test - so what is checked here is the pairing itself: concave outlines, a horizontal edge or a vertex
 * exactly on a row's centre line, a shape clipped by the box, a self-touching contour, and a few thousand random shapes
 * with coordinates on the half-pixel grid, which is where a centre line lands on an edge.
 *
 * A disagreement here is not a rounding difference to argue about: it means a page could come out with a pixel the old
 * pass left alone, and item 4 would be dropped rather than fixed by hand.
 */
class MaskFillTest {

    private val cleaner = PageCleaner(TextEraser(), Inpainter.NONE)
    private val white = Raster.rgb(255, 255, 255)
    private val black = Raster.rgb(0, 0, 0)
    private val w = 40
    private val h = 30
    private val box = IntRect(0, 0, w, h)

    /** What the pass did before: a point-in-polygon test for every pixel of the box. */
    private fun reference(poly: List<Pt>, within: IntRect = box): Raster {
        val r = Raster.solid(w, h, white)
        for (y in within.top until within.bottom) for (x in within.left until within.right) {
            if (PolygonFit.contains(poly, x + 0.5f, y + 0.5f)) r.set(x, y, black)
        }
        return r
    }

    private fun scanline(poly: List<Pt>, within: IntRect = box): Raster {
        val r = Raster.solid(w, h, white)
        cleaner.fillInside(poly, within, r, black)
        return r
    }

    private fun assertSame(poly: List<Pt>, what: String, within: IntRect = box) {
        val want = reference(poly, within).argb
        val got = scanline(poly, within).argb
        if (!want.contentEquals(got)) {
            val first = want.indices.first { want[it] != got[it] }
            throw AssertionError("$what differs at (${first % w}, ${first / w}) of a ${w}x$h box")
        }
        assertEquals(want.size, got.size)
    }

    private fun rect(l: Float, t: Float, r: Float, b: Float) = listOf(Pt(l, t), Pt(r, t), Pt(r, b), Pt(l, b))

    @Test fun aPlainRectangleIsTheSame() = assertSame(rect(5.3f, 4.7f, 31.2f, 22.9f), "rectangle")

    @Test fun aRectangleOnTheHalfPixelGridIsTheSame() =
        assertSame(rect(5.5f, 4.5f, 31.5f, 22.5f), "rectangle on the centre lines")

    @Test fun aConcaveShapeIsTheSame() {
        // An L: its notch is what a row pairing gets wrong if the spans are read from the wrong end.
        assertSame(listOf(Pt(4f, 3f), Pt(30f, 3f), Pt(30f, 12f), Pt(14f, 12f), Pt(14f, 26f), Pt(4f, 26f)), "L")
        // A U: two arms and a floor.
        assertSame(
            listOf(Pt(3f, 3f), Pt(10f, 3f), Pt(10f, 20f), Pt(26f, 20f), Pt(26f, 3f), Pt(33f, 3f), Pt(33f, 27f), Pt(3f, 27f)),
            "U",
        )
    }

    @Test fun aHorizontalEdgeOnARowCentreLineIsTheSame() {
        // The top edge sits exactly on row 9's centre line (y = 9.5), the bottom on row 19's.
        assertSame(listOf(Pt(6f, 9.5f), Pt(34f, 9.5f), Pt(34f, 19.5f), Pt(6f, 19.5f)), "horizontal edges on centre lines")
        // A triangle whose apex lands on a centre line.
        assertSame(listOf(Pt(20f, 5.5f), Pt(35f, 25f), Pt(5f, 25f)), "apex on a centre line")
    }

    @Test fun aShapeClippedByTheBoxIsTheSame() {
        // Larger than the box on every side, and a second one that only crosses a corner.
        assertSame(rect(-10f, -8f, 50f, 40f), "larger than the box")
        assertSame(listOf(Pt(30f, 20f), Pt(60f, 24f), Pt(50f, 50f)), "crossing a corner")
        assertSame(rect(2f, 2f, 37f, 27f), "a smaller box inside the shape", within = IntRect(5, 4, 20, 15))
    }

    @Test fun aSelfTouchingContourIsTheSame() {
        // A figure of eight: the outline meets itself at the middle, which is where a pairing and a per-pixel test can
        // part company.
        assertSame(
            listOf(
                Pt(8f, 5f), Pt(30f, 5f), Pt(30f, 14f), Pt(20f, 15f), Pt(30f, 16f), Pt(30f, 25f), Pt(8f, 25f),
                Pt(8f, 16f), Pt(18f, 15f), Pt(8f, 14f),
            ),
            "figure of eight",
        )
        // A star: five points, edges crossing in the middle.
        val star = (0 until 10).map { i ->
            val angle = Math.PI / 2 + i * Math.PI / 5
            val radius = if (i % 2 == 0) 13f else 5.5f
            Pt((20 + radius * Math.cos(angle)).toFloat(), (15 - radius * Math.sin(angle)).toFloat())
        }
        assertSame(star, "star")
    }

    @Test fun aDegenerateShapePaintsNothing() {
        val want = Raster.solid(w, h, white).argb
        for (poly in listOf(emptyList(), listOf(Pt(5f, 5f)), listOf(Pt(5f, 5f), Pt(9f, 9f)))) {
            assertEquals(want.toList(), scanline(poly).argb.toList(), "a shape with fewer than three points")
        }
    }

    /**
     * The corpus: shapes with vertices on the half-pixel grid, where a centre line can land exactly on an edge or a
     * vertex, and shapes with arbitrary coordinates. Both are the cases the nine pages never produce.
     */
    @Test fun everyGeneratedShapeIsTheSame() {
        val rnd = Random(11)
        repeat(400) { i ->
            val points = 3 + rnd.nextInt(6)
            val onGrid = i % 2 == 0
            val poly = (0 until points).map {
                if (onGrid) Pt((rnd.nextInt(w * 2) + 1) / 2f, (rnd.nextInt(h * 2) + 1) / 2f)
                else Pt(rnd.nextFloat() * w, rnd.nextFloat() * h)
            }
            assertSame(poly, if (onGrid) "generated shape $i on the half-pixel grid" else "generated shape $i")
        }
    }
}
