package com.smnexstudio.panelglass.feature.studio.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The series file a save copies: everything as it was, and only the language corrected. */
class ComicInfoXmlTest {
    private val source = """<?xml version="1.0" encoding="utf-8"?>
<ComicInfo>
  <Series>Solo Leveling</Series>
  <Writer>Chugong</Writer>
  <Publisher>D&amp;C Media</Publisher>
  <Year>2018</Year>
  <LanguageISO>ja</LanguageISO>
</ComicInfo>
"""

    @Test fun onlyTheLanguageChangesInACopiedFile() {
        val copied = ComicInfoXml.withLanguage(source, "ar")
        assertTrue("the publisher is the source's, character for character", copied.contains("<Publisher>D&amp;C Media</Publisher>"))
        assertTrue(copied.contains("<Writer>Chugong</Writer>"))
        assertTrue("and the language says what the pages are now", copied.contains("<LanguageISO>ar</LanguageISO>"))
        assertEquals(
            "nothing else moved",
            source.replace("<LanguageISO>ja</LanguageISO>", "<LanguageISO>ar</LanguageISO>"),
            copied,
        )
    }

    @Test fun aFileWithNoLanguageGetsOneWhereItBelongs() {
        val copied = ComicInfoXml.withLanguage("<ComicInfo><Series>S</Series></ComicInfo>", "ar")
        assertEquals("<ComicInfo><Series>S</Series><LanguageISO>ar</LanguageISO></ComicInfo>", copied)
    }

    @Test fun whatASeriesWithNoSourceFileGetsIsOnlyWhatIsKnown() {
        val minimal = ComicInfoXml.minimal("Solo Leveling", "ar")
        assertTrue(minimal.contains("<Series>Solo Leveling</Series>"))
        assertTrue(minimal.contains("<LanguageISO>ar</LanguageISO>"))
        // A writer, a year or a genre here would be the app's guess standing where a fact belongs.
        assertTrue("no invented writer", !minimal.contains("<Writer>"))
        assertTrue("no invented year", !minimal.contains("<Year>"))
    }
}
