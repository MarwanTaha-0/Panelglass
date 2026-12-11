package com.smnexstudio.panelglass.feature.studio.running

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.ui.NavTab
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import com.smnexstudio.panelglass.core.ui.PillNavBar
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The pill bar's tabs, as a screen reader meets them.
 *
 * Two things were wrong with it and both are silent to a sighted user: the tab he was on said nothing about being the
 * tab he was on (the yellow pill is the only marker, and a pill is a shape), and every tab's glyph carried the tab's
 * name as well as the name under it, so TalkBack read "الترجمة, الترجمة". The rail already did both right; this holds
 * the bar to the same rule.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
class NavTabSemanticsTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val tabs = listOf(
        NavTab("library", "المكتبة", Icons.Filled.AutoStories),
        NavTab("sites", "المواقع", Icons.AutoMirrored.Filled.ViewList),
        NavTab("history", "السجل", Icons.Filled.History),
        NavTab("studio", "الترجمة", Icons.Filled.Search),
        NavTab("settings", "الإعدادات", Icons.Filled.Settings),
    )

    /** The bar as the app builds it for [theme]. */
    private fun bar(selected: String, theme: AppTheme = AppTheme.DEFAULT) {
        compose.setContent {
            PanelglassTheme(theme) {
                Column(Modifier.fillMaxSize()) { PillNavBar(tabs, selected) {} }
            }
        }
    }

    @Test
    fun theTabHeIsOnIsTheOnlyOneThatSaysItIs() {
        bar("studio")
        compose.onNodeWithText("الترجمة").assertIsSelected()
        compose.onNodeWithText("المكتبة").assertIsNotSelected()
        compose.onNodeWithText("الإعدادات").assertIsNotSelected()
    }

    /**
     * Soft Bloom draws five glyphs with no words under them, so the glyph's own description is the only name a tab in
     * that theme has. Clearing it there (to stop the default bar reading its name twice) left every tab announcing
     * nothing but "tab", and this test is the one that would have caught it.
     */
    @Test
    fun aGlyphOnlyBarStillNamesItsTabs() {
        bar("studio", AppTheme.SOFT_BLOOM)
        compose.onNodeWithContentDescription("الترجمة").assertIsSelected()
        compose.onNodeWithContentDescription("المكتبة").assertIsNotSelected()
        compose.onNodeWithContentDescription("الإعدادات").assertIsNotSelected()
    }

    @Test
    fun aTabsGlyphIsNotASecondNameForIt() {
        bar("studio")
        val read = compose.onNodeWithText("الترجمة").fetchSemanticsNode().config
        assertTrue(
            "the icon repeats the label: ${read.getOrNull(SemanticsProperties.ContentDescription)}",
            read.getOrNull(SemanticsProperties.ContentDescription).orEmpty().isEmpty(),
        )
    }
}
