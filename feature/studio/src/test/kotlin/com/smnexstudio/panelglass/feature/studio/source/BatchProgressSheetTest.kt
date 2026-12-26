package com.smnexstudio.panelglass.feature.studio.source

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import com.smnexstudio.panelglass.feature.studio.translate.PauseReason
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * What the batch sheet says about the files the copy-in could not bring in.
 *
 * A chapter whose folder holds a file that is not a page still arrives with fewer pages, and the copy-in is the only
 * place that knows: the scan counts pages by name without opening them. He asked for the skips to be reported, so the
 * sheet carries the count while the batch runs and after it stops, and says nothing at all when nothing was left out.
 * Compose on Robolectric (JUnit 4 via vintage).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BatchProgressSheetTest {
    @get:Rule val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun running(leftOut: Int) = MihonViewModel.Progress(
        position = 3, size = 12, pagesDone = 41, pagesTotal = 186,
        paused = false, running = true, canCarryOn = false, leftOut = leftOut,
    )

    private fun sheet(leftOut: Int) {
        compose.setContent {
            PanelglassTheme(AppTheme.DEFAULT) {
                BatchProgressSheetBody(running(leftOut))
            }
        }
    }

    @Test fun notificationCancelOpensTheQuestionEvenWithProgressTuckedAway() {
        assertFalse(showMihonProgressSheet(hasProgress = true, open = false, cancelAsked = false))
        assertTrue(showMihonProgressSheet(hasProgress = true, open = false, cancelAsked = true))
        assertFalse(showMihonProgressSheet(hasProgress = false, open = true, cancelAsked = true))
    }

    @Test fun anUnresolvedTranslatedLookupIsNotTheSameAsNoTranslatedChapters() {
        assertFalse(canOpenMihonBatchPicker(null))
        assertTrue(canOpenMihonBatchPicker(emptySet()))
        assertTrue(canOpenMihonBatchPicker(setOf(0, 1)))
    }

    @Test
    fun theFilesTheCopyInLeftOutAreCountedOnTheSheet() {
        sheet(leftOut = 3)
        val said = context.resources.getQuantityString(UiR.plurals.studio_progress_left_out, 3, 3)
        compose.onNodeWithText(said).assertExists()
    }

    @Test
    fun aBatchThatLeftNothingOutSaysNothingAboutIt() {
        sheet(leftOut = 0)
        val wouldSay = context.resources.getQuantityString(UiR.plurals.studio_progress_left_out, 0, 0)
        compose.onNodeWithText(wouldSay).assertDoesNotExist()
    }

    /**
     * A batch the phone is holding says why, in the words the notification already uses.
     *
     * The sheet said nothing at all, so a batch stopped by heat read as one that was simply slow.
     */
    @Test
    fun aBatchThePhoneIsHoldingSaysWhy() {
        compose.setContent {
            PanelglassTheme(AppTheme.DEFAULT) {
                BatchProgressSheetBody(
                    MihonViewModel.Progress(
                        position = 3, size = 12, pagesDone = 41, pagesTotal = 186,
                        paused = false, running = true, canCarryOn = false, pausedBy = PauseReason.HOT,
                    ),
                )
            }
        }
        compose.onNodeWithText(context.getString(UiR.string.studio_paused_hot)).assertExists()
    }

    /**
     * A batch that ran with no save folder picked translated its chapters and wrote nothing anywhere.
     *
     * It used to read as a plain "done", which is the one thing the sheet must not say about a series that is not in
     * the library: the count of chapters is said instead, with the picker beside it.
     */
    @Test
    fun aBatchThatWroteNothingSaysHowManyChaptersAreNotSaved() {
        compose.setContent {
            PanelglassTheme(AppTheme.DEFAULT) {
                BatchProgressSheetBody(
                    MihonViewModel.Progress(
                        position = 3, size = 12, pagesDone = 186, pagesTotal = 186,
                        paused = false, running = false, canCarryOn = false, notSaved = listOf(1L, 2L),
                    ),
                )
            }
        }
        val said = context.resources.getQuantityString(UiR.plurals.studio_progress_not_saved, 2, 2)
        compose.onNodeWithText(said).assertExists()
        compose.onNodeWithText(context.getString(UiR.string.studio_problem_pick_folder)).assertExists()
    }

    /**
     * A chapter that stopped over a page the engine could not translate: the sheet offers a way out of it.
     *
     * The count on this sheet says what was worked on, so a chapter with one bad page reads as 77 of 77 while the
     * chapter is not in the folder at all. The answer that writes it is here: the bad page left as it is.
     */
    @Test
    fun aChapterThatStoppedOverAFailedPageOffersToWriteItWithThatPageLeftAlone() {
        var asked = false
        compose.setContent {
            PanelglassTheme(AppTheme.DEFAULT) {
                BatchProgressSheetBody(stopped(failedPages = 1), onSaveWithFailed = { asked = true })
            }
        }
        compose.onNodeWithText(context.getString(UiR.string.studio_batch_save_with_failed)).assertExists().performClick()
        assertTrue("the sheet's own answer was not given", asked)
        // And the way back that is a run: a chapter that failed is carried on like a cancelled one.
        compose.onNodeWithText(context.getString(UiR.string.studio_progress_resume)).assertExists()
    }

    /** The same sheet for a chapter that failed at its write: nothing to accept, so nothing offers to accept it. */
    @Test
    fun aChapterWithNoFailedPageOffersNothingToLeaveAlone() {
        compose.setContent {
            PanelglassTheme(AppTheme.DEFAULT) {
                BatchProgressSheetBody(stopped(failedPages = 0))
            }
        }
        compose.onNodeWithText(context.getString(UiR.string.studio_batch_save_with_failed)).assertDoesNotExist()
    }

    /** A batch stopped on a chapter that failed: the count is what was worked on, and the sheet says so. */
    private fun stopped(failedPages: Int) = MihonViewModel.Progress(
        position = 3, size = 12, pagesDone = 77, pagesTotal = 77,
        paused = false, running = false, canCarryOn = true, stopped = listOf(7L), failedPages = failedPages,
    )
}
