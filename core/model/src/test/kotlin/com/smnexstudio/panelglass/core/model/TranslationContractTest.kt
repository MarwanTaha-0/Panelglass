package com.smnexstudio.panelglass.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Which shape a model is asked in, and when an answer is not a translation.
 *
 * The table is certain about the families it lists and silent about everything else - it must never guess a chat model
 * into an engine's format - and the guard is what catches the rest, on the answer rather than on the request.
 */
class TranslationContractTest {
    @Test fun theKnownEngineFamiliesAreRecognisedWhateverTheirVendorPrefix() {
        listOf(
            "nvidia/riva-translate-4b-instruct-v2",
            "facebook/nllb-200-distilled-600M",
            "facebook/m2m100_418M",
            "Helsinki-NLP/opus-mt-en-ar",
            "google/madlad400-3b-mt",
        ).forEach { assertEquals(TranslationContract.NMT_PAIR, TranslationContract.known(it), it) }
    }

    @Test fun aChatModelIsNotGuessedIntoAnEngineFormat() {
        listOf("nvidia/nemotron-3.5-lightning-30b-a3b", "google/gemma-3-12b-it", "gemini-3.6-flash", "gpt-4.1-mini")
            .forEach { assertNull(TranslationContract.known(it), it) }
        assertEquals(TranslationContract.NORMAL, TranslationContract.startingFor("google/gemma-3-12b-it"))
    }

    @Test fun aStoredNameThatIsGoneFallsBackToNormal() {
        assertEquals(TranslationContract.NUMBERED_LINES, TranslationContract.named("NUMBERED_LINES"))
        assertEquals(TranslationContract.NORMAL, TranslationContract.named("something-old"))
        assertEquals(TranslationContract.NORMAL, TranslationContract.named(null))
    }

    @Test fun theGuardRefusesAnUntranslatedLineAndAcceptsARealOne() {
        assertEquals(
            "the model sent the line back untranslated",
            TranslationGuard.refusal("Hello there", "Hello there", Lang.AR),
            "an identical line was not refused",
        )
        assertNull(TranslationGuard.refusal("أهلاً", "Hello there", Lang.AR))
    }

    @Test fun theGuardRefusesTheWrongScriptOnlyWhenTheTargetHasOne() {
        assertEquals(
            "the model answered in the wrong script for Arabic",
            TranslationGuard.refusal("That's never happened before", "そんなはずない", Lang.AR),
            "a Latin answer for an Arabic target was not refused",
        )
        // English is written in the same letters as the source: there is no script to check, so a real translation passes.
        assertNull(TranslationGuard.refusal("That never happened before", "そんなはずない", Lang.EN))
    }

    @Test fun aLineWithNoLettersIsNeverRefusedForItsScript() {
        // A number the model wrote in the target's own digits: not identical to the source, and no letters to judge.
        assertNull(TranslationGuard.refusal("١٢", "12", Lang.AR))
        assertNull(TranslationGuard.refusal("—", "——", Lang.JA))
    }

    @Test fun aSingleWordIsOneTokenWhateverSpaceSurroundsIt() {
        // What the engines ask before failing a page over a refused answer: a page of these is left as the page drew it.
        // The marks around a word do not change the answer, and a script that writes without spaces is still a script of
        // words: what makes a line is a space inside it or a sentence's own separator.
        listOf("ドン", "GOAL!", "huh...?", "何だって！？", "Spider-Man", "don't").forEach {
            assertTrue(TranslationGuard.singleToken(it), "\"$it\" is one word")
        }
        listOf("こんにちは、元気ですか", "待って、行かないで", "ドン バン", "Hello there", "3.5", "   ").forEach {
            assertFalse(TranslationGuard.singleToken(it), "\"$it\" is a line, not one word")
        }
    }
}
