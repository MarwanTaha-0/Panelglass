package com.smnexstudio.panelglass.feature.browser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smnexstudio.panelglass.core.ui.Jakarta
import com.smnexstudio.panelglass.core.ui.TextAction
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * The question the X asks in a private window: leave for now, or close it completely.
 *
 * Pulled out of the screen so it can be drawn on its own in a frame, the way the reader's top bar was: a question about
 * throwing a session away is worth looking at in both languages before he ever sees it, and a dialog drawn inside the
 * screen cannot be captured without one.
 *
 * Closing, which destroys the session, is drawn in the error colour; stepping out, which keeps it, carries the accent.
 * A thumb reaching for the last thing it read should not land on the one that wipes.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PrivateExitQuestion(onStepOut: () -> Unit, onClose: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(
            stringResource(UiR.string.private_exit_title),
            fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 17.sp, color = Tokens.Ink,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(UiR.string.private_exit_body),
            fontFamily = Jakarta, fontSize = 12.5.sp, lineHeight = 17.sp, color = Tokens.InkSoft,
        )
        Spacer(Modifier.height(18.dp))
        // Two answers that must both be readable, so they wrap rather than compete for one line. In a plain Row the
        // second one was measured into whatever the first left, which at 320 dp with a large font (or in Arabic, where
        // the same words are longer) is nothing: the answer that keeps the session was drawn at zero width, and the only
        // button left to tap was the one that throws it away.
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            TextAction(stringResource(UiR.string.private_exit_close), Tokens.ErrorText, onClick = onClose)
            TextAction(stringResource(UiR.string.private_exit_step_out), Tokens.AccentTextOnYellow, onClick = onStepOut)
        }
    }
}
