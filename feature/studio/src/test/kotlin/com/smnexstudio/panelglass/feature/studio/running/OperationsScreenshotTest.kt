package com.smnexstudio.panelglass.feature.studio.running

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.ui.NavTab
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import com.smnexstudio.panelglass.core.ui.PillNavBar
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.R as UiR
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The operations tab in Arabic with all three kinds of batch on it: one working, one paused, one waiting.
 *
 * Two things are being looked at. That the three states read apart from each other without a legend - a filled bar and
 * two controls, a grey bar and استكمال, and a row with no controls at all. And that five tabs still fit the pill bar in
 * Arabic, since this is the tab that makes it five.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
class OperationsScreenshotTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun threeKindsOfBatchReadApartAndFiveTabsStillFit() {
        val rows = listOf(
            OperationsRow(1L, "Solo Leveling", chapter = 3, chapters = 12, pagesDone = 118, pagesTotal = 240, state = OperationsState.RUNNING),
            OperationsRow(2L, "The Beginning After The End", chapter = 7, chapters = 32, pagesDone = 96, pagesTotal = 640, state = OperationsState.PAUSED),
            OperationsRow(3L, "Omniscient Reader", chapter = 1, chapters = 8, pagesDone = 0, pagesTotal = 160, state = OperationsState.WAITING),
        )
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    Column(Modifier.fillMaxSize().background(Tokens.Bg)) {
                        Row(
                            Modifier.fillMaxWidth().height(24.dp).padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("9:41", fontSize = 11.sp, color = Tokens.Ink, fontWeight = FontWeight.W700)
                            Spacer(Modifier.weight(1f))
                            Text("\u25CF \u25CF \u25CF", fontSize = 8.sp, color = Tokens.InkSoft)
                        }
                        Column(Modifier.weight(1f)) {
                            OperationsList(rows = rows, onPause = {}, onResume = {}, onStop = {})
                        }
                        PillNavBar(tabs = tabs(), selected = "running", onSelect = {})
                    }
                }
            }
        }
        capture("studio-running-ar")
    }

    /**
     * Pause and Cancel are what a running batch is steered with. They were 33 dp tall, and the card behind them is a
     * way into the series: a thumb that missed the chip by a few pixels opened a screen instead of pausing.
     */
    @Test
    fun pauseAndCancelAreThumbSized() {
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    OperationsList(
                        rows = listOf(
                            OperationsRow(1L, "Solo Leveling", chapter = 3, chapters = 12, pagesDone = 118, pagesTotal = 240, state = OperationsState.RUNNING),
                        ),
                        onPause = {}, onResume = {}, onStop = {},
                    )
                }
            }
        }
        compose.onNodeWithText(compose.activity.getString(UiR.string.studio_progress_pause)).assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText(compose.activity.getString(UiR.string.studio_progress_cancel)).assertHeightIsAtLeast(48.dp)
    }

    /**
     * The stop chip asks before anything stops. It used to cancel on the spot, while the sheet's own cancel asked - and
     * the chip sits under a thumb between pages, which is where an answer never gets read.
     */
    @Test
    fun theStopChipAsksBeforeAnythingStops() {
        var asked = 0
        var stopped = 0
        compose.setContent {
            PanelglassTheme(AppTheme.DEFAULT) {
                OperationsList(
                    rows = listOf(
                        OperationsRow(1L, "Solo Leveling", chapter = 3, chapters = 12, pagesDone = 118, pagesTotal = 240, state = OperationsState.RUNNING, startedAt = 1_000L),
                    ),
                    onPause = {}, onResume = {}, onStop = { stopped++ }, onAskStop = { asked++ },
                )
            }
        }
        compose.onNodeWithText(compose.activity.getString(UiR.string.studio_progress_cancel)).performClick()
        assertEquals("the chip stopped the batch without asking", 0, stopped)
        assertEquals("the chip did not raise the question", 1, asked)
    }

    @Composable
    private fun tabs(): List<NavTab> = listOf(
        NavTab("sites", stringResource(UiR.string.nav_sites), Icons.AutoMirrored.Filled.ViewList),
        NavTab("history", stringResource(UiR.string.nav_history), Icons.Filled.History),
        NavTab("running", stringResource(UiR.string.running_tab), Icons.Filled.Autorenew),
        NavTab("studio", stringResource(UiR.string.nav_studio), Icons.Filled.AutoStories),
        NavTab("settings", stringResource(UiR.string.nav_settings), Icons.Filled.Settings),
    )

    /** The window is drawn into a bitmap directly: captureToImage waits for a redraw Robolectric never performs. */
    private fun capture(name: String) {
        val dir = File("build/screenshots").apply { mkdirs() }
        runCatching {
            compose.waitForIdle()
            val view = compose.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }.onFailure { e ->
            File(dir, "$name-failure.txt").writeText(e.stackTraceToString())
        }.getOrThrow()
    }
}
