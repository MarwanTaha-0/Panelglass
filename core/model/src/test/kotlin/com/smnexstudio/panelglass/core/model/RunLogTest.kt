package com.smnexstudio.panelglass.core.model

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The lines a Studio run keeps for the share row: the newest, with the clock beside each one. */
class RunLogTest {

    @AfterEach fun tearDown() = RunLog.clear()

    @Test fun theNewestLinesAreTheOnesKept() {
        for (i in 1..RunLog.MAX_LINES + 5) RunLog.add("line $i")
        val kept = RunLog.snapshot()
        assertEquals(RunLog.MAX_LINES, kept.size)
        assertTrue(kept.first().endsWith("  line 6"), "the oldest lines are the ones dropped: ${kept.first()}")
        assertTrue(kept.last().endsWith("  line ${RunLog.MAX_LINES + 5}"), "the newest line is kept: ${kept.last()}")
    }

    @Test fun everyLineCarriesItsTime() {
        RunLog.add("clean 800x1200 bubbles=3 ms=120")
        val line = RunLog.snapshot().single()
        // "HH:mm:ss.SSS" and two spaces, then the run's own line untouched.
        assertTrue(Regex("""^\d\d:\d\d:\d\d\.\d{3}  clean 800x1200 bubbles=3 ms=120$""").matches(line), line)
    }

    @Test fun clearingLeavesNothingToShare() {
        RunLog.add("line")
        RunLog.clear()
        assertEquals(emptyList<String>(), RunLog.snapshot())
    }
}
