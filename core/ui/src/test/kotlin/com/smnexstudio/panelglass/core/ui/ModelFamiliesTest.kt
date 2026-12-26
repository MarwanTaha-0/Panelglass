package com.smnexstudio.panelglass.core.ui

import com.smnexstudio.panelglass.core.model.ModelChoice
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which models are marked as unable to translate when the server says nothing.
 *
 * A plain `/v1/models` answer carries no modality, and NVIDIA's is exactly that: his list showed guard, safety,
 * calibration, rerank, embedding and code models as if they could answer, because nothing in the reply said otherwise.
 * The table is the fallback, and the server's own word still wins wherever it says anything ([canChat]).
 */
class ModelFamiliesTest {
    @Test
    fun theFamiliesThatCannotChatAreMarkedByTheirNames() {
        listOf(
            "nvidia/llama-3.1-nemoguard-8b-topic-control",
            "nvidia/nemoguard-jailbreak-detect",
            "nvidia/llama-3.1-nemoguard-8b-content-safety",
            "nvidia/rerank-qa-mistral-4b",
            "nvidia/nv-embed-v1",
            "nvidia/nv-retriever-v1",
            "nvidia/calibration-4b",
            "nvidia/pii-detection-2b",
            "bigcode/starcoder2-15b",
            "google/codegemma-7b",
            "openai/whisper-large-v3",
            "text-embedding-3-small",
        ).forEach { id -> assertFalse("$id is marked usable", servesChat(id)) }
    }

    @Test
    fun theChatModelsBesideThemStayUsable() {
        listOf(
            "nvidia/llama-3.1-nemotron-70b-instruct",
            "google/gemma-3-12b-it",
            "minimaxai/minimax-m3.1-flash",
            "moonshotai/kimi-k2-instruct",
            "deepseek-ai/deepseek-v3",
            "gpt-4o-mini",
            "claude-sonnet-5-5",
        ).forEach { id -> assertTrue("$id is marked unusable", servesChat(id)) }
    }

    @Test
    fun theServersOwnVerdictWinsOverTheTable() {
        // A model whose name looks like a guard, and the server says it takes text and gives text.
        val byServer = ModelChoice("nvidia/some-guard-model", "nvidia/some-guard-model", canChat = true)
        assertTrue("the server's word lost to the name table", canChat(byServer))
        // And the other way round: a name that looks fine, and the server says it cannot chat.
        val refused = ModelChoice("vendor/chatty-7b", "vendor/chatty-7b", canChat = false)
        assertFalse("the server's word lost to the name table", canChat(refused))
        // Nothing said: the table decides.
        assertFalse(canChat(ModelChoice("nvidia/nv-embed-v1", "nvidia/nv-embed-v1")))
    }

    @Test
    fun anUnusableModelIsGroupedUnderTheUsableOnesAndStaysSelectable() {
        val choices = listOf(
            ModelChoice("nvidia/nv-embed-v1", "nvidia/nv-embed-v1"),
            ModelChoice("google/gemma-3-12b-it", "google/gemma-3-12b-it"),
            ModelChoice("nvidia/llama-3.1-nemoguard-8b-topic-control", "nvidia/llama-3.1-nemoguard-8b-topic-control"),
        )
        val shown = modelsForDisplay(choices, "")
        assertTrue("the usable model is not first", canChat(shown.first()))
        assertFalse("an unusable model is not at the bottom", canChat(shown.last()))
        assertTrue("a marked model was dropped from the list", shown.size == 3)
    }
}
