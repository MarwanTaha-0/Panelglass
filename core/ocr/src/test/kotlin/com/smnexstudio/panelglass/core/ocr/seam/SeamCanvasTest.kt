package com.smnexstudio.panelglass.core.ocr.seam

import com.smnexstudio.panelglass.core.model.IntRect
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The canvas two pages' halves of one element are joined on: the pixels a unit is cut and cleaned from.
 *
 * The two things that have to hold are exactness and the seam. Exactness: the rows are the element's own, in order, cut
 * to the columns the two pages share. The seam: the row the two halves meet at is the first row of the lower page, and
 * splitting the canvas there loses no row - a row lost at the join is a hairline of the original lettering left on one
 * page and a stroke with its top missing on the other.
 */
class SeamCanvasTest {

    /** A page half of one flat tone, so a row can be identified by its own colour. */
    private fun half(width: Int, rows: Int, tone: (Int) -> Int): IntArray = IntArray(width * rows) { i ->
        val y = i / width
        val v = tone(y)
        (0xFF shl 24) or (v shl 16) or (v shl 8) or v
    }

    @Test
    fun theUpperHalfComesFirstAndTheJoinIsTheLowerPagesFirstRow() {
        val above = half(4, 3) { 10 + it }
        val below = half(4, 2) { 90 + it }
        val canvas = SeamCanvas.join(above, 4, 3, below, 4, 2)!!
        assertEquals(4, canvas.width)
        assertEquals(5, canvas.rows)
        assertEquals(3, canvas.seamRow, "the join is where the lower page's first row sits")
        assertEquals(10, SeamCanvas.lum(canvas.pixels[0]), "the upper page's first row of the element")
        assertEquals(12, SeamCanvas.lum(canvas.pixels[2 * 4]), "and its last, just above the join")
        assertEquals(90, SeamCanvas.lum(canvas.pixels[3 * 4]), "the lower page's first row, at the join")
        assertEquals(91, SeamCanvas.lum(canvas.pixels[4 * 4]))
    }

    @Test
    fun theTwoHalvesAreCutToTheirSharedColumnsFromTheCentre() {
        // The lower page is two columns narrower: one column goes from each side of it.
        val above = IntArray(6) { 0xFF000000.toInt() or (it shl 16) }
        val below = IntArray(4) { 0xFF000000.toInt() or ((it + 100) shl 16) }
        val canvas = SeamCanvas.join(above, 6, 1, below, 4, 1)!!
        assertEquals(4, canvas.width)
        assertEquals(1, (canvas.pixels[0] shr 16) and 0xFF, "the upper page keeps its own columns 1..4")
        assertEquals(4, (canvas.pixels[3] shr 16) and 0xFF)
        assertEquals(100, (canvas.pixels[4] shr 16) and 0xFF, "and the lower page its own columns 0..3")
        assertEquals(103, (canvas.pixels[7] shr 16) and 0xFF)
    }

    @Test
    fun theCanvasIsTheBandTheRestOfThePassWorksIn() {
        val canvas = SeamCanvas.join(half(4, 3) { 10 }, 4, 3, half(4, 2) { 90 }, 4, 2)!!
        val band = canvas.band(abovePageHeight = 100)
        assertEquals(4, band.width)
        assertEquals(5, band.rows)
        assertEquals(3, band.seamRowInBand)
        assertEquals(97, band.aboveBandTop, "the upper half is the page's last rows, not its first")
    }

    /**
     * Splitting the canvas at the join loses no row: the two patches' rows add up, and each keeps its own side.
     *
     * The last row above the join is the lower edge of the upper patch and the first row below it is the top of the lower
     * one. A split that dropped either would leave a hairline at the seam after the two halves were drawn back on their
     * pages.
     */
    @Test
    fun theSplitAtTheJoinLosesNoRow() {
        val canvas = SeamCanvas.join(half(4, 3) { 10 + it }, 4, 3, half(4, 2) { 90 + it }, 4, 2)!!
        val (top, bottom) = splitAtSeam(canvas.pixels, canvas.band(abovePageHeight = 100), dilateRadiusPx = 0)
        assertEquals(canvas.rows, top.height + bottom.height)
        assertEquals(3, top.height)
        assertEquals(2, bottom.height)
        assertEquals(97, top.pageRowTop, "the upper patch is placed at the page's own rows")
        assertEquals(0, bottom.pageRowTop)
        assertEquals(12, SeamCanvas.lum(top.pixels[(top.height - 1) * canvas.width]), "the last row above the join")
        assertEquals(90, SeamCanvas.lum(bottom.pixels[0]), "the first row below it")
    }

    @Test
    fun theCropIsTheElementAndNothingElse() {
        val canvas = SeamCanvas.join(half(4, 3) { 10 }, 4, 3, half(4, 2) { 90 }, 4, 2)!!
        val crop = bandCrop(canvas.pixels, canvas.band(100), IntRect(0, 0, 4, 5))
        assertArrayEquals(canvas.pixels, crop)
        val tight = bandCrop(canvas.pixels, canvas.band(100), IntRect(1, 1, 3, 4))
        assertEquals(2 * 3, tight.size, "a tight crop is the box's own pixels")
    }

    /**
     * A canvas is as wide as the page it was read from, and the unit's band is the element's own columns.
     *
     * Everything the seam helpers cut is expressed in the band, so the canvas has to be cut to it first: a canvas of the
     * page's width against a band of the element's width is two different rectangles, and every require() in those
     * helpers would be about the wrong one.
     */
    @Test
    fun theCanvasIsCutToTheElementsOwnColumns() {
        val above = IntArray(10 * 2) { 0xFF000000.toInt() or (it shl 16) }
        val below = IntArray(10 * 1) { 0xFF000000.toInt() or ((it + 50) shl 16) }
        val canvas = SeamCanvas.join(above, 10, 2, below, 10, 1)!!
        assertEquals(10, canvas.width, "the pages are ten columns wide")
        val element = canvas.cropped(3, 7)
        assertEquals(4, element.width, "and the element is four of them")
        assertEquals(canvas.rows, element.rows, "the rows are untouched")
        assertEquals(2, element.seamRow)
        assertEquals(3, (element.pixels[0] shr 16) and 0xFF, "the first column kept is the element's own left")
        assertEquals(6, (element.pixels[3] shr 16) and 0xFF)
        assertEquals(53, (element.pixels[2 * 4] shr 16) and 0xFF, "and the lower half's rows keep theirs")
        // A band built from the element is exactly the canvas's own size: the crop and the split can be expressed in it.
        val band = element.band(abovePageHeight = 100)
        assertEquals(element.width * element.rows, bandCrop(element.pixels, band, IntRect(0, 0, element.width, element.rows)).size)
    }

    @Test
    fun aHalfWithNoRowsIsNoCanvas() {
        assertNull(SeamCanvas.join(half(4, 0) { 0 }, 4, 0, half(4, 2) { 90 }, 4, 2))
        assertNull(SeamCanvas.join(half(0, 2) { 0 }, 0, 2, half(0, 2) { 90 }, 0, 2))
    }

    @Test
    fun aCanvasWithTheJoinAtItsEdgeIsRefused() {
        assertThrows(IllegalArgumentException::class.java) { SeamCanvas(4, 4, 0, IntArray(16)) }
        assertThrows(IllegalArgumentException::class.java) { SeamCanvas(4, 4, 4, IntArray(16)) }
        assertTrue(SeamCanvas(4, 4, 1, IntArray(16)).seamRow == 1)
    }
}
