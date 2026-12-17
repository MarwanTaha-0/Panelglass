package com.smnexstudio.panelglass.feature.studio

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import com.smnexstudio.panelglass.core.ui.R as UiR
import com.smnexstudio.panelglass.feature.studio.translate.ChapterRun
import com.smnexstudio.panelglass.feature.studio.translate.RunPhase
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChapterPauseControlsTest {
    @get:Rule val compose = createComposeRule()
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test fun aBatchOwnedChapterHasNoStandalonePauseControl() {
        showCard(batchOwned = true)
        compose.onNodeWithText(context.getString(UiR.string.action_cancel)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(UiR.string.action_pause)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(UiR.string.action_resume)).assertDoesNotExist()
        val runningTab = context.getString(UiR.string.running_tab)
        compose.onNodeWithText(context.getString(UiR.string.studio_chapter_batch_pause_note, runningTab)).assertIsDisplayed()
    }

    @Test fun anIndependentChapterStillHasPause() {
        showCard(batchOwned = false)
        compose.onNodeWithText(context.getString(UiR.string.action_pause)).assertIsDisplayed()
    }

    private fun showCard(batchOwned: Boolean) = compose.setContent {
        PanelglassTheme {
            TranslationCard(
                engine = EngineId.QWEN15_LOCAL, src = Lang.JA, tgt = Lang.EN, pages = emptyList(),
                run = ChapterRun(1, RunPhase.TRANSLATING, total = 2, batchOwned = batchOwned),
                onTranslate = {}, onContinue = {}, onTranslateAgain = {}, onCancel = {}, onChangeEngine = {},
                onAddKey = {}, onDownloadPacks = {}, onReview = {},
            )
        }
    }
}
