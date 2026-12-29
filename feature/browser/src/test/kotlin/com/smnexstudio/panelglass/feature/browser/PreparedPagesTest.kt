package com.smnexstudio.panelglass.feature.browser

import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Patch
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The pages prepare-ahead keeps for the screen: where a whole-page patch lands on the image drawn on screen, which
 * patches are left out, and how much is kept.
 */
class PreparedPagesTest {

    /** A patch at 25%/50% of its image, 10% wide and 5% tall. */
    private fun patch(bytes: Int = 8) = Patch(25f, 50f, 10f, 5f, ByteArray(bytes))

    @Test
    fun aPreparedPatchIsPlacedByItsShareOfTheImageDrawnOnScreen() {
        // The page image is drawn from y = -100 to 1900 in the viewport: 2000 px tall, 1000 wide.
        val image = IntRect(0, -100, 1000, 1900)
        assertEquals(IntRect(250, 900, 350, 1000), preparedRect(patch(), image))
    }

    @Test
    fun theSamePatchFollowsTheImageAtAnotherZoom() {
        // Zoomed in, the image is twice the size on screen; the patch keeps its share of it, not its pixel count.
        val image = IntRect(-200, -300, 1800, 3700)
        assertEquals(IntRect(300, 1700, 500, 1900), preparedRect(patch(), image))
    }

    @Test
    fun aPatchUnderAFloatingControlIsLeftOut() {
        val rect = IntRect(250, 900, 350, 1000)
        // A page control floating over the middle of the patch.
        assertTrue(preparedUnderControl(rect, listOf(IntRect(200, 850, 400, 1000))))
        // A control elsewhere on the page leaves it alone.
        assertFalse(preparedUnderControl(rect, listOf(IntRect(0, 0, 1000, 120))))
    }

    @Test
    fun aPageThatPreparedNothingIsStillPrepared() {
        val pages = PreparedPages()
        pages.put("p1.jpg", emptyList())
        // "Translated, nothing to letter" is an answer: the screen must not read it as "never prepared".
        assertEquals(emptyList<Patch>(), pages.get("p1.jpg"))
        assertEquals(listOf("p1.jpg"), pages.identities())
        assertNull(pages.get("p2.jpg"))
    }

    @Test
    fun theOldestPageGoesWhenTheBudgetIsSpent() {
        // Room for one page of patches only: the one he is closest to is the one kept.
        val pages = PreparedPages(budgetBytes = 100)
        pages.put("p1.jpg", listOf(patch(60)))
        pages.put("p2.jpg", listOf(patch(60)))
        assertEquals(listOf("p2.jpg"), pages.identities())
    }

    /**
     * A page the budget takes is reported, so the mark that says it is prepared goes with its patches.
     *
     * The mark is what keeps the reader from paying for a page twice; left behind when the patches were dropped, it
     * makes the reader wait for bubbles that are not there any more.
     */
    @Test
    fun anEvictedPageIsReported() {
        val evicted = mutableListOf<String>()
        val pages = PreparedPages(budgetBytes = 100) { evicted += it }
        pages.put("p1.jpg", listOf(patch(60)))
        pages.put("p2.jpg", listOf(patch(60)))
        assertEquals(listOf("p2.jpg"), pages.identities())
        assertEquals(listOf("p1.jpg"), evicted)
    }

    @Test
    fun thePageInHandIsKeptEvenWhenItAloneIsOverBudget() {
        val pages = PreparedPages(budgetBytes = 10)
        pages.put("p1.jpg", listOf(patch(60)))
        assertEquals(listOf("p1.jpg"), pages.identities())
    }

    @Test
    fun clearingForgetsEveryPage() {
        val pages = PreparedPages()
        pages.put("p1.jpg", listOf(patch()))
        pages.put("p2.jpg", listOf(patch()))
        pages.clear()
        assertTrue(pages.identities().isEmpty())
    }
}
