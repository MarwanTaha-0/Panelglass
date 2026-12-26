package com.smnexstudio.panelglass.feature.studio.source

import com.smnexstudio.panelglass.core.model.Lang
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The series description, translated once and found again.
 *
 * There is no element saying a Summary is translated: the ComicInfo keeps only the language and the marker. So the app
 * reads the text itself, and these are the cases that has to get right.
 */
class SummaryReuseTest {
    private fun marked(summary: String) =
        "<ComicInfo><Series>M</Series><Summary>$summary</Summary>" +
            "<pg:Panelglass xmlns:pg=\"${ComicInfoXml.MARKER_NS}\">translated-by-panelglass</pg:Panelglass></ComicInfo>"

    @Test fun anArabicSummaryInTheAppsOwnFileIsTranslated() {
        assertEquals("وصف مترجم", SummaryReuse.translated(marked("وصف مترجم"), Lang.AR))
    }

    @Test fun anEnglishSummaryIsNotTakenForArabic() {
        // The app wrote this file, but the Summary in it is the source's English: reusing it would put an English
        // description in an Arabic chapter and nothing would ever translate it.
        assertNull(SummaryReuse.translated(marked("An English blurb."), Lang.AR))
    }

    @Test fun aFileTheAppDidNotWriteIsNeverASource() {
        val foreign = "<ComicInfo><Series>M</Series><Summary>وصف</Summary></ComicInfo>"
        assertNull(SummaryReuse.translated(foreign, Lang.AR))
    }

    @Test fun anArabicSourceDescriptionNeedsNoTranslationAndIsReused() {
        // The source is Arabic and the target is Arabic: nothing to translate, and reusing it is correct rather than a
        // skipped translation.
        val source = "وصف عربي أصلي"
        assertEquals(source, SummaryReuse.translated(marked(source), Lang.AR, sourceSummary = source))
        assertTrue(SummaryReuse.inTargetScript(source, Lang.AR))
    }

    @Test fun twoLatinLanguagesAreToldApartByTheTextItself() {
        // English source, French target: the scripts match, so the only thing that separates a rewritten description
        // from a copied one is whether it is the same words.
        val source = "An English blurb."
        assertNull("the source's own words are not a translation", SummaryReuse.translated(marked(source), Lang.FR, source))
        assertEquals(
            "une autre description",
            SummaryReuse.translated(marked("une autre description"), Lang.FR, source),
        )
    }

    @Test fun aPairRouteGetsTheSourceTheDescriptionIsWrittenInNotTheSetting() {
        // His setting says Korean; the description is written in English, and Latin cannot be told from French by script
        // alone, so the answer is his setting - never a guess dressed up as a detection.
        assertEquals(Lang.KO, SummaryReuse.detectSource("A full English blurb.", Lang.KO))
        // A description in a script of its own is detected whatever the setting says.
        assertEquals(Lang.KO, SummaryReuse.detectSource("한국어 설명입니다", Lang.AR))
        assertEquals(Lang.AR, SummaryReuse.detectSource("وصف عربي", Lang.KO))
        assertEquals(Lang.JA, SummaryReuse.detectSource("日本語のあらすじ", Lang.KO))
        assertEquals(Lang.RU, SummaryReuse.detectSource("Описание серии", Lang.KO))
    }

    @Test fun writingASummaryReplacesTheOldOneAndAddsNothingElse() {
        val once = SummaryReuse.withSummary(marked("An English blurb."), "وصف مترجم")
        assertEquals("وصف مترجم", SummaryReuse.translated(once, Lang.AR))
        assertEquals("one Summary element", 1, Regex("<Summary>").findAll(once).count())
        assertFalse("no language element is written", "pg:SummaryLang" in once)
        assertTrue("the marker is untouched", ComicInfoXml.isMarked(once))
        val twice = SummaryReuse.withSummary(once, "وصف آخر")
        assertEquals("وصف آخر", SummaryReuse.translated(twice, Lang.AR))
        assertEquals("still one Summary element", 1, Regex("<Summary>").findAll(twice).count())
    }
}
