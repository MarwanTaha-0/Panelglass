package com.smnexstudio.panelglass.feature.studio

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
 * A frame drawn the way the phone would draw it: the theme, and the layout direction the frame's own locale asks for.
 *
 * Robolectric's window keeps a left-to-right direction even when the resources are Arabic, so a capture taken through
 * [PanelglassTheme] alone laid an Arabic screen out the English way and proved nothing about what he sees. The direction
 * is read from the configuration's locale rather than pinned: an Arabic frame comes out right to left, an English one
 * left to right, and neither can inherit the other's.
 */
@Composable
internal fun LocalizedFrame(theme: AppTheme = AppTheme.DEFAULT, content: @Composable () -> Unit) {
    val rtl = TextUtils.getLayoutDirectionFromLocale(LocalConfiguration.current.locales[0]) == View.LAYOUT_DIRECTION_RTL
    CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        PanelglassTheme(theme) { content() }
    }
}
