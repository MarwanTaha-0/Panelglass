package com.smnexstudio.panelglass.feature.studio.glossary

import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.SeriesLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * The chapters a build hands the plan, one per line and the line's own chapter.
 *
 * The plan reads a list that does not line up with the pairs as no chapter information at all, so a mapping that dropped,
 * doubled or reordered a line would not fail: it would quietly stop a rendering from ever being replaced. And the key it
 * hands over is the chapter the reader would name, not the row id, so a chapter imported again is the same chapter.
 */
class GlossaryChaptersTest {

    private fun line(id: Long, chapter: Long) =
        SeriesLine(id = id, seriesKey = "studio/7", chapterId = chapter, source = "ミナ", target = "مينه")

    private fun chapter(id: Long, number: Float? = null, title: String = "") =
        Chapter(id = id, mangaId = 7, number = number, title = title)

    @Test
    fun everyLineBringsItsOwnChapterInItsOwnOrder() {
        val filed = listOf(line(11, 7), line(12, 7), line(13, 8), line(14, 9))
        val keys = mapOf(7L to "12", 8L to "13", 9L to "14")

        val chapterOf = chapterOfLines(filed, keys)

        assertEquals(listOf("12", "12", "13", "14"), chapterOf)
        assertEquals("the mapping lost or doubled a line", filed.size, chapterOf.size)
    }

    /** A chapter the build could not read still names itself, by the id no other reading can supply. */
    @Test
    fun aChapterWithNoRowIsNamedByItsId() {
        assertEquals(listOf("chapter:9"), chapterOfLines(listOf(line(14, 9)), emptyMap()))
    }

    @Test
    fun twoDifferentNumbersAreTwoDifferentKeys() {
        assertNotEquals(chapter(1, number = 12f).glossaryKey(), chapter(2, number = 12.5f).glossaryKey())
        assertEquals("12", chapter(1, number = 12f).glossaryKey())
        assertEquals("12.5", chapter(1, number = 12.5f).glossaryKey())
    }

    /** A chapter with no printed number is known by its title. */
    @Test
    fun aChapterWithNoNumberIsKnownByItsName() {
        assertEquals("One-shot", chapter(3, number = null, title = "One-shot").glossaryKey())
        assertEquals("One-shot", chapter(3, number = null, title = "  One-shot  ").glossaryKey())
    }

    /** The same chapter imported again - a new row, the same number - is the same chapter to the count. */
    @Test
    fun theSameChapterImportedAgainKeepsItsKey() {
        val first = chapter(11, number = 12f, title = "Chapter 12")
        val importedAgain = chapter(97, number = 12f, title = "Chapter 12")

        assertNotEquals("the test does not import a new row", first.id, importedAgain.id)
        assertEquals(first.glossaryKey(), importedAgain.glossaryKey())
    }

    /** A duplicate of a chapter carries the same number and is the same chapter to the count. */
    @Test
    fun aDuplicateOfAChapterKeepsItsKey() {
        assertEquals(chapter(11, number = 12f).glossaryKey(), chapter(12, number = 12f).glossaryKey())
        assertEquals(
            chapter(11, number = null, title = "Extra").glossaryKey(),
            chapter(12, number = null, title = "Extra").glossaryKey(),
        )
    }

    /** The key does not move when the row does. */
    @Test
    fun theKeyDoesNotChangeWhenTheIdDoes() {
        val before = chapter(11, number = 12f).glossaryKey()
        val after = chapter(11, number = 12f).copy(id = 500).glossaryKey()

        assertEquals(before, after)
    }
}
