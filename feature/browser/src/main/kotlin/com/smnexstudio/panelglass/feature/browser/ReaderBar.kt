package com.smnexstudio.panelglass.feature.browser

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.coroutines.delay
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.smnexstudio.panelglass.core.ui.TextAction
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.numberedPlural
import com.smnexstudio.panelglass.core.ui.numberedString
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * The reader's bar while a screen session is running: what it is doing on top, the engine under it, and the one action
 * that ends the session.
 *
 * It keeps one height whatever it says, because a bar that changes height resizes the WebView, and a reader that centres
 * its page then moves the art under patches already made. [note] takes the engine label's own slot rather than adding a
 * third line, so a site where prepare-ahead is off can say so without costing the reader that stability.
 */
/**
 * The wait's own line, and the only thing on this bar that changes every second.
 *
 * It recomposes from the deadline, not from a counter, so a missed tick is corrected by the next one. The effect is
 * bound to this line's composition: the wait ending, the scan being cancelled, Stop, or the bar leaving the screen all
 * end it, because there is nothing left to tick.
 */
@Composable
private fun WaitLine(until: Long?, firstSeconds: Int, color: androidx.compose.ui.graphics.Color) {
    if (until == null || until <= 0L) {
        Text(numberedString(UiR.string.reader_rate_limited_waiting, firstSeconds), style = MaterialTheme.typography.bodyMedium, color = color)
        return
    }
    var left by remember(until) { mutableIntStateOf(remainingWaitSeconds(until, System.currentTimeMillis())) }
    LaunchedEffect(until) {
        while (true) {
            val now = System.currentTimeMillis()
            val seconds = remainingWaitSeconds(until, now)
            if (seconds != left) left = seconds
            if (now >= until) break
            delay(250L)
        }
    }
    Text(numberedString(UiR.string.reader_rate_limited_waiting, left), style = MaterialTheme.typography.bodyMedium, color = color)
}

