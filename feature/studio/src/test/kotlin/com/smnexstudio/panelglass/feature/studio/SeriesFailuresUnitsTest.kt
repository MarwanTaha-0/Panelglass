package com.smnexstudio.panelglass.feature.studio

import com.smnexstudio.panelglass.core.data.db.FailedPageRow
import com.smnexstudio.panelglass.core.data.db.UnfinishedSeamRow
import com.smnexstudio.panelglass.core.model.StudioIgnoredPages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The series' unfinished items: a unit that has no line is one of them, and it leaves with the page it sits on.
 *
 * A unit is not a page and is not retried with one, so the two lists stay apart - but the count the sheet and the bar say
 * is about everything left to do, and a unit on a page he accepted is answered by that acceptance.
 */
class SeriesFailuresUnitsTest {
    private fun page(id: Long, chapter: Long, index: Int) =
        FailedPageRow(chapterId = chapter, pageId = id, chapterNumber = 12f, pageIndex = index, file = "p/$id.png")

    private fun unit(host: Long, chapter: Long, id: String = "seam:$host") = UnfinishedSeamRow(
        id = host, unitId = id, chapterId = chapter, hostPageId = host, chapterNumber = 12f,
        hostIndex = 0, belowIndex = 1, hostFile = "p/$host.png",
    )

    @Test
    fun aUnitCountsAndIsListedApartFromThePages() {
        val failures = seriesFailures(listOf(page(1, 7, 0)), listOf(unit(1, 7)), StudioIgnoredPages())

        assertEquals("two items are left to do: one page and one unit", 2, failures.count)
        assertEquals("one page", 1, failures.pages.size)
        assertEquals("one unit", 1, failures.units.size)
        assertEquals("the batch is built from pages only", setOf(1L), failures.of(7))
    }

    /** A chapter whose only unfinished item is a join is still a chapter in the list, in its own place in the series. */
    @Test
    fun aChapterWithOnlyAUnitKeepsItsPlace() {
        val failures = seriesFailures(
            listOf(
                FailedPageRow(chapterId = 7, pageId = 1, chapterNumber = 12f, pageIndex = 0, chapterSort = 0),
                FailedPageRow(chapterId = 9, pageId = 3, chapterNumber = 14f, pageIndex = 0, chapterSort = 2),
            ),
            listOf(
                UnfinishedSeamRow(
                    id = 2, unitId = "seam:2", chapterId = 8, hostPageId = 2, chapterNumber = 13f,
                    hostIndex = 0, belowIndex = 1, hostFile = "p/2.png", chapterSort = 1,
                ),
            ),
            StudioIgnoredPages(),
        )

        assertEquals("the chapter with only a unit sits between the two that have pages", listOf(7L, 8L, 9L), failures.chapterOrder)
    }

    @Test
    fun aUnitOnAnAcceptedPageIsAnsweredToo() {
        val ignored = StudioIgnoredPages(mapOf(7L to listOf(1L)))
        val failures = seriesFailures(listOf(page(1, 7, 0)), listOf(unit(1, 7)), ignored)

        assertTrue("the page he accepted answers the join it hosts", failures.isEmpty)
    }
}
