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
        // A viewport of 500 can hold the 300 edge only by scrolling backwards, which a list cannot do.
        assertEquals(listOf(100), rows.positions(viewport = 500, max = 400))
    }

    @Test
    fun theSameRowRecordedTwiceCountsOnce() {
        val rows = SheetRows()
        rows.record(300f)
        rows.record(300.2f)
        rows.record(600f)
        assertEquals(listOf(100), rows.positions(viewport = 500, max = 400))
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
