package com.smnexstudio.panelglass.feature.studio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A sheet edits a draft that outlives the row under it and the sheet being closed.
 *
 * Both sheets are handed their row from a live flow, so anything that writes to that row while the sheet is open - a
 * summary translation finishing, a cover being written - hands the sheet a new instance. Keying the draft on the row
 * made that start the form again and take whatever was typed with it. And closing the sheet was the same loss: a swipe
 * down is a way to look at the page, not a decision to throw the typing away.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MetadataSheetDraftTest {
    @get:Rule val compose = createComposeRule()

    @Test fun aTypedTitleSurvivesTheSeriesRowChangingUnderTheSheet() {
        var manga by mutableStateOf(Manga(id = 7, title = "Inkwell", srcLang = Lang.JA, tgtLang = Lang.EN))
        compose.setContent { MangaSheet(manga, "Edit series", onDismiss = {}) { _, _ -> } }

        compose.onNodeWithTag(SHEET_SERIES_TITLE_TAG).performTextInput(" Two")
        // The row changes under the sheet, as a background write would.
        manga = manga.copy(summary = "A summary that arrived from the translator")

        compose.onNodeWithText("Inkwell Two").assertExists()
    }

    @Test fun closingAndReopeningKeepsWhatWasTyped() {
        val row = Manga(id = 7, title = "Inkwell", srcLang = Lang.JA, tgtLang = Lang.EN)
        val drafts = mutableStateMapOf<Long, Manga>()
        var open by mutableStateOf(true)
        // Exactly what the screen does with the sheet: the draft is kept outside it, so closing is not losing.
        compose.setContent {
            if (open) MangaSheet(
                initial = drafts[row.id] ?: row, saved = row, title = "Edit series",
                onDraft = { drafts[row.id] = it }, onDiscard = { drafts.remove(row.id) },
                onDismiss = { open = false },
            ) { _, _ -> }
        }

        compose.onNodeWithTag(SHEET_SERIES_TITLE_TAG).performTextInput(" Two")
        open = false
        open = true

        compose.onNodeWithText("Inkwell Two").assertExists()
    }

    @Test fun aTypedChapterTitleSurvivesTheChapterRowChangingUnderTheSheet() {
        var chapter by mutableStateOf(Chapter(id = 3, mangaId = 7, title = "Arrival"))
        compose.setContent { ChapterSheet(chapter, Lang.EN, onDismiss = {}) { } }

        // Number, volume, title: the third field is the chapter's title.
        compose.onNodeWithTag(SHEET_CHAPTER_TITLE_TAG).performTextInput("!")
        chapter = chapter.copy(notes = "Notes that arrived from elsewhere")

        compose.onNodeWithText("Arrival!").assertExists()
    }
}
