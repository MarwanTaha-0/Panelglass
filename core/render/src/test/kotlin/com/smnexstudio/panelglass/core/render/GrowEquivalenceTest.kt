package com.smnexstudio.panelglass.core.render

import com.smnexstudio.panelglass.core.model.GlyphMask
import com.smnexstudio.panelglass.core.ocr.Inpainter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import kotlin.random.Random

/**
 * The separable growth against the square one it replaced, mask for mask.
 *
 * A square dilation of side 2r+1 is the same dilation along x and then along y, which is what the cleanup model's mask
 * now uses: 2(2r+1) writes per set pixel instead of (2r+1)^2. The nine golden pages cannot check it - the model is not
 * installed in a unit test, so nothing in them runs this code - so the equivalence is shown directly here, on masks that
 * touch the crop's edges as well as masks that sit inside it, for every radius the pass uses.
 */
class GrowEquivalenceTest {

    private val cleaner = PageCleaner(TextEraser(), Inpainter.NONE)

    /** The rule before: every pixel within r in both axes of a set pixel, one square neighbourhood at a time. */
    private fun square(m: GlyphMask, r: Int): GlyphMask {
        val g = GlyphMask.empty(0, 0, m.width, m.height)
        for (y in 0 until m.height) for (x in 0 until m.width) if (m[x, y]) {
            for (dy in -r..r) for (dx in -r..r) {
                val nx = x + dx
                val ny = y + dy
                if (nx in 0 until m.width && ny in 0 until m.height) g.set(nx, ny, true)
            }
        }
        return g
    }

    private fun same(m: GlyphMask, other: GlyphMask) {
        for (y in 0 until m.height) for (x in 0 until m.width) {
            assertEquals(other[x, y], m[x, y], "($x, $y)")
        }
    }

    @Test fun everyRadiusMarksTheSamePixels() {
        val rnd = Random(5)
        for (r in listOf(1, 2, 3, 4, 7)) {
            val m = GlyphMask.empty(0, 0, 23, 19)
            for (y in 0 until 19) for (x in 0 until 23) if (rnd.nextInt(6) == 0) m.set(x, y, true)
            same(cleaner.grow(m, r), square(m, r))
        }
    }

    @Test fun aMaskOnTheEdgesMarksTheSamePixels() {
        val m = GlyphMask.empty(0, 0, 12, 12)
        // Every corner, every edge middle, and one pixel in the middle.
        for ((x, y) in listOf(0 to 0, 11 to 0, 0 to 11, 11 to 11, 5 to 0, 0 to 5, 11 to 6, 6 to 11, 6 to 6)) m.set(x, y, true)
        for (r in listOf(1, 2, 3)) same(cleaner.grow(m, r), square(m, r))
    }

    @Test fun anEmptyMaskStaysEmpty() {
        val m = GlyphMask.empty(0, 0, 9, 9)
        assertEquals(0, cleaner.grow(m, 3).count())
    }

    @Test fun aRadiusOfZeroChangesNothing() {
        val m = GlyphMask.empty(0, 0, 9, 9)
        m.set(4, 4, true)
        val g = cleaner.grow(m, 0)
        assertEquals(1, g.count())
        same(g, square(m, 0))
    }
}
