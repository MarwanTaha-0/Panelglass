package com.smnexstudio.panelglass.feature.studio.source

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smnexstudio.panelglass.core.ui.PrimaryPill
import com.smnexstudio.panelglass.core.ui.TextAction
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * The one thing that stops a batch without saying so: the phone putting the app to sleep when he leaves it.
 *
 * It says what will happen, carries the button that opens the exact settings page, and keeps a way to run the batch
 * anyway - a device setting must never leave him with no way to start his own work.
 */
@Composable
internal fun BackgroundSheet(
    onOpenSettings: () -> Unit,
    onStartAnyway: () -> Unit,
    onDismiss: () -> Unit,
) {
    StudioSheet(onDismiss = onDismiss, closeOnlyByButton = true) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Text(
                stringResource(UiR.string.studio_background_title),
                fontSize = 18.sp,
                color = Tokens.Ink,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(UiR.string.studio_background_body),
                fontSize = 14.sp,
                color = Tokens.MutedText,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(16.dp))
            PrimaryPill(
                text = stringResource(UiR.string.studio_background_open),
                onClick = onOpenSettings,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(4.dp))
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                TextAction(stringResource(UiR.string.studio_background_anyway), onClick = onStartAnyway)
                TextAction(stringResource(UiR.string.studio_gate_cancel), onClick = onDismiss)
            }
            Spacer(Modifier.height(12.dp))
            Text(
                stringResource(UiR.string.studio_background_note),
                fontSize = 12.sp,
                color = Tokens.MutedText,
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}
