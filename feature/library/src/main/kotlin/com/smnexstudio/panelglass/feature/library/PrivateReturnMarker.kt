package com.smnexstudio.panelglass.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smnexstudio.panelglass.core.ui.Jakarta
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * The way back into a session he stepped out of, on the page he left.
 *
 * Visible rather than buried in a menu, because a session he cannot find again is one he will close by accident or
 * leave open for good. Drawn on the ink ground so it reads as a place rather than a row of the list below it.
 *
 * It carries no address. The page's host used to sit under the title, and that put the site he was reading on the Sites
 * screen for anyone glancing at the phone: the bar says what it does, and the window it opens is where the page is
 * named.
 *
 * The X on the right is the one close that does not ask. From outside the window there is nothing on screen to come
 * back to, so a question would only stand between him and the wipe he asked for; the reader's own X is the one that
 * asks, because there a mistap costs a page.
 *
 * Pulled out of the screen so it can be drawn on its own in a frame, the way the exit question was: this row is the
 * only thing standing between a stepped-out session and a wiped one, and it has never been looked at.
 */
@Composable
internal fun PrivateReturnMarker(url: String, onClick: () -> Unit, onClose: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp)).background(Tokens.Ink)
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // A back arrow, not the private-window glyph: the bar means "go back to it", and the glyph already means "this
        // is a private window" on the field's own button two lines below. Auto-mirrored, so it points the way the
        // language reads.
        Icon(
            Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = null,
            tint = Tokens.Yellow, modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.size(10.dp))
        Text(
            stringResource(UiR.string.private_return_marker),
            fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 13.sp, color = Tokens.Bg,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
            Icon(Icons.Outlined.Close, contentDescription = stringResource(UiR.string.cd_private_close), tint = Tokens.Yellow, modifier = Modifier.size(18.dp))
        }
    }
}
