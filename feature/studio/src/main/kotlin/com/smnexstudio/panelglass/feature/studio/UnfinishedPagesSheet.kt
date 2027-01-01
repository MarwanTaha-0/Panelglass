package com.smnexstudio.panelglass.feature.studio

import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smnexstudio.panelglass.core.ui.CheckDisc
import com.smnexstudio.panelglass.core.ui.Jakarta
import com.smnexstudio.panelglass.core.ui.PrimaryPill
import com.smnexstudio.panelglass.core.ui.Radii
import com.smnexstudio.panelglass.core.ui.TextAction
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.numberedString
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import java.io.File
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * The series' unfinished pages, as a list he can pick from: which chapter, which page, what it looks like, and a tick.
 *
 * The list is the answer to the question the count raises - "which ones?" - so it opens from the count itself, groups
 * the pages under the chapter they belong to, and offers the same two answers as the bar above it, narrowed to what he
 * ticked. The bar's own buttons stay about every page, which is why this is a list to choose from rather than a second
 * place to press the same thing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun UnfinishedPagesSheet(
    failures: SeriesFailures,
    picked: Set<Long>,
    pickedUnits: Set<String> = emptySet(),
    pageFile: (String) -> File,
    onToggle: (Long) -> Unit,
    onToggleUnit: (UnfinishedSeam) -> Unit = {},
    onPickAll: () -> Unit,
    onRetry: () -> Unit,
    onIgnore: () -> Unit,
    onRetryAndIgnoreRest: () -> Unit,
    onOpenPage: (Long, Int) -> Unit,
    onRetryUnit: (UnfinishedSeam) -> Unit = {},
    onAcceptUnit: (UnfinishedSeam) -> Unit = {},
    listState: LazyListState,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Tokens.Card) {
        UnfinishedPagesSheetBody(
            failures, picked, pickedUnits, pageFile, onToggle, onToggleUnit, onPickAll, onRetry, onIgnore,
            onRetryAndIgnoreRest, onOpenPage,
            listState, onDismiss, onRetryUnit, onAcceptUnit,
        )
    }
}

/**
 * What the sheet draws inside its window.
 *
 * Kept apart from the sheet itself so a frame can be drawn of it: a sheet is a window of its own, and a capture taken in a
 * test only reaches the activity's window, so a frame of the whole sheet comes out blank - and that window keeps
 * Robolectric's left-to-right direction whatever the locale says. Drawn inside the screen, it follows the screen.
 */
