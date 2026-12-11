package com.smnexstudio.panelglass.core.data.download

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

/**
 * A download that failed leaves nothing behind. The system writes the model as `<name>.part` and, when that name is
 * taken by an earlier download, as `<name>-1.part`; both are deleted, and nothing beside them is.
 */
class SystemDownloadsPartTest {
    private val root: File = Files.createTempDirectory("panelglass-parts").toFile()

    private fun models(): File = File(root, "models").apply { mkdirs() }

    @Test fun removesThePartTheSystemWasWriting() {
        val asked = File(models(), "qwen2.5-1.5b-instruct-q8.litertlm.part").apply { writeText("half") }
        assertEquals(1, discardPart(asked, null))
        assertFalse(asked.exists())
    }

    @Test fun removesTheNameTheSystemReportsWhenItWroteAnother() {
        val asked = File(models(), "qwen2.5-1.5b-instruct-q8.litertlm.part").apply { writeText("half") }
        val beside = File(asked.parentFile, "qwen2.5-1.5b-instruct-q8.litertlm-1.part").apply { writeText("half") }
        assertEquals(2, discardPart(asked, beside))
        assertFalse(asked.exists())
        assertFalse(beside.exists())
    }

    @Test fun leavesTheModelsAndOtherDownloadsBesideItAlone() {
        val dir = models()
        val model = File(dir, "qwen2.5-1.5b-instruct-q8.litertlm").apply { writeText("a model") }
        val other = File(dir, "gemma-4-e2b-it.litertlm.part").apply { writeText("another download") }
        val asked = File(dir, "qwen2.5-1.5b-instruct-q8.litertlm.part").apply { writeText("half") }
        assertEquals(1, discardPart(asked, null))
        assertTrue(model.isFile)
        assertTrue(other.isFile)
    }

    @Test fun aFileTheSystemReportsOutsideOurDirectoryIsNotTouched() {
        models()
        val elsewhere = File(root, "elsewhere.part").apply { writeText("not ours") }
        val asked = File(models(), "qwen2.5-1.5b-instruct-q8.litertlm.part")
        assertEquals(0, discardPart(asked, elsewhere))
        assertTrue(elsewhere.isFile)
    }

    @Test fun nothingToRemoveIsNotAnError() {
        assertEquals(0, discardPart(File(models(), "gone.litertlm.part"), null))
    }
}
