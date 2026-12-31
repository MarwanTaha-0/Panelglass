package com.smnexstudio.panelglass.feature.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.LayoutDirection
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Locale
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * The series' failed pages in English, which is the language whose words are longest for these two buttons: the bar has
 * to hold "Ignore failed" beside "Retry failed" without either being cut.
 *
 * A class of its own rather than a method in the Arabic one: a test's qualifiers are merged with its class's, and the
 * Arabic class's language would win, so the picture would come out in the wrong language under an English name.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-rUS-w411dp-h500dp-xxhdpi")
class SeriesFailuresBarEnglishScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theBarIsDrawnInEnglish() {
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    Column(Modifier.fillMaxWidth().background(Color.White)) {
                        SeriesFailuresBar(pages = 12, units = 0, onOpen = {}, onRetry = {}, onIgnore = {})
                    }
                }
            }
        }
        compose.waitForIdle()

        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File("build/screenshots").apply { mkdirs() }.resolve("series-failed-bar-en.png").outputStream()
            .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }

        // The picture has to be in the language its name says: the words are the app's own, not a default fallback.
        val count = String.format(Locale.US, compose.activity.getString(UiR.string.studio_series_failed), 12)
        compose.onNodeWithText(count).assertExists()
        compose.onNodeWithText(compose.activity.getString(UiR.string.studio_series_retry_failed)).assertExists()
        compose.onNodeWithText(compose.activity.getString(UiR.string.studio_series_ignore_failed)).assertExists()
    }

    /** Real page images for the thumbnails, so the picture shows the row and not an empty frame. */
    private fun pagesOnDisk(failures: SeriesFailures): File {
        val root = File(compose.activity.cacheDir, "unfinished-pages-en").apply { deleteRecursively(); mkdirs() }
        failures.pages.forEachIndexed { i, page ->
            val f = File(root, page.file).apply { parentFile?.mkdirs() }
            val bmp = Bitmap.createBitmap(60, 84, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.drawColor(0xFFEFE7D6.toInt())
            val paint = android.graphics.Paint().apply { color = 0xFF20242B.toInt() }
            canvas.drawRect(6f, 12f + i * 6f, 54f, 34f + i * 6f, paint)
            f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        return root
    }

    /**
     * The list the count opens, in English: the words that are longest for these actions.
     *
     * Taller than the class's own viewport, and only taller: the bar's picture is a bar, and the sheet's three actions
     * do not fit in the 500dp the bar is drawn at. The language still comes from the class.
     */
    @Test
    @Config(qualifiers = "w411dp-h900dp-xxhdpi")
    fun theSheetIsDrawnInEnglish() {
        val failures = SeriesFailures(
            listOf(
                UnfinishedPage(11L, 101L, 12f, "", 0, "pages/a/original.png"),
                UnfinishedPage(11L, 102L, 12f, "", 3, "pages/b/original.png"),
                UnfinishedPage(12L, 201L, 13f, "", 1, "pages/c/original.png", attempts = 2),
            ),
        )
        val root = pagesOnDisk(failures)
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    Column(Modifier.fillMaxWidth().background(Color.White)) {
                        UnfinishedPagesSheetBody(
                            failures = failures,
                            picked = setOf(101L, 201L),
                            pageFile = { rel -> File(root, rel) },
                            onToggle = {}, onPickAll = {}, onRetry = {}, onIgnore = {},
                            onRetryAndIgnoreRest = {}, onOpenPage = { _, _ -> },
                            listState = rememberLazyListState(), onDismiss = {},
                        )
                    }
                }
            }
        }
        compose.waitForIdle()

        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File("build/screenshots").apply { mkdirs() }.resolve("series-failed-sheet-en.png").outputStream()
            .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }

        compose.onNodeWithText(compose.activity.getString(UiR.string.studio_unfinished_title)).assertExists()
        compose.onNodeWithText(compose.activity.getString(UiR.string.studio_unfinished_retry_selected)).assertExists()
        compose.onNodeWithText(compose.activity.getString(UiR.string.studio_unfinished_ignore_selected)).assertExists()
        // The third answer, in the language whose words for it is longest: drawn whole, under the two it belongs with.
        compose.onNodeWithText(compose.activity.getString(UiR.string.studio_unfinished_retry_and_ignore_rest))
            .assertIsEnabled()
            .assertIsDisplayed()
    }

    /**
     * And on a short screen the three actions stay in reach: the list is what gives way, not the buttons.
     *
     * This is the class's own 500dp viewport - the height the sheet's third action fell off before the list was weighted.
     */
    @Test
    fun theActionsStayInReachOnAShortScreen() {
        val failures = SeriesFailures(
            listOf(
                UnfinishedPage(11L, 101L, 12f, "", 0, "pages/a/original.png"),
                UnfinishedPage(11L, 102L, 12f, "", 3, "pages/b/original.png"),
                UnfinishedPage(12L, 201L, 13f, "", 1, "pages/c/original.png"),
                UnfinishedPage(12L, 202L, 13f, "", 4, "pages/d/original.png"),
            ),
        )
        val root = pagesOnDisk(failures)
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    Column(Modifier.fillMaxWidth().background(Color.White)) {
                        UnfinishedPagesSheetBody(
                            failures = failures,
                            picked = setOf(101L),
                            pageFile = { rel -> File(root, rel) },
                            onToggle = {}, onPickAll = {}, onRetry = {}, onIgnore = {},
                            onRetryAndIgnoreRest = {}, onOpenPage = { _, _ -> },
                            listState = rememberLazyListState(), onDismiss = {},
                        )
                    }
                }
            }
        }
        compose.waitForIdle()

        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File("build/screenshots").apply { mkdirs() }.resolve("series-failed-sheet-en-short.png").outputStream()
            .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }

        // All three, on screen, in a viewport shorter than the sheet's own list wants to be.
        listOf(
            UiR.string.studio_unfinished_retry_selected,
            UiR.string.studio_unfinished_ignore_selected,
            UiR.string.studio_unfinished_retry_and_ignore_rest,
        ).forEach { id ->
            compose.onNodeWithText(compose.activity.getString(id)).assertIsEnabled().assertIsDisplayed()
        }
    }
}
