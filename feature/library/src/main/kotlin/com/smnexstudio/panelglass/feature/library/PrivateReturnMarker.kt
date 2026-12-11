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
import androidx.compose.material.icons.outlined.PictureInPictureAlt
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
import com.smnexstudio.panelglass.core.ui.Jakarta
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * The way back into a session he stepped out of, on the page he left.
 *
 * Visible rather than buried in a menu, because a session he cannot find again is one he will close by accident or
 * leave open for good. Drawn on the ink ground so it reads as a place rather than a row of the list below it, and the
 * host is printed small underneath, since the way back has to say where it goes before he taps it.
 *
 * Pulled out of the screen so it can be drawn on its own in a frame, the way the exit question was: this row is the
 * only thing standing between a stepped-out session and a wiped one, and it has never been looked at.
 */
@Composable
internal fun PrivateReturnMarker(url: String, onClick: () -> Unit) {
    val host = runCatching { java.net.URI(url).host.orEmpty() }.getOrDefault("").ifBlank { url }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp)).background(Tokens.Ink)
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Outlined.PictureInPictureAlt, contentDescription = null,
            tint = Tokens.Yellow, modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.size(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(UiR.string.private_return_marker),
                fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 13.sp, color = Tokens.Bg,
            )
            Text(
                host,
                fontFamily = Jakarta, fontSize = 11.sp, color = Tokens.InkFaint, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
