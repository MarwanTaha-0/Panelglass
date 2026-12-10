package com.smnexstudio.panelglass.feature.studio.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The arithmetic behind a scroll that stops between rows.
 *
 * A stop that lands anywhere else cuts a card in half, so the numbers that decide where a stop may go are checked here
 * rather than only looked at in a picture: a capture shows one position, these show every one.
 */
class SheetRowsTest {
    @Test
    fun aStopPutsARowEdgeAtTheFootOfTheViewportAndNeverInsideARow() {
        val rows = SheetRows()
        rows.record(300f)
        rows.record(600f)
        // A viewport of 500 can hold the 300 edge only by scrolling backwards, which a list cannot do. The start and the
        // end of the list are stops of their own, so the sheet can come to rest at either.
        assertEquals(listOf(0, 100, 400), rows.positions(viewport = 500, max = 400))
    }

    @Test
    fun theEndOfTheListSaysThereIsNothingMore() {
        assertEquals(true, sheetSaysThereIsMore(scrollValue = 0, maxValue = 1205))
        assertEquals(true, sheetSaysThereIsMore(scrollValue = 1204, maxValue = 1205))
        // At the end there is nowhere left to go, so the sheet must not ask the reader to keep going.
        assertEquals(false, sheetSaysThereIsMore(scrollValue = 1205, maxValue = 1205))
        // Content shorter than its sheet never scrolls and never has more below it.
        assertEquals(false, sheetSaysThereIsMore(scrollValue = 0, maxValue = 0))
    }

    @Test
    fun theTopEdgeIsDrawnOnlyOnceTheListHasMoved() {
        // A sheet at its start is showing everything from its first row, so an edge there would claim a cut that is not
        // there. One pixel of scroll is enough for the first row to be partly hidden.
        assertEquals(false, sheetHidesSomethingAbove(0))
        assertEquals(true, sheetHidesSomethingAbove(1))
    }

    @Test
    fun theSameRowRecordedTwiceCountsOnce() {
        val rows = SheetRows()
        rows.record(300f)
        rows.record(300.2f)
        rows.record(600f)
        assertEquals(listOf(0, 100, 400), rows.positions(viewport = 500, max = 400))
    }

    @Test
    fun theShadowGoesUnderTheLastWholeRowAndNotAtTheFootOfACutOne() {
        val rows = SheetRows()
        rows.record(300f)
        rows.record(600f)
        // Scrolled to 100 the viewport ends at 600, which is the second edge; the shadow belongs on it.
        assertEquals(600f, rows.lastEdgeInside(scroll = 100, viewport = 500))
        // Scrolled to 150 it ends at 650, still under the same row rather than floating mid-card.
        assertEquals(600f, rows.lastEdgeInside(scroll = 150, viewport = 500))
        // Before the first edge there is no whole row to hang it under.
        assertNull(rows.lastEdgeInside(scroll = 0, viewport = 200))
    }
}
