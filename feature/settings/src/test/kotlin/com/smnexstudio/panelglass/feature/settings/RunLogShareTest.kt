package com.smnexstudio.panelglass.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/** What Settings › Studio writes when the run's log is shared: the header, the lines, and a name to tell two apart. */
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

    @Test fun theFileNameCarriesTheMinuteItWasWritten() {
        assertEquals("panelglass-run-2026-12-16-0645.txt", RunLogShare.fileName(LocalDateTime.of(2026, 12, 16, 6, 45)))
        assertTrue(RunLogShare.fileName().startsWith("panelglass-run-"))
    }
}
