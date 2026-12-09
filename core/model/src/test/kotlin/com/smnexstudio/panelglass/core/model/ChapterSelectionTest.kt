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

    @Test fun aRangeThatMatchesNothingTakesNothing() {
        assertEquals(emptyList<Int>(), ChapterSelection.pick(listOf(1f, 2f), from = 7f, to = 9f))
    }
}
