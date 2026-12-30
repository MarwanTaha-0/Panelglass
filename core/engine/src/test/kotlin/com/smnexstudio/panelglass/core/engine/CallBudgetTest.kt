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

    @Test fun aSeamWaitingBehindItsPageKeepsOneItemSlot() {
        // Sixty bubbles and the unit that rides last: the call takes 59, so the unit is in the next call with the last
        // bubble instead of a call of its own.
        assertEquals(59, CallBudget.take(61, reserveItems = 1, isImage = { false }))
        assertEquals(1, CallBudget.take(1, reserveItems = 1, isImage = { false }))
    }

    @Test fun aSeamKeepsOnePictureSlotToo() {
        // Eight crops fill a call; one slot is kept for the unit, which is itself a crop.
        assertEquals(7, CallBudget.take(20, reserveImages = 1, isImage = { true }))
        // Nothing to reserve means the cap is the cap.
        assertEquals(8, CallBudget.take(20) { true })
    }

    @Test fun aReservationNeverStallsTheCall() {
        // Even with the whole call reserved, a non-empty lane still makes progress.
        assertEquals(1, CallBudget.take(5, reserveItems = CallBudget.MAX_ITEMS, isImage = { false }))
        assertEquals(1, CallBudget.take(5, reserveImages = CallBudget.MAX_IMAGES, isImage = { true }))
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
