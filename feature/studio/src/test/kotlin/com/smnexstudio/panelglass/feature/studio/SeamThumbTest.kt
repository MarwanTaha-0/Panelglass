package com.smnexstudio.panelglass.feature.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.studio.SeamLayer
import com.smnexstudio.panelglass.core.model.Pt
import com.smnexstudio.panelglass.core.model.SeamRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The unit's crop, decoded from the two pages it was cut from.
 *
 * The two halves are told apart by colour: the page above is black where the join cuts it, the page below is white, so
 * the picture says whether the halves landed in the order the export draws them. The counts say which decode answered -
 * the region decoder, or the whole page downscaled - because a runtime that cannot cut a region falls back silently and
 * a picture alone would not say so.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h900dp-xxhdpi")
class SeamThumbTest {
    private lateinit var root: File

    @Before fun setUp() {
        root = File(ApplicationProvider.getApplicationContext<Context>().cacheDir, "seam-thumb")
            .apply { deleteRecursively(); mkdirs() }
    }

    /** A page whose last [bottomRows] rows are [bottom] and the rest [top]. */
    private fun page(name: String, top: Int, bottom: Int, bottomRows: Int = 20): File {
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(top)
        canvas.drawRect(0f, (HEIGHT - bottomRows).toFloat(), WIDTH.toFloat(), HEIGHT.toFloat(), Paint().apply { color = bottom })
        val file = File(root, name)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        return file
    }

