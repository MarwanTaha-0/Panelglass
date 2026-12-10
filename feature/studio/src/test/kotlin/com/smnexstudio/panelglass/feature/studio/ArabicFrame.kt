package com.smnexstudio.panelglass.feature.studio

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.ui.PanelglassTheme

/**
 * A frame drawn the way an Arabic reader's phone draws it: the theme, and the direction the locale gives it.
 *
 * Robolectric's window keeps a left-to-right direction even when the resources are Arabic, so a capture taken through
 * [PanelglassTheme] alone laid the Arabic out the English way - title and every line at the left edge, rows in code
 * order - and proved nothing about the screen he actually sees. Every frame of an Arabic screen goes through here.
 */
@Composable
internal fun ArabicFrame(theme: AppTheme = AppTheme.DEFAULT, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        PanelglassTheme(theme) { content() }
    }
}
