package com.smnexstudio.panelglass.feature.studio.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

/** A chapter written here says so in one fixed marker, and nothing else about it is written down. */
class ComicInfoMarkerTest {
    private val source = """<?xml version="1.0" encoding="utf-8"?>
<ComicInfo>
  <Series>Solo Leveling</Series>
  <Notes>Scanned by hand.</Notes>
  <LanguageISO>ja</LanguageISO>
</ComicInfo>
"""

    @Test fun aChapterWrittenHereIsMarkedAsItsOwn() {
        val written = ComicInfoXml.withMarker(source)
        assertTrue("the app can tell its own work", ComicInfoXml.isMarked(written))
    }

    @Test fun aChapterFromElsewhereIsNotMarked() {
        assertFalse("a chapter nobody here wrote is not ours", ComicInfoXml.isMarked(source))
    }

    @Test fun theSourcesOwnFieldsSurviveTheMarker() {
        val written = ComicInfoXml.withMarker(source)
        assertTrue("the series is the source's", written.contains("<Series>Solo Leveling</Series>"))
        assertTrue("and the source's own note is untouched", written.contains("<Notes>Scanned by hand.</Notes>"))
    }

    @Test fun markingTwiceLeavesOneMarker() {
        val twice = ComicInfoXml.withMarker(ComicInfoXml.withMarker(source))
        assertEquals("one marker, not two: an opening and a closing tag", 2, Regex("pg:Panelglass").findAll(twice).count())
        assertTrue(ComicInfoXml.isMarked(twice))
    }

    @Test fun theMarkerIsAPrefixedElementThatDeclaresItsOwnNamespace() {
        val written = ComicInfoXml.withMarker(source)
        assertTrue(
            "a reader that does not know the element parses the file and skips it",
            written.contains("<pg:Panelglass xmlns:pg=\"${ComicInfoXml.MARKER_NS}\">"),
        )
    }
}
