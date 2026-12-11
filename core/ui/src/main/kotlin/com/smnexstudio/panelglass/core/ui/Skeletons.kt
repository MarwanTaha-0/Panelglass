package com.smnexstudio.panelglass.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The shapes of what is coming, drawn grey while the phone is still reading it.
 *
 * A list that starts empty says "nothing here" for as long as the database takes to answer, which on a cold start is the
 * one moment the user is looking at it. A placeholder in the shape of the rows that will replace it says the same screen
 * is still filling, and it does not move: a spinner would have to be watched, a shape does not.
 */
@Composable
fun SkeletonLine(width: Dp = 120.dp, height: Dp = 12.dp, shape: Shape = RoundedCornerShape(6.dp), modifier: Modifier = Modifier) {
    Box(modifier.width(width).height(height).clip(shape).background(Tokens.Ink.copy(alpha = 0.07f)))
}

/** One [PanelCard] row's shape: the tile, and the two lines of text beside it. */
@Composable
fun SkeletonCard(modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(RoundedCornerShape(Radii.card))
            .background(Tokens.Card).padding(start = 12.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(Tokens.Ink.copy(alpha = 0.07f)))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SkeletonLine(width = 140.dp, height = 13.dp)
            SkeletonLine(width = 96.dp, height = 11.dp)
        }
    }
}

/** One cover tile's shape, for a grid of them. */
@Composable
fun SkeletonTile(modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(Radii.card)).background(Tokens.Ink.copy(alpha = 0.07f)))
        SkeletonLine(width = 90.dp, height = 12.dp)
        SkeletonLine(width = 60.dp, height = 10.dp)
    }
}
