package com.smnexstudio.panelglass.feature.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.LayoutDirection
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import java.io.File
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * The list of unfinished pages, drawn inside the screen (a sheet is a window of its own and would come out blank): which
 * chapter, which page, what it looks like, and the tick that decides what the two actions are about.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h900dp-xxhdpi")
class UnfinishedPagesSheetScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    /** Five pages across two chapters, the third and the fifth already ticked. */
    private fun failures() = SeriesFailures(
        listOf(
            UnfinishedPage(11L, 101L, 12f, "", 0, "pages/a/original.png"),
            UnfinishedPage(11L, 102L, 12f, "", 1, "pages/b/original.png"),
            UnfinishedPage(11L, 103L, 12f, "", 4, "pages/c/original.png"),
            UnfinishedPage(12L, 201L, 13f, "", 0, "pages/d/original.png", attempts = 2),
            UnfinishedPage(12L, 202L, 13f, "", 2, "pages/e/original.png"),
        ),
        // Two units with no line: one under a chapter that also has failed pages, and one under a chapter that has
        // none - a chapter whose only unfinished item is a join is a chapter in this list too.
        units = listOf(
            UnfinishedSeam(
                chapterId = 11L, hostPageId = 101L, unitId = "seam:101:20,14,200,26", chapterNumber = 12f,
                aboveIndex = 0, belowIndex = 1, file = "pages/a/original.png", chapterSort = 0,
            ),
            UnfinishedSeam(
                chapterId = 13L, hostPageId = 301L, unitId = "seam:301:20,14,200,26", chapterNumber = 14f,
                aboveIndex = 0, belowIndex = 1, file = "pages/a/original.png", chapterSort = 2,
            ),
        ),
    )

    /**
     * Real page images for the thumbnails: a picture of grey boxes would say nothing about what the row looks like, and
     * a page whose image is gone already has its own state.
     */
    private fun pagesOnDisk(failed: SeriesFailures = failures()): File {
        val root = File(compose.activity.cacheDir, "unfinished-pages").apply { deleteRecursively(); mkdirs() }
        failed.pages.forEachIndexed { i, page ->
            val f = File(root, page.file).apply { parentFile?.mkdirs() }
            val bmp = Bitmap.createBitmap(60, 84, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.drawColor(0xFFEFE7D6.toInt())
            val paint = android.graphics.Paint().apply { color = 0xFF20242B.toInt() }
            canvas.drawRect(6f, 10f + i * 4f, 54f, 30f + i * 4f, paint)
            canvas.drawRect(6f, 40f + i * 4f, 44f, 58f + i * 4f, paint)
            f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        return root
    }

    private fun body(
        picked: Set<Long>,
        pickedUnits: Set<String> = emptySet(),
        failed: SeriesFailures = failures(),
        onRetry: () -> Unit = {},
        onIgnore: () -> Unit = {},
        onPickAll: () -> Unit = {},
        onRetryAndIgnoreRest: () -> Unit = {},
        onToggle: (Long) -> Unit = {},
        onToggleUnit: (UnfinishedSeam) -> Unit = {},
        onOpenPage: (Long, Int) -> Unit = { _, _ -> },
    ) {
        val root = pagesOnDisk(failed)
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    Column(Modifier.fillMaxWidth().background(Color.White)) {
                        UnfinishedPagesSheetBody(
                            failures = failed,
                            picked = picked,
                            pickedUnits = pickedUnits,
                            pageFile = { rel -> File(root, rel) },
                            onToggle = onToggle,
                            onToggleUnit = onToggleUnit,
                            onPickAll = onPickAll,
                            onRetry = onRetry,
                            onIgnore = onIgnore,
                            onRetryAndIgnoreRest = onRetryAndIgnoreRest,
                            onOpenPage = onOpenPage,
                            listState = rememberLazyListState(),
                            onDismiss = {},
                        )
                    }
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

    private fun text(id: Int, vararg args: Any) =
        if (args.isEmpty()) compose.activity.getString(id) else compose.activity.getString(id, *args)

    /** The count line as the sheet draws it: the app holds its numbers to Western digits in every language. */
    private fun countLine(n: Int) =
        String.format(Locale.US, compose.activity.resources.getString(UiR.string.studio_series_failed), n)

    /** The list with two pages ticked: grouped by chapter, and both actions ready to press. */
    @Test
    fun theSheetListsThePagesByChapter() {
        body(picked = setOf(103L, 202L))
        compose.waitForIdle()

        save("series-failed-sheet-ar", compose.activity.window.decorView)
        compose.onNodeWithText(text(UiR.string.studio_unfinished_title)).assertExists()
        compose.onNodeWithText(text(UiR.string.studio_series_failed_both, "5", "2")).assertExists()
        // Each chapter is named once, and each page once under it.
        compose.onNodeWithText(text(UiR.string.studio_chapter_short, "12")).assertExists()
        compose.onNodeWithText(text(UiR.string.studio_chapter_short, "13")).assertExists()
        // The chapter whose only unfinished item is a join is in the list, below the fold of a sheet this short: what the
        // capture shows is the two chapters above it, and SeriesFailuresUnitsTest is where its place in the order is
        // asserted, because a lazy list only composes what is on screen.
        compose.onNodeWithText(String.format(Locale.US, text(UiR.string.studio_unfinished_page), 5)).assertExists()
        compose.onNodeWithText(text(UiR.string.studio_unfinished_select_all)).assertExists()
        compose.onNodeWithText(text(UiR.string.studio_unfinished_retry_selected)).assertIsEnabled()
        compose.onNodeWithText(text(UiR.string.studio_unfinished_ignore_selected)).assertIsEnabled()
        compose.onNodeWithText(text(UiR.string.studio_unfinished_retry_and_ignore_rest)).assertIsEnabled()
            .assertIsDisplayed()
        // The one page that failed again says so, once: a page that failed a first time is not marked.
        compose.onAllNodesWithText(text(UiR.string.studio_unfinished_failed_again)).assertCountEquals(1)
    }

    /** Nothing ticked: both actions are drawn disabled, because neither would be about any page. */
    @Test
    fun bothActionsAreDisabledWithNothingTicked() {
        body(picked = emptySet())
        compose.waitForIdle()

        compose.onNodeWithText(text(UiR.string.studio_unfinished_retry_selected)).assertIsNotEnabled()
        compose.onNodeWithText(text(UiR.string.studio_unfinished_ignore_selected)).assertIsNotEnabled()
        compose.onNodeWithText(text(UiR.string.studio_unfinished_retry_and_ignore_rest)).assertIsNotEnabled()
    }

    /** Each action asks for its own thing, and the tick-everything row asks for the selection to change. */
    @Test
    fun theActionsAskForTheirOwnWork() {
        var retried = 0
        var ignored = 0
        var pickedAll = 0
        var both = 0
        body(
            picked = setOf(101L), onRetry = { retried++ }, onIgnore = { ignored++ }, onPickAll = { pickedAll++ },
            onRetryAndIgnoreRest = { both++ },
        )
        compose.waitForIdle()

        compose.onNodeWithText(text(UiR.string.studio_unfinished_retry_selected)).performClick()
        compose.onNodeWithText(text(UiR.string.studio_unfinished_ignore_selected)).performClick()
        compose.onNodeWithText(text(UiR.string.studio_unfinished_retry_and_ignore_rest)).performClick()
        compose.onNodeWithText(text(UiR.string.studio_unfinished_select_all)).performClick()

        compose.runOnIdle {
            assertEquals("Retry was not asked for once", 1, retried)
            assertEquals("Ignore was not asked for once", 1, ignored)
            assertEquals("Retry and ignore the rest was not asked for once", 1, both)
            assertEquals("Select all was not asked for once", 1, pickedAll)
        }
    }

    /**
     * The picture is the way into the page, as the chapter screen's own page tap is: it opens the page it shows, and it
     * does not tick the row it sits in - the tick is what the three actions are about.
     */
    @Test
    fun theThumbnailOpensItsPageAndDoesNotTickTheRow() {
        var opened: Pair<Long, Int>? = null
        var toggled = 0
        body(picked = setOf(103L), onToggle = { toggled++ }, onOpenPage = { chapterId, page -> opened = chapterId to page })
        compose.waitForIdle()

        // The third row is page 5 of chapter 11: the picture carries that page's own label.
        compose.onNodeWithContentDescription(String.format(Locale.US, text(UiR.string.studio_unfinished_page), 5))
            .performClick()

        compose.runOnIdle {
            assertEquals("the picture did not open the page it shows", 11L to 4, opened)
            assertEquals("opening a page ticked its row", 0, toggled)
        }
    }

    /** One page and one join, so both rows fit on a sheet this short and each can be pressed where it is drawn. */
    private fun onePageAndOneJoin(): SeriesFailures = SeriesFailures(
        listOf(UnfinishedPage(11L, 101L, 12f, "", 0, "pages/a/original.png")),
        units = listOf(
            UnfinishedSeam(
                chapterId = 11L, hostPageId = 101L, unitId = "seam:101:20,14,200,26", chapterNumber = 12f,
                aboveIndex = 0, belowIndex = 1, file = "pages/a/original.png", chapterSort = 0,
            ),
        ),
    )

    private val joinKey = "101:seam:101:20,14,200,26"

    /**
     * A unit ticked is what the two bulk answers are about, the same as a page: the unit has no line of its own to
     * answer, so before this its row could only be answered one word at a time.
     */
    @Test
    fun aTickedUnitIsWhatTheBulkAnswersAreAbout() {
        var ignored = 0
        // One page and one join, so the ticked join is drawn and not left below the fold of a lazy list.
        body(picked = emptySet(), pickedUnits = setOf(joinKey), failed = onePageAndOneJoin(), onIgnore = { ignored++ })
        compose.waitForIdle()

        save("series-failed-sheet-unit-ticked-ar", compose.activity.window.decorView)
        compose.onNodeWithText(text(UiR.string.studio_unfinished_retry_selected)).assertIsEnabled()
        compose.onNodeWithText(text(UiR.string.studio_unfinished_ignore_selected)).assertIsEnabled()
        // The last of the three is about pages only: a page that has a line waits while a join is answered, so with
        // only a join ticked it stays dead.
        compose.onNodeWithText(text(UiR.string.studio_unfinished_retry_and_ignore_rest)).assertIsNotEnabled()
        // One tick drawn, and it is the join's: no page is ticked.
        compose.onAllNodesWithContentDescription(text(UiR.string.cd_selected)).assertCountEquals(1)

        compose.onNodeWithText(text(UiR.string.studio_unfinished_ignore_selected)).performClick()
        compose.runOnIdle { assertEquals("the bulk ignore was not asked for once", 1, ignored) }
    }

    /**
     * The pages-only answer is dead as soon as a unit is ticked.
     *
     * "Retry the ticked pages and accept the rest of their chapters" is about pages: with a unit ticked, pressing it
     * would accept a unit he never answered.
     */
    @Test
    fun thePagesOnlyAnswerIsDeadWhenAUnitIsTicked() {
        body(picked = setOf(101L), pickedUnits = setOf(joinKey), failed = onePageAndOneJoin())
        compose.waitForIdle()

        compose.onNodeWithText(text(UiR.string.studio_unfinished_retry_selected)).assertIsEnabled()
        compose.onNodeWithText(text(UiR.string.studio_unfinished_ignore_selected)).assertIsEnabled()
        compose.onNodeWithText(text(UiR.string.studio_unfinished_retry_and_ignore_rest)).assertIsNotEnabled()
    }

    /** The row itself ticks the join, and it asks with the pair the row is stored by. */
    @Test
    fun theJoinRowTicksWhenItIsPressed() {
        var toggled: String? = null
        body(
            picked = emptySet(), failed = onePageAndOneJoin(),
            onToggleUnit = { seam -> toggled = seam.pickKey },
        )
        compose.waitForIdle()

        // The label itself, not the row's merged node: the row also holds the two words that answer one unit, and a
        // press at the row's centre lands on them. The label is the part of the row that only ticks it.
        compose.onNodeWithText(text(UiR.string.studio_seam_between, "1", "2"), useUnmergedTree = true).performClick()

        compose.runOnIdle { assertEquals("the join row did not tick", joinKey, toggled) }
    }
}
