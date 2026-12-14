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
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.LayoutDirection
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.model.BatchQueue
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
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
}
