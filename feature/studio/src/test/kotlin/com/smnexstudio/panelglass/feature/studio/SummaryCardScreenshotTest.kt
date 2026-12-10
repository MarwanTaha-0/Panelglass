package com.smnexstudio.panelglass.feature.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.smnexstudio.panelglass.core.model.ComicInfo
import com.smnexstudio.panelglass.core.model.Manga
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The summary card with the folder's own words in it.
 *
 * The stored copy and the file say different things on purpose: a frame where they matched would not show which one the
 * card is reading, and the line under the text is the only thing that tells him.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class SummaryCardScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val manga = Manga(
        id = 1,
        title = "Solo Leveling",
        summary = "The copy the app stored when the series was imported.",
    )

    private val file = ComicInfo(
        summary = "Sung Jinwoo was the weakest hunter of all mankind, until a system chose him. " +
            "This is the summary written in the folder's own ComicInfo.xml.",
    )

    private val translated = SummaryText.Done(
        "سونغ جين وو كان أضعف صيّاد بين البشر، حتى اختاره النظام. الترجمة دي تحت الأصل، مش بدله.",
    )

    @Test
    @Config(qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
    fun theCardsSummaryComesFromTheFolderWhenTheFolderHasOne() = capture("summary-from-file-en") {
        SummaryCard(manga, fromFile = file, translation = null, onEdit = {}, onChangeCover = {}, onTranslate = {})
    }

    @Test
    @Config(qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
    fun theCardsSummaryComesFromTheFolderRightToLeft() = capture("summary-from-file-ar") {
        SummaryCard(manga, fromFile = file, translation = null, onEdit = {}, onChangeCover = {}, onTranslate = {})
    }

    /** The translated summary under the original, with the action that asked for it. */
    @Test
    @Config(qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
    fun theTranslatedSummarySitsUnderTheOriginalRightToLeft() = capture("summary-translated-ar") {
        SummaryCard(manga, fromFile = file, translation = translated, onEdit = {}, onChangeCover = {}, onTranslate = {})
    }

    @Test
    @Config(qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
    fun theTranslatedSummarySitsUnderTheOriginal() = capture("summary-translated-en") {
        SummaryCard(
            manga,
            fromFile = file,
            translation = SummaryText.Done("Sung Jinwoo was the weakest hunter, until a system chose him. This is the translation."),
            onEdit = {}, onChangeCover = {}, onTranslate = {},
        )
    }

    /** The failure: the original stays, and the line says what did not happen rather than hiding it. */
    @Test
    @Config(qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
    fun aSummaryThatCouldNotBeTranslatedKeepsTheOriginalRightToLeft() = capture("summary-failed-ar") {
        SummaryCard(manga, fromFile = file, translation = SummaryText.Failed, onEdit = {}, onChangeCover = {}, onTranslate = {})
    }

    @Test
    @Config(qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
    fun aSummaryThatCouldNotBeTranslatedKeepsTheOriginal() = capture("summary-failed-en") {
        SummaryCard(manga, fromFile = file, translation = SummaryText.Failed, onEdit = {}, onChangeCover = {}, onTranslate = {})
    }

    private fun capture(name: String, content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.setContent {
            LocalizedFrame {
                Box(Modifier.fillMaxSize().background(Color(0xFFF7F6F2))) { content() }
            }
        }
        compose.waitForIdle()
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
