package com.smnexstudio.panelglass.core.ocr.seam

import com.smnexstudio.panelglass.core.model.IntRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The page side of a seam unit: a page that carries a seam's text gives that box up at every region source, and nothing
 * else on it changes.
 */
class SeamRegionPlanTest {

    private val seamBox = IntRect(40, 300, 180, 360)

    @Test
    fun nothingToIgnoreKeepsEveryRegion() {
        val regions = listOf(IntRect(0, 0, 100, 40), IntRect(200, 500, 300, 540))
        val plan = planSeamExclusion(regions, emptyList(), mergeSlackPx = 4)
        assertEquals("a page with no seam keeps every region", listOf(0, 1), plan.kept)
        assertTrue("nothing is the seam's own", plan.owned.isEmpty())
        assertTrue("nothing bailed out", plan.bailedOut.isEmpty())
        assertFalse("no seam text was merged", plan.seamTextMerged)
    }

    @Test
    fun theSeamBoxItselfIsTheOnlyRegionGivenUp() {
        val regions = listOf(
            IntRect(0, 0, 100, 40),
            IntRect(45, 305, 175, 355),
            IntRect(200, 500, 300, 540),
        )
        val plan = planSeamExclusion(regions, listOf(seamBox), mergeSlackPx = 4)
        assertEquals("the page keeps the two regions around it", listOf(0, 2), plan.kept)
        assertEquals("the box inside the seam's own is the unit's text", listOf(1), plan.owned)
        assertTrue("nothing bailed out", plan.bailedOut.isEmpty())
    }

    @Test
    fun aRegionOneSlackBeyondTheBoxIsStillTheSeams() {
        val regions = listOf(IntRect(40, 296, 180, 364))
        val plan = planSeamExclusion(regions, listOf(seamBox), mergeSlackPx = 4)
        assertTrue("a region inside the slack is the seam's text", plan.kept.isEmpty())
        assertEquals("it is given up", listOf(0), plan.owned)
        assertFalse("no bail-out", plan.seamTextMerged)
    }

    @Test
    fun aRegionThatReachesPastTheSlackIsKeptAndBailsOut() {
        val regions = listOf(IntRect(40, 300, 180, 420))
        val plan = planSeamExclusion(regions, listOf(seamBox), mergeSlackPx = 4)
        assertEquals("the page keeps it: it holds a line that is not the seam's", listOf(0), plan.kept)
        assertTrue("it is not given up", plan.owned.isEmpty())
        assertEquals("it bails the unit out", listOf(0), plan.bailedOut)
        assertTrue("the caller must drop the seam unit", plan.seamTextMerged)
    }

    @Test
    fun aPageWithOnlyTheSeamTextSendsNothing() {
        val regions = listOf(IntRect(50, 310, 170, 350))
        val plan = planSeamExclusion(regions, listOf(seamBox), mergeSlackPx = 4)
        assertTrue("the page's request is empty", plan.kept.isEmpty())
        assertEquals("the seam carries it", listOf(0), plan.owned)
    }

    @Test
    fun twoSeamsOnOnePageAreBothGivenUp() {
        val lower = IntRect(40, 900, 180, 960)
        val regions = listOf(
            IntRect(45, 305, 175, 355),
            IntRect(100, 600, 200, 640),
            IntRect(45, 905, 175, 955),
        )
        val plan = planSeamExclusion(regions, listOf(seamBox, lower), mergeSlackPx = 4)
        assertEquals("the middle region is the page's own", listOf(1), plan.kept)
        assertEquals("both seam boxes are given up", listOf(0, 2), plan.owned)
        assertFalse("nothing bailed out", plan.seamTextMerged)
    }

    @Test
    fun readingOrderSurvivesTheExclusion() {
        val regions = listOf(
            IntRect(45, 305, 175, 355),
            IntRect(200, 100, 300, 140),
            IntRect(200, 500, 300, 540),
        )
        val plan = planSeamExclusion(regions, listOf(seamBox), mergeSlackPx = 4)
        assertEquals("what the page keeps keeps its order", listOf(1, 2), plan.kept)
    }
}
