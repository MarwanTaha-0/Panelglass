package com.smnexstudio.panelglass.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What Settings › Studio writes when the run's log is shared: the header, the lines, and one file that never grows. */
class RunLogShareTest {

    @Test fun theFileCarriesTheHeaderAndThenTheLinesAsTheyWereWritten() {
        val text = RunLogShare.text(
            header = listOf("Panelglass 0.8.14", "Android 15 (SDK 35)"),
            lines = listOf("12:00:00.000  clean 800x1200 bubbles=3 ms=120", "12:00:01.000  chapter 7 pages=20"),
        )
        assertEquals(
            listOf(
                "Panelglass 0.8.14",
                "Android 15 (SDK 35)",
                "",
                "---- the run's lines ----",
                "",
                "12:00:00.000  clean 800x1200 bubbles=3 ms=120",
                "12:00:01.000  chapter 7 pages=20",
                "",
            ).joinToString("\n"),
            text,
        )
    }

    /** The name does not change with the clock: a second share has to replace the first, not add to it. */
    @Test fun theNameCarriesNoTime() {
        assertEquals("panelglass-run.txt", RunLogShare.FILE_NAME)
        assertTrue("no digits of a date in the name", RunLogShare.FILE_NAME.none { it.isDigit() })
    }
}
