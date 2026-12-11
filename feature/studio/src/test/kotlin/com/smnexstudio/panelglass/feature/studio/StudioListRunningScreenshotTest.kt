package com.smnexstudio.panelglass.feature.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smnexstudio.panelglass.core.data.db.MangaSummary
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.ui.NavTab
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import com.smnexstudio.panelglass.core.ui.PillNavBar
import com.smnexstudio.panelglass.core.ui.PrimaryPill
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.headingFont
import com.smnexstudio.panelglass.core.ui.R as UiR
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A series with a batch running on it, on the Studio list as Marwan reads it: veiled cover, faded ink, and the batch's
 * own percentage in a ring over the cover, with the two series beside it left untouched.
 *
 * The point of the picture is the comparison inside one row: the faded card has to read as busy without reading as
 * gone, the ring has to stay legible over a dark cover, and the neighbours must not fade with it. The card is also
 * deliberately still tappable while it runs, so the veil cannot be so heavy that the cover stops looking like a way in.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
class StudioListRunningScreenshotTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    /**
     * A cover with some structure on it rather than a flat colour: the whole point of the picture is whether the veil
     * over a running series still lets its cover read, and a single colour cannot show that.
     */
    private fun cover(shade: Int): File {
        val bmp = Bitmap.createBitmap(120, 180, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(shade)
        val paint = Paint().apply { isAntiAlias = true }
        paint.color = 0xFF9FB3C8.toInt()
        canvas.drawCircle(60f, 60f, 34f, paint)
        paint.color = 0xFF3E5C76.toInt()
        canvas.drawRect(14f, 110f, 106f, 132f, paint)
        paint.color = 0xFFE0C36B.toInt()
        canvas.drawRect(14f, 140f, 74f, 156f, paint)
        val file = File.createTempFile("cover", ".png")
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return file
    }

    private fun tile(title: String, id: Long, chapters: Int, pages: Int, reviewed: Int, progress: Float?) = MangaTile(
        MangaSummary(Manga(title = title, id = id), chapterCount = chapters, pageCount = pages, reviewedCount = reviewed, coverFile = null),
        cover(if (progress == null) 0xFF2E3A4A.toInt() else 0xFF1B2430.toInt()),
        custom = false,
        progress = progress,
    )

    @Test
    fun aRunningSeriesIsFadedWithItsRingAndItsNeighboursAreNot() {
        compose.setContent {
            // The direction is provided here rather than left to the qualifier: Robolectric gives the resources the
            // Arabic locale, but the activity's window keeps a left-to-right direction, so a capture taken without this
            // shows Arabic words laid out left to right - a picture of a screen nobody will ever see.
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    Column(Modifier.fillMaxSize().background(Tokens.Bg)) {
                        // The system's status bar is not part of a Robolectric window, so it is drawn here.
                        Row(
                            Modifier.fillMaxWidth().height(24.dp).padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("9:41", fontSize = 11.sp, color = Tokens.Ink, fontWeight = FontWeight.W700)
                            Spacer(Modifier.weight(1f))
                            Text("\u25CF \u25CF \u25CF", fontSize = 8.sp, color = Tokens.InkSoft)
                        }
                        // The title row and the search row are the real screen's own, so the row of cards is judged at
                        // the width it actually gets.
                        Row(
                            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    stringResource(UiR.string.nav_studio), fontFamily = headingFont(),
                                    fontWeight = FontWeight.W800, fontSize = 22.sp, color = Tokens.Ink,
                                )
                                Text(
                                    stringResource(UiR.string.studio_subtitle), fontFamily = headingFont(),
                                    fontSize = 13.sp, color = Tokens.InkFaint,
                                )
                            }
                            IconButton(onClick = {}) {
                                Icon(Icons.Filled.TextFields, contentDescription = null, tint = Tokens.Ink)
                            }
                            PrimaryPill(stringResource(UiR.string.studio_import).uppercase(), letterSpaced = true, onClick = {})
                        }
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f).height(38.dp))
                        }
                        Row(
                            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            // Three columns: what GridCells.Adaptive(100.dp) gives a 411dp phone.
                            MangaCard(tile("Solo Leveling", 1L, 12, 240, 96, 0.42f), Modifier.weight(1f)) { }
                            MangaCard(tile("The Beginning After The End", 2L, 32, 640, 210, null), Modifier.weight(1f)) { }
                            MangaCard(tile("Tomb Raider King", 3L, 8, 160, 160, null), Modifier.weight(1f)) { }
                        }
                        Spacer(Modifier.weight(1f))
                        PillNavBar(tabs = tabs(), selected = "studio", onSelect = {})
                    }
                }
            }
        }
        capture("studio-list-running-ar")
    }

    @Composable
    private fun tabs(): List<NavTab> = listOf(
        NavTab("sites", stringResource(UiR.string.nav_sites), Icons.AutoMirrored.Filled.ViewList),
        NavTab("history", stringResource(UiR.string.nav_history), Icons.Filled.History),
        NavTab("running", stringResource(UiR.string.running_tab), Icons.Filled.Autorenew),
        NavTab("studio", stringResource(UiR.string.nav_studio), Icons.Filled.AutoStories),
        NavTab("settings", stringResource(UiR.string.nav_settings), Icons.Filled.Settings),
    )

    /**
     * The window is drawn into a bitmap directly instead of through captureToImage: under Robolectric that path waits
     * for a redraw the test window never performs, and the capture times out before anything is written.
     */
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
