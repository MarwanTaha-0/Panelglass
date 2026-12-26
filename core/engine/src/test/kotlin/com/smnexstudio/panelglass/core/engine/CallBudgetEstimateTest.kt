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
        // 10 pages × 10 bubbles = 100 items, all pictures. A call carries at most 8 crops, so a ten-bubble page is two
        // calls: twenty for the ten pages, each with its own prompt and its own reply ceiling.
        val cost = CallBudget.estimatePages(10, readsCrops = true)
        assertEquals(100, cost.images)
        assertEquals(20, cost.calls)
        assertEquals(100 * CallBudget.TOKENS_PER_ITEM + 100 * CallBudget.TOKENS_PER_IMAGE + 20 * CallBudget.TOKENS_PER_CALL, cost.inputTokens)
        assertEquals(20 * (300 + 5 * 120), cost.outputTokens)
    }

    /**
     * A page is its own call, because the pipeline sends each page's bubbles in their own request (`immediate = true`).
     * A chapter of twenty pages used to read as four calls, and a paid engine bills the twenty.
     */
    @Test fun everyPageIsItsOwnCall() {
        assertEquals(20, CallBudget.estimatePages(CallBudget.PAGES_PER_CHAPTER, readsCrops = false).calls)
    }

    /**
     * And a page a vision engine reads is as many calls as its bubbles need, eight crops to a call: the estimate used to
     * count one call a page and one page's reply ceiling, which halved both for an ordinary ten-bubble page.
     */
    @Test fun aPageWithMoreBubblesThanACallCarriesIsMoreThanOneCall() {
        val ten = CallBudget.estimatePages(1, readsCrops = true, regionsPerPage = 10)
        assertEquals(2, ten.calls)
        assertEquals(2 * (300 + 5 * 120), ten.outputTokens)
        val eight = CallBudget.estimatePages(1, readsCrops = true, regionsPerPage = 8)
        assertEquals(1, eight.calls)
        assertTrue(ten.totalTokens > eight.totalTokens, "two calls must not be charged as one")
        // Twenty pages of ten bubbles are forty calls, not twenty.
        assertEquals(40, CallBudget.estimatePages(CallBudget.PAGES_PER_CHAPTER, readsCrops = true).calls)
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
        assertEquals(10, cost.calls) // one call a page
        assertEquals(100 * CallBudget.TOKENS_PER_ITEM + 10 * CallBudget.TOKENS_PER_CALL, cost.inputTokens)
    }

    /** The reply is billed too, and the sheet shows it: the estimate has always computed it. */
    @Test fun theRepliesTokensArePartOfTheEstimate() {
        val cost = CallBudget.estimatePages(10, readsCrops = false)
        assertEquals(10 * (300 + CallBudget.REGIONS_PER_PAGE * 120), cost.outputTokens)
        assertEquals(cost.inputTokens + cost.outputTokens, cost.totalTokens)
    }

    @Test fun theSamePagesCostMoreWithPictures() {
        assertTrue(CallBudget.estimatePages(10, true).totalTokens > CallBudget.estimatePages(10, false).totalTokens)
        assertTrue(CallBudget.estimatePages(20, true).inputTokens > CallBudget.estimatePages(10, true).inputTokens)
    }
}