@Composable
internal fun UnfinishedPagesSheetBody(
    failures: SeriesFailures,
    picked: Set<Long>,
    pickedUnits: Set<String> = emptySet(),
    pageFile: (String) -> File,
    onToggle: (Long) -> Unit,
    onToggleUnit: (UnfinishedSeam) -> Unit = {},
    onPickAll: () -> Unit,
    onRetry: () -> Unit,
    onIgnore: () -> Unit,
    onRetryAndIgnoreRest: () -> Unit,
    onOpenPage: (Long, Int) -> Unit,
    listState: LazyListState,
    onDismiss: () -> Unit,
    onRetryUnit: (UnfinishedSeam) -> Unit = {},
    onAcceptUnit: (UnfinishedSeam) -> Unit = {},
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(UiR.string.studio_unfinished_title),
                    fontFamily = Jakarta, fontWeight = FontWeight.W800, fontSize = 17.sp, color = Tokens.Ink,
                )
                Text(
                    // A page and a join are two different things to answer, so a list that holds both says both: one
                    // number under a word that says "pages" counted a failed join as a failed page.
                    if (failures.units.isEmpty()) {
                        numberedString(UiR.string.studio_series_failed, failures.pages.size)
                    } else {
                        stringResource(
                            UiR.string.studio_series_failed_both,
                            failures.pages.size.toString(), failures.units.size.toString(),
                        )
                    },
                    fontFamily = Jakarta, fontWeight = FontWeight.W600, fontSize = 13.sp, color = Tokens.InkSoft,
                )
            }
            Icon(
                Icons.Filled.Close, contentDescription = stringResource(UiR.string.action_close), tint = Tokens.InkSoft,
                modifier = Modifier.clip(RoundedCornerShape(Radii.round)).clickable(onClick = onDismiss)
                    .padding(10.dp).size(18.dp),
            )
        }
        // A long series has a long list, and it is the list that gives way: weighted in a column the sheet bounds, it
        // takes what is left after the actions rather than pushing them off a short screen. `fill = false` keeps a short
        // list short, so a sheet of three pages is not stretched to the height of one of sixty.
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 420.dp), state = listState,
            contentPadding = PaddingValues(bottom = 8.dp),
        ) {
            // Every chapter with something unfinished, in the series' order: a chapter whose only unfinished item is a
            // unit is a chapter in this list too, and reading the chapters off the pages left it out.
            failures.chapterOrder.forEach { chapterId ->
                val pages = failures.byChapter.firstOrNull { it.first == chapterId }?.second.orEmpty()
                val chapterLabel = pages.firstOrNull()?.chapterLabel
                    ?: failures.unitsByChapter.firstOrNull { it.first == chapterId }?.second?.firstOrNull()?.chapterLabel
                    ?: ""
                item(key = "chapter-$chapterId") {
                    Text(
                        stringResource(UiR.string.studio_chapter_short, chapterLabel),
                        fontFamily = Jakarta, fontWeight = FontWeight.W800, fontSize = 13.sp, color = Tokens.Ink,
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 4.dp),
                    )
                }
                items(pages, key = { it.pageId }) { page ->
                    val on = page.pageId in picked
                    // Read here, in the item's own composable scope: the picture's label is a string resource, and a
                    // semantics block is not a place a composable call may be made from.
                    val label = numberedString(UiR.string.studio_unfinished_page, page.index + 1)
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp).clip(RoundedCornerShape(Radii.row))
                            .background(if (on) Tokens.YellowTint else Tokens.Card)
                            .clickable { onToggle(page.pageId) }.padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CheckDisc(on)
                        Spacer(Modifier.width(10.dp))
                        // The page itself, as the chapter screen's own page tap opens it. The row still ticks: the tick
                        // is what the three actions are about, and the picture is the way into the page.
                        Box(
                            Modifier.size(48.dp).clip(RoundedCornerShape(Radii.row))
                                .clickable { onOpenPage(page.chapterId, page.index) }
                                .semantics { contentDescription = label },
                            contentAlignment = Alignment.Center,
                        ) {
                            PageThumb(pageFile(page.file), Modifier.size(width = 34.dp, height = 48.dp), targetDp = 48)
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                label, fontFamily = Jakarta, fontWeight = FontWeight.W600, fontSize = 14.sp,
                                color = Tokens.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            // A page already tried again and failed again says so, in the colour the screen uses for what
                            // went wrong: one line under the name, no badge competing with the page's own number.
                            if (page.attempts >= 2) {
                                Text(
                                    stringResource(UiR.string.studio_unfinished_failed_again),
                                    fontFamily = Jakarta, fontWeight = FontWeight.W600, fontSize = 12.sp,
                                    color = Tokens.ErrorText, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                // The units that have no line, under the same chapter and after its pages. A unit ticks like a page now:
                // the sheet's bulk answers cover it, and its own two words stay for the one unit he is looking at.
                failures.unitsByChapter.firstOrNull { it.first == chapterId }?.second?.forEach { seam ->
                    item(key = "seam-${seam.chapterId}-${seam.unitId}") {
                        UnfinishedSeamItem(
                            seam, pageFile, onRetryUnit, onAcceptUnit,
                            on = seam.pickKey in pickedUnits, onToggle = { onToggleUnit(seam) },
                        )
                    }
                }
            }
        }
        // The two actions, and the one press that answers the list whole: a sheet with nothing ticked offers neither
        // action as if it could do something. The two sit one above the other rather than side by side, because the
        // words for them are long in some languages and a pill that wraps reads as a different button.
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
            TextAction(stringResource(UiR.string.studio_unfinished_select_all), Tokens.InkSoft, onPickAll)
            Spacer(Modifier.height(6.dp))
            PrimaryPill(
                stringResource(UiR.string.studio_unfinished_retry_selected), onClick = onRetry,
                enabled = picked.isNotEmpty() || pickedUnits.isNotEmpty(), letterSpaced = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            OutlinePill(
                stringResource(UiR.string.studio_unfinished_ignore_selected),
                picked.isNotEmpty() || pickedUnits.isNotEmpty(), onIgnore,
            )
            // The third answer: the pages he ticked tried again and the rest of their chapters accepted, which is the
            // one press that leaves those chapters finished and writable.
            Spacer(Modifier.height(8.dp))
            // Pages only: it retries the ticked pages and accepts the rest of their chapters, so a ticked unit would be
            // an answer it never asked for. With a unit ticked it is dead, like it is with nothing ticked.
            OutlinePill(
                stringResource(UiR.string.studio_unfinished_retry_and_ignore_rest),
                picked.isNotEmpty() && pickedUnits.isEmpty(), onRetryAndIgnoreRest,
            )
        }
        Spacer(Modifier.height(6.dp))
    }
}

/**
 * One unit in the list: the pair it sits between, its host page's picture, and the two answers a unit has.
 *
 * Drawn in the unit's own cool tint, ticked like a page so the sheet's bulk answers can cover it, and still carrying
 * its own two words for the one unit he is looking at.
 */
@Composable
private fun UnfinishedSeamItem(
    seam: UnfinishedSeam,
    pageFile: (String) -> File,
    onRetry: (UnfinishedSeam) -> Unit,
    onAccept: (UnfinishedSeam) -> Unit,
    on: Boolean,
    onToggle: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp).clip(RoundedCornerShape(Radii.row))
            .background(if (on) Tokens.YellowTint else Tokens.SeamTint).clickable(onClick = onToggle)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CheckDisc(on)
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(Radii.row)), contentAlignment = Alignment.Center) {
            PageThumb(pageFile(seam.file), Modifier.size(width = 34.dp, height = 48.dp), targetDp = 48)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(UiR.string.studio_seam_between, (seam.aboveIndex + 1).toString(), (seam.belowIndex + 1).toString()),
                fontFamily = Jakarta, fontWeight = FontWeight.W600, fontSize = 14.sp, color = Tokens.Ink,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (seam.attempts >= 2) {
                Text(
                    stringResource(UiR.string.studio_unfinished_failed_again),
                    fontFamily = Jakarta, fontWeight = FontWeight.W600, fontSize = 12.sp, color = Tokens.ErrorText,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TextAction(stringResource(UiR.string.action_retry), onClick = { onRetry(seam) })
                TextAction(stringResource(UiR.string.studio_page_ignore), Tokens.InkSoft, onClick = { onAccept(seam) })
            }
        }
    }
}

/** An action that is not the sheet's main one: outlined, and dead until something is ticked. */
@Composable
private fun OutlinePill(text: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(Radii.pill))
            .border(1.5.dp, if (enabled) Tokens.Ink else Tokens.Border, RoundedCornerShape(Radii.pill))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 13.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, fontFamily = Jakarta, fontWeight = FontWeight.W800, fontSize = 14.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis, color = if (enabled) Tokens.Ink else Tokens.InkFaint,
        )
    }
}
