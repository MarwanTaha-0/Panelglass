package com.smnexstudio.panelglass.core.engine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The cost cap: a call may carry 60 text items or 8 crops, whichever runs out first, and a page is split so every
 * item lands in exactly one call. Without the picture cap a page of 60 bubbles went to Gemini as one request holding
 * 60 images.
 */
class CallBudgetTest {

    @Test fun aCallCarriesSixtyTextItems() {
        assertEquals(60, CallBudget.take(200) { false })
        assertEquals(5, CallBudget.take(5) { false })
        assertEquals(0, CallBudget.take(0) { false })
    }

    @Test fun picturesAreCappedPerCall() {
        assertEquals(8, CallBudget.take(200) { true })
        assertEquals(3, CallBudget.take(3) { true })
        // A page whose items are all crops goes as calls of eight, whatever the item cap says.
        assertEquals(listOf(8, 8, 4), CallBudget.plan(20) { true })
    }

    @Test fun aCallNeverStallsOnItsFirstItem() {
        // One crop is one call, even when it is the item the picture cap would have refused.
        assertEquals(1, CallBudget.take(1) { true })
    }

    @Test fun theSeamItemRidesWithThePageItBelongsTo() {
        // Fifty-nine bubbles and the unit queued right behind them: the call takes sixty, not fifty-nine and then a
        // call of its own for one line.
        assertEquals(60, CallBudget.take(60, seamAt = 59, isImage = { false }))
        // The unit is the last of the sixty, so the call is full: it is taken as it is.
        assertEquals(60, CallBudget.take(60, seamAt = 60, isImage = { false }))
    }

    @Test fun aFullCallLeavesTheSeamForTheNextOne() {
        // Sixty bubbles fill the call by themselves; the unit behind them cannot join without going over the cap.
        assertEquals(60, CallBudget.take(61, seamAt = 60, isImage = { false }))
        // Eight pictures fill it too, and the unit is a picture.
        assertEquals(8, CallBudget.take(20, seamAt = 8, isImage = { true }))
    }

    @Test fun aSeamThatIsNotNextIsNotPulledIn() {
        // Only the item at the boundary is a candidate: a unit further down the lane waits its turn.
        assertEquals(60, CallBudget.take(80, seamAt = 70, isImage = { false }))
        assertEquals(60, CallBudget.take(80) { false })
    }

    @Test fun everyItemIsPlannedExactlyOnce() {
        for (items in listOf(0, 1, 7, 8, 9, 59, 60, 61, 120)) {
            for (firstImages in listOf(0, 3, 8, 12, items)) {
                val isImage = { i: Int -> i < firstImages }
                val plan = CallBudget.plan(items, isImage)
                assertEquals(items, plan.sum(), "items=$items images=$firstImages plan=$plan")
                assertTrue(plan.all { it in 1..CallBudget.MAX_ITEMS }, "plan=$plan")
                // No call holds more than the picture cap.
                var done = 0
                for (take in plan) {
                    val pictures = (done until done + take).count(isImage)
                    assertTrue(pictures <= CallBudget.MAX_IMAGES, "a call of $take holds $pictures pictures")
                    done += take
                }
            }
        }
    }
}
