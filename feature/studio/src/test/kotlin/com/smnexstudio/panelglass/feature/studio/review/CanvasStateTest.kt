package com.smnexstudio.panelglass.feature.studio.review

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rule that decides a page turn, and what the view does with each answer: a new page opens at the zoom he left the
 * last one at, at its top; a resize (the keyboard opening, focus mode) keeps the scale and the page point in the middle.
 *
 * Both were one rule before: a page counted as new only when its size differed, so turning to a page of the same size
 * kept the scroll position of the page he came from.
 */
class CanvasStateTest {
    @Test fun aPageTurnedToIsANewPageEvenAtTheSameSize() {
        assertTrue("another page, same size, is still another page", isNewPage(1L, 2L))
        assertFalse("the same page laid out again is not a page turn", isNewPage(2L, 2L))
        assertTrue("the first layout has no page behind it", isNewPage(null, 2L))
    }

    @Test fun aNewPageOfTheSameSizeGoesBackToTheSavedZoomAtTheTop() {
        val canvas = CanvasState(startZoom = 3f)
        canvas.layout(1000, 1500, 1080, 1200, newPage = true)
        assertEquals("the page opens at the zoom he left it at", 3f, canvas.zoom, 0.01f)
        // He scrolls down the page.
        canvas.update(canvas.transform!!.pan(canvas.view!!, -60f, -900f))
        assertTrue("the view moved down the page", canvas.view!!.ty < -100f)

        // The next page is the same size: a page turn, not a resize.
        canvas.layout(1000, 1500, 1080, 1200, newPage = isNewPage(1L, 2L))

        assertEquals("the zoom he left it at is kept", 3f, canvas.zoom, 0.01f)
        assertEquals("and the new page opens at its top", 0f, canvas.view!!.ty, 0.5f)
    }

    @Test fun aResizeKeepsTheScaleAndThePagePointInTheMiddle() {
        val canvas = CanvasState(startZoom = 2f)
        canvas.layout(1000, 1500, 1080, 1200, newPage = true)
        val before = canvas.view!!
        val (cx, cy) = canvas.transform!!.toPage(before, 540f, 600f)

        // The keyboard opens: the canvas is shorter, the page is the same one.
        canvas.layout(1000, 1500, 1080, 800, newPage = isNewPage(7L, 7L))
        val after = canvas.view!!

        assertEquals("the scale is kept", before.scale, after.scale, 0.001f)
        val (ax, ay) = canvas.transform!!.toPage(after, 540f, 400f)
        assertEquals("the same page point is still in the middle", cx, ax, 1f)
        assertEquals(cy, ay, 1f)
    }
}
