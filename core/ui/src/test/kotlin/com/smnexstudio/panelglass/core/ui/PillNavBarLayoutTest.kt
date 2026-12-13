package com.smnexstudio.panelglass.core.ui

import androidx.activity.ComponentActivity
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import com.smnexstudio.panelglass.core.model.AppTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The bar with five tabs on a 360dp phone, in Arabic, in every theme that draws its own bar.
 *
 * The words are the whole tab in Paper & Ink and most of it in Panel Pop, and Arabic labels are longer than the English
 * ones: five tabs of fixed padding came to more width than the screen has, so the last tab was pushed off the edge in
 * one theme and squeezed into a column of single characters in the other. An equal share per tab, one line per label.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h800dp-xxhdpi")
class PillNavBarLayoutTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val labels = listOf("المكتبة", "الاستوديو", "المتصفح", "الإعدادات", "الرئيسية")

    private val tabs = labels.mapIndexed { i, label -> NavTab("tab$i", label, Icons.Filled.Home) }

    private fun assertEveryTabFits(theme: AppTheme) {
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                PanelglassTheme(theme) { PillNavBar(tabs = tabs, selected = "tab0", onSelect = {}) }
            }
        }
        val width = 360.dp
        for (label in labels) {
            val bounds = compose.onNodeWithText(label, useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertTrue(
                "$theme: \"$label\" runs past the right edge: ${bounds.right} > $width",
                bounds.right <= width,
            )
            assertTrue(
                "$theme: \"$label\" starts before the left edge: ${bounds.left}",
                bounds.left >= 0.dp,
            )
            // One line: a label that wrapped is a column of characters down the side of the bar.
            assertTrue(
                "$theme: \"$label\" is not one line: ${bounds.bottom - bounds.top}",
                bounds.bottom - bounds.top <= 26.dp,
            )
        }
    }

    @Test
    fun panelPopFitsFiveArabicTabs() = assertEveryTabFits(AppTheme.PANEL_POP)

    @Test
    fun paperAndInkFitsFiveArabicTabs() = assertEveryTabFits(AppTheme.PAPER_INK)
}
