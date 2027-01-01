package com.smnexstudio.panelglass.core.ocr.seam

import com.smnexstudio.panelglass.core.model.IntRect
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The seam unit's parts that do not need a text detector: the cache key, the tight crop, the owned region, the split
 * at the seam row, the export shape and the retry plan.
 */
class SeamUnitTest {

    private fun key(
        engine: String = "engine=gemini;model=answer-1",
        source: String = "ja",
        target: String = "ar",
        sfx: String = "off",
        notes: String = "notes-1",
        font: String = "cat:tajawal",
        render: String = "r1",
        geometry: String = "w940r128s64",
        pipeline: Int = 3,
    ) = SeamUnitKey(
        abovePageHash = "hash-above",
        belowPageHash = "hash-below",
        engineId = engine,
        sourceLanguage = source,
        targetLanguage = target,
        sfxMode = sfx,
        notesDigest = notes,
        fontKey = font,
        renderKey = render,
        bandGeometry = geometry,
        pipelineVersion = pipeline,
    )

    @Test
    fun theSameInputsGiveTheSameKey() {
        assertEquals(key().canonical(), key().canonical())
    }

    /**
     * Every input that can change the layer changes the key.
     *
     * A key built only from the two page hashes would hand a changed engine, language, note set or font the previous
     * layer, which is stale Arabic drawn over the seam.
     */
    @Test
    fun everyInputThatCanChangeTheLayerChangesTheKey() {
        val base = key().canonical()
        val variants = mapOf(
            "engine" to key(engine = "engine=other;model=answer-2"),
            "source language" to key(source = "ko"),
            "target language" to key(target = "en"),
            "sfx mode" to key(sfx = "on"),
            "notes digest" to key(notes = "notes-2"),
            "font" to key(font = "cat:another"),
            "render key" to key(render = "r2"),
            "band geometry" to key(geometry = "w940r160s80h2000"),
            "pipeline version" to key(pipeline = 4),
        )
        for ((name, variant) in variants) {
            assertNotEquals(base, variant.canonical(), "$name must change the seam key")
        }
        assertEquals(11, base.split("|").size, "eleven fields, fixed order: $base")
    }

    @Test
    fun theBandIsCroppedToTheElementAndItsMargin() {
        val band = SeamBandGeometry(width = 200, rows = 128, seamRowInBand = 64, abovePageHeight = 2000)
        assertEquals(IntRect(80, 50, 130, 80), tightBand(IntRect(85, 55, 125, 75), band, marginPx = 5))
    }

    @Test
    fun theCropIsClampedToTheBand() {
        val band = SeamBandGeometry(width = 200, rows = 128, seamRowInBand = 64, abovePageHeight = 2000)
        assertEquals(IntRect(0, 0, 200, 128), tightBand(IntRect(-20, -20, 400, 400), band, marginPx = 40))
    }

    @Test
    fun aRegionAwayFromTheOwnedBoxIsKept() {
        val owned = IntRect(80, 50, 130, 80)
        assertEquals(SeamRegionRole.KEPT, classifyRegion(IntRect(10, 10, 40, 40), owned, mergeSlackPx = 4))
    }

    @Test
    fun theSeamTextIsOwnedByTheUnit() {
        val owned = IntRect(80, 50, 130, 80)
        assertEquals(SeamRegionRole.OWNED, classifyRegion(IntRect(85, 55, 125, 75), owned, mergeSlackPx = 4))
        assertEquals(SeamRegionRole.OWNED, classifyRegion(IntRect(80, 50, 130, 80), owned, mergeSlackPx = 4))
    }

    /** A box that reaches past the owned region is the detector's merge of two elements: a bail-out, not a loss. */
    @Test
    fun aMergedRegionIsABailOut() {
        val owned = IntRect(80, 50, 130, 80)
        assertEquals(SeamRegionRole.MERGED_BAIL_OUT, classifyRegion(IntRect(80, 50, 190, 80), owned, mergeSlackPx = 4))
        assertEquals(SeamRegionRole.MERGED_BAIL_OUT, classifyRegion(IntRect(60, 40, 130, 80), owned, mergeSlackPx = 4))
    }

