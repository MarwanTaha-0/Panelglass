package com.smnexstudio.panelglass.feature.browser

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The chapter's page list as the in-page bridge sends it, and the junk that must not become one. */
@RunWith(RobolectricTestRunner::class)
class ChapterPagesTest {

    @Test fun theChapterListKeepsItsDocumentOrder() {
        val reply = "\"[\\\"https://cdn.example/01.jpg\\\",\\\"https://cdn.example/02.jpg\\\",\\\"canvas#0\\\"]\""
        assertEquals(
            listOf("https://cdn.example/01.jpg", "https://cdn.example/02.jpg", "canvas#0"),
            parseChapterPages(reply),
        )
    }

    @Test fun anEmptyChapterIsAnEmptyList() {
        assertEquals(emptyList<String>(), parseChapterPages("\"[]\""))
    }

    @Test fun aNullReplyFromThePageIsAnEmptyList() {
        assertEquals(emptyList<String>(), parseChapterPages("null"))
    }

    @Test fun junkIsDroppedRatherThanTrusted() {
        assertEquals(emptyList<String>(), parseChapterPages("not json"))
        assertEquals(emptyList<String>(), parseChapterPages("\"{}\""))
    }

    /**
     * The bare array, which is what a call that does not stringify hands back.
     *
     * This is the shape the page-list call actually received in the published build: evaluateJavascript returns the
     * array's own JSON text, the parser expected a quoted string, and every chapter read as one with no pages. The
     * parser takes both shapes now, so the mistake cannot silence the page list again.
     */
    @Test fun theBareArrayIsReadToo() {
        val reply = "[\"https://cdn.example/01.jpg\",\"canvas#0\"]"
        assertEquals(
            listOf("https://cdn.example/01.jpg", "canvas#0"),
            parseChapterPages(reply),
        )
    }

    @Test fun blankEntriesAreDropped() {
        val reply = "\"[\\\"https://cdn.example/01.jpg\\\",\\\"\\\",\\\"  \\\"]\""
        assertEquals(listOf("https://cdn.example/01.jpg"), parseChapterPages(reply))
    }
}
