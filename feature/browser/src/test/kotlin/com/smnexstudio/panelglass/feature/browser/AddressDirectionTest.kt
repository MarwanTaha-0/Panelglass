package com.smnexstudio.panelglass.feature.browser

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextDirection
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val ADDRESS = "https://www.google.com/search?q=vinland+saga"

/**
 * The address in the reader's pill is left to right in every language.
 *
 * An Arabic window laid it out right to left, so a long address was clipped at its start and the scheme, the one part
 * that says where the page came from, was the part that went missing. This asks the laid-out text itself which direction
 * it was laid out in, under the Arabic configuration, so the pill cannot be handed back to the layout's direction by a
 * later edit without this going red.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
class AddressDirectionArabicTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun drawnDirection(): TextDirection? {
        compose.setContent {
            ReaderLocalizedFrame {
                ReaderTopBar(
                    privateWindow = true, url = ADDRESS, onUrlChange = {}, onGo = {},
                    adBlockEnabled = true, onToggleAdBlock = {},
                    menuOpen = false, onMenuOpen = {}, onMenuDismiss = {}, onBack = {},
                ) {}
            }
        }
        compose.waitForIdle()
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(ADDRESS).fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        return results.firstOrNull()?.layoutInput?.style?.textDirection
    }

    @Test
    fun anArabicWindowStillLaysTheAddressOutLeftToRight() {
        assertEquals(TextDirection.Ltr, drawnDirection())
    }
}
