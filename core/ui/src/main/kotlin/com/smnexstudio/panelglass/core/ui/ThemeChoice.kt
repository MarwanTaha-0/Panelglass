package com.smnexstudio.panelglass.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smnexstudio.panelglass.core.model.AppTheme

/**
 * The eight looks, two to a row, in the order the app lists them: Default, Panel Pop, Soft Bloom, Paper & Ink, each in
 * its light and its dark version.
 *
 * One grid serves both places the choice is made, the first run and Settings, so the eight cannot be presented two
 * different ways.
 */
@Composable
fun ThemeChoiceGrid(
    selectedTheme: AppTheme,
    onSelect: (AppTheme) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        for (row in AppTheme.entries.chunked(2)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                for (theme in row) {
                    ThemeChoiceCard(
                        theme = theme,
                        selected = theme == selectedTheme,
                        onClick = { onSelect(theme) },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/**
 * One of the eight: its own palette as a strip, its name, and its character line.
 *
 * The strip is the palette rather than a drawing of a screen. A drawing would have to exist twice, once per tone, and
 * the dark drawing is the one that goes stale first: it would keep showing a screen the app no longer has. The four
 * colours that say the most about a theme are its ground, its card, its accent and its second accent.
 */
@Composable
fun ThemeChoiceCard(
    theme: AppTheme,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = colorsFor(theme)
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(palette.card)
            .border(if (selected) 2.dp else 1.dp, if (selected) palette.yellow else palette.border, shape)
            .clickable(onClick = onClick)
            .padding(10.dp),
    ) {
        Row(Modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(10.dp))) {
            Box(Modifier.weight(1.4f).fillMaxHeight().background(palette.bg))
            Box(Modifier.weight(1f).fillMaxHeight().background(palette.card))
            Box(Modifier.weight(0.6f).fillMaxHeight().background(palette.yellow))
            Box(Modifier.weight(0.6f).fillMaxHeight().background(palette.skyDeep))
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = themeName(theme),
                fontFamily = Jakarta,
                fontSize = 13.sp,
                fontWeight = FontWeight.W700,
                color = palette.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (selected) {
                Icon(Icons.Filled.Check, contentDescription = null, tint = palette.yellow, modifier = Modifier.size(16.dp))
            }
        }
        Text(
            text = themeTag(theme),
            fontFamily = Jakarta,
            fontSize = 11.sp,
            fontWeight = FontWeight.W500,
            color = palette.inkSoft,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}
