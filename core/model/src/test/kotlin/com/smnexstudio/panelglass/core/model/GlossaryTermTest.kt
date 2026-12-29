package com.smnexstudio.panelglass.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** What a term is keyed by, and what counts as a rendering in the series' own script. */
class GlossaryTermTest {

    /**
     * «ال» is not an article a name is written with: it is the first two letters of «الياس» and «الين».
     *
     * Taken off, the two names were filed as one term, «ياس» and «ين» - a row for neither of them, and a rendering
     * offered on the wrong name. The article that has to come off is the English one, which is what makes "The Crow"
     * and "Crow" one term.
     */
    @Test fun theArabicArticleIsNotTakenOffAName() {
        assertEquals(AutoGlossary.key("Crow"), AutoGlossary.key("The Crow"))
        assertEquals("crow", AutoGlossary.key("The Crow"))
        assertNotEquals(AutoGlossary.key("الياس"), AutoGlossary.key("الين"), "two different names were filed as one")
        assertEquals("الياس", AutoGlossary.key("الياس"))
    }

    /**
     * A rendering has to be mostly in the series' own script: one letter of it was enough before.
     *
     * A line of Latin letters with a single Arabic character in it passed as an Arabic rendering, which is a row saying
     * nothing in every prompt the series makes.
     */
    @Test fun aRenderingIsInTheScriptOnlyWhenMostOfItsLettersAre() {
        assertTrue(GlossaryFilter.inScript("النقابة", Lang.AR))
        assertTrue(GlossaryFilter.inScript("guild", Lang.EN))
        assertFalse(GlossaryFilter.inScript("guild a", Lang.AR), "one Arabic letter in a Latin word is not Arabic")
        assertFalse(GlossaryFilter.inScript("", Lang.AR))
        assertFalse(GlossaryFilter.inScript("123", Lang.AR), "punctuation is not a script")
    }
}