@Composable
internal fun ReaderBarActive(
    working: Boolean,
    error: String?,
    scanStep: Int?,
    scanSteps: Int,
    /** Seconds left of a rate limit's wait; the line says so and for how long. Null when nothing is being waited for. */
    waitSeconds: Int? = null,
    /** When that wait ends, in wall-clock ms: the line counts down to it. Null keeps [waitSeconds] as it is. */
    waitUntil: Long? = null,
    /** The per-minute budget is holding a request back: his own limit, so the line says that and not "rate limited". */
    budgetWaiting: Boolean = false,
    patchCount: Int,
    engineLabel: String,
    note: String?,
    hiddenWindow: HiddenWindowOffer = HiddenWindowOffer.NONE,
    onHiddenWindow: () -> Unit = {},
    onCancelScan: () -> Unit,
    /** Asks the site's question again; null when no stored answer is holding prepare-ahead back. */
    onCheckAgain: (() -> Unit)? = null,
    /** Carries on from the stop the scan gave up at; null unless a rate limit stopped it. */
    onResume: (() -> Unit)? = null,
    onStop: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = BAR_ROW_HEIGHT).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // A wait is work in progress on the provider's side, not a success: the spinner says so where a check mark
        // beside the words "rate limited" would read as the opposite of what the line says.
        if (working || waitSeconds != null || budgetWaiting) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Tokens.Yellow)
        else Icon(
            if (error != null) Icons.Filled.Warning else Icons.Filled.Check,
            contentDescription = null, modifier = Modifier.size(16.dp),
            tint = if (error != null) Tokens.Error else Tokens.Yellow,
        )
        Spacer(Modifier.size(12.dp))
        val proofPending = hiddenWindow == HiddenWindowOffer.QUEUED || hiddenWindow == HiddenWindowOffer.TESTING
        Column(Modifier.weight(1f)) {
            if (waitSeconds != null) {
                // The wait's own line, and the only thing here that changes every second: it counts down from the
                // deadline, so it is the real remaining time and not a number frozen when the wait began.
                WaitLine(waitUntil, waitSeconds, if (error != null && !working) Tokens.Error else Tokens.Bg)
            } else {
                Text(
                    when {
                        // His own per-minute limit, not the provider's: its own line, and no number, because the window
                        // it is waiting for is the app's own minute and not something the provider asked for.
                        budgetWaiting -> stringResource(UiR.string.reader_budget_waiting)
                        scanStep != null -> numberedString(UiR.string.reader_scan_progress, scanStep, scanSteps)
                        working -> stringResource(UiR.string.reader_translating)
                        error != null -> error
                        else -> numberedPlural(UiR.plurals.reader_patches, patchCount, patchCount)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (error != null && !working) Tokens.Error else Tokens.Bg,
                )
            }
            // Drawn on the reader's dark bar, and on the private window's night: the hairline is the colour for it.
            Text(
                when (hiddenWindow) {
                    HiddenWindowOffer.QUEUED -> stringResource(UiR.string.reader_hidden_window_queued)
                    HiddenWindowOffer.TESTING -> stringResource(UiR.string.reader_hidden_window_testing)
                    else -> note ?: engineLabel
                },
                style = MaterialTheme.typography.labelSmall, color = Tokens.InkFaint,
                maxLines = if (proofPending) 1 else Int.MAX_VALUE,
                overflow = if (proofPending) TextOverflow.Ellipsis else TextOverflow.Clip,
            )
        }
        // The hidden window is offered only where prepare-ahead has nothing to fetch, and only as an icon: the top line
        // has to survive on a narrow phone, and this control is the rare case, not the usual one. Its description says
        // what tapping it does, and a site whose proof failed keeps the icon to say so rather than offering it again.
        // The glyph is the one that reads as a second window inside the one he is looking at: the plain window icon
        // is four squares at 20 dp and said nothing, and an eye said hide rather than prepare.
        if (hiddenWindow != HiddenWindowOffer.NONE) {
            val refused = hiddenWindow == HiddenWindowOffer.REFUSED
            val serving = hiddenWindow == HiddenWindowOffer.WORKING
            val testing = hiddenWindow == HiddenWindowOffer.TESTING
            val queued = hiddenWindow == HiddenWindowOffer.QUEUED
            val description = stringResource(when {
                refused -> UiR.string.reader_hidden_window_refused
                queued -> UiR.string.reader_hidden_window_queued
                testing -> UiR.string.reader_hidden_window_testing
                else -> UiR.string.reader_hidden_window
            })
            IconButton(
                onClick = { if (!refused && !proofPending) onHiddenWindow() },
                enabled = !refused && !proofPending,
                modifier = Modifier.size(48.dp).semantics { contentDescription = description },
            ) {
                when {
                    // The proof is running: a small spinner in the icon's own slot, so the row keeps its height and the
                    // tap reads as work in progress rather than as nothing.
                    testing -> CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = Tokens.Yellow,
                    )
                    // Working inverts the same shape: a solid tile with the window knocked out of it. A filled inner
                    // rectangle against an outlined one was too small a difference to read at this size, and this state
                    // has to say "this is working" from a glance rather than from a comparison.
                    serving -> Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(Tokens.Yellow),
                        contentAlignment = Alignment.BottomEnd,
                    ) {
                        Box(Modifier.padding(3.dp).size(7.dp).background(Tokens.Ink))
                    }
                    else -> Icon(
                        Icons.Outlined.PictureInPictureAlt,
                        contentDescription = null,
                        tint = if (refused) Tokens.InkFaint else Tokens.Yellow,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
        // A site whose check said no keeps that answer until something asks again. This is the asking: the check runs on
        // the page in front of him instead of being read off a page that has since changed.
        if (onCheckAgain != null && scanStep == null) {
            TextAction(stringResource(UiR.string.reader_check_again), Tokens.Yellow, onCheckAgain)
        }
        // A running scan has its own action: Cancel scan keeps the session and the patches, and scrolls the page back to
        // where the scan started. Without a scan the action is the plain Stop.
        if (onResume != null) TextAction(stringResource(UiR.string.action_resume), Tokens.Yellow, onResume)
        if (scanStep != null) TextAction(stringResource(UiR.string.reader_scan_cancel), Tokens.Yellow, onCancelScan)
        else TextAction(stringResource(UiR.string.reader_stop), Tokens.Yellow, onStop)
    }
}

/** The bar's minimum height, shared by both states so switching between them cannot resize the WebView. */
internal val BAR_ROW_HEIGHT = 64.dp