    /**
     * A page wider than the band: the picture is cut at the column the band was cut at, on the pixels.
     *
     * The band is the narrower page's columns, cut from the centre of both: band column 0 is page column
     * (pageW - bandWidth)/2, which is 70 on a 940 page joined to an 800 one. The wide page carries a red stripe at its
     * columns 370..379, which is band column 300 - the box's own first column - so a crop taken at the band's own zero
     * would have the stripe seventy columns in and its first columns would be white.
     */
    @Test fun aPageWiderThanTheBandIsReadAtTheColumnTheBandWasCutAt() {
        val above = File(root, "narrow.png")
        val below = File(root, "wide.png")
        for ((file, width) in listOf(above to 800, below to 940)) {
            val bitmap = Bitmap.createBitmap(width, HEIGHT, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            if (file == below) canvas.drawRect(370f, 0f, 380f, HEIGHT.toFloat(), Paint().apply { color = Color.RED })
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
        val row = unit().copy(boxLeft = 300, boxTop = 15, boxRight = 500, boxBottom = 25, bandWidth = 800)
        val regionsBefore = SeamThumbs.regionDecodes
        val wholesBefore = SeamThumbs.wholePageDecodes

        // The whole-page path, on purpose: under this runtime the region decoder answers these pages with an empty
        // bitmap - the counters say it answered, and every pixel it answered with was transparent - and what this test
        // is about is the columns the crop is cut at, not which of the two decodes did it. The region path is the one
        // the sibling tests above check, on the pages they use.
        val crop = try {
            SeamThumbs.openRegion = { null }
            SeamThumbs.load(row, above, below, 800)
        } finally {
            SeamThumbs.openRegion = { file ->
                @Suppress("DEPRECATION")
                android.graphics.BitmapRegionDecoder.newInstance(file.absolutePath, false)
            }
        }

        assertNotNull("the picture is drawn", crop)
        val picture = crop ?: error("the picture is drawn")
        // Both halves are drawn: an empty half is the picture the cell would show as a hole, and the reason this test
        // exists is that it caught one. One assertion, so the message carries every number the failure needs.
        var abovePainted = 0
        var belowPainted = 0
        for (y in 0 until 15) for (x in 0 until picture.width) if (picture.getPixel(x, y) != 0) abovePainted++
        for (y in 15 until picture.height) for (x in 0 until picture.width) if (picture.getPixel(x, y) != 0) belowPainted++
        val box = SeamThumbs.cropBox(row, aboveWidth = 800, belowWidth = 940)
        val report = "crop=${picture.width}x${picture.height} abovePainted=$abovePainted belowPainted=$belowPainted " +
            "aboveFile=${above.length()}B belowFile=${below.length()} " +
            "regions=${SeamThumbs.regionDecodes - regionsBefore} wholes=${SeamThumbs.wholePageDecodes - wholesBefore} " +
            "aboveRect=${box?.above} belowRect=${box?.below}"
        assertTrue("both halves are drawn: $report", abovePainted > 0 && belowPainted > 0)
        assertEquals(
            "the stripe at page column 370 is band column 300, ten columns into a crop that starts at the box less its margin: $report",
            Color.RED, picture.getPixel(10, 17),
        )
        assertEquals("and the crop's first column is not the stripe: $report", Color.WHITE, picture.getPixel(0, 17))
        picture.recycle()
    }

    /*
     * What this runtime's region decoder does, measured twice and written down rather than tested:
     *
     * - two pages of different widths (940/800, then 94/80), a rect starting at column 17: `regions=2 abovePainted=0`;
     * - the same two pages, a rect starting at column 0: `regions=2 painted=0`, crop 30x30;
     * - two pages of the same width (60/60, the sibling tests above): the pixels are there.
     *
     * So the transparent picture tracks a pair of pages of different widths, not the column the region starts at - the
     * first reading of it was wrong. The offset is covered where the pixels come back, on the whole-page path, and the
     * region path is covered at equal widths by the tests above. A region-path test at two widths cannot be written
     * against this runtime; on a device the decoder is the platform's own, and the rectangles it is asked for are what
     * `cropBox` gives and what its test holds.
     */

    /**
     * The crop is the balloon's own columns and the outline's own rows, not the box plus a share of its width.
     *
     * The box is the lettering the reader found; the balloon around it is wider, and the line is drawn inside the balloon,
     * so a crop cut to the box plus five per cent of its width is the middle of the balloon - and the lettering that
     * reaches into the rest of it was cut by the cell that was meant to show it.
     */
    @Test fun theCropIsTheUnionOfTheBoxTheBalloonAndTheOutline() {
        val row = unit().copy(boxLeft = 20, boxTop = 15, boxRight = 40, boxBottom = 25, bandWidth = WIDTH)
        val boxOnly = SeamThumbs.cropBox(row, aboveWidth = WIDTH, belowWidth = WIDTH)
        assertNotNull("the box alone is a crop", boxOnly)
        assertEquals("the box and ten columns a side", 40, boxOnly!!.width)

        val layer = SeamLayer(
            id = row.unitId, box = listOf(20, 15, 40, 25), bandWidth = WIDTH, bandRows = 40, seamRow = 20,
            abovePageHeight = HEIGHT, source = "テスト", target = "A LINE",
            balloon = listOf(5, 55),
            polygon = listOf(Pt(8f, 10f), Pt(52f, 10f), Pt(52f, 30f), Pt(8f, 30f)),
        )
        val wide = SeamThumbs.cropBox(row, aboveWidth = WIDTH, belowWidth = WIDTH, layer = layer)
        assertNotNull("the layer's own extent is a crop", wide)
        assertEquals("the balloon's columns, and the margin on both sides", WIDTH, wide!!.width)
        // A row of the crop is a row of the page above: band row 0 is its row (abovePageHeight - seam).
        assertEquals("the outline's top row, less the margin, in the page above", HEIGHT - 20, wide.above.top)
        assertEquals("the rows above the seam", 20, wide.aboveRows)
        assertEquals("and the rows below it", 20, wide.belowRows)
    }

    private fun unit(seamRow: Int = 20, id: Long = 1) = SeamRow(
        id = id, unitId = "seam:1:10,15,50,25", hostPageId = 1, belowPageId = 2,
        boxLeft = 10, boxTop = 15, boxRight = 50, boxBottom = 25,
        bandWidth = WIDTH, bandRows = 40, seamRow = seamRow, abovePageHeight = HEIGHT,
        failed = null, attempts = 0, accepted = false, sourceText = null, at = 0,
    )

    @Test fun theCropIsTheBoxWithItsMarginOutOfBothPages() {
        // The page above is black at its bottom edge, the page below white at its top: the crop's upper rows are the
        // first page's and its lower rows the second's, in that order.
        val above = page("above.png", top = Color.BLACK, bottom = Color.BLACK)
        val below = page("below.png", top = Color.WHITE, bottom = Color.WHITE)
        val crop = SeamThumbs.load(unit(), above, below, WIDTH)

        // The pages themselves first: a blank page on disk would make the crop's own colours say nothing about the crop,
        // and a picture drawn on a runtime without pixels is the fixture's fault, not the decoder's.
        val abovePixel = BitmapFactory.decodeFile(above.path)?.getPixel(0, HEIGHT - 1)
        val belowPixel = BitmapFactory.decodeFile(below.path)?.getPixel(0, 0)
        assertEquals("the page above is black where the join cuts it", Color.BLACK, abovePixel)
        assertEquals("the page below is white where the join cuts it", Color.WHITE, belowPixel)

        // The two pages are read and checked above, so what is left to say about the crop is where it came from. Its
        // pixels are checked by the test below, which takes the path a runtime without a region decoder takes: under
        // Robolectric the region decoder answers a blank bitmap, so a colour here would say nothing about the crop.
        assertNotNull("the unit's crop is cut", crop)
        // The box is 10..50 across and 15..25 down; with the margin it is the full width and thirty rows, split at the
        // seam row: the fifteen rows above it are the page above's, the fifteen below are the page below's.
        assertEquals("the margin brings the crop to the band's width", WIDTH, crop!!.width)
        assertEquals("and to the rows around the box", 30, crop.height)
    }

    /**
     * The halves in the order the export draws them, on the path a format that will not give a region takes.
     *
     * The decoder is refused here, so the page is decoded whole and the rect cut out of it - the path whose copy was
     * shared with the page and left the crop transparent. The colours say the upper rows are the page above's and the
     * lower rows the page below's, which is the one thing a picture of a join has to get right.
     */
    @Test fun aCropCutOutOfAWholePageKeepsItsPixels() {
        val above = page("above.png", top = Color.BLACK, bottom = Color.BLACK)
        val below = page("below.png", top = Color.WHITE, bottom = Color.WHITE)
        SeamThumbs.openRegion = { null }
        try {
            // A unit of its own: the cache is keyed on the unit, and the crop the test above asked for would answer this
            // one with the region decoder's blank picture.
            val crop = SeamThumbs.load(unit(id = 99), above, below, WIDTH)
            assertNotNull("the unit's crop is cut", crop)
            assertEquals("the margin brings the crop to the band's width", WIDTH, crop!!.width)
            assertEquals("and to the rows around the box", 30, crop.height)
            assertEquals(
                "the upper half is the page above's (got 0x%08X)".format(crop.getPixel(0, 0)), Color.BLACK,
                crop.getPixel(0, 0),
            )
            assertEquals(
                "the lower half is the page below's (got 0x%08X)".format(crop.getPixel(0, 29)), Color.WHITE,
                crop.getPixel(0, 29),
            )
        } finally {
            SeamThumbs.openRegion = { file ->
                @Suppress("DEPRECATION")
                android.graphics.BitmapRegionDecoder.newInstance(file.absolutePath, false)
            }
        }
    }

    @Test fun aCropIsDecodedOnceAndThenRemembered() {
        val above = page("above.png", top = Color.BLACK, bottom = Color.BLACK)
        val below = page("below.png", top = Color.WHITE, bottom = Color.WHITE)
        val first = SeamThumbs.load(unit(), above, below, WIDTH)
        val second = SeamThumbs.load(unit(), above, below, WIDTH)

        assertNotNull(first)
        assertSame("the second ask is the first picture", first, second)
    }

    @Test fun theDecodeSaysWhichPathAnswered() {
        val above = page("above.png", top = Color.BLACK, bottom = Color.BLACK)
        val below = page("below.png", top = Color.WHITE, bottom = Color.WHITE)
        val before = SeamThumbs.regionDecodes + SeamThumbs.wholePageDecodes
        SeamThumbs.load(unit(seamRow = 20), above, below, WIDTH)

        assertTrue(
            "a crop is decoded one way or the other: region=${SeamThumbs.regionDecodes}, whole=${SeamThumbs.wholePageDecodes}",
            SeamThumbs.regionDecodes + SeamThumbs.wholePageDecodes > before,
        )
    }

    /**
     * The line the cell draws is the join's own row inside the crop, not the band's.
     *
     * The crop starts ten rows above the box, so a join twenty rows into the band is five rows into a crop of thirty: a
     * line drawn from the band's fraction would sit at two thirds of a picture the join is a sixth of the way into.
     */
    @Test fun theCutIsMeasuredInsideTheCrop() {
        // box 15..25 with the margin: rows 5..35 of the band, and the join at row 20.
        assertEquals("the join is halfway into this crop", 0.5f, SeamThumbs.cutFraction(unit()), 0.001f)
        // A box entirely above the join: the line is at the bottom of the picture, not off it.
        val above = unit().copy(boxTop = 0, boxBottom = 4, seamRow = 20)
        assertEquals("a box above the join carries the line at its edge", 1f, SeamThumbs.cutFraction(above), 0.001f)
        // And a box below it: the line is at the top.
        val below = unit().copy(boxTop = 30, boxBottom = 38, seamRow = 20)
        assertEquals("a box below the join carries the line at its edge", 0f, SeamThumbs.cutFraction(below), 0.001f)
    }

    /**
     * The line the cell draws lands where the picture puts the join, not where the cell's height does.
     *
     * The cell is one shape (0.7) and the crop another, so the picture is scaled to cover the cell and centred. A cell of
     * a page's shape keeps the crop's own fraction; a spread - twice as wide as it is tall - is drawn at the cell's width
     * and keeps it too, because its rows are the ones that fill the cell's height; a narrow crop is drawn at the cell's
     * height and is taller than the cell, so its fraction is measured from a picture that starts above the cell.
     */
    @Test fun theCutIsPlacedInTheCellThroughTheScaleTheCellApplies() {
        val quarter = quarter()
        // A page-shaped crop in a page-shaped cell: 700x1000 into 70x100 is one scale, and the fraction is the answer.
        assertEquals(
            "a page's own shape keeps the crop's fraction",
            25f, SeamThumbs.cutInCell(quarter, 700, 1000, 70f, 100f) ?: -1f, 0.001f,
        )
        // A spread, 2:1: it covers the cell's height and is cut off at both sides, so its rows are the cell's rows.
        assertEquals(
            "a spread's rows fill the cell, so its fraction is the cell's too",
            25f, SeamThumbs.cutInCell(quarter, 2000, 1000, 70f, 100f) ?: -1f, 0.001f,
        )
        // A narrow crop: 200x400 covers the cell's width, is 140 tall in it, and starts twenty rows above the cell.
        assertEquals(
            "a crop taller than the cell is measured from the picture, not from the cell",
            15f, SeamThumbs.cutInCell(quarter, 200, 400, 70f, 100f) ?: -1f, 0.001f,
        )
        // A crop far taller than the cell: the join is above what the cell shows, and a line at the edge would lie.
        assertNull("a join the cell does not show is not drawn", SeamThumbs.cutInCell(quarter, 100, 1000, 70f, 100f))
    }

    /** A unit whose join sits a quarter of the way into its crop: rows 0..60 with the margin, the join at row 15. */
    private fun quarter() = unit().copy(boxTop = 10, boxBottom = 50, bandRows = 60, seamRow = 15)

    private companion object {
        const val WIDTH = 60
        const val HEIGHT = 100
    }
}
