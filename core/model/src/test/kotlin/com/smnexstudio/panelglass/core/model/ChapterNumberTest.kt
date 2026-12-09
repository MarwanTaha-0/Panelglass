package com.smnexstudio.panelglass.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * Chapter numbers as Mihon's folders and ComicInfo files carry them, and the order they put chapters in. The names
 * here are the shapes Mihon writes on disk (`Chapter 12`, `12_ab12f3`, `C1_Chapter 12`), not invented titles.
 */
class ChapterNumberTest {

    @Test fun aNumberNormalisesSoTrailingZerosAndPaddingDoNotMatter() {
        assertEquals(12f, ChapterNumber.number("12"))
        assertEquals(12f, ChapterNumber.number("012"))
        assertEquals(12.5f, ChapterNumber.number("12.50"))
        assertEquals(12f, ChapterNumber.number("Ch.12"))
        assertEquals(12f, ChapterNumber.number("#12"))
        assertNull(ChapterNumber.number("12a"), "Mihon ignores a number it cannot read as one")
        assertNull(ChapterNumber.number("  "))
    }

    @Test fun comicInfoNumberBeatsTheFolderName() {
        assertEquals(4f, ChapterNumber.parse("4", "Chapter 9"))
        assertEquals(4f, ChapterNumber.parse("4", "Extra"))
    }

    @Test fun theNumberComesFromAnyUsualChapterName() {
        assertEquals(12f, ChapterNumber.parse(null, "Ch.12"))
        assertEquals(12.5f, ChapterNumber.parse(null, "Chapter 12.5 - The match"))
        assertEquals(67f, ChapterNumber.parse(null, "c067"))
        assertEquals(66f, ChapterNumber.parse(null, "第66話"))
        assertEquals(12.5f, ChapterNumber.parse(null, "Vol.1 Ch.12.5"))
        assertEquals(66f, ChapterNumber.parse(null, "66"))
        assertEquals(1100f, ChapterNumber.parse(null, "One Piece ch1100.cbz"))
    }

    @Test fun mihonsHashSuffixIsNotTheNumber() {
        assertEquals(12f, ChapterNumber.parse(null, "12_ab12f3"), "the tail of the hash read as 3 before")
        assertEquals(12f, ChapterNumber.parse(null, "Chapter 12_a1b2c3"))
        assertEquals(12.5f, ChapterNumber.parse(null, "Chapter 12.5_ab12f3.cbz"))
    }

    @Test fun aScanlatorIsNotTheNumber() {
        assertEquals(12f, ChapterNumber.parse(null, "C1_Chapter 12"), "the scanlator's C1 read as 1 before")
        assertEquals(12f, ChapterNumber.parse(null, "Group2_Chapter 12"))
        assertEquals(67f, ChapterNumber.parse(null, "Asura Scans_Chapter 67 - Water Wings"))
    }

    @Test fun aNameWithNoNumberHasNone() {
        assertNull(ChapterNumber.parse(null, "Artbook"))
        assertNull(ChapterNumber.parse(null, "Extra"))
        assertNull(ChapterNumber.parse(null, ""))
    }

    @Test fun theTitleIsWhatFollowsTheNumber() {
        assertEquals("Water Wings", ChapterNumber.read("Chapter 67 - Water Wings").title)
        assertEquals("", ChapterNumber.read("Chapter 12").title)
        assertEquals("", ChapterNumber.read("12_ab12f3").title)
        assertEquals("Artbook", ChapterNumber.read("Artbook").title)
    }

    @Test fun numbersArePrintedAsTheyRead() {
        assertEquals("12", ChapterNumber.label(12f))
        assertEquals("12.5", ChapterNumber.label(12.5f))
        assertNull(ChapterNumber.label(null))
    }

    @Test fun chaptersAreOrderedByValueAndUnnumberedOnesLast() {
        val order = listOf(
            Triple(11f, "Chapter 11", ""),
            Triple(null, "Extra", ""),
            Triple(10.5f, "Chapter 10.5", ""),
            Triple(10f, "Chapter 10", ""),
        ).sortedWith(Comparator { a, b -> ChapterNumber.compare(a.first, a.second, b.first, b.second) })
        assertEquals(listOf(10f, 10.5f, 11f, null), order.map { it.first })
    }

    @Test fun twoChaptersSharingANumberKeepAStableOrder() {
        val first = ChapterNumber.compare(12f, "GroupA_Chapter 12", 12f, "GroupB_Chapter 12")
        val second = ChapterNumber.compare(12f, "GroupB_Chapter 12", 12f, "GroupA_Chapter 12")
        assertEquals(0, first + second, "the same pair compares the same way both ways round")
        assertEquals(-1, first)
    }

    @Test fun unnumberedChaptersKeepTheFolderOrderAmongThemselves() {
        assertEquals(-1, ChapterNumber.compare(null, "Extra 2", null, "Extra 10"))
        assertEquals(-1, ChapterNumber.compare(0.5f, "Chapter 0.5", null, "Extra"), "a numbered chapter comes before an unnumbered one")
    }
}
