package com.smnexstudio.panelglass.feature.studio.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The chapter's own ComicInfo, copied from the source instead of rebuilt.
 *
 * The fixture is shaped like the file the user sent from his Mihon library: a Title that embeds the chapter number with
 * an Arabic-Indic digit, Series, Number, a full Summary, Writer, Penciller, Genre, a source page URL, a date, a Tachiyomi
 * status element and a Mihon source element in their own namespaces - and no LanguageISO, no PageCount and no Manga.
 */
class ComicInfoCopyTest {
    private val source = """
        <?xml version="1.0" encoding="utf-8"?>
        <ComicInfo xmlns:xsd="http://www.w3.org/2001/XMLSchema" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">
          <Title>الفصل ٩٧ - العنوان</Title>
          <Series>سلسلة</Series>
          <Number>97</Number>
          <Summary>A full English blurb that is longer than one line and says what the series is about.</Summary>
          <Writer>Writer Name</Writer>
          <Penciller>Artist Name</Penciller>
          <Genre>Action, Drama</Genre>
          <Web>https://example.invalid/series/97</Web>
          <Year>2024</Year>
          <Month>6</Month>
          <Day>12</Day>
          <ty:PublishingStatusTachiyomi xmlns:ty="http://www.w3.org/2001/XMLSchema">Ongoing</ty:PublishingStatusTachiyomi>
          <mh:Source xmlns:mh="https://mihon.app/source">Some Source</mh:Source>
        </ComicInfo>
    """.trimIndent()

    /** What the save writes for that file, in the order the save applies them. */
    private fun copied(xml: String, lang: String, pages: Int) =
        ComicInfoXml.withMarker(ComicInfoXml.withPageCount(ComicInfoXml.withLanguage(xml, lang), pages))

    @Test fun everythingTheSourceSaysSurvivesAndOnlyTheLanguageIsAdded() {
        val out = copied(source, "ar", 18)
        // Every element the source had, with its own words, still there.
        for (line in listOf(
            "<Title>الفصل ٩٧ - العنوان</Title>",
            "<Series>سلسلة</Series>", "<Number>97</Number>",
            "<Summary>A full English blurb that is longer than one line and says what the series is about.</Summary>",
            "<Writer>Writer Name</Writer>", "<Penciller>Artist Name</Penciller>", "<Genre>Action, Drama</Genre>",
            "<Web>https://example.invalid/series/97</Web>", "<Year>2024</Year>", "<Month>6</Month>", "<Day>12</Day>",
        )) assertTrue("$line is missing from the copy:\n$out", line in out)
        // The namespaced elements keep their prefix and their declaration: a reader that does not know them still parses
        // the file, and one that does still finds them.
        assertTrue("<ty:PublishingStatusTachiyomi xmlns:ty=\"http://www.w3.org/2001/XMLSchema\">Ongoing</ty:PublishingStatusTachiyomi>" in out)
        assertTrue("<mh:Source xmlns:mh=\"https://mihon.app/source\">Some Source</mh:Source>" in out)
        // The Title is never touched, though it carries the chapter number.
        assertFalse("the title is not rewritten", "<Title>97</Title>" in out)
    }

    @Test fun aFileWithNoLanguageGetsTheTargetAndNoSecondMarker() {
        val out = copied(source, "ar", 18)
        assertTrue("the target language is added", "<LanguageISO>ar</LanguageISO>" in out)
        assertEquals("the marker is there once", 1, Regex("<pg:Panelglass").findAll(out).count())
        // And copying an already-marked file does not stack a second marker.
        val again = copied(out, "ar", 18)
        assertEquals("still one marker", 1, Regex("<pg:Panelglass").findAll(again).count())
        assertEquals("and one language", 1, Regex("<LanguageISO>").findAll(again).count())
    }

    @Test fun aFileWithNoPageCountGetsTheRealOneAndAMatchingOneIsLeftAlone() {
        val added = copied(source, "ar", 18)
        assertTrue("the real page count is added", "<PageCount>18</PageCount>" in added)

        val said = source.replace("</ComicInfo>", "<PageCount>18</PageCount></ComicInfo>")
        assertEquals("a count that already matches is left as it is", said + "", ComicInfoXml.withPageCount(said, 18))

        val wrong = source.replace("</ComicInfo>", "<PageCount>20</PageCount></ComicInfo>")
        assertTrue("a count that disagrees is corrected", "<PageCount>18</PageCount>" in ComicInfoXml.withPageCount(wrong, 18))
        assertFalse("<PageCount>20</PageCount>" in ComicInfoXml.withPageCount(wrong, 18))
    }

    @Test fun aFileWithALanguageOfItsOwnIsCorrectedRatherThanGivenASecondOne() {
        val withSource = source.replace("</ComicInfo>", "<LanguageISO>ko</LanguageISO></ComicInfo>")
        val out = copied(withSource, "ar", 18)
        assertEquals("one language, the target", 1, Regex("<LanguageISO>").findAll(out).count())
        assertTrue("<LanguageISO>ar</LanguageISO>" in out)
        assertFalse("<LanguageISO>ko</LanguageISO>" in out)
    }
}
