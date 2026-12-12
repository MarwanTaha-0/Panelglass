package com.smnexstudio.panelglass.feature.studio

import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.ui.R as UiR
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The draft a sheet edits, held by the screen.
 *
 * The sheet used to own it, so closing the sheet threw the typing away, and the row under it comes from a live flow, so
 * a background write restarted the form. Both are about this holder, not about the drawing: a ModalBottomSheet draws
 * its content in a window of its own, which a Compose test cannot reliably reach, so what is held still here is the
 * state, and the sheet is what reads it.
 */
class MetadataSheetDraftTest {
    private val series = Manga(id = 7, title = "Inkwell", srcLang = Lang.JA, tgtLang = Lang.EN)

    @Test
    fun theDismissLabelDoesNotPromiseToDiscardRetainedEdits() {
        assertEquals(UiR.string.action_close, metadataDismissLabel(keepsDraftOnClose = true))
        assertEquals(UiR.string.action_cancel, metadataDismissLabel(keepsDraftOnClose = false))
    }

    @Test
    fun aRowChangingUnderTheSheetDoesNotTouchTheDraft() {
        val drafts = SheetDrafts<Manga>()
        drafts.keep(series.id, series.copy(title = "Inkwell Two"))
        // The flow hands the sheet a new instance of the same row: a summary arrived, a cover was written.
        val rewritten = series.copy(summary = "A summary that arrived from the translator")
        assertEquals("Inkwell Two", drafts.shown(rewritten.id, rewritten).title)
    }

    @Test
    fun closingTheSheetKeepsTheDraftAndReopeningShowsIt() {
        val drafts = SheetDrafts<Manga>()
        drafts.keep(series.id, series.copy(title = "Inkwell Two"))
        // Closing is the screen no longer drawing the sheet; nothing here is told about it.
        assertTrue("there is an unsaved draft", drafts.has(series.id))
        assertEquals("Inkwell Two", drafts.shown(series.id, series).title)
    }

    @Test
    fun savingDropsTheDraft() {
        val drafts = SheetDrafts<Manga>()
        drafts.keep(series.id, series.copy(title = "Inkwell Two"))
        drafts.drop(series.id)
        assertFalse(drafts.has(series.id))
        assertEquals("the row as saved", "Inkwell", drafts.shown(series.id, series).title)
    }

    @Test
    fun theDiscardActionDropsTheDraft() {
        val drafts = SheetDrafts<Chapter>()
        val chapter = Chapter(id = 3, mangaId = 7, title = "Arrival")
        drafts.keep(chapter.id, chapter.copy(title = "Arrival!"))
        assertEquals("Arrival!", drafts.shownOrNull(chapter.id)?.title)
        drafts.drop(chapter.id)
        assertNull(drafts.shownOrNull(chapter.id))
    }
}
