package com.smnexstudio.panelglass.feature.studio.trash

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smnexstudio.panelglass.core.data.studio.TrashEntry
import com.smnexstudio.panelglass.core.data.studio.TrashKind
import com.smnexstudio.panelglass.core.data.studio.TrashSweep
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.ui.ActionRow
import com.smnexstudio.panelglass.core.ui.LocalAppTheme
import com.smnexstudio.panelglass.core.ui.PrimaryPill
import com.smnexstudio.panelglass.core.ui.StickerDialog
import com.smnexstudio.panelglass.core.ui.TextAction
import com.smnexstudio.panelglass.core.ui.TokenCard
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.headingFont
import com.smnexstudio.panelglass.core.ui.numberedPlural
import com.smnexstudio.panelglass.core.ui.numberedString
import com.smnexstudio.panelglass.core.ui.themeBackground
import com.smnexstudio.panelglass.core.ui.westernDigits
import com.smnexstudio.panelglass.core.ui.westernFileSize
import com.smnexstudio.panelglass.feature.studio.StudioTopBar
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * The trash: what a delete removed, when, how much space it takes, and how long it has left. Restore puts an entry
 * back; delete forever destroys it, and says so before it does.
 */
@Composable
fun TrashScreen(onBack: () -> Unit, vm: TrashViewModel = hiltViewModel()) {
    val entries by vm.entries.collectAsStateWithLifecycle()
    val sweep by vm.sweep.collectAsStateWithLifecycle()
    val notice by vm.notice.collectAsStateWithLifecycle()
    val keepDays by vm.keepDays.collectAsStateWithLifecycle()
    val capBytes by vm.capBytes.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
    var deleting by remember { mutableStateOf<TrashEntry?>(null) }
    var emptying by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().themeBackground(LocalAppTheme.current)) {
        StudioTopBar(
            stringResource(UiR.string.studio_trash), onBack,
            subtitle = numberedString(
                UiR.string.studio_trash_subtitle,
                numberedPlural(UiR.plurals.studio_trash_keep_days, keepDays, keepDays),
            ),
        ) {
            if (entries.isNotEmpty()) {
                TextAction(stringResource(UiR.string.studio_trash_empty_all), Tokens.ErrorText) { emptying = true }
            }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 28.dp)) {
            if (!sweep.isEmpty) item(key = "swept") { SweptCard(sweep, capBytes, keepDays) }
            notice?.let { n -> item(key = "notice") { NoticeLine(n) } }
            if (entries.isEmpty()) {
                item(key = "empty") {
                    Text(
                        stringResource(UiR.string.studio_trash_empty),
                        style = MaterialTheme.typography.bodyMedium, color = Tokens.InkSoft,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 20.dp),
                    )
                }
            } else {
                item(key = "total") {
                    Text(
                        numberedString(UiR.string.studio_trash_total, westernFileSize(context, entries.sumOf { it.bytes })),
                        style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft,
                        modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 6.dp),
                    )
                }
                items(entries, key = { it.id }) { e ->
                    TokenCard(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                        ActionRow(
                            title = e.title.ifBlank { stringResource(UiR.string.studio_chapter_untitled) },
                            subtitle = subtitle(e, locale, context, keepDays),
                            action = stringResource(UiR.string.studio_trash_restore),
                            onAction = { vm.restore(e.id) },
                            below = {
                                Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.Start) {
                                    TextAction(stringResource(UiR.string.studio_trash_delete_forever), Tokens.ErrorText) { deleting = e }
                                }
                            },
                        )
                    }
                }
            }
            item(key = "note") {
                Text(
                    numberedString(
                        UiR.string.studio_trash_note,
                        numberedPlural(UiR.plurals.studio_trash_keep_days, keepDays, keepDays),
                        westernFileSize(context, capBytes),
                    ),
                    style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                )
            }
        }
    }

    deleting?.let { e ->
        ConfirmDialog(
            title = numberedString(UiR.string.studio_trash_delete_title, e.title),
            message = numberedString(UiR.string.studio_trash_delete_message, westernFileSize(context, e.bytes)),
            confirm = stringResource(UiR.string.studio_trash_delete_forever),
            onDismiss = { deleting = null },
            onConfirm = { vm.deleteForever(e.id); deleting = null },
        )
    }
    if (emptying) {
        ConfirmDialog(
            title = stringResource(UiR.string.studio_trash_empty_title),
            message = stringResource(UiR.string.studio_trash_empty_message),
            confirm = stringResource(UiR.string.studio_trash_empty_all),
            onDismiss = { emptying = false },
            onConfirm = { vm.empty(); emptying = false },
        )
    }
}

/** What was deleted, out of what, when, how big it is and how long it has left. */
@Composable
private fun subtitle(e: TrashEntry, locale: Locale, context: android.content.Context, keepDays: Int): String {
    val where = when (e.kind) {
        TrashKind.MANGA -> numberedPlural(UiR.plurals.studio_chapters, e.chapters, e.chapters)
        TrashKind.CHAPTER, TrashKind.PAGES ->
            e.number?.let { stringResource(UiR.string.studio_chapter_label, Chapter.formatNumber(it)) }
                ?: stringResource(UiR.string.studio_chapter_untitled)
    }
    val deleted = numberedString(
        UiR.string.studio_trash_deleted,
        westernDigits(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(Instant.ofEpochMilli(e.deletedAt).atZone(ZoneId.systemDefault()))),
    )
    val left = numberedPlural(UiR.plurals.studio_trash_days_left, daysLeft(e, keepDays), daysLeft(e, keepDays))
    val size = numberedPlural(UiR.plurals.studio_pages, e.pages, e.pages) + " · " + westernFileSize(context, e.bytes)
    // Two lines on purpose: what it is and how big it is on the first, when it went and how long it has on the second,
    // so the date is not one more link in a chain of counts and the days count is not left alone at a line's end.
    // An entry a batch left here says so on a third line, before the note at the foot of the screen: he did not delete
    // it, and a row that gives no reason reads as one of his own.
    val why = if (e.fromSweep) "\n" + stringResource(UiR.string.studio_trash_from_batch) else ""
    return listOf(where, size).joinToString(" · ") + "\n" + listOf(deleted, left).joinToString(" · ") + why
}

