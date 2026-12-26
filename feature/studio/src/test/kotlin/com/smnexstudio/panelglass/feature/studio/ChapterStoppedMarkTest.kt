package com.smnexstudio.panelglass.feature.studio

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import com.smnexstudio.panelglass.core.data.db.ChapterSummary
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import com.smnexstudio.panelglass.core.ui.R as UiR
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A chapter a batch was stopped on says so on its row, so he can find it again without the batch sheet.
 *
 * The mark comes from the batch record, not from page counts: a chapter with some pages translated and some not looks
 * the same whether a batch stopped on it or he translated part of it by hand.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
class ChapterStoppedMarkTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun chapter(id: Long) = ChapterSummary(
        chapter = Chapter(id = id, mangaId = 1L, number = id.toFloat(), title = "Chapter $id"),
        pageCount = 20,
        reviewedCount = 5,
        coverFile = null,
    )

    @Test
    fun aStoppedChapterSaysSoAndTheOneBesideItDoesNot() {
        val stopped = chapter(1L)
        val ordinary = chapter(2L)
        compose.setContent {
            PanelglassTheme(AppTheme.DEFAULT) {
                androidx.compose.foundation.layout.Column {
                    ChapterRow(stopped, { File("") }, stopped = true, onOpen = {}, onMenu = {})
                    ChapterRow(ordinary, { File("") }, stopped = false, onOpen = {}, onMenu = {})
                }
            }
        }
        val mark = compose.activity.getString(UiR.string.studio_chapter_stopped)
        compose.onAllNodesWithText(mark).assertCountEquals(1)
    }
}
