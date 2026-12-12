package com.smnexstudio.panelglass.core.ocr

import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.TextLine
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CropGeometryTest {
    // Upright crop 100 wide × 300 tall; a column occupies x 40..60, y 20..280.
    private val column = IntRect(40, 20, 60, 280)

    /** Rotating 90° clockwise sends (x, y) to (H − y, x): the column becomes a row near the top. */
    @Test
    fun clockwiseRowMapsBackToTheColumn() {
        val rotated = IntRect(300 - 280, 40, 300 - 20, 60)  // left = H − bottom, top = left, right = H − top, bottom = right
        assertEquals(column, RotationGeometry.fromClockwise(rotated, 100, 300))
    }

    /**
     * The contrast pass works on a shrunken copy, and the boxes it finds come back in the crop's pixels.
     *
     * A whole-page box on an eighteen-megapixel scan is a crop of thousands of pixels a side. Binarizing it and building
     * a bitmap of it at that size is around 290 MB on top of the page, and that is where the page died. The pass only
     * needs letters, so it shrinks the crop the way the normal pass does - and then every box it returns has to be
     * mapped back, or the text lands somewhere else on the page.
     */
    @Test
    fun theContrastPassShrinksAWholePageCropAndMapsItsBoxesBack() {
        val scale = MlKitCropRecognizer.contrastScale(4000, 6000)
        assertTrue(scale < 1f, "a 6000-pixel crop is shrunk before it is binarized")
        assertTrue(6000 * scale <= CropScalePlan.MAX_LONG_SIDE + 1, "and its long side comes under the same cap")
        assertEquals(1f, MlKitCropRecognizer.contrastScale(800, 600), "a crop already inside the cap is not touched")

        // A line found at (400, 600)-(900, 1200) in the shrunken copy, and where it really is on the crop.
        val found = TextLine(IntRect(400, 600, 900, 1200), "hello")
        val back = MlKitCropRecognizer.contrastLine(found, scale)
        assertEquals(IntRect((400 / scale).toInt(), (600 / scale).toInt(), (900 / scale).toInt(), (1200 / scale).toInt()), back.bbox)
        assertEquals("hello", back.text)
    }

    /** Rotating 90° counter-clockwise sends (x, y) to (y, W − x). */
    @Test
    fun counterClockwiseRowMapsBackToTheColumn() {
        val rotated = IntRect(20, 100 - 60, 280, 100 - 40)  // left = top, top = W − right, right = bottom, bottom = W − left
        assertEquals(column, RotationGeometry.fromCounterClockwise(rotated, 100, 300))
    }

    @Test
    fun cornersRoundTrip() {
        val topLeft = IntRect(0, 0, 10, 10)
        // Clockwise: the upright top-left corner lands at the rotated top-right.
        assertEquals(topLeft, RotationGeometry.fromClockwise(IntRect(290, 0, 300, 10), 100, 300))
        // Counter-clockwise: it lands at the rotated bottom-left.
        assertEquals(topLeft, RotationGeometry.fromCounterClockwise(IntRect(0, 90, 10, 100), 100, 300))
    }

    @Test
    fun smallCropsGrowUpToThreeTimesLargeOnesShrinkToTheLongSideCap() {
        assertEquals(3f, CropScalePlan.scaleFor(200, 300))            // 200 → 600, capped by 3×
        assertEquals(2f, CropScalePlan.scaleFor(600, 900))            // 600 → 1200 exactly
        assertEquals(1f, CropScalePlan.scaleFor(1300, 2000))          // already large enough
        assertEquals(0.75f, CropScalePlan.scaleFor(1000, 4000))       // 4000 → 3000
        // Growing the short side may not push the long side past the cap.
        assertEquals(1.5f, CropScalePlan.scaleFor(400, 2000))
    }
}
