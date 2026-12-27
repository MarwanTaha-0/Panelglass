package com.smnexstudio.panelglass.core.engine

import com.smnexstudio.panelglass.core.engine.llm.LlmContract
import com.smnexstudio.panelglass.core.engine.local.LocalPrompt
import com.smnexstudio.panelglass.core.model.ContextPair
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.RegionItem
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TranslateRequest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PromptPartsTest {
    private val glossary = linkedMapOf("ミナ" to "Mina", "先輩" to "senpai")
    private val prior = listOf(ContextPair("一", "One."), ContextPair("二", "Two."), ContextPair("三", "Three."))

    @Test
    fun rendersTermsAndTheLastTwoLines() {
        // Only the terms this page uses: a glossary entry naming something the page never says is not sent at all.
        assertEquals("- ミナ => Mina\n- 先輩 => senpai\n", PromptParts.glossaryList(glossary, listOf("ミナと先輩")))
        assertEquals("ミナ => Mina; 先輩 => senpai", PromptParts.glossaryInline(glossary, listOf("ミナと先輩")))
        assertEquals("", PromptParts.glossaryList(glossary))
        assertEquals("- 二 => Two.\n- 三 => Three.\n", PromptParts.context(prior, 2))
        // The default is his setting's default, not the two it used to be: every line of a short history rides.
        assertEquals("- 一 => One.\n- 二 => Two.\n- 三 => Three.\n", PromptParts.context(prior))
        assertEquals("", PromptParts.glossaryList(emptyMap()))
    }

    /** A series with hundreds of terms sent them all on every call: only the page's own terms go now. */
    @Test
    fun onlyTheTermsThePageUsesAreSent() {
        // Zero-padded keys, so no term is a prefix of another: the filter matches by substring, as the prompt always has.
        val many = linkedMapOf<String, String>().apply { for (i in 1..200) put("語%03d".format(i), "word$i") }

        val rendered = PromptParts.glossaryList(many, listOf("語150", "語199"))

        assertEquals(2, rendered.lines().count { it.isNotBlank() })
        assertTrue(rendered.contains("- 語150 => word150"), rendered)
        assertTrue(rendered.contains("- 語199 => word199"), rendered)
        // A page that names none of them carries no glossary at all.
        assertEquals("", PromptParts.glossaryList(many, listOf("何もない")))
        // The cap still bounds a page that happens to use more terms than it may carry.
        val all = PromptParts.glossaryList(many, listOf((1..200).joinToString(" ") { "語%03d".format(it) }))
        assertEquals(PromptParts.MAX_TERMS, all.lines().count { it.isNotBlank() })
    }

    /** How many lines ride is his setting (Settings › Languages & notes); zero is no context block at all. */
    @Test
    fun theContextLinesSettingDecidesHowManyLinesRide() {
        assertEquals("- 三 => Three.\n", PromptParts.context(prior, 1), "one line is the one just before the page")
        assertEquals("", PromptParts.context(prior, 0), "zero is no context at all")
        assertEquals("", PromptParts.blocks(prior, emptyMap(), emptyList(), "", lines = 0), "a block with nothing is left out whole")
        // A number wider than the chapter's own history carries every line there is, and the default carries them all here.
        assertEquals(3, PromptParts.context(prior, 10).lines().count { it.isNotBlank() })
        assertEquals(3, PromptParts.context(prior).lines().count { it.isNotBlank() })
    }

    @Test
    fun cloudAndOnDevicePromptsShowTheSameRenderings() {
        // Two lines asked for, which is the narrowest setting the app offers above none: this test is about where the
        // lines are shown, not about how many of them there are.
        val req = TranslateRequest(
            listOf(RegionItem(0, "p", RegionKind.ENCLOSED, "ミナと先輩")), Lang.JA, Lang.EN, glossary, prior, contextLines = 2,
        )
        val cloud = LlmContract.systemPrompt(req)
        val local = LocalPrompt.system(req)
        val payload = LlmContract.userPayload(req.items, emptySet(), req.priorContext, req.glossary, contextLines = req.contextLines)
        // The on-device prompt carries the terms and the continuity lines itself. The cloud engine's system prompt carries
        // neither: it is the prefix a provider caches, so both ride in its user turn.
        assertTrue(local.contains("Glossary: ミナ => Mina; 先輩 => senpai\n"))
        assertTrue(local.contains("- 二 => Two.\n- 三 => Three.\n"))
        assertTrue(!local.contains("One."))
        assertFalse(cloud.contains("Mina"))
        assertFalse(cloud.contains("Two."))
        assertTrue(payload.contains("Glossary (always use these renderings):\n- ミナ => Mina\n- 先輩 => senpai\n"), payload)
        assertTrue(payload.contains("- 二 => Two.\n- 三 => Three.\n"), payload)
        assertTrue(!payload.contains("One."), payload)
    }
}
