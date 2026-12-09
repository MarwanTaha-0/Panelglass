package com.smnexstudio.panelglass.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The rule that decides two folder names are the same series, and the cases it deliberately does not merge. */
class FolderNameTest {

    @Test
    fun anIdenticalNameIsAnExactMatch() {
        val match = FolderName.same("Solo Leveling", "Solo Leveling")
        assertTrue(match.same)
        assertTrue(match.exact)
    }

    @Test
    fun caseSpacesAndPunctuationDoNotSplitASeries() {
        val match = FolderName.same("Solo-Leveling", "solo leveling")
        assertTrue(match.same)
        assertFalse(match.exact)
    }

    @Test
    fun aDottedNameMatchesTheSpacedOne() {
        assertTrue(FolderName.same("Solo.Leveling", "Solo Leveling").same)
    }

    @Test
    fun arabicAlefFormsAreTheSameName() {
        assertTrue(FolderName.same("أحمد", "احمد").same)
    }

    @Test
    fun arabicTehMarbutaAndHehAreTheSameName() {
        assertTrue(FolderName.same("قصة", "قصه").same)
    }

    @Test
    fun arabicAlefMaqsuraAndYehAreTheSameName() {
        assertTrue(FolderName.same("مصطفى", "مصطفي").same)
    }

    @Test
    fun differentSeriesAreNotMerged() {
        assertFalse(FolderName.same("Solo Leveling", "Solo Leveling Ragnarok").same)
    }

    @Test
    fun aNumberInTheNameIsKeptSoTwoSeasonsStayApart() {
        assertFalse(FolderName.same("Tower of God 2", "Tower of God").same)
    }

    @Test
    fun theKeyDropsSpacesAndCase() {
        assertEquals("sololeveling", FolderName.key("Solo Leveling"))
    }
}
