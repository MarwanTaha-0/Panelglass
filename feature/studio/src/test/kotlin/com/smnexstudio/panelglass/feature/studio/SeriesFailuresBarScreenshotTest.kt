package com.smnexstudio.panelglass.feature.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.LayoutDirection
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import org.junit.Assert.assertEquals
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
 * The series' failed pages, drawn above the chapter list: the count, and the two answers the whole series can give at
 * once.
 *
 * The states that matter are the two the bar spends its life in: a series with pages to answer for, and one with none,
 * where both buttons are drawn disabled rather than the bar disappearing and the chapter list moving under his thumb.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h500dp-xxhdpi")
class SeriesFailuresBarScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun bar(count: Int, onOpen: () -> Unit = {}, onRetry: () -> Unit = {}, onIgnore: () -> Unit = {}) {
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    Column(Modifier.fillMaxWidth().background(Color.White)) {
                        SeriesFailuresBar(pages = count, units = 0, onOpen = onOpen, onRetry = onRetry, onIgnore = onIgnore)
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

    /** A label as the sheet words it. With no arguments the plain overload is used: the vararg one formats, and a
     *  sentence with a placeholder and nothing to put in it throws. */
    private fun text(id: Int, vararg args: Any) =
        if (args.isEmpty()) compose.activity.getString(id) else compose.activity.getString(id, *args)

    /**
     * The count line as the bar draws it: the app writes its numbers in Western digits in every language, so the
     * expectation is formatted the same way rather than with the device's digits. The format is read unformatted from
     * the resources for the same reason - [text] with no arguments would leave the placeholder in it.
     */
    private fun countLine(n: Int) =
        String.format(Locale.US, compose.activity.resources.getString(UiR.string.studio_series_failed), n)

    /** A series with pages to answer for: the count is drawn, and both buttons are there to press. */
    @Test
    fun theBarDrawsTheFailedPagesAndBothAnswers() {
        bar(count = 7)
        compose.waitForIdle()

        save("series-failed-bar-ar", compose.activity.window.decorView)
        compose.onNodeWithText(countLine(7)).assertExists()
        compose.onNodeWithText(text(UiR.string.studio_series_retry_failed)).assertIsEnabled()
        compose.onNodeWithText(text(UiR.string.studio_series_ignore_failed)).assertIsEnabled()
    }

    /**
     * Nothing failed: the bar says so, and both buttons are drawn disabled - a press that would ask for nothing is not
     * offered as if it could.
     */
    @Test
    fun bothAnswersAreDisabledWhenNothingFailed() {
        bar(count = 0)
        compose.waitForIdle()

        save("series-failed-bar-none-ar", compose.activity.window.decorView)
        compose.onNodeWithText(text(UiR.string.studio_series_failed_none)).assertExists()
        compose.onNodeWithText(text(UiR.string.studio_series_retry_failed)).assertIsNotEnabled()
        compose.onNodeWithText(text(UiR.string.studio_series_ignore_failed)).assertIsNotEnabled()
    }

    /**
     * The count is a button of its own, and pressing it asks for the list of which pages those are. At zero there is
     * nothing behind it, so it is not offered.
     */
    @Test
    fun theCountOpensTheListOfPages() {
        var opened = 0
        bar(count = 4, onOpen = { opened++ })
        compose.waitForIdle()

        compose.onNodeWithText(countLine(4)).performClick()
        compose.runOnIdle { assertEquals("the list was not asked for", 1, opened) }
    }

    /** At zero the count is a sentence, not a way in: there is no list to open, so it is drawn disabled. */
    @Test
    fun theCountIsNotAWayInWhenNothingIsUnfinished() {
        bar(count = 0)
        compose.waitForIdle()

        compose.onNodeWithText(text(UiR.string.studio_series_failed_none)).assertIsNotEnabled()
    }

    /** Each button asks for its own action, and neither asks for the other one. */
    @Test
    fun eachButtonAsksForItsOwnAction() {
        var retried = 0
        var ignored = 0
        bar(count = 2, onRetry = { retried++ }, onIgnore = { ignored++ })
        compose.waitForIdle()

        compose.onNodeWithText(text(UiR.string.studio_series_retry_failed)).performClick()
        compose.onNodeWithText(text(UiR.string.studio_series_ignore_failed)).performClick()

        compose.runOnIdle {
            assertEquals("Retry was not asked for once", 1, retried)
            assertEquals("Ignore was not asked for once", 1, ignored)
        }
    }
}
