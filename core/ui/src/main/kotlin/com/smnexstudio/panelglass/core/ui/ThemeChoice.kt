package com.smnexstudio.panelglass.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.model.PrivateWindowTint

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
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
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

/** The name of one of the private window's nights, in the app's own words. */
fun privateTintName(tint: PrivateWindowTint): Int = when (tint) {
    PrivateWindowTint.NIGHT -> R.string.private_tint_night
    PrivateWindowTint.NAVY -> R.string.private_tint_navy
    PrivateWindowTint.PURPLE -> R.string.private_tint_purple
    PrivateWindowTint.TEAL -> R.string.private_tint_teal
}

/**
 * The private window's four nights, side by side, each drawn in its own colour.
 *
 * A list of names would not do here: the colour is the whole decision, and "deep teal" on a screen tells nobody whether
 * they want to read in it. Each card is the night itself - its ground, its raised surface and the yellow accent that
 * does not change between the four - so the choice is made by eye, which is how he made it.
 */
@Composable
fun PrivateTintChoice(
    selected: PrivateWindowTint,
    onSelect: (PrivateWindowTint) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (tint in PrivateWindowTint.entries) {
            val palette = privateWindowColors(tint)
            val chosen = tint == selected
            val shape = RoundedCornerShape(12.dp)
            Column(
                modifier = Modifier.weight(1f)
                    .clip(shape)
                    .background(palette.ink)
                    .border(if (chosen) 2.dp else 1.dp, if (chosen) palette.yellow else palette.border, shape)
                    .selectable(selected = chosen, role = Role.RadioButton, onClick = { onSelect(tint) })
                    .padding(horizontal = 6.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // The raised surface with the accent on it: the window in miniature, not a flat chip of one colour.
                Box(Modifier.fillMaxWidth().height(30.dp).clip(RoundedCornerShape(7.dp)).background(palette.card)) {
                    Box(
                        Modifier.align(Alignment.CenterEnd).padding(end = 6.dp).size(8.dp)
                            .clip(CircleShape).background(palette.yellow),
                    )
                }
                // The check's height is reserved either way, so choosing one does not make the row jump.
                Box(Modifier.height(18.dp).padding(top = 3.dp), contentAlignment = Alignment.Center) {
                    if (chosen) Icon(Icons.Filled.Check, contentDescription = null, tint = palette.yellow, modifier = Modifier.size(13.dp))
                }
                Text(
                    text = stringResource(privateTintName(tint)),
                    fontFamily = Jakarta,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.W700,
                    color = palette.bg,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
