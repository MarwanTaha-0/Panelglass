package com.smnexstudio.panelglass.feature.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.smnexstudio.panelglass.core.ui.PrivateWindowPhase
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * The private window's button, at the end of the Sites window's field.
 *
 * The glyph is the crossed eye: Material's set has no pair of glasses, and of what it does have this is the one that
 * says "nothing here is being watched or kept" rather than "look at this". If he wants a different mark, it is one line.
 *
 * Four states, because he asked to be able to see what it is doing: shut (outline glasses), opening (a spinner in the
 * icon's own slot), open (solid glasses, in the accent), and open with another page loading (the spinner again). The
 * slot is a fixed 36dp with a 20dp box inside it, and the spinner is 16dp in that same box, so the row cannot move when
 * the first page lands or when a later one starts.
 */
@Composable
fun PrivateBrowsingButton(phase: PrivateWindowPhase, onClick: () -> Unit) {
    val description = stringResource(
        when (phase) {
            PrivateWindowPhase.CLOSED -> UiR.string.cd_private_closed
            PrivateWindowPhase.OPENING -> UiR.string.cd_private_opening
            PrivateWindowPhase.OPEN -> UiR.string.cd_private_open
            PrivateWindowPhase.LOADING -> UiR.string.cd_private_loading
        },
    )
    // The words belong to the button, not to whichever glyph or spinner is inside it: one control, one label, in every
    // one of the four states. The inner icon passes null so the label is not read twice.
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(36.dp).semantics { contentDescription = description },
    ) {
        Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
            when (phase) {
                // Work in progress: the spinner is smaller than the glyph and centred in the same box, so the row keeps
                // its height and the change reads as "it is doing something", not as the control disappearing.
                PrivateWindowPhase.OPENING, PrivateWindowPhase.LOADING ->
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Tokens.Yellow)
                PrivateWindowPhase.CLOSED ->
                    Icon(Icons.Outlined.VisibilityOff, contentDescription = null, tint = Tokens.InkFaint, modifier = Modifier.size(20.dp))
                PrivateWindowPhase.OPEN ->
                    Icon(Icons.Filled.VisibilityOff, contentDescription = null, tint = Tokens.Yellow, modifier = Modifier.size(20.dp))
            }
        }
    }
}
