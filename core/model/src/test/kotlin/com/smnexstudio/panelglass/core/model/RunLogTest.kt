package com.smnexstudio.panelglass.core.model

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The lines a Studio run keeps for the share row: the newest, with the clock beside each one. */
class RunLogTest {

    @After fun tearDown() = RunLog.clear()

    @Test fun theNewestLinesAreTheOnesKept() {
        for (i in 1..RunLog.MAX_LINES + 5) RunLog.add("line $i")
        val kept = RunLog.snapshot()
        assertEquals(RunLog.MAX_LINES, kept.size)
        assertTrue("the oldest lines are the ones dropped", kept.first().endsWith("  line 6"))
        assertTrue("the newest line is kept", kept.last().endsWith("  line ${RunLog.MAX_LINES + 5}"))
    }

    @Test fun everyLineCarriesItsTime() {
        RunLog.add("clean 800x1200 bubbles=3 ms=120")
        val line = RunLog.snapshot().single()
        // "HH:mm:ss.SSS" and two spaces, then the run's own line untouched.
        assertTrue(line, Regex("""^\d\d:\d\d:\d\d\.\d{3}  clean 800x1200 bubbles=3 ms=120$""").matches(line))
    }

    @Test fun clearingLeavesNothingToShare() {
        RunLog.add("line")
        RunLog.clear()
        assertEquals(emptyList<String>(), RunLog.snapshot())
    }
}
