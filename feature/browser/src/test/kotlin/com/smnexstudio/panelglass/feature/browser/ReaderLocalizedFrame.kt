package com.smnexstudio.panelglass.feature.browser

import android.text.TextUtils
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.ui.PanelglassTheme

/**
 * A frame drawn the way the phone would draw it: the theme, and the direction the frame's own locale asks for.
 *
 * Robolectric's window keeps a left-to-right direction even when its resources are Arabic, so a capture taken through
 * [PanelglassTheme] alone lays an Arabic row out the English way: the words shape right to left but every row, chip and
 * button is placed from the left. That is what made the first private-window frame wrong, and it was the harness rather
 * than the bar: the bar is a plain Row, and a Row follows the direction it is given. The direction is read from the
 * configuration's locale rather than pinned, so an Arabic frame comes out right to left and an English one left to
 * right, and neither can inherit the other's.
 */
@Composable
internal fun ReaderLocalizedFrame(theme: AppTheme = AppTheme.DEFAULT, content: @Composable () -> Unit) {
    val rtl = TextUtils.getLayoutDirectionFromLocale(LocalConfiguration.current.locales[0]) == View.LAYOUT_DIRECTION_RTL
    CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        PanelglassTheme(theme) { content() }
    }
}