    /**
     * Dilation runs on the joined band, so a stroke that crosses the seam is one shape on both halves.
     *
     * A one-pixel line at the seam grows to both sides of it; splitting first and dilating each half would grow them
     * apart and leave a hairline at the row.
     */
    @Test
    fun dilationHappensBeforeTheSplitSoTheSeamHasNoHairline() {
        val band = SeamBandGeometry(width = 10, rows = 8, seamRowInBand = 4, abovePageHeight = 500)
        val joined = IntArray(10 * 8)
        for (y in 0 until 8) joined[y * 10 + 5] = 0xFFFFFFFF.toInt()
        val (top, bottom) = splitAtSeam(joined, band, dilateRadiusPx = 1)

        assertEquals(4, top.height, "the top patch is the rows above the seam row")
        assertEquals(4, bottom.height, "the bottom patch is the rows at and below it")
        assertEquals(496, top.pageRowTop, "the upper page's half is its last rows, not its first")
        assertEquals(0, bottom.pageRowTop, "the lower page's half starts at its own row 0")

        val topLastRow = (0 until 10).count { (top.pixels[3 * 10 + it] ushr 24) != 0 }
        val bottomFirstRow = (0 until 10).count { (bottom.pixels[0 * 10 + it] ushr 24) != 0 }
        assertEquals(3, topLastRow, "the line is dilated on the top side of the seam")
        assertEquals(3, bottomFirstRow, "and on the bottom side of the same row, not split away from it")
    }

    @Test
    fun withoutDilationTheSplitIsExact() {
        val band = SeamBandGeometry(width = 4, rows = 4, seamRowInBand = 2, abovePageHeight = 40)
        val joined = IntArray(16)
        joined[1 * 4 + 1] = 0xFF00FF00.toInt()
        joined[2 * 4 + 2] = 0xFFFF0000.toInt()
        val (top, bottom) = splitAtSeam(joined, band, dilateRadiusPx = 0)
        assertEquals(0xFF00FF00.toInt(), top.pixels[1 * 4 + 1])
        assertEquals(0, top.pixels[1 * 4 + 2], "nothing below the seam row reaches the upper page")
        assertEquals(0xFFFF0000.toInt(), bottom.pixels[0 * 4 + 2])
    }

    /** The owned box's rows above the seam row are the upper page's ignore box; the rest belong to the lower page. */
    @Test
    fun theOwnedBoxBecomesAnIgnoreBoxOnEachPage() {
        val band = SeamBandGeometry(width = 200, rows = 128, seamRowInBand = 64, abovePageHeight = 2000)
        val owned = IntRect(80, 40, 130, 90)

        val above = ignoreRegion(owned, band, above = true)
        assertEquals(
            IntRect(80, 1976, 130, 2000), above,
            "the upper page ignores its last rows: band rows 40..64 are its rows 1976..2000",
        )
        val below = ignoreRegion(owned, band, above = false)
        assertEquals(IntRect(80, 0, 130, 26), below, "the lower page ignores rows 0..26 of its own, which are band rows 64..90")
    }

    @Test
    fun aPageWithNoOwnedRowsIgnoresNothing() {
        val band = SeamBandGeometry(width = 200, rows = 128, seamRowInBand = 64, abovePageHeight = 2000)
        assertEquals(null, ignoreRegion(IntRect(80, 70, 130, 90), band, above = true))
        assertEquals(null, ignoreRegion(IntRect(80, 10, 130, 40), band, above = false))
    }

    /** The crop the engine reads is the band cut to the element's box, row by row. */
    @Test
    fun theCropIsTheBandCutToItsBox() {
        val band = SeamBandGeometry(width = 4, rows = 4, seamRowInBand = 2, abovePageHeight = 40)
        val joined = IntArray(16) { it }
        val crop = bandCrop(joined, band, IntRect(1, 1, 3, 3))
        assertEquals(intArrayOf(5, 6, 9, 10).toList(), crop.toList())
    }

    /**
     * The crop keeps the pages' own colours: it is what the reader reads and what a picture engine is sent.
     *
     * Cut from the canvas's luminance instead, a balloon filled with (56, 60, 107) reached the reader as a grey of its
     * luma - 0xFF404040 - which is the same picture only on a page with no colour in it.
     */
    @Test
    fun theCropKeepsThePagesOwnColours() {
        val band = SeamBandGeometry(width = 4, rows = 4, seamRowInBand = 2, abovePageHeight = 40)
        val darkBalloon = 0xFF383C6B.toInt()
        val joined = IntArray(16) { darkBalloon }
        val crop = bandCrop(joined, band, IntRect(1, 1, 3, 3))
        assertEquals(listOf(darkBalloon, darkBalloon, darkBalloon, darkBalloon), crop.toList())
        assertNotEquals(
            "and not a grey of its luma",
            luminanceToArgb(intArrayOf(0x383C6B))[0], crop[0],
        )
    }

