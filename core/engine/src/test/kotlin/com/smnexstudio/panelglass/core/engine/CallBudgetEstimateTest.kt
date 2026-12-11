package com.smnexstudio.panelglass.core.engine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The pre-run estimate shown in the batch sheet: calls, pictures and input tokens for a chapter count, before anything
 * is detected or sent. The bubble count per page is an assumption, so only the arithmetic is asserted here.
 */
class CallBudgetEstimateTest {

    @Test fun noPagesIsNoCost() {
        val cost = CallBudget.estimatePages(0, readsCrops = true)
        assertEquals(0, cost.calls)
        assertEquals(0, cost.totalTokens)
    }

    @Test fun aVisionEnginePaysForOnePicturePerBubble() {
        // 10 pages × 10 bubbles = 100 items, all pictures: 13 calls of eight crops.
        val cost = CallBudget.estimatePages(10, readsCrops = true)
        assertEquals(100, cost.images)
        assertEquals(13, cost.calls)
        assertEquals(100 * CallBudget.TOKENS_PER_ITEM + 100 * CallBudget.TOKENS_PER_IMAGE + 13 * CallBudget.TOKENS_PER_CALL, cost.inputTokens)
        assertEquals(13 * 300 + 100 * 120, cost.outputTokens)
    }

    /**
     * The batch sheet counts chapters, and one chapter is [CallBudget.PAGES_PER_CHAPTER] pages. The estimate it shows for
     * one chapter is therefore this, not a single page's ten bubbles: the unit is the bug this holds.
     */
    @Test fun oneChapterIsTwentyPagesOfBubbles() {
        val oneChapter = CallBudget.estimatePages(CallBudget.PAGES_PER_CHAPTER, readsCrops = true)
        assertEquals(CallBudget.PAGES_PER_CHAPTER * CallBudget.REGIONS_PER_PAGE, oneChapter.images)
        assertTrue(oneChapter.images >= 100, "one chapter must not read as one page: ${oneChapter.images} pictures")
    }

    @Test fun aTextEnginePaysForNoPictures() {
        val cost = CallBudget.estimatePages(10, readsCrops = false)
        assertEquals(0, cost.images)
        assertEquals(2, cost.calls) // 100 text items: two calls of sixty.
        assertEquals(100 * CallBudget.TOKENS_PER_ITEM + 2 * CallBudget.TOKENS_PER_CALL, cost.inputTokens)
    }

    @Test fun theSamePagesCostMoreWithPictures() {
        assertTrue(CallBudget.estimatePages(10, true).totalTokens > CallBudget.estimatePages(10, false).totalTokens)
        assertTrue(CallBudget.estimatePages(20, true).inputTokens > CallBudget.estimatePages(10, true).inputTokens)
    }
}
