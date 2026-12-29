package com.smnexstudio.panelglass.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TranslationNotesTest {
    private fun term(source: String, target: String, pronoun: Pronoun? = null) =
        GlossaryEntry(seriesKey = "s", source = source, target = target, pronoun = pronoun)

    @Test
    fun charactersComeFirstThenSeriesThenGlobalNotes() {
        val notes = TranslationNotes.compose(
            listOf(term("ユキ", "Yuki", Pronoun.SHE), term("先輩", "senpai"), term("レン", "Ren", Pronoun.HE)),
            series = "Ren and Yuki are siblings.",
            global = "Keep honorifics.",
        )
        assertEquals(
            "Characters:\n- Yuki (ユキ): female, she/her\n- Ren (レン): male, he/him\nRen and Yuki are siblings.\nKeep honorifics.",
            notes,
        )
    }

    @Test
    fun aTermWithoutPronounIsNotACharacter() {
        assertEquals("", TranslationNotes.compose(listOf(term("先輩", "senpai")), "", ""))
    }

    @Test
    fun aNameKeptAsWrittenIsNotRepeated() {
        assertEquals("Characters:\n- Kai: they/them, no gendered forms", TranslationNotes.compose(listOf(term("Kai", "Kai", Pronoun.THEY)), "", " "))
    }

    @Test
    fun eachNoteIsCapped() {
        val long = "x".repeat(TranslationNotes.MAX_CHARS + 50)
        assertEquals(TranslationNotes.MAX_CHARS * 2 + 1, TranslationNotes.compose(emptyList(), long, long).length)
    }

    @Test
    fun aGlossaryTermIsTrimmedAndCut() {
        val long = "x".repeat(GlossaryEntry.MAX_CHARS + 40)
        val e = term("  ミナ  ", long).capped()
        assertEquals("ミナ", e.source)
        assertEquals(GlossaryEntry.MAX_CHARS, e.target.length)
        // A name is untouched.
        assertEquals(term("ミナ", "Mina"), term("ミナ", "Mina").capped())
    }

    /** The shipped default has to fit the field it is stored in, and it is the text Marwan approved, character for character. */
    @Test
    fun theDefaultFitsTheCap() {
        assertEquals(488, TranslationNotes.DEFAULT.length, "the default is ${TranslationNotes.DEFAULT.length} chars")
        assertTrue(TranslationNotes.DEFAULT.length <= TranslationNotes.MAX_CHARS, "the default is ${TranslationNotes.DEFAULT.length} chars")
        assertEquals(500, TranslationNotes.MAX_CHARS)
    }

    /** A phone that stored a default this app wrote is moved to the current one, whichever one it stored. */
    @Test
    fun aStoredRetiredDefaultReadsAsTheCurrentOne() {
        assertEquals(TranslationNotes.DEFAULT, TranslationNotes.current(null))
        assertEquals(TranslationNotes.DEFAULT, TranslationNotes.current(TranslationNotes.AGREEMENT_DEFAULT))
        assertEquals(TranslationNotes.DEFAULT, TranslationNotes.current(TranslationNotes.GENDER_FROM_ART_DEFAULT))
        assertEquals(TranslationNotes.DEFAULT, TranslationNotes.current(TranslationNotes.PREVIOUS_DEFAULT))
        assertEquals(TranslationNotes.DEFAULT, TranslationNotes.current(TranslationNotes.EARLIER_DEFAULT))
    }

    /** His own note is his, including one he emptied: only the texts this app wrote are replaced. */
    @Test
    fun aNoteHeWroteIsKept() {
        assertEquals("Keep honorifics.", TranslationNotes.current("Keep honorifics."))
        assertEquals("", TranslationNotes.current(""))
    }
}