    @Test
    fun aCropOutsideItsBandIsRefused() {
        val band = SeamBandGeometry(width = 4, rows = 4, seamRowInBand = 2, abovePageHeight = 40)
        val failed = runCatching { bandCrop(IntArray(16), band, IntRect(0, 0, 5, 2)) }.isFailure
        assertTrue(failed, "a crop that leaves its band is a bug, not a clip")
    }

    /** The line is drawn on the colour the lettering sat on, so the source text underneath it is covered. */
    @Test
    fun theFillIsTheColourAroundTheLettering() {
        // A 5x5 crop: white paper, one dark stroke through the middle.
        val width = 5
        val pixels = IntArray(25) { 0xFFFFFFFF.toInt() }
        for (x in 0 until width) pixels[2 * width + x] = 0xFF101010.toInt()
        assertEquals(0xFFFFFFFF.toInt(), fillColour(pixels, width, 5))
    }

    /**
     * The unit's fill is the balloon's own colour, not a grey of its luma.
     *
     * The fill is what the export draws under a line whose half was not cleaned, and the line's ink is picked against it:
     * a dark balloon measured as a grey of its luma got dark lettering on a dark fill. The band here is the balloon
     * Marwan pointed at - (56, 60, 107) - with one dark stroke through it.
     */
    @Test
    fun theFillIsTheBalloonsOwnColourNotAGreyOfItsLuma() {
        val width = 5
        val darkBalloon = 0xFF383C6B.toInt()
        val pixels = IntArray(25) { darkBalloon }
        for (x in 0 until width) pixels[2 * width + x] = 0xFF101010.toInt()
        val fill = fillColourInArgb(pixels, width, IntRect(0, 0, width, 5))
        assertEquals(darkBalloon, fill, "the balloon's own colour")
        // Its luma is 64, which the old measurement packed as 0xFF404040.
        assertNotEquals("and not a grey of its luma", luminanceToArgb(intArrayOf(64))[0], fill)
    }

    @Test
    fun aCropOfOnePixelIsItsOwnFill() {
        // The crop is luminance and the fill is the colour the export draws: opaque, the same grey. Passed through as it
        // was, a bright fill came out fully transparent and the source lettering showed under the line.
        assertEquals(0xFFFAFAFA.toInt(), fillColour(intArrayOf(250), 1, 1))
    }

    /**
     * A colour sampled from a page is a colour, and it comes from the box it was asked about.
     *
     * The band's first columns were read instead of the box's, and what came back was packed as if it were a luminance:
     * the blue channel of a colour became the grey of the fill. Here the second row carries a different colour, so a
     * sample taken from the wrong rows is a different answer.
     */
    @Test
    fun aPagesOwnColoursAreSampledFromTheBoxAndLeftAlone() {
        val width = 4
        val pixels = IntArray(width * 6) { 0xFF101010.toInt() }
        for (x in 0 until width) pixels[4 * width + x] = 0xFF203040.toInt()

        val box = IntRect(0, 4, 4, 6)

        assertEquals(0xFF203040.toInt(), fillColourInArgb(pixels, width, box), "the box's own rows, as they are")
        assertEquals(0xFF101010.toInt(), fillColourInArgb(pixels, width, IntRect(0, 0, 4, 2)), "and the rows above it")
    }

    /** Composing a patch changes pixels, never the page's shape. */
    @Test
    fun composingAPatchKeepsThePageShape() {
        val page = IntArray(10 * 20) { 0xFF000000.toInt() }
        val patch = SeamPatch(pageRowTop = 8, width = 10, height = 4, pixels = IntArray(40) { 0xFFFF0000.toInt() })
        val composed = composePage(page, 10, 20, patch)
        assertEquals(200, composed.size)
        assertEquals(0xFFFF0000.toInt(), composed[8 * 10 + 0], "the patch lands on its own rows")
        assertEquals(0xFFFF0000.toInt(), composed[11 * 10 + 9])
        assertEquals(0xFF000000.toInt(), composed[7 * 10 + 0], "and nothing outside them")
        assertEquals(0xFF000000.toInt(), composed[12 * 10 + 0])
    }

