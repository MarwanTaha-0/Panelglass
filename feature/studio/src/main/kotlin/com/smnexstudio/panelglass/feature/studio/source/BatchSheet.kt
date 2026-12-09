package com.smnexstudio.panelglass.feature.studio.source

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smnexstudio.panelglass.core.model.ChapterSelection
import com.smnexstudio.panelglass.core.model.ContextMode
import com.smnexstudio.panelglass.core.model.Settings
import com.smnexstudio.panelglass.core.model.SfxMode
import com.smnexstudio.panelglass.core.ui.ChoiceSheet
import com.smnexstudio.panelglass.core.ui.Jakarta
import com.smnexstudio.panelglass.core.ui.PrimaryPill
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.R as UiR

/** How much of the screen the sheet takes: three quarters, and what does not fit scrolls inside it. */
private const val SHEET_HEIGHT = 0.75f

/** The batch sheet's chapter choice: the whole series, or one chapter number to another. */
internal enum class BatchPick { ALL, RANGE }

/**
 * Everything a batch needs, in one sheet: which chapters, and the four translation settings that a chapter's run reads
 * when it starts. Built for a phone in portrait: one column, full width, rows tall enough for a thumb, the confirm
 * button last and full width, and nothing that scrolls sideways.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BatchSheet(
    series: SourceSeries,
    settings: Settings,
    onSetSfx: (SfxMode) -> Unit,
    onSetContext: (ContextMode) -> Unit,
    onSetQuality: (Int) -> Unit,
    onSetBudget: (Int) -> Unit,
    onStart: (List<Int>) -> Unit,
    onDismiss: () -> Unit,
) {
    val numbers = series.chapters.map { it.number }
    val numbered = ChapterSelection.order(numbers).filter { numbers[it] != null }
    var pick by rememberSaveable { mutableStateOf(BatchPick.ALL) }
    var from by rememberSaveable { mutableStateOf(numbered.firstOrNull() ?: 0) }
    var to by rememberSaveable { mutableStateOf(numbered.lastOrNull() ?: 0) }
    var choosing by rememberSaveable { mutableStateOf<String?>(null) }

    // ChoiceSheet's render is a plain function, so the strings it shows are read here, in the composition.
    val allLabel = stringResource(UiR.string.studio_batch_all)
    val rangeLabel = stringResource(UiR.string.studio_batch_range)
    val keepLabel = stringResource(UiR.string.studio_sfx_keep)
    val replaceLabel = stringResource(UiR.string.studio_sfx_replace)
    val batchedLabel = stringResource(UiR.string.set_context_batched)
    val sequentialLabel = stringResource(UiR.string.set_context_sequential)
    val budgets = listOf(8, 12, 18, 24)
    val budgetLabels = budgets.associateWith { stringResource(UiR.string.set_megapixels, it) }

    val chosen = when (pick) {
        BatchPick.ALL -> ChapterSelection.pick(numbers)
        BatchPick.RANGE -> ChapterSelection.pick(numbers, numbers[from], numbers[to])
    }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Tokens.Card) {
        BatchSheetBody(
            name = series.name,
            numbers = numbers,
            pick = pick,
            from = from,
            to = to,
            count = chosen.size,
            settings = settings,
            onRow = { choosing = it },
            onStart = { onStart(chosen) },
        )
    }

    when (choosing) {
        "pick" -> ChoiceSheet(
            title = stringResource(UiR.string.studio_batch_chapters),
            options = BatchPick.entries, selected = pick,
            render = { if (it == BatchPick.ALL) allLabel else rangeLabel },
            onPick = { p ->
                pick = p
                // A range opens on the whole series, so the two ends it shows are the ones that were listed.
                if (p == BatchPick.RANGE && numbered.isNotEmpty()) {
                    from = numbered.first()
                    to = numbered.last()
                }
            },
            onDismiss = { choosing = null },
        )

        "from", "to" -> ChoiceSheet(
            title = stringResource(if (choosing == "from") UiR.string.studio_batch_from else UiR.string.studio_batch_to),
            options = numbered, selected = if (choosing == "from") from else to,
            render = { chapterNumber(numbers[it]) },
            onPick = { if (choosing == "from") from = it else to = it },
            onDismiss = { choosing = null },
        )

        "sfx" -> ChoiceSheet(
            title = stringResource(UiR.string.studio_role_sfx),
            options = listOf(SfxMode.REPLACE, SfxMode.SKIP), selected = settings.sfxMode,
            render = { if (it == SfxMode.SKIP) keepLabel else replaceLabel },
            onPick = onSetSfx,
            onDismiss = { choosing = null },
        )

        "context" -> ChoiceSheet(
            title = stringResource(UiR.string.set_context_title),
            options = ContextMode.entries, selected = settings.contextMode,
            render = { if (it == ContextMode.BATCHED) batchedLabel else sequentialLabel },
            onPick = onSetContext,
            onDismiss = { choosing = null },
        )

        "quality" -> ChoiceSheet(
            title = stringResource(UiR.string.set_patch_quality_title),
            options = listOf(100, 90, 75, 60),
            selected = listOf(100, 90, 75, 60).minByOrNull { kotlin.math.abs(it - settings.patchQuality) } ?: 100,
            render = { it.toString() },
            onPick = onSetQuality,
            onDismiss = { choosing = null },
        )

        "budget" -> ChoiceSheet(
            title = stringResource(UiR.string.set_page_budget_title),
            options = budgets,
            selected = budgets.minByOrNull { kotlin.math.abs(it - settings.pagePixelBudget / 1_000_000) } ?: 18,
            render = { budgetLabels.getValue(it) },
            onPick = { onSetBudget(it * 1_000_000) },
            onDismiss = { choosing = null },
        )

        else -> Unit
    }
}

/** One row of the sheet: what it is, what it is set to, and a line saying when a change takes effect. */
@Composable
private fun SheetRow(
    label: String,
    value: String,
    note: String? = null,
    noteEnd: String? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(14.dp)).background(Tokens.Bg)
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 14.sp, color = Tokens.InkSoft, modifier = Modifier.weight(1f))
            Text(
                value, fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 15.sp, color = Tokens.Ink,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (note != null || noteEnd != null) {
            Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                if (note != null) {
                    Text(note, fontSize = 12.sp, color = Tokens.InkFaint, modifier = Modifier.weight(1f))
                }
                if (noteEnd != null) {
                    Text(noteEnd, fontSize = 12.sp, color = Tokens.InkFaint, textAlign = TextAlign.End)
                }
            }
        }
    }
}

