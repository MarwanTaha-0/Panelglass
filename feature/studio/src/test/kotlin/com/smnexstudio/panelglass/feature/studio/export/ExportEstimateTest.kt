package com.smnexstudio.panelglass.feature.studio.export

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * The figure the export's free-space check and its "needs about X" line are both built on.
 *
 * It has to be a figure the export fits inside. A page that has not been cleaned yet used to be counted as twice its
 * original file, which only holds when the original is already a PNG: the pages this app is given are usually JPEG or
 * WebP, and the cleaned page it writes is several times larger than that source, so the check could pass on a quarter of
 * what the export was about to write.
 */
class ExportEstimateTest {
    /** A 1600 x 2400 page: the shape a scanlated chapter arrives in. */
    private val pageW = 1600
    private val pageH = 2400

    @Test fun aCleanLayerOnDiskIsTheMeasureItself() {
        val clean = 2_500_000L
        assertEquals(clean, estimateExportBytes(clean, pageW, pageH, sourceBytes = 300_000L, jpeg = false))
        // The pixels say nothing here: the file that will be compressed is already written.
        assertEquals(clean, estimateExportBytes(clean, 0, 0, sourceBytes = 300_000L, jpeg = false))
    }

    @Test fun anUncleanedJpegPageIsCountedByItsPixelsNotByItsSource() {
        val source = 300_000L
        val png = estimateExportBytes(null, pageW, pageH, source, jpeg = false)
        assertEquals(3_840_000L, png)
        // The old figure was twice the source - a quarter of what was about to be written.
        assertEquals(600_000L, source * 2)
        // JPEG keeps the divisor the estimate has always used.
        assertEquals(png / 3, estimateExportBytes(null, pageW, pageH, source, jpeg = true))
    }

    @Test fun aRowWithNoDimensionsFallsBackToItsSource() {
        assertEquals(600_000L, estimateExportBytes(null, 0, 0, sourceBytes = 300_000L, jpeg = false))
        assertEquals(200_000L, estimateExportBytes(null, 0, 0, sourceBytes = 300_000L, jpeg = true))
    }

    @Test fun aPageTooSmallToMeasureStillAsksForRoom() {
        assertEquals(64L * 1024, pngEstimate(0, 0))
        assertEquals(64L * 1024, pngEstimate(1, 1))
    }

    @Test fun aLongStripIsCountedByItsPixels() {
        // 800 x 12000: a webtoon chapter's page, which a width-based guess would get wrong by a factor of fifteen.
        assertEquals(9_600_000L, pngEstimate(800, 12_000))
    }
}
