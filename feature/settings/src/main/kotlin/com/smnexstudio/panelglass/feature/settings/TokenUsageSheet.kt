package com.smnexstudio.panelglass.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.NumberFormat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smnexstudio.panelglass.core.data.repo.TokenRange
import com.smnexstudio.panelglass.core.data.repo.TokenUsageView
import com.smnexstudio.panelglass.core.ui.CardDivider
import com.smnexstudio.panelglass.core.ui.Jakarta
import com.smnexstudio.panelglass.core.ui.PrimaryPill
import com.smnexstudio.panelglass.core.ui.StickerCard
import com.smnexstudio.panelglass.core.ui.StickerDialog
import com.smnexstudio.panelglass.core.ui.TextAction
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.headingFont
import com.smnexstudio.panelglass.core.ui.R as UiR

/** A count as this locale writes it: 80,300 in English, ٨٠٬٣٠٠ in Arabic. A total nobody has to count digits in. */
internal fun formattedCount(n: Long): String = NumberFormat.getIntegerInstance(java.util.Locale.US).format(n)

/** The tokens window's list, tagged so a capture can reach the scrolling part. */
internal const val TOKEN_LIST_TAG = "token-usage-list"

/** The sheet, as a window of its own: the engine page opens it from the row above Gemini. */
@Composable
internal fun TokenUsageSheet(vm: SettingsViewModel, onDismiss: () -> Unit) {
    StickerDialog(onDismiss) { TokenUsageCard(vm, onDismiss) }
}

/**
 * What the tokens window shows: the period's total at the very top in larger type, then one line per model that actually
 * ran, highest consumption first, each with a way to hide it. Hiding takes a model out of the list and never out of the
 * total - the arithmetic stays honest - and the hidden ones are listed under the rest so they can be brought back.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TokenUsageCard(vm: SettingsViewModel, onDismiss: () -> Unit) {
    val view by vm.tokenUsageView.collectAsStateWithLifecycle()
    StickerCard {
        Column(Modifier.fillMaxWidth()) {
            Text(
                stringResource(UiR.string.set_tokens),
                fontFamily = headingFont(), fontWeight = FontWeight.W800, fontSize = 20.sp, color = Tokens.Ink,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp),
            )
            // The total first, and larger than every line under it: it is the number he opened the window for.
            Text(
                stringResource(UiR.string.set_tokens_total, formattedCount(view?.total ?: 0L)),
                fontFamily = Jakarta, fontWeight = FontWeight.W800, fontSize = 24.sp, color = Tokens.Ink,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (range in TokenRange.entries) RangeChip(range, selected = view?.range ?: TokenRange.ALL) { vm.setTokenRange(range) }
            }
            // "All" means all the history kept, and the history kept is 90 days: without this line the total reads as
            // all-time, which it is not.
            Text(
                stringResource(UiR.string.set_tokens_kept),
                fontFamily = Jakarta, fontSize = 11.sp, lineHeight = 15.sp, color = Tokens.InkSoft,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 6.dp),
            )
            CardDivider()
            Column(
                Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState()).testTag(TOKEN_LIST_TAG),
            ) {
                val lines = view?.lines.orEmpty()
                if (lines.isEmpty()) {
                    Text(
                        stringResource(UiR.string.set_tokens_empty),
                        fontFamily = Jakarta, fontSize = 13.sp, color = Tokens.InkSoft,
                        modifier = Modifier.padding(16.dp),
                    )
                }
                lines.forEachIndexed { index, line ->
                    if (index > 0) CardDivider()
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                line.model, fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 13.sp,
                                color = Tokens.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            // The amount belongs on the line with the split: a column of its own took the width the id
                            // needs, and a model id cut in half is worse than a number further down.
                            Text(
                                stringResource(
                                    UiR.string.set_tokens_line,
                                    formattedCount(line.input), formattedCount(line.output), formattedCount(line.total),
                                ),
                                fontFamily = Jakarta, fontSize = 11.sp, color = Tokens.MutedText,
                            )
                        }
                        TextAction(stringResource(UiR.string.set_tokens_hide), Tokens.InkSoft) { vm.hideTokenModel(line.model) }
                    }
                }
                val hidden = view?.hidden.orEmpty()
                if (hidden.isNotEmpty()) {
                    CardDivider()
                    Text(
                        stringResource(UiR.string.set_tokens_hidden_note),
                        fontFamily = Jakarta, fontSize = 11.sp, lineHeight = 15.sp, color = Tokens.InkSoft,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                    for (model in hidden) {
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                model, fontFamily = Jakarta, fontSize = 12.sp, color = Tokens.InkFaint,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                            )
                            TextAction(stringResource(UiR.string.set_tokens_show), Tokens.AccentText) { vm.showTokenModel(model) }
                        }
                    }
                }
            }
            CardDivider()
            Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.End) {
                PrimaryPill(stringResource(UiR.string.action_close), onClick = onDismiss)
            }
        }
    }
}

/** One period: the picked one is yellow with an Ink border, as the rest of the app's choices are. */
@Composable
private fun RangeChip(range: TokenRange, selected: TokenRange, onPick: () -> Unit) {
    val on = range == selected
    val shape = RoundedCornerShape(50)
    androidx.compose.foundation.layout.Box(
        Modifier.heightIn(min = 36.dp).clip(shape)
            .background(if (on) Tokens.Yellow else Tokens.Card)
            .border(if (on) 2.dp else 1.dp, if (on) Tokens.Ink else Tokens.Border, shape)
            .clickable(onClick = onPick).padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            stringResource(range.label()),
            // On the accent fill the lettering is the palette's readable-on-accent colour, not the theme's ink: in the
            // four dark palettes and in Paper & Ink the ink and the accent are both light (or both dark), and the pair
            // reads at 1.3-1.7:1. The Close button beside it already goes through PrimaryPill, which uses this colour.
            fontFamily = Jakarta, fontWeight = if (on) FontWeight.W800 else FontWeight.W600, fontSize = 12.sp,
            color = if (on) Tokens.OnAccent else Tokens.Ink,
        )
    }
}

/** The label a period is offered under. */
internal fun TokenRange.label(): Int = when (this) {
    TokenRange.ALL -> UiR.string.set_tokens_all
    TokenRange.M10 -> UiR.string.set_tokens_10m
    TokenRange.H1 -> UiR.string.set_tokens_1h
    TokenRange.H12 -> UiR.string.set_tokens_12h
    TokenRange.H24 -> UiR.string.set_tokens_24h
    TokenRange.D3 -> UiR.string.set_tokens_3d
    TokenRange.W1 -> UiR.string.set_tokens_1w
    TokenRange.M1 -> UiR.string.set_tokens_1m
    TokenRange.M3 -> UiR.string.set_tokens_3m
}
