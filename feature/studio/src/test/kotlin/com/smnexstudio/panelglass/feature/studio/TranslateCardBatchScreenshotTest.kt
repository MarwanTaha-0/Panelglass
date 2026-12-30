package com.smnexstudio.panelglass.feature.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.LayoutDirection
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.model.BatchQueue
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.core.model.StudioStage
import com.smnexstudio.panelglass.core.ui.R as UiR
import com.smnexstudio.panelglass.feature.studio.translate.ChapterRun
import com.smnexstudio.panelglass.feature.studio.translate.RunPhase
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The translation card at a chapter boundary: this chapter's own run is over, and a batch is still going.
 *
 * That is the state he reported as "the screen was empty although a batch was running". The card used to draw progress
 * only from its own chapter's run, so it had nothing to say at exactly the moment the batch moved on. This draws the
 * card in that state, in Arabic, right to left, and writes the picture so it can be looked at rather than described.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h500dp-xxhdpi")
class TranslateCardBatchScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    /** A batch on its second of two chapters, twelve of sixty-nine pages into it. */
    private fun batch(): BatchQueue = BatchQueue.of(listOf(11L, 12L), 1L, emptyMap()).copy(
        current = 1,
        pagesBefore = 69,
        pagesInCurrent = 12,
        pagesInChapter = 69,
        pagesTotal = 138,
    )

    @Composable
    private fun TheCard() {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            PanelglassTheme(AppTheme.DEFAULT) {
                Column(Modifier.fillMaxWidth()) {
                    TranslationCard(
                        engine = EngineId.GOOGLE,
                        src = Lang.EN,
                        tgt = Lang.AR,
                        pages = emptyList(),
                        run = null,
                        batch = batch(),
                        onTranslate = {},
                        onContinue = {},
                        onTranslateAgain = {},
                        onCancel = {},
                        onChangeEngine = {},
                        onAddKey = {},
                        onDownloadPacks = {},
                        onReview = {},
                    )
                }
            }
        }
    }

    private fun save(name: String, view: View) {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File("build/screenshots").apply { mkdirs() }.resolve("$name.png").outputStream()
            .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun theCardShowsTheBatchAfterItsOwnChapterIsDone() {
        compose.setContent { TheCard() }
        compose.waitForIdle()
        save("studio-card-batch-ar", compose.activity.window.decorView)
    }

    /**
     * The chapter of a stopped batch, Arabic: the one button says it carries the batch on, not this chapter alone.
     */
    @Test
    fun aStoppedBatchesChapterSaysContinueTheBatchInArabic() =
        stoppedBatchesChapter("studio-card-continue-batch-ar", LayoutDirection.Rtl)

    /** The same in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w411dp-h500dp-xxhdpi")
    fun aStoppedBatchesChapterSaysContinueTheBatchInEnglish() =
        stoppedBatchesChapter("studio-card-continue-batch-en", LayoutDirection.Ltr)

    /**
     * A chapter a stopped batch holds, with one page left: the button is the batch's, and the press goes to the batch
     * rather than to this chapter's pages.
     */
    private fun stoppedBatchesChapter(name: String, direction: LayoutDirection) {
        val pages = List(3) { index ->
            StudioPage(
                id = index + 10L, chapterId = 1L, index = index, file = "page-$index.png", width = 800, height = 1200,
                stages = if (index == 2) setOf(StudioStage.DETECTED, StudioStage.READ, StudioStage.CLEANED) else StudioStage.entries.toSet(),
            )
        }
        var carriedTheBatch = false
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    Column(Modifier.fillMaxWidth()) {
                        TranslationCard(
                            engine = EngineId.QWEN15_LOCAL, src = Lang.EN, tgt = Lang.AR, pages = pages,
                            run = ChapterRun(1L, RunPhase.FAILED, failedPages = 1),
                            continueTheBatch = true, onContinueBatch = { carriedTheBatch = true },
                            onTranslate = { error("a stopped batch's chapter is not started on its own") },
                            onContinue = { error("the press must carry the batch, not this chapter's pages") },
                            onTranslateAgain = { error("nothing here offers a redo") }, onCancel = {},
                            onChangeEngine = {}, onAddKey = {}, onDownloadPacks = {}, onReview = {},
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        save(name, compose.activity.window.decorView)
        // The chapter's own Continue is not on the card at all: one button, and it is the batch's.
        compose.onNodeWithText(compose.activity.getString(UiR.string.studio_translate_continue).uppercase()).assertDoesNotExist()
        compose.onNodeWithText(compose.activity.getString(UiR.string.studio_translate_continue_batch).uppercase())
            .performSemanticsAction(SemanticsActions.OnClick)
        compose.runOnIdle { assertTrue("the press did not carry the batch", carriedTheBatch) }
    }

    /**
     * The same chapter once it is finished, Arabic: the batch still has work left, so the button is still the batch's.
     *
     * He said the button must run the whole batch, not this chapter. A chapter the batch already finished is where he
     * would look first after a stop, so Review cannot be the only thing there: the batch's own button is.
     */
    @Test
    fun aFinishedChapterOfAStoppedBatchSaysContinueTheBatchInArabic() =
        finishedChapterOfAStoppedBatch("studio-card-continue-batch-done-ar", LayoutDirection.Rtl)

    /** The same in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w411dp-h500dp-xxhdpi")
    fun aFinishedChapterOfAStoppedBatchSaysContinueTheBatchInEnglish() =
        finishedChapterOfAStoppedBatch("studio-card-continue-batch-done-en", LayoutDirection.Ltr)

    /** A chapter every page of which is translated, with a stopped batch behind it: the button is the batch's. */
    private fun finishedChapterOfAStoppedBatch(name: String, direction: LayoutDirection) {
        val pages = List(3) { index ->
            StudioPage(
                id = index + 10L, chapterId = 1L, index = index, file = "page-$index.png", width = 800, height = 1200,
                stages = StudioStage.entries.toSet(),
            )
        }
        var carriedTheBatch = false
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    Column(Modifier.fillMaxWidth()) {
                        TranslationCard(
                            engine = EngineId.QWEN15_LOCAL, src = Lang.EN, tgt = Lang.AR, pages = pages,
                            run = ChapterRun(1L, RunPhase.DONE),
                            continueTheBatch = true, onContinueBatch = { carriedTheBatch = true },
                            onTranslate = { error("a finished chapter is not translated again from here") },
                            onContinue = { error("the press must carry the batch, not this chapter's pages") },
                            onTranslateAgain = { error("nothing here offers a redo") }, onCancel = {},
                            onChangeEngine = {}, onAddKey = {}, onDownloadPacks = {},
                            onReview = { error("a batch's chapter must not offer Review instead of the batch") },
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        save(name, compose.activity.window.decorView)
        // Review belongs to a chapter with no batch behind it, and the chapter's own Continue is not there either.
        compose.onNodeWithText(compose.activity.getString(UiR.string.studio_review).uppercase()).assertDoesNotExist()
        compose.onNodeWithText(compose.activity.getString(UiR.string.studio_translate_continue).uppercase()).assertDoesNotExist()
        compose.onNodeWithText(compose.activity.getString(UiR.string.studio_translate_continue_batch).uppercase())
            .performSemanticsAction(SemanticsActions.OnClick)
        compose.runOnIdle { assertTrue("the press did not carry the batch", carriedTheBatch) }
    }

    /**
     * While the screen is still finding out whether a batch is behind the chapter, the card draws no button at all.
     *
     * The record is read when the screen opens, and until it is in the card used to offer Continue - and then swap to
     * the batch's own button a frame later. A button that changes under his finger is worse than a card that waits, so
     * none of the three is drawn: not Continue, not the batch's, not Review.
     */
    @Test
    fun anUnknownBatchStateDrawsNoButtonAtAll() {
        val pages = List(3) { index ->
            StudioPage(
                id = index + 10L, chapterId = 1L, index = index, file = "page-$index.png", width = 800, height = 1200,
                stages = if (index == 2) setOf(StudioStage.DETECTED, StudioStage.READ, StudioStage.CLEANED) else StudioStage.entries.toSet(),
            )
        }
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    Column(Modifier.fillMaxWidth()) {
                        TranslationCard(
                            engine = EngineId.QWEN15_LOCAL, src = Lang.EN, tgt = Lang.AR, pages = pages,
                            run = ChapterRun(1L, RunPhase.FAILED, failedPages = 1),
                            continueTheBatch = null,
                            onTranslate = { error("nothing may be started before the batch state is known") },
                            onContinue = { error("nothing may be started before the batch state is known") },
                            onContinueBatch = { error("nothing may be started before the batch state is known") },
                            onTranslateAgain = { error("nothing may be started before the batch state is known") },
                            onCancel = {}, onChangeEngine = {}, onAddKey = {}, onDownloadPacks = {},
                            onReview = { error("nothing may be started before the batch state is known") },
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(compose.activity.getString(UiR.string.studio_translate_continue).uppercase()).assertDoesNotExist()
        compose.onNodeWithText(compose.activity.getString(UiR.string.studio_translate_continue_batch).uppercase()).assertDoesNotExist()
        compose.onNodeWithText(compose.activity.getString(UiR.string.studio_review).uppercase()).assertDoesNotExist()
    }

    @Test
    fun continueCapturesOnlyTheRemainingPageWithoutOfferingAChapterRedo() {
        val pages = List(3) { index ->
            StudioPage(
                id = index + 10L, chapterId = 1L, index = index, file = "page-$index.png", width = 800, height = 1200,
                stages = if (index == 2) setOf(StudioStage.DETECTED, StudioStage.READ, StudioStage.CLEANED) else StudioStage.entries.toSet(),
            )
        }
        var continued: Set<Long>? = null
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    TranslationCard(
                        engine = EngineId.QWEN15_LOCAL, src = Lang.EN, tgt = Lang.AR, pages = pages,
                        run = ChapterRun(1L, RunPhase.FAILED, failedPages = 1),
                        onTranslate = { error("Continue must not start the chapter") }, onContinue = { continued = it },
                        onTranslateAgain = { error("A partial chapter must not offer a full redo here") }, onCancel = {},
                        onChangeEngine = {}, onAddKey = {}, onDownloadPacks = {}, onReview = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        save("studio-card-one-page-remaining-ar", compose.activity.window.decorView)
        compose.onNodeWithText(compose.activity.getString(UiR.string.studio_retranslate_chapter)).assertDoesNotExist()
        compose.onNodeWithText(compose.activity.getString(UiR.string.studio_translate_continue).uppercase())
            .performSemanticsAction(SemanticsActions.OnClick)
        compose.runOnIdle { assertEquals(setOf(12L), continued) }
    }

}
