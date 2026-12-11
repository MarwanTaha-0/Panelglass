package com.smnexstudio.panelglass.feature.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.smnexstudio.panelglass.core.ui.ChoiceSheetBody
import com.smnexstudio.panelglass.feature.studio.importer.ImportSource
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.R as UiR
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The import source sheet in both languages, the same state, hosted the same way.
 *
 * Its two notes open with a Latin word (PNG, ZIP), which is the shape that used to lay an Arabic line out left to right
 * and put its list backwards: the reader met AVIF before PNG. The pair is the check that the screen's direction now
 * decides, not the first word.
 *
 * The sheet's body is drawn inside the screen rather than in the sheet's own window: a capture only reaches the
 * activity's window, and that window keeps Robolectric's left-to-right direction whatever the locale says. The card, the
 * drag handle and the rounded top are drawn here so the frame looks like the sheet on the phone.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class ImportSourceSheetScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    @Config(qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
    fun theSourceSheetIsDrawnInArabic() = sheet("studio-source-sheet-ar")

    @Test
    @Config(qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
    fun theSourceSheetIsDrawnInEnglish() = sheet("studio-source-sheet-en")

    private fun sheet(name: String) {
        compose.setContent {
            LocalizedFrame {
                Column(Modifier.fillMaxSize().background(Tokens.Bg)) {
                    Spacer(Modifier.weight(1f))
                    Column(
                        Modifier.fillMaxWidth()
                            .background(Tokens.Card, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                            .padding(top = 10.dp),
                    ) {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Box(Modifier.size(width = 32.dp, height = 4.dp).background(Tokens.Border, RoundedCornerShape(2.dp)))
                        }
                        Spacer(Modifier.height(10.dp))
                        val names = ImportSource.entries.associateWith { sourceName(it) }
                        val notes = ImportSource.entries.associateWith { sourceNote(it) }
                        ChoiceSheetBody<ImportSource?>(
                            stringResource(UiR.string.studio_import_from),
                            ImportSource.entries,
                            null,
                            render = { it?.let(names::getValue).orEmpty() },
                            onPick = {},
                            subtitle = { it?.let(notes::getValue) },
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        val dir = File("build/screenshots").apply { mkdirs() }
        runCatching {
            val view = compose.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }.onFailure { e ->
            File(dir, "$name-failure.txt").writeText(e.stackTraceToString())
        }.getOrThrow()
    }
}
