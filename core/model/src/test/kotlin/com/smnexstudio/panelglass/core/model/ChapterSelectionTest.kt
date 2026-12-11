package com.smnexstudio.panelglass.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** A batch's chapters: numeric order, an inclusive range, and what happens to a chapter with no number. */
class ChapterSelectionTest {

    @Test fun theWholeSeriesIsTakenInNumericOrderNotNameOrder() {
        val numbers = listOf(1f, 10f, 2f, 9.5f)
        assertEquals(listOf(0, 2, 3, 1), ChapterSelection.pick(numbers))
    }

    @Test fun aRangeTakesBothEndsAndTheHalfChaptersBetweenThem() {
        val numbers = listOf(3f, 3.5f, 4f, 4.5f, 5f, 6f)
        assertEquals(listOf(0, 1, 2, 3, 4), ChapterSelection.pick(numbers, from = 3f, to = 5f))
    }

    @Test fun aRangeGivenBackwardsIsTheSameRange() {
        val numbers = listOf(3f, 4f, 5f, 6f)
        assertEquals(ChapterSelection.pick(numbers, from = 4f, to = 5f), ChapterSelection.pick(numbers, from = 5f, to = 4f))
    }

    @Test fun aChapterWithNoNumberIsOnlyTakenWithTheWholeSeries() {
        val numbers = listOf(1f, null, 3f)
        assertEquals(listOf(0, 2, 1), ChapterSelection.pick(numbers))
        assertEquals(listOf(0, 2), ChapterSelection.pick(numbers, from = 1f, to = 3f))
    }

    @Test fun aMissingChapterKeepsItsPlaceBetweenTheChaptersAroundIt() {
        // Chapters 1, 2 and 4 on disk: the list still reads 1, 2, 3, 4, so the number beside a chapter is the number
        // he is choosing rather than its position in a folder that happens to be complete.
        val places = ChapterSelection.places(listOf(1f, 2f, 4f))
        assertEquals(
            listOf(
                ChapterSelection.Place.Chapter(0), ChapterSelection.Place.Chapter(1),
                ChapterSelection.Place.Missing(3, 3), ChapterSelection.Place.Chapter(2),
            ),
            places,
        )
    }

    @Test fun threeMissingChaptersInARowReadAsOneRange() {
        val places = ChapterSelection.places(listOf(1f, 6f))
        assertEquals(
            listOf(
                ChapterSelection.Place.Chapter(0), ChapterSelection.Place.Missing(2, 5), ChapterSelection.Place.Chapter(1),
            ),
            places,
        )
    }

    @Test fun oneOrTwoMissingChaptersAreListedOneByOne() {
        val places = ChapterSelection.places(listOf(1f, 4f, 8f))
        assertEquals(
            listOf(
                ChapterSelection.Place.Chapter(0),
                ChapterSelection.Place.Missing(2, 2), ChapterSelection.Place.Missing(3, 3),
                ChapterSelection.Place.Chapter(1),
                // Three in a row is one row; the two before it stayed one each.
                ChapterSelection.Place.Missing(5, 7), ChapterSelection.Place.Chapter(2),
            ),
            places,
        )
    }

    @Test fun nothingIsInventedBeforeTheFirstChapterOrAfterTheLast() {
        assertEquals(
            listOf(ChapterSelection.Place.Chapter(0), ChapterSelection.Place.Chapter(1)),
            ChapterSelection.places(listOf(7f, 8f)),
        )
    }

    @Test fun aHalfChapterSitsWithItsOwnNumberAndOpensNoGap() {
        assertEquals(
            listOf(ChapterSelection.Place.Chapter(0), ChapterSelection.Place.Chapter(1), ChapterSelection.Place.Chapter(2)),
            ChapterSelection.places(listOf(3f, 3.5f, 4f)),
        )
    }

    @Test fun aRangeThatMatchesNothingTakesNothing() {
        assertEquals(emptyList<Int>(), ChapterSelection.pick(listOf(1f, 2f), from = 7f, to = 9f))
    }

    @Test fun aSeriesThatOpensOnAHalfChapterListsIt() {
        // The first chapter is 10.5: the list used to start at 11, so 10.5 was never visited and could not be picked.
        assertEquals(
            listOf(ChapterSelection.Place.Chapter(0), ChapterSelection.Place.Chapter(1), ChapterSelection.Place.Chapter(2)),
            ChapterSelection.places(listOf(10.5f, 11f, 12f)),
        )
    }

    @Test fun aPrologueAtZeroPointFiveIsListedFirst() {
        assertEquals(
            listOf(ChapterSelection.Place.Chapter(0), ChapterSelection.Place.Chapter(1), ChapterSelection.Place.Chapter(2)),
            ChapterSelection.places(listOf(0.5f, 1f, 2f)),
        )
    }

    @Test fun aSeriesThatHoldsOnlyAHalfChapterStillListsIt() {
        assertEquals(listOf(ChapterSelection.Place.Chapter(0)), ChapterSelection.places(listOf(10.5f)))
    }

    @Test fun aHalfChapterAtTheStartOpensNoGapBeforeTheNextChapter() {
        assertEquals(
            listOf(ChapterSelection.Place.Chapter(0), ChapterSelection.Place.Missing(1, 1), ChapterSelection.Place.Chapter(1)),
            ChapterSelection.places(listOf(0.5f, 2f)),
        )
    }

    @Test fun everyChapterTheFolderHoldsIsInTheList() {
        // The list is what he picks from, so nothing the folder holds may be missing from it.
        val numbers = listOf(10.5f, 11f, 11.5f, 13f, 20f)
        val shown = ChapterSelection.places(numbers).filterIsInstance<ChapterSelection.Place.Chapter>().map { it.index }
        assertEquals(numbers.indices.toList(), shown)
    }
}
