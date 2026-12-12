package com.smnexstudio.panelglass.feature.browser

import com.smnexstudio.panelglass.core.model.IntRect
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** What a capture waits on before it reads a pixel, and the chapter's page list the queue is aimed with. */
class CaptureWaitTest {

    private val page = IntRect(0, 0, 1080, 1500)

    @Test
    fun anImageNothingWasDrawnOverIsWorthWaitingFor() {
        assertTrue(waitsForImages(listOf(page), patched = emptyList()))
    }

    @Test
    fun anImageWithOneBubbleLetteringItIsStillWorthWaitingFor() {
        // A webtoon page is one element taller than the screen, so it is one image with a whole strip on it. One bubble
        // lettered there is not the page read: what is still downloading is the rest of the strip, and the capture that
        // stops waiting for it paints the page in the source language and leaves it that way until he scrolls.
        assertTrue(waitsForImages(listOf(page), patched = listOf(IntRect(200, 300, 500, 600))))
    }

    @Test
    fun anImageItsPatchesCoverIsNotWorthWaitingFor() {
        assertFalse(waitsForImages(listOf(page), patched = listOf(IntRect(0, 0, 1080, 1500))))
    }

    @Test
    fun oneUnreadImageAmongReadOnesIsStillWorthWaitingFor() {
        val second = IntRect(0, 1500, 1080, 3000)
        val patched = listOf(IntRect(200, 300, 500, 600))
        assertTrue(waitsForImages(listOf(page, second), patched))
    }

    @Test
    fun aPageThatNamesNoImagesWaitsForNothing() {
        assertFalse(waitsForImages(emptyList(), patched = emptyList()))
    }

    @Test
    fun theWaitAndTheFollowUpAskDifferentQuestionsOfOnePage() {
        val oneBubble = listOf(IntRect(200, 300, 500, 600))
        // Most of this image has not been read, so a capture taken now would read it again: wait.
        assertTrue(waitsForImages(listOf(page), oneBubble))
        // But nothing on screen is untouched: every image has been lettered once, so a follow-up would find nothing. The
        // early exit that stops the watch is this number, and it has to keep working.
        assertEquals(0, unpatchedImages(listOf(page), oneBubble))
    }

    @Test
    fun aFollowUpIsOnlyWorthTakingForSomethingStillUnread() {
        // Images still downloading, and one of them has nothing lettered over it yet.
        assertTrue(followUpWanted(pending = 2, unpatched = 1))
        // Everything on screen is lettered: what arrives can only repeat a bubble already drawn.
        assertFalse(followUpWanted(pending = 2, unpatched = 0))
        // Nothing is downloading: there is nothing to wait for.
        assertFalse(followUpWanted(pending = 0, unpatched = 3))
    }

    @Test
    fun theChaptersPagesAreWalkedOnceAndThenKept() {
        val cache = ChapterKeysCache(ttlMs = 60_000)
        assertNull(cache.get("chapter-1", now = 0))
        cache.put("chapter-1", listOf("p1.jpg", "p2.jpg"), now = 1_000)
        assertEquals(listOf("p1.jpg", "p2.jpg"), cache.get("chapter-1", now = 30_000))
    }

    @Test
    fun anotherPageIsAnotherList() {
        val cache = ChapterKeysCache(ttlMs = 60_000)
        cache.put("chapter-1", listOf("p1.jpg"), now = 1_000)
        assertNull(cache.get("chapter-2", now = 2_000))
    }

    @Test
    fun aListReadLongAgoIsReadAgain() {
        val cache = ChapterKeysCache(ttlMs = 60_000)
        cache.put("chapter-1", listOf("p1.jpg"), now = 1_000)
        assertNull(cache.get("chapter-1", now = 61_001))
    }

    @Test
    fun aPageThatChangedForgetsItsList() {
        val cache = ChapterKeysCache(ttlMs = 60_000)
        cache.put("chapter-1", listOf("p1.jpg"), now = 1_000)
        cache.clear()
        assertNull(cache.get("chapter-1", now = 2_000))
    }
}
