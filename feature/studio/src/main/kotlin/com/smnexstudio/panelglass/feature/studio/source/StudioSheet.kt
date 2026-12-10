package com.smnexstudio.panelglass.feature.studio.source

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.smnexstudio.panelglass.core.ui.Tokens

/** The share of the space a sheet may take before its content starts scrolling inside it. */
internal const val SHEET_MAX = 0.75f

/** The cap for a sheet drawn where the app's own height is not known: a render, a screenshot, a preview. */
@Composable
internal fun sheetCap(): Dp = (LocalConfiguration.current.screenHeightDp * SHEET_MAX).dp

/**
 * A sheet that carries the yellow primary button, drawn inside the screen rather than in a window of its own.
 *
 * The app's Sites / History / Studio / Settings bar stays visible while a sheet is open, which is why this is not a
 * modal sheet: a modal one covers the whole window, that bar included. The sheet is laid out over the screen's own
 * content instead, which the host already pads above the bar, so the space it measures against is the space above the
 * bar and three quarters of that is its cap. Short content gives a short sheet; longer content grows it to the cap and
 * then scrolls inside it, with the button still at the foot of the sheet.
 */
@Composable
internal fun StudioSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    BackHandler(onBack = onDismiss)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val cap = maxHeight * SHEET_MAX
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.32f)).clickable(onClick = onDismiss))
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(Tokens.Card)
                .heightIn(max = cap),
            content = content,
        )
    }
}
