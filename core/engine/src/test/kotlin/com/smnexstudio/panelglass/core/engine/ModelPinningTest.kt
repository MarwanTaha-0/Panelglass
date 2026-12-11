package com.smnexstudio.panelglass.core.engine

import com.smnexstudio.panelglass.core.engine.local.LocalModel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Every on-device model is downloaded from an https URL pinned to the commit its SHA-256 belongs to: a branch name
 * (`main`) would let the file change under the hash and every download fail its check, or worse, pass a different file.
 */
class ModelPinningTest {
    private val pinned = Regex("""^https://huggingface\.co/[^/]+/[^/]+/resolve/[0-9a-f]{40}/[^/]+$""")
    private val sha256 = Regex("[0-9a-f]{64}")

    @Test fun everyModelUrlIsPinnedToACommitWithItsHash() {
        for (m in LocalModel.entries) {
            assertTrue(pinned.matches(m.url), "${m.name}: ${m.url}")
            assertTrue(sha256.matches(m.sha256), "${m.name}: hash")
            assertTrue(m.bytes > 0 && m.minValidBytes in 1 until m.bytes, m.name)
        }
    }

    @Test fun modelsHaveDistinctFilesHashesAndEngines() {
        val all = LocalModel.entries
        assertEquals(all.size, all.map { it.fileName }.toSet().size)
        assertEquals(all.size, all.map { it.sha256 }.toSet().size)
        assertEquals(all.size, all.map { it.engineId }.toSet().size)
        all.forEach { assertEquals(it, LocalModel.of(it.engineId)) }
    }

    /** The start-up sweep deletes every model file this release does not offer, and never one that it does. */
    @Test fun theSweepKeepsEveryOfferedModelFileAndTakesTheRest() {
        for (m in LocalModel.entries) {
            assertFalse(LocalModel.isStaleFile(m.fileName), m.name)
            assertFalse(LocalModel.isStaleFile(m.fileName + ".part"), m.name)
        }
        assertTrue(LocalModel.isStaleFile("qwen2.5-0.5b-instruct-q8.task"))
        assertTrue(LocalModel.isStaleFile("gemma3-1b-it-int4.litertlm"))
        assertTrue(LocalModel.isStaleFile("gemma-3-1b-it-int4.litertlm.part"))
        // Everything else in a models directory stays: the bundled detector, manga-ocr's and LaMa's folders.
        assertFalse(LocalModel.isStaleFile("detector-v4-s_int8.onnx"))
        assertFalse(LocalModel.isStaleFile("manga-ocr"))
        assertFalse(LocalModel.isStaleFile("lama"))
        assertFalse(LocalModel.isStaleFile("debug-ortbench"))
    }
}
