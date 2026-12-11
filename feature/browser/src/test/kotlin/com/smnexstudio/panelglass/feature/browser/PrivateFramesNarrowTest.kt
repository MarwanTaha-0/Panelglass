package com.smnexstudio.panelglass.feature.browser

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.R as UiR
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The private window's exit question on the narrowest phone there is, with the largest font Android offers.
 *
 * This is the width and the text size of a phone set to "Largest" in Accessibility, which is the setting that turns a
 * row of two answers into one answer: a Row measures the first child with the whole width and the second with whatever
 * is left, and when the first one takes all of it the second is laid out zero pixels wide - present in the tree, named
 * for TalkBack, and impossible to see or tap. The answer that disappeared was the one that keeps the session.
 *
 * 320 dp is the narrowest window Android still supports, and fontScale 2.0 is the top of the system's own font slider.
 */
@Composable
private fun AtTheLargestFont(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) { content() }
}

@Composable
private fun TheQuestion() {
    Column(Modifier.fillMaxWidth().padding(12.dp)) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Tokens.Card).padding(16.dp)) {
            PrivateExitQuestion(onStepOut = {}, onClose = {})
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-rUS-ldltr-w320dp-h640dp-xhdpi")
class PrivateExitQuestionNarrowEnglishTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun bothAnswersAreOnTheScreenAndTappable() {
        compose.setContent { ReaderLocalizedFrame(AppTheme.DEFAULT) { AtTheLargestFont { TheQuestion() } } }
        compose.waitForIdle()
        val close = compose.activity.getString(UiR.string.private_exit_close)
        val stepOut = compose.activity.getString(UiR.string.private_exit_step_out)
        compose.onNodeWithText(stepOut).assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithText(close).assertIsDisplayed().assertHasClickAction()
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w320dp-h640dp-xhdpi")
class PrivateExitQuestionNarrowArabicTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun bothAnswersAreOnTheScreenAndTappableRightToLeft() {
        compose.setContent { ReaderLocalizedFrame(AppTheme.DEFAULT) { AtTheLargestFont { TheQuestion() } } }
        compose.waitForIdle()
        val close = compose.activity.getString(UiR.string.private_exit_close)
        val stepOut = compose.activity.getString(UiR.string.private_exit_step_out)
        compose.onNodeWithText(stepOut).assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithText(close).assertIsDisplayed().assertHasClickAction()
    }
}
