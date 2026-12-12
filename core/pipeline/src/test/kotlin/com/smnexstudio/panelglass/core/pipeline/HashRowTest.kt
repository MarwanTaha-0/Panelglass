package com.smnexstudio.panelglass.core.pipeline

import com.smnexstudio.panelglass.core.model.IntRect
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * The bytes one sampled row of the page contributes to the cache key, with the app's own drawing left out.
 *
 * The status disc and the patches already on screen are the app's, not the page's: hashing them made one viewport hash
 * differently on every capture, so the patch cache could never serve a viewport it had already translated.
 */
class HashRowTest {

    private val page = IntArray(64) { it * 1_000 }
    private val disc = IntRect(48, 0, 60, 12)

    @Test fun whatIsDrawnInsideAnIgnoredRectDoesNotReachTheHash() {
        val withPatch = page.copyOf().also { for (k in 48 until 60) it[k] = 0x123456 }
        val withAnotherPatch = page.copyOf().also { for (k in 48 until 60) it[k] = 0x654321 }
        assertArrayEquals(
            TranslationPipeline.rowBytes(withPatch, y = 4, ignore = listOf(disc)),
            TranslationPipeline.rowBytes(withAnotherPatch, y = 4, ignore = listOf(disc)),
        )
    }

    @Test fun thePageItselfIsStillHashed() {
        val changed = page.copyOf().also { it[10] = 0x00FF00 }
        assertNotEquals(
            TranslationPipeline.rowBytes(page, y = 4, ignore = listOf(disc)).toList(),
            TranslationPipeline.rowBytes(changed, y = 4, ignore = listOf(disc)).toList(),
        )
    }

    @Test fun aRectThatIsNotOnThisRowIgnoresNothing() {
        val changed = page.copyOf().also { for (k in 48 until 60) it[k] = 0x123456 }
        assertNotEquals(
            TranslationPipeline.rowBytes(page, y = 40, ignore = listOf(disc)).toList(),
            TranslationPipeline.rowBytes(changed, y = 40, ignore = listOf(disc)).toList(),
        )
    }

    @Test fun withNothingIgnoredTheRowIsThePage() {
        assertEquals(64 * 4, TranslationPipeline.rowBytes(page, y = 0, ignore = emptyList()).size)
        assertArrayEquals(
            TranslationPipeline.rowBytes(page, y = 0, ignore = emptyList()),
            TranslationPipeline.rowBytes(page, y = 0, ignore = emptyList()),
        )
    }
}
