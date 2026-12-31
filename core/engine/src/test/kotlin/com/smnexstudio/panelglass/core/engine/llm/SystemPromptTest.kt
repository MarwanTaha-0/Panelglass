package com.smnexstudio.panelglass.core.engine.llm

import com.smnexstudio.panelglass.core.model.ContextPair
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.RegionItem
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TranslateRequest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The system prompt is the prefix a provider caches, so the rules that hold for every page live in it and nothing that
 * belongs to one page does.
 */
class SystemPromptTest {

    private fun page(
        items: List<RegionItem> = listOf(RegionItem(0, "img", RegionKind.ENCLOSED, "THE UNDERWORLD ISN'T INFINITELY LARGEP")),
        glossary: Map<String, String> = emptyMap(),
        priorContext: List<ContextPair> = emptyList(),
        notes: String = "",
        src: Lang = Lang.EN,
        agnostic: Boolean = false,
    ) = TranslateRequest(
        items, src, Lang.AR, glossary = glossary, priorContext = priorContext, notes = notes, sourceAgnostic = agnostic,
    )

    /** A misread question mark is the one repair the prompt asks for, and it asks for it on every series. */
    @Test fun theQuestionMarkRuleIsInThePrefix() {
        val prompt = LlmContract.systemPrompt(page())

        assertTrue(
            prompt.contains(
                "OCR may misread punctuation: a word that ends with a stray capital P is usually a misread question mark. " +
                    "If the sentence reads as a question, restore the ? and drop the P.",
            ),
            "the question mark rule is not in the system prompt",
        )
    }

    /**
     * Nothing that belongs to one page reaches the prefix: two pages of the same series with different lines, a different
     * glossary and different context get the same prompt, which is what lets a provider cache it.
     */
    @Test fun thePrefixIsTheSameForEveryPageOfASeries() {
        val first = LlmContract.systemPrompt(
            page(
                items = listOf(RegionItem(0, "p1", RegionKind.ENCLOSED, "THE UNDERWORLD ISN'T INFINITELY LARGEP")),
                glossary = mapOf("UNDERWORLD" to "العالم السفلي"),
                priorContext = listOf(ContextPair("Are you sure?", "هل أنت متأكد؟")),
            ),
        )
        val second = LlmContract.systemPrompt(
            page(
                items = listOf(RegionItem(4, "p2", RegionKind.SFX, "KRAKOOM"), RegionItem(5, "p2", RegionKind.CAPTION, "Later")),
                glossary = mapOf("Guild" to "النقابة"),
                priorContext = listOf(ContextPair("Run!", "اهرب!")),
            ),
        )

        assertEquals(first, second, "the prefix changed from one page to the next")
    }

    /**
     * The font's U rule is English only, and it says so by being absent everywhere else.
     *
     * It describes how one English comic font draws one letter. A Korean or Japanese page is not read in that font, and
     * the source-agnostic text a series description arrives in may be in any language at all: neither is touched.
     */
    @Test fun theFontsRepairsAreEnglishOnly() {
        val english = LlmContract.systemPrompt(page())
        assertTrue(english.contains("OCR may misread this font's U:"), "the U rule is not in the English prompt")
        assertTrue(english.contains("stray capital P"), "the question mark rule is not in the English prompt")

        val korean = LlmContract.systemPrompt(page(src = Lang.KO))
        assertTrue(!korean.contains("OCR may misread this font's U:"), "a Korean page was given the U rule")
        assertTrue(!korean.contains("stray capital P"), "a Korean page was given the question mark rule")

        val japanese = LlmContract.systemPrompt(page(src = Lang.JA))
        assertTrue(!japanese.contains("OCR may misread this font's U:"), "a Japanese page was given the U rule")
        assertTrue(!japanese.contains("stray capital P"), "a Japanese page was given the question mark rule")

        val agnostic = LlmContract.systemPrompt(page(agnostic = true))
        assertTrue(!agnostic.contains("OCR may misread this font's U:"), "source-agnostic text was given the U rule")
        assertTrue(!agnostic.contains("stray capital P"), "source-agnostic text was given the question mark rule")
    }

    /** The reader's own notes still reach it, after the rules and unchanged: they are theirs, not the page's. */
    @Test fun theReadersNotesFollowTheRules() {
        val notes = "Mina is a woman; call the guild «النقابة»."
        val prompt = LlmContract.systemPrompt(page(notes = notes))

        assertTrue(prompt.contains(notes), "the reader's notes are not in the prompt")
        assertTrue(
            prompt.indexOf("OCR may misread punctuation") < prompt.indexOf(notes),
            "the notes were put before the rules",
        )
    }
}
