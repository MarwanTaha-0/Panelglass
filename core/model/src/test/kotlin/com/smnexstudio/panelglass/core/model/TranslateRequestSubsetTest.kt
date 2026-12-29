package com.smnexstudio.panelglass.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * A subset of a page's work is the same page's work.
 *
 * The subset request is what a retry inside a page is made of - a chunk the on-device engine translates on its own, a
 * part asked again after a refusal - and it was built without the Custom AI entry the page belongs to. A batch that had
 * moved to another entry went back to the reader's for that part, which is the one thing the ladder exists to prevent.
 */
class TranslateRequestSubsetTest {

    private val items = listOf(
        RegionItem(0, "img", RegionKind.ENCLOSED, "こんにちは"),
        RegionItem(1, "img", RegionKind.ENCLOSED, "ありがとう"),
        RegionItem(2, "img", RegionKind.ENCLOSED, "おやすみ"),
    )

    @Test
    fun aSubsetKeepsTheEntryThePageBelongsTo() {
        val page = TranslateRequest(items, Lang.JA, Lang.AR, customEntryId = "c2", contextLines = 3)

        val part = page.withItems(items.take(1))

        assertEquals("c2", part.customEntryId, "the subset lost the entry the page belongs to")
        assertEquals(3, part.contextLines)
        assertEquals(listOf(0), part.items.map { it.i })
    }

    @Test
    fun aPageWithNoEntryLeavesTheSubsetToTheSelection() {
        val part = TranslateRequest(items, Lang.JA, Lang.AR).withItems(items.drop(1))

        assertEquals(null, part.customEntryId)
        assertEquals(listOf(1, 2), part.items.map { it.i })
    }
}
