package com.smnexstudio.panelglass.feature.studio.glossary

import com.smnexstudio.panelglass.core.model.SeriesLine
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The chapters a build hands the plan, one per line and the line's own.
 *
 * The plan turns its chapter rules off when that list does not line up with the pairs, so a mapping that dropped,
 * doubled or reordered a line would not fail: it would quietly let one chapter's phrasing replace the series' word.
 * This holds the mapping the builder really calls.
 */
class GlossaryChaptersTest {

    private fun line(id: Long, chapter: Long) =
        SeriesLine(id = id, seriesKey = "studio/7", chapterId = chapter, source = "ミナ", target = "مينه")

    @Test
    fun everyLineBringsItsOwnChapterInItsOwnOrder() {
        val filed = listOf(line(11, 7), line(12, 7), line(13, 8), line(14, 9))

        assertEquals(listOf(7L, 7L, 8L, 9L), chapterOfLines(filed))
        assertEquals("the mapping lost or doubled a line", filed.size, chapterOfLines(filed).size)
    }

    /** The line's own chapter, not its row: the two numbers are different, and the plan reads the chapter. */
    @Test
    fun theChapterIsTheLinesChapterAndNotItsRow() {
        assertEquals(listOf(8L), chapterOfLines(listOf(line(11, 8))))
    }
}
