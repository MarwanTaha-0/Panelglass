package com.smnexstudio.panelglass

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.ui.Jakarta
import com.smnexstudio.panelglass.core.ui.headingFont
import com.smnexstudio.panelglass.core.ui.LocalAppTheme
import com.smnexstudio.panelglass.core.ui.ThemeChoiceGrid
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.themeBackground

/**
 * The question a fresh install opens on: which of the eight looks the app should wear.
 *
 * It is the same grid Settings shows, so the eight are never presented two ways, and the choice is taken the moment a
 * card is tapped: the whole screen is already drawn in the current theme, so a tap has to mean something rather than
 * wait for a button. A stored theme from before this question existed counts as answered, so an update never asks.
 */
@Composable
fun ThemeChoiceScreen(onPick: (AppTheme) -> Unit) {
    val theme = LocalAppTheme.current
    Column(
        Modifier
            .fillMaxSize()
            .themeBackground(theme)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 18.dp),
    ) {
        Text(
            text = stringResource(R.string.first_run_theme_title),
            fontFamily = headingFont(),
            fontWeight = FontWeight.W800,
            fontSize = 24.sp,
            color = Tokens.Ink,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.first_run_theme_note),
            fontFamily = Jakarta,
            fontSize = 13.sp,
            color = Tokens.InkSoft,
        )
        Spacer(Modifier.height(18.dp))
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
            ThemeChoiceGrid(selectedTheme = theme, onSelect = onPick)
            Spacer(Modifier.height(18.dp))
        }
    }
}
