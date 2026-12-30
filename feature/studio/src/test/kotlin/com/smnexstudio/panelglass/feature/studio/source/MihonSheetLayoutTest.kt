package com.smnexstudio.panelglass.feature.studio.source

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.RoleFonts
import com.smnexstudio.panelglass.core.model.Settings
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.fonts.FontChoices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A sheet on the Mihon screen has room to be seen.
 *
 * The screen drew every one of its sheets as a later child of the column its own list already filled, and a column
 * gives what is left to what comes after it: the sheet was laid out with no height, so the chapter picker was pressed
 * and nothing happened, with no sheet and no dim. The sheet is drawn over the screen now, and the two tests here are
 * the two halves of that: the real sheet in the real layout, and the shape that failed.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
class MihonSheetLayoutTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun chapter(name: String, number: Float, pages: Int) = SourceChapter(
        name = name,
        uri = Uri.parse("content://mihon/local/tomb-raider-king/" + name),
        format = ChapterFormat.FOLDER,
        number = number,
        title = name,
        pages = pages,
        size = 1024L,
        info = null,
    )

    private fun series() = SourceSeries(
        name = "Tomb Raider King",
        uri = Uri.parse("content://mihon/local/tomb-raider-king"),
        key = "local/tomb-raider-king",
        info = null,
        chapters = listOf(chapter("Ch 001", 1f, 20), chapter("Ch 002", 2f, 18)),
    )

    @Test
    fun theChapterPickerIsOnTheScreen() {
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    MihonScreenLayout(
                        content = {
                            Column(Modifier.fillMaxSize()) { ChapterList(series()) }
                        },
                        sheets = {
                            BatchSheet(
                                series = series(),
                                settings = Settings(),
                                tgt = Lang.AR,
                                fonts = RoleFonts.single(null),
                                translated = emptySet(),
                                fontChoices = FontChoices(emptyList(), null, {}, {}),
                                onSetFont = { _, _ -> },
                                onSetSfx = {},
                                onSetSeams = {},
                                onSetQuality = {},
                                onSetBudget = {},
                                onStart = {},
                                onDismiss = {},
                            )
                        },
                    )
                }
            }
        }
        // The series' own name is drawn by the sheet and by nothing else on this screen, so finding it on screen is
        // finding the sheet on screen.
        val name = compose.onNodeWithText("Tomb Raider King")
        name.assertIsDisplayed()
        val bounds = name.getUnclippedBoundsInRoot()
        assertTrue("the sheet has real height", bounds.bottom - bounds.top > 0.dp)
    }

    @Test
    fun aSheetInsideTheColumnItsListFillsGetsNoHeight() {
        // The shape that shipped: a full-height list, then the sheet as its next sibling in the same column.
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    Column(Modifier.fillMaxSize().background(Tokens.Bg)) {
                        Box { ChapterList(series()) }
                        Text("sheet", modifier = Modifier.testTag(PROBE))
                    }
                }
            }
        }
        val probe = compose.onNodeWithTag(PROBE).getUnclippedBoundsInRoot()
        assertEquals("nothing after a list that fills its column gets height", 0.dp, probe.bottom - probe.top)
    }

    private companion object {
        const val PROBE = "sheet-probe"
    }
}