/**
 * Whole days until the entry's last day, rounded up and never negative: an entry deleted a moment ago has the whole
 * period left, not one day less, and the sweep may not have run yet today. [keepDays] is the period as the user set it,
 * which is the one the sweep applies.
 */
private fun daysLeft(e: TrashEntry, keepDays: Int): Int {
    val day = 24L * 60L * 60L * 1000L
    val ms = e.deletedAt + keepDays * day - System.currentTimeMillis()
    return (((ms + day - 1) / day).toInt()).coerceAtLeast(0)
}

/** Names what the limits removed and which limit took it, instead of letting it vanish between visits. */
@Composable
private fun SweptCard(sweep: TrashSweep, capBytes: Long, keepDays: Int) {
    val context = LocalContext.current
    TokenCard(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            // A sweep that could not read the index removed nothing. Saying so is the whole point: the trash is intact,
            // and a card that draws empty reads as "the sweep found nothing to remove", which is the opposite.
            if (sweep.unreadable) {
                Text(
                    stringResource(UiR.string.studio_trash_unreadable),
                    style = MaterialTheme.typography.bodySmall,
                    color = Tokens.ErrorText,
                )
                Spacer(Modifier.height(4.dp))
            }
            // A file that would not go is not a removal, and the entry it belongs to is still listed below: saying so
            // here is what stops the card reading as a clean sweep over a trash that still holds something.
            if (sweep.filesStuck > 0) {
                Text(
                    stringResource(UiR.string.studio_trash_sweep_files_stuck),
                    style = MaterialTheme.typography.bodySmall,
                    color = Tokens.ErrorText,
                )
                Spacer(Modifier.height(4.dp))
            }
            // The list did not land, so what the screen lists may be older than the sweep that just ran.
            if (sweep.indexNotWritten) {
                Text(
                    stringResource(UiR.string.studio_trash_sweep_index_not_written),
                    style = MaterialTheme.typography.bodySmall,
                    color = Tokens.ErrorText,
                )
                Spacer(Modifier.height(4.dp))
            }
            sweep.byAge.forEach { e ->
                Text(
                    numberedString(
                        UiR.string.studio_trash_swept_age, e.title,
                        numberedPlural(UiR.plurals.studio_trash_keep_days, keepDays, keepDays),
                    ),
                    style = MaterialTheme.typography.bodySmall, color = Tokens.Ink,
                )
                Spacer(Modifier.height(4.dp))
            }
            sweep.byCap.forEach { e ->
                Text(
                    numberedString(UiR.string.studio_trash_swept_cap, e.title, westernFileSize(context, capBytes)),
                    style = MaterialTheme.typography.bodySmall, color = Tokens.Ink,
                )
                Spacer(Modifier.height(4.dp))
            }
        }
    }
}

@Composable
private fun NoticeLine(n: TrashNotice) {
    val text = when (n) {
        is TrashNotice.Restored -> numberedString(UiR.string.studio_trash_restored, n.title)
        TrashNotice.SeriesGone -> stringResource(UiR.string.studio_trash_restore_series_gone)
        TrashNotice.ChapterGone -> stringResource(UiR.string.studio_trash_restore_chapter_gone)
        TrashNotice.SnapshotGone -> stringResource(UiR.string.studio_trash_restore_snapshot_gone)
        TrashNotice.PageFilesGone -> stringResource(UiR.string.studio_trash_restore_page_files_gone)
        TrashNotice.DeleteIndexUnreadable -> stringResource(UiR.string.studio_trash_unreadable)
        TrashNotice.DeleteFilesStuck -> stringResource(UiR.string.studio_trash_delete_files_stuck)
        TrashNotice.DeleteIndexNotWritten -> stringResource(UiR.string.studio_trash_delete_index_not_written)
        TrashNotice.EmptyFilesStuck -> stringResource(UiR.string.studio_trash_empty_files_stuck)
        TrashNotice.EmptyIndexNotWritten -> stringResource(UiR.string.studio_trash_empty_index_not_written)
        TrashNotice.FilesStuck -> stringResource(UiR.string.studio_trash_restore_files_stuck)
    }
    val color = if (n is TrashNotice.Restored) Tokens.Ink else Tokens.ErrorText
    Text(text, style = MaterialTheme.typography.bodySmall, color = color, modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp))
}

/** The app's one dialog: what will happen, then the two choices. */
@Composable
private fun ConfirmDialog(title: String, message: String, confirm: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    StickerDialog(onDismiss) {
        Text(title, fontFamily = headingFont(), fontWeight = FontWeight.W800, fontSize = 20.sp, color = Tokens.Ink)
        Spacer(Modifier.height(10.dp))
        Text(message, style = MaterialTheme.typography.bodyMedium, color = Tokens.InkSoft)
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            TextAction(stringResource(UiR.string.action_cancel), Tokens.InkSoft, onDismiss)
            Spacer(Modifier.width(8.dp))
            PrimaryPill(confirm.uppercase(), letterSpaced = true, onClick = onConfirm)
        }
    }
}
