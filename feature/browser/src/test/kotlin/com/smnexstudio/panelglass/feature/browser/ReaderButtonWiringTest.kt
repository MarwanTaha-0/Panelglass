package com.smnexstudio.panelglass.feature.browser

import android.content.Context
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.engine.mt.PageTranslator
import com.smnexstudio.panelglass.core.engine.mt.PairTranslator
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.smnexstudio.panelglass.core.ui.R as UiR

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReaderButtonWiringTest {
    @get:Rule val compose = createComposeRule()
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test fun theOrdinaryArrowGoesBackAndThePrivateXStillAsks() {
        var goBackCalls = 0
        var hasHistory = true
        var leaves = 0
        var questions = 0
        val goBack = { goBackCalls++; hasHistory }
        fun back(privateWindow: Boolean) = readerTopBack(privateWindow, goBack, { questions++ }, { leaves++ })
        back(false)
        assertEquals(1, goBackCalls)
        assertEquals(0, leaves)
        hasHistory = false
        back(false)
        assertEquals(2, goBackCalls)
        assertEquals(1, leaves)
        hasHistory = true
        back(true)
        assertEquals(2, goBackCalls)
        assertEquals(1, questions)
        assertEquals(1, leaves)
    }

    @Test fun theBlockedCountHasNoClickActionAndCanStillBeDismissed() {
        var dismisses = 0
        val caption = context.resources.getQuantityString(UiR.plurals.reader_blocked, 5, 5)
        val dismiss = context.getString(UiR.string.cd_dismiss)
        compose.setContent { BlockedRequestsStrip(5) { dismisses++ } }
        compose.onNodeWithText(caption).assertHasNoClickAction()
        // No parent row can consume a tap on this label under a merged semantics node either.
        assertEquals(1, compose.onAllNodes(hasClickAction()).fetchSemanticsNodes().size)
        compose.onNodeWithContentDescription(dismiss).performClick()
        assertEquals(1, dismisses)
    }

    @Test fun closingTheTranslateBarDoesNotCallRestore() = runTest {
        var shown = "Original text"
        val translator = PageTranslator().apply {
            translatorFactory = { _, _ -> object : PairTranslator {
                override suspend fun prepare() = Unit
                override suspend fun translate(text: String) = "Translated text"
                override fun close() = Unit
            } }
        }
        var collects = 0
        val page = PageTextTranslation(backgroundScope, translator, eval = { script ->
            when {
                "__pt.collect" in script -> if (++collects == 1) """[{"id":1,"text":"Original text"}]""" else "[]"
                "__pt.apply" in script -> { if ("Translated text" in script) shown = "Translated text"; null }
                "__pt.restore" in script -> { shown = "Original text"; null }
                else -> null
            }
        }, onTextChanged = {}, saveTarget = {}, fetchPacks = { false })
        page.pickSource("ja")
        page.open()
        runCurrent()
        assertEquals("Translated text", shown)
        page.close()
        runCurrent()
        assertFalse(page.state.value.open)
        assertTrue(page.state.value.on)
        assertEquals("Translated text", shown)
        page.showOriginal()
        runCurrent()
        assertEquals("Original text", shown)
    }
}