/**
 * The sheet's contents, without the sheet around them: the same column the bottom sheet shows, so it can be laid out
 * and looked at on its own (a render, a screenshot) without a window over it.
 */
@Composable
internal fun BatchSheetBody(
    name: String,
    numbers: List<Float?>,
    pick: BatchPick,
    from: Int,
    to: Int,
    count: Int,
    settings: Settings,
    onRow: (String) -> Unit,
    onStart: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().fillMaxHeight(SHEET_HEIGHT).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            name, fontFamily = Jakarta, fontWeight = FontWeight.W800, fontSize = 20.sp, color = Tokens.Ink,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 4.dp),
        )

        SheetRow(
            label = stringResource(UiR.string.studio_batch_chapters),
            value = when (pick) {
                BatchPick.ALL -> stringResource(UiR.string.studio_batch_all)
                BatchPick.RANGE -> stringResource(UiR.string.studio_batch_range_summary, chapterNumber(numbers[from]), chapterNumber(numbers[to]))
            },
            note = pluralStringResource(UiR.plurals.studio_batch_selected, count, count),
            noteEnd = pluralStringResource(UiR.plurals.studio_batch_total, numbers.size, numbers.size),
            onClick = { onRow("pick") },
        )
        if (pick == BatchPick.RANGE) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SheetRow(
                    label = stringResource(UiR.string.studio_batch_from),
                    value = chapterNumber(numbers[from]),
                    onClick = { onRow("from") },
                    modifier = Modifier.weight(1f),
                )
                SheetRow(
                    label = stringResource(UiR.string.studio_batch_to),
                    value = chapterNumber(numbers[to]),
                    onClick = { onRow("to") },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        SheetRow(
            label = stringResource(UiR.string.studio_role_sfx),
            value = stringResource(if (settings.sfxMode == SfxMode.SKIP) UiR.string.studio_sfx_keep else UiR.string.studio_sfx_replace),
            note = stringResource(UiR.string.studio_batch_next_chapter),
            onClick = { onRow("sfx") },
        )
        SheetRow(
            label = stringResource(UiR.string.set_context_title),
            value = stringResource(
                if (settings.contextMode == ContextMode.BATCHED) UiR.string.set_context_batched else UiR.string.set_context_sequential,
            ),
            note = stringResource(UiR.string.studio_batch_next_chapter),
            onClick = { onRow("context") },
        )
        SheetRow(
            label = stringResource(UiR.string.set_patch_quality_title),
            value = settings.patchQuality.toString(),
            note = stringResource(UiR.string.studio_batch_next_chapter),
            onClick = { onRow("quality") },
        )
        SheetRow(
            label = stringResource(UiR.string.set_page_budget_title),
            value = stringResource(UiR.string.set_megapixels, settings.pagePixelBudget / 1_000_000),
            note = stringResource(UiR.string.studio_batch_next_chapter),
            onClick = { onRow("budget") },
        )

        Spacer(Modifier.height(2.dp))
        PrimaryPill(
            text = pluralStringResource(UiR.plurals.studio_batch_start, count, count),
            onClick = onStart,
            enabled = count > 0,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(20.dp))
    }
}

/** A chapter number as it is written: 7, not 7.0; 7.5 stays 7.5. */
internal fun chapterNumber(n: Float?): String = when {
    n == null -> "?"
    n % 1f == 0f -> n.toInt().toString()
    else -> n.toString()
}
