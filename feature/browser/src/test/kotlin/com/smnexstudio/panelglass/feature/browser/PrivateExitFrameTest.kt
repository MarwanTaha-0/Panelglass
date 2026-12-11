package com.smnexstudio.panelglass.feature.browser

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.ui.Tokens
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The question the X asks, drawn as it appears over the reader, in both languages.
 *
 * He has not seen this wording yet and will have an opinion about it, so it is drawn before it is shown: the same
 * composable the dialog wraps, on the card it sits on, through the provider that sets the direction from the frame's own
 * locale - Robolectric leaves the window left to right under an Arabic qualifier, and a frame drawn without that is an
 * English layout wearing Arabic words.
 */
@Composable
private fun TheQuestion() {
    Column(Modifier.fillMaxWidth().padding(24.dp)) {
        Column(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(Tokens.Card)
                .padding(20.dp),
        ) {
            PrivateExitQuestion(onStepOut = {}, onClose = {})
        }
    }
}

private fun save(name: String, view: View) {
    val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
    view.draw(Canvas(bitmap))
    File("build/screenshots").apply { mkdirs() }.resolve("$name.png").outputStream()
        .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h300dp-xxhdpi")
class PrivateExitQuestionArabicFrameTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theQuestionReadsRightToLeft() {
        compose.setContent { ReaderLocalizedFrame(AppTheme.DEFAULT) { TheQuestion() } }
        compose.waitForIdle()
        save("private-exit-question-ar", compose.activity.window.decorView)
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-rUS-ldltr-w411dp-h300dp-xxhdpi")
class PrivateExitQuestionEnglishFrameTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theQuestionReadsLeftToRight() {
        compose.setContent { ReaderLocalizedFrame(AppTheme.DEFAULT) { TheQuestion() } }
        compose.waitForIdle()
        save("private-exit-question-en", compose.activity.window.decorView)
    }
}