    @Test
    fun aTransparentPatchPixelLeavesThePageAlone() {
        val page = IntArray(4 * 4) { 0xFF112233.toInt() }
        val patch = SeamPatch(pageRowTop = 0, width = 4, height = 1, pixels = intArrayOf(0, 0xFF445566.toInt(), 0, 0))
        val composed = composePage(page, 4, 4, patch)
        assertEquals(0xFF112233.toInt(), composed[0], "a transparent pixel does not erase the page")
        assertEquals(0xFF445566.toInt(), composed[1])
    }

    @Test
    fun aPatchOutsideItsPageIsRefused() {
        val page = IntArray(4 * 4)
        val patch = SeamPatch(pageRowTop = 3, width = 4, height = 4, pixels = IntArray(16))
        val failed = runCatching { composePage(page, 4, 4, patch) }.isFailure
        assertTrue(failed, "a patch that runs past the page is a bug, not a clip")
    }

    /** The record ties the key, the tight crop, the two patches and the two ignore boxes together. */
    @Test
    fun aRecordCarriesTheKeyTheCropThePatchesAndTheIgnoreBoxes() {
        val band = SeamBandGeometry(width = 10, rows = 8, seamRowInBand = 4, abovePageHeight = 500)
        val joined = IntArray(80)
        for (y in 3..5) for (x in 2..6) joined[y * 10 + x] = 0xFF00FF00.toInt()
        val pages = SeamPage(java.io.File("/tmp/377-072.png"), 10, 800, "072") to
            SeamPage(java.io.File("/tmp/377-073.png"), 10, 800, "073")
        val unit = SeamUnit(pages.first, pages.second, IntRect(2, 2, 7, 6), SeamUnitSource.LINE_BOX)

        val record = buildSeamRecord(key(), unit, band, joined, marginPx = 1, dilateRadiusPx = 0)

        assertEquals(key().canonical(), record.key)
        assertEquals(IntRect(1, 1, 8, 7), record.tight, "the crop is the element plus a one pixel margin")
        assertEquals(8, record.abovePatch.height + record.belowPatch.height, "the two patches cover the band")
        assertEquals(4, record.abovePatch.height)
        assertEquals(496, record.abovePatch.pageRowTop, "the upper page's half is drawn at its last rows")
        assertEquals(0, record.belowPatch.pageRowTop, "the lower page's half starts at its own row 0")
        assertEquals(
            IntRect(2, 498, 7, 500), record.aboveIgnore,
            "the upper page ignores its own last rows: band rows 2..4 are its rows 498..500",
        )
        assertEquals(IntRect(2, 0, 7, 2), record.belowIgnore, "the lower page ignores rows 0..2, which are band rows 4..6")
    }

    @Test
    fun anExportKeepsItsShape() {
        val shape = SeamExportShape(width = 940, height = 1943, comicInfoPageCount = 77)
        assertTrue(checkExportShape(shape, shape).isEmpty())
        val problems = checkExportShape(shape, shape.copy(height = 1950, comicInfoPageCount = 76))
        assertEquals(2, problems.size, problems.toString())
        assertTrue(problems.any { it.contains("height") }, problems.toString())
        assertTrue(problems.any { it.contains("ComicInfo") }, problems.toString())
    }

    @Test
    fun aRetryDoesNotRedoAFinishedSeam() {
        assertEquals(SeamRetry.SKIP_DONE, planSeamRetry(seamDone = true, seamFailedOnce = false, pageCacheHit = false))
        assertEquals(SeamRetry.SKIP_DONE, planSeamRetry(seamDone = true, seamFailedOnce = true, pageCacheHit = true))
    }

    @Test
    fun aPageCacheHitWithNoSeamLayerCallsTheSeamOnly() {
        assertEquals(SeamRetry.RUN_SEAM_ONLY, planSeamRetry(seamDone = false, seamFailedOnce = false, pageCacheHit = true))
    }

    @Test
    fun aSeamIsRetriedOnceAndThenLeftIncomplete() {
        assertEquals(SeamRetry.RUN, planSeamRetry(seamDone = false, seamFailedOnce = false, pageCacheHit = false))
        assertEquals(SeamRetry.LEAVE_INCOMPLETE, planSeamRetry(seamDone = false, seamFailedOnce = true, pageCacheHit = false))
    }
}
