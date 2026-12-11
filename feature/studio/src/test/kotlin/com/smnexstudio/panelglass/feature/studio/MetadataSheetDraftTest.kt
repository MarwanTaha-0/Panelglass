package com.smnexstudio.panelglass.feature.studio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodes
import androidx.compose.ui.test.junit4.createComposeRule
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
 * A sheet edits a draft that outlives the row under it.
 *
 * Both sheets are handed their row from a live flow, so anything that writes to that row while the sheet is open - a
 * summary translation finishing, a cover being written - hands the sheet a new instance. Keying the draft on the row
 * made that start the form again and take whatever was typed with it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MetadataSheetDraftTest {
    @get:Rule val compose = createComposeRule()

    @Test fun aTypedTitleSurvivesTheSeriesRowChangingUnderTheSheet() {
        var manga by mutableStateOf(Manga(id = 7, title = "Inkwell", srcLang = Lang.JA, tgtLang = Lang.EN))
        compose.setContent { MangaSheet(manga, "Edit series", onDismiss = {}) { _, _ -> } }

        compose.onNode(hasSetTextAction()).performTextInput(" Two")
        // The row changes under the sheet, as a background write would.
        manga = manga.copy(summary = "A summary that arrived from the translator")

        compose.onNodeWithText("Inkwell Two").assertExists()
    }

    @Test fun aTypedChapterTitleSurvivesTheChapterRowChangingUnderTheSheet() {
        var chapter by mutableStateOf(Chapter(id = 3, mangaId = 7, title = "Arrival"))
        compose.setContent { ChapterSheet(chapter, Lang.EN, onDismiss = {}) { } }

        // Number, volume, title: the third field is the chapter's title.
        compose.onAllNodes(hasSetTextAction())[2].performTextInput("!")
        chapter = chapter.copy(notes = "Notes that arrived from elsewhere")

        compose.onNodeWithText("Arrival!").assertExists()
    }
}
