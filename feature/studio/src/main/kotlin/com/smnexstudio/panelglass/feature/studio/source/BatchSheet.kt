package com.smnexstudio.panelglass.feature.studio.source

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smnexstudio.panelglass.core.engine.CallBudget
import com.smnexstudio.panelglass.core.model.BatchProblem
import com.smnexstudio.panelglass.core.model.ChapterSelection
import com.smnexstudio.panelglass.core.data.studio.CoverService
import com.smnexstudio.panelglass.core.data.studio.OnlineCover
import com.smnexstudio.panelglass.core.model.ProblemKind
import com.smnexstudio.panelglass.core.model.PageFailure
import com.smnexstudio.panelglass.core.model.SaveFailure
import com.smnexstudio.panelglass.core.model.Settings
import com.smnexstudio.panelglass.core.model.FontRole
import com.smnexstudio.panelglass.core.model.RoleFonts
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.SfxMode
import com.smnexstudio.panelglass.core.ui.ChoiceSheet
import com.smnexstudio.panelglass.core.ui.Jakarta
import com.smnexstudio.panelglass.core.ui.headingFont
import com.smnexstudio.panelglass.core.ui.numberedPlural
import com.smnexstudio.panelglass.core.ui.numberedString
import com.smnexstudio.panelglass.feature.studio.translate.StudioBatchRunner
import com.smnexstudio.panelglass.core.ui.PrimaryPill
import com.smnexstudio.panelglass.core.ui.TextAction
import com.smnexstudio.panelglass.core.ui.Radii
import com.smnexstudio.panelglass.core.ui.SectionLabel
import com.smnexstudio.panelglass.core.ui.fonts.FontBrowserSheet
import com.smnexstudio.panelglass.core.ui.fonts.FontChoices
import com.smnexstudio.panelglass.core.ui.fonts.FontField
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.R as UiR
import com.smnexstudio.panelglass.core.data.studio.WebPicture
import com.smnexstudio.panelglass.feature.studio.ConfirmDialog
import com.smnexstudio.panelglass.feature.studio.cover.CoverOption
import com.smnexstudio.panelglass.feature.studio.cover.CoverScreen
import com.smnexstudio.panelglass.feature.studio.cover.PAGE_KEY
import com.smnexstudio.panelglass.feature.studio.cover.PICTURE_KEY
import com.smnexstudio.panelglass.feature.studio.cover.WEB_KEY
import com.smnexstudio.panelglass.feature.studio.cover.WebState
import com.smnexstudio.panelglass.feature.studio.translate.PauseReason
import com.smnexstudio.panelglass.feature.studio.translate.pauseText

/** How much of the screen the sheet takes: three quarters, and what does not fit scrolls inside it. */

/** How far a row fades when it is not in use yet: visible, plainly not tappable. */
private const val DISABLED_ALPHA = 0.38f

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
    /** The language the lettering is written in: what Auto resolves to, and the sample line the browser shows. */
    tgt: Lang,
    fonts: RoleFonts,
    /** The chapters the library already holds translated: listed in the picker, tagged, and not ticked to begin with. */
    translated: Set<Int> = emptySet(),
    fontChoices: FontChoices,
    onSetFont: (FontRole, String?) -> Unit,
    onSetSfx: (SfxMode) -> Unit,
    /** Starts the batch with the seam path or without it: the sheet's own choice, for this run only. */
    onStart: (List<Int>, Boolean) -> Unit,
    onSetQuality: (Int) -> Unit,
    onSetBudget: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val numbers = series.chapters.map { it.number }
    val numbered = ChapterSelection.order(numbers).filter { numbers[it] != null }
    var rangeOn by rememberSaveable { mutableStateOf(false) }
    var from by rememberSaveable { mutableStateOf(numbered.firstOrNull() ?: 0) }
    var to by rememberSaveable { mutableStateOf(numbered.lastOrNull() ?: 0) }
    var choosing by rememberSaveable { mutableStateOf<String?>(null) }
    // Which text type's font list is open; one at a time, and closing it leaves the batch sheet where it was.
    var browsing by rememberSaveable { mutableStateOf<String?>(null) }

    // ChoiceSheet's render is a plain function, so the strings it shows are read here, in the composition.
    val keepLabel = stringResource(UiR.string.studio_sfx_keep)
    val replaceLabel = stringResource(UiR.string.studio_sfx_replace)
    val budgets = listOf(8, 12, 18, 24)
    val budgetLabels = budgets.associateWith { numberedString(UiR.string.set_megapixels, it) }

    // What the batch takes. It opens on the chapters with nothing translated in them, which is the promise the label
    // makes, and every chapter can be ticked by hand so one he wants redone is a tap away instead of out of reach.
    val untranslated = remember(numbers, translated) {
        ChapterSelection.order(numbers).filterTo(mutableSetOf()) { it !in translated }
    }
    // The seam path for this batch only: it starts at the stored setting every time the sheet opens, and changing it
    // here writes nothing. Every new batch starts again from the stored value.
    var seams by rememberSaveable { mutableStateOf(settings.seamsEnabled) }
    var ticked by rememberSaveable(
        stateSaver = listSaver<Set<Int>, Int>(save = { it.toList() }, restore = { it.toSet() }),
    ) { mutableStateOf(untranslated) }
    // The range is a shortcut over the same ticks rather than a second rule: it takes the band he set out of the
    // untranslated chapters. Ticking by hand afterwards is the selection, so the switch never fights him.
    fun takeRange(a: Int, b: Int) {
        ticked = ChapterSelection.pick(numbers, numbers[a], numbers[b]).filterTo(mutableSetOf()) { it in untranslated }
    }
    val chosen = ChapterSelection.order(numbers).filter { it in ticked }
    // The pages the selection really holds, from the scan: a chapter whose page count it could not read (an archive it
    // could not index) falls back to the assumption, so the estimate is never short by a whole chapter.
    val chosenPages = chosen.sumOf { index ->
        series.chapters.getOrNull(index)?.pages?.takeIf { it > 0 } ?: CallBudget.PAGES_PER_CHAPTER
    }

    StudioSheet(onDismiss = onDismiss, closeOnlyByButton = true) {
        BatchSheetBody(
            name = series.name,
            numbers = numbers,
            rangeOn = rangeOn,
            from = from,
            to = to,
            count = chosen.size,
            pages = chosenPages,
            onToggleRange = { on ->
                rangeOn = on
                // A range opens on the whole series, so the two ends it shows are the ones that were listed.
                if (on && numbered.isNotEmpty()) {
                    from = numbered.first()
                    to = numbered.last()
                    takeRange(from, to)
                } else if (!on) {
                    ticked = untranslated
                }
            },
            settings = settings,
            tgt = tgt,
            fonts = fonts,
            onRow = { choosing = it },
            onFontRow = { browsing = it.name },
            seams = seams,
            onToggleSeams = { seams = it },
            onStart = { onStart(chosen, seams) },
        )
    }

    // The same browser the review screen opens, on the same role list: one font list, wherever a font is chosen.
    val browsingRole = browsing?.let { name -> FontRole.entries.firstOrNull { it.name == name } }
    if (browsingRole != null) {
        FontBrowserSheet(
            fontId = when (browsingRole) {
                FontRole.DIALOGUE -> fonts.dialogue
                FontRole.CAPTION -> fonts.caption
                FontRole.SFX -> fonts.sfx
            },
            tgt = tgt, role = browsingRole, choices = fontChoices,
            onFont = { id -> onSetFont(browsingRole, id); browsing = null },
            onDismiss = { browsing = null },
        )
    }

    when (choosing) {
        "chapters" -> ChapterPickSheet(
            numbers = numbers,
            ticked = ticked,
            translated = translated,
            onToggle = { index -> ticked = if (index in ticked) ticked - index else ticked + index },
            onDone = { choosing = null },
            onDismiss = { choosing = null },
        )

        "from", "to" -> ChoiceSheet(
            title = stringResource(if (choosing == "from") UiR.string.studio_batch_from else UiR.string.studio_batch_to),
            options = numbered, selected = if (choosing == "from") from else to,
            render = { chapterNumber(numbers[it]) },
            onPick = {
                if (choosing == "from") from = it else to = it
                if (rangeOn) takeRange(from, to)
            },
            onDismiss = { choosing = null },
        )

        "sfx" -> ChoiceSheet(
            title = stringResource(UiR.string.studio_role_sfx),
            options = listOf(SfxMode.REPLACE, SfxMode.SKIP), selected = settings.sfxMode,
            render = { if (it == SfxMode.SKIP) keepLabel else replaceLabel },
            onPick = onSetSfx,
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
    enabled: Boolean = true,
    onClick: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(14.dp)).background(Tokens.Bg)
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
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
                    Text(note, fontSize = 12.sp, color = Tokens.MutedText, modifier = Modifier.weight(1f))
                }
                if (noteEnd != null) {
                    Text(noteEnd, fontSize = 12.sp, color = Tokens.MutedText, textAlign = TextAlign.End)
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
    rangeOn: Boolean,
    from: Int,
    to: Int,
    count: Int,
    /** The pages the selected chapters hold, from the scan: what the cost estimate is about. */
    pages: Int,
    settings: Settings,
    tgt: Lang,
    fonts: RoleFonts,
    onRow: (String) -> Unit,
    onFontRow: (FontRole) -> Unit = {},
    onToggleRange: (Boolean) -> Unit,
    /** The seam path for this batch only, and the toggle that changes it: it is not written to the stored setting. */
    seams: Boolean = false,
    onToggleSeams: (Boolean) -> Unit = {},
    onStart: () -> Unit,
) {
    // The sheet wraps what it holds and stops at three quarters of the space it has (see StudioSheet): a short list is
    // a short sheet, and a long one scrolls in the space above the pill. `fill = false` is what lets the list keep its
    // own height instead of stretching to the cap, and the pill never scrolls, so it stays at the foot of the sheet.
    Column(Modifier.fillMaxWidth().heightIn(max = sheetCap()).padding(horizontal = 16.dp)) {
        SheetScroller(
            Modifier.weight(1f, fill = false).fillMaxWidth(),
            arrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                name, fontFamily = headingFont(), fontWeight = FontWeight.W800, fontSize = 20.sp, color = Tokens.Ink,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 4.dp).semantics { heading() },
            )

            SheetRow(
                label = stringResource(UiR.string.studio_batch_chapters),
                value = if (rangeOn) {
                    stringResource(UiR.string.studio_batch_range_summary, chapterNumber(numbers[from]), chapterNumber(numbers[to]))
                } else {
                    stringResource(UiR.string.studio_batch_all)
                },
                note = numberedPlural(UiR.plurals.studio_batch_selected, count, count),
                noteEnd = numberedPlural(UiR.plurals.studio_batch_total, numbers.size, numbers.size),
                onClick = { onRow("chapters") },
            )
            SheetSwitchRow(
                label = stringResource(UiR.string.studio_batch_range_switch),
                checked = rangeOn,
                onChecked = onToggleRange,
            )
            // Reading a page that was sliced in two as one page. It is the same stored setting Settings shows, so
            // whichever place he sets it in, the batch he starts from here uses it. Off is exactly the old behaviour.
            SheetSwitchRow(
                label = stringResource(UiR.string.set_seams),
                checked = seams,
                onChecked = onToggleSeams,
            )
            // Faded and inert until the switch is on: no tap, no picker, nothing that suggests it works.
            Row(Modifier.fillMaxWidth().alpha(if (rangeOn) 1f else DISABLED_ALPHA), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SheetRow(
                    label = stringResource(UiR.string.studio_batch_from),
                    value = chapterNumber(numbers[from]),
                    enabled = rangeOn,
                    onClick = { onRow("from") },
                    modifier = Modifier.weight(1f),
                )
                SheetRow(
                    label = stringResource(UiR.string.studio_batch_to),
                    value = chapterNumber(numbers[to]),
                    enabled = rangeOn,
                    onClick = { onRow("to") },
                    modifier = Modifier.weight(1f),
                )
            }
            // The two ends the wrong way round still read as the range between them, so say so rather than swapping
            // the numbers under him: he set 10 and 2, and 10 and 2 are what stay on screen.
            if (rangeOn && from > to) {
                Text(
                    stringResource(UiR.string.studio_batch_range_read_as, chapterNumber(numbers[to]), chapterNumber(numbers[from])),
                    fontSize = 12.sp, color = Tokens.MutedText, modifier = Modifier.padding(start = 4.dp),
                )
            }

            SheetRow(
                label = stringResource(UiR.string.studio_role_sfx),
                value = stringResource(if (settings.sfxMode == SfxMode.SKIP) UiR.string.studio_sfx_keep else UiR.string.studio_sfx_replace),
                note = stringResource(UiR.string.studio_batch_next_chapter),
                onClick = { onRow("sfx") },
            )
            SheetRow(
                label = stringResource(UiR.string.set_patch_quality_title),
                value = settings.patchQuality.toString(),
                note = stringResource(UiR.string.studio_batch_next_chapter),
                onClick = { onRow("quality") },
            )
            SheetRow(
                label = stringResource(UiR.string.set_page_budget_title),
                value = numberedString(UiR.string.set_megapixels, settings.pagePixelBudget / 1_000_000),
                note = stringResource(UiR.string.studio_batch_next_chapter),
                onClick = { onRow("budget") },
            )

            // Which font each kind of text is lettered with. Three types, because a balloon, a caption box and a sound
            // effect are not the same kind of text and a font that suits one is wrong for the others. Each row is the
            // same field the review screen shows, so the name is drawn in its own face and Auto says what it means.
            SectionLabel(stringResource(UiR.string.studio_batch_lettering), inset = 4.dp)
            Text(
                stringResource(UiR.string.studio_batch_lettering_note), fontSize = 12.sp, color = Tokens.MutedText,
                modifier = Modifier.padding(start = 4.dp),
            )
            FontField(fonts.dialogue, tgt, FontRole.DIALOGUE, onClick = { onFontRow(FontRole.DIALOGUE) })
            FontField(fonts.caption, tgt, FontRole.CAPTION, onClick = { onFontRow(FontRole.CAPTION) })
            FontField(fonts.sfx, tgt, FontRole.SFX, onClick = { onFontRow(FontRole.SFX) })
        }
        // What the run is likely to cost, before it starts: a paid engine bills per call, per picture and per token it
        // writes, and every page is a call of its own. [pages] is the selection's own page count, read by the scan; the
        // bubbles a page holds are still an assumption (ten), and the line says the total is an estimate.
        if (pages > 0) {
            val estimate = remember(pages, settings.batchEngineId) {
                CallBudget.estimatePages(pages, settings.sendImagesToEngine && settings.batchEngineId.readsCrops)
            }
            Text(
                numberedString(
                    UiR.string.studio_batch_cost_estimate,
                    estimate.calls, estimate.images, estimate.inputTokens / 1000, estimate.outputTokens / 1000,
                ),
                fontSize = 12.sp, color = Tokens.MutedText,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 6.dp),
            )
        }
        // What the pause between pages costs, before he starts: a pause of a minute or two across a chapter of sixty-odd
        // pages is hours, and it belongs here rather than on the screen an hour into the run.
        val gap = settings.studioPageGapSeconds
        if (gap > 0 && pages > 0) {
            val every = settings.studioPageGapPages.coerceAtLeast(1)
            val waiting = (pages / every).toLong() * gap
            if (waiting > 0) {
                Text(
                    stringResource(UiR.string.studio_batch_pause_cost, durationText(waiting), pages),
                    fontSize = 12.sp, color = Tokens.MutedText,
                    modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 6.dp),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        PrimaryPill(
            text = numberedPlural(UiR.plurals.studio_batch_start, count, count),
            onClick = onStart,
            enabled = count > 0,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(16.dp))
    }
}

/**
 * The copy-in before a batch starts, with a cancel. Copying a long series takes minutes, and a wait that can last that
 * long gets a way out of it: cancel stops the copy and takes back the chapters it had already imported, so the Studio
 * is left exactly as it was.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StartingSheet(starting: MihonViewModel.Starting, onCancel: () -> Unit) {
    // The scrim and the back gesture do nothing here, and the only way out is the Cancel under the words. A copy-in
    // takes minutes and its cancel takes back the chapters it had already imported, so a tap outside the sheet - or a
    // back pressed on the way to somewhere else - used to throw away work the user never asked to stop.
    StudioSheet(onDismiss = onCancel, closeOnlyByButton = true) { StartingSheetBody(starting = starting, onCancel = onCancel) }
}

/** The starting sheet's content on its own, so it can be drawn without a sheet around it. */
@Composable
internal fun StartingSheetBody(starting: MihonViewModel.Starting, onCancel: () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().heightIn(max = sheetCap()).padding(horizontal = 16.dp)) {
        // A copy-in of a big series names a long title, so the words scroll if they must while the way out stays at
        // the foot of the sheet, under the thumb, and the sheet is only as tall as what it has to say.
        SheetScroller(Modifier.weight(1f, fill = false).fillMaxWidth()) {
            Text(
                starting.series, fontFamily = headingFont(), fontWeight = FontWeight.W800, fontSize = 20.sp, color = Tokens.Ink,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 4.dp, top = 4.dp).semantics { heading() },
            )
            Text(
                // The sheet is up from the tap, and the questions it leads with read the save folder and the series'
                // covers before a single chapter is copied: the count means nothing until the copy has begun, and a
                // line reading "0 of 12" for the seconds those reads take is the sheet looking stuck.
                if (starting.copying) numberedString(UiR.string.studio_start_copying, starting.done, starting.total)
                else stringResource(UiR.string.mihon_scanning),
                fontSize = 14.sp, color = Tokens.InkSoft,
                // The copy-in is the only thing on this sheet and it moves while it is open: a reader waiting on it is told
                // when the count changes, the same way the batch sheet's own line does.
                modifier = Modifier.padding(start = 4.dp, top = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        Spacer(Modifier.height(14.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            TextAction(stringResource(UiR.string.studio_start_cancel), onClick = onCancel)
        }
        Text(
            stringResource(UiR.string.studio_start_cancel_note), fontSize = 12.sp, color = Tokens.MutedText,
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp), textAlign = TextAlign.Center,
        )
    }
}

/**
 * A batch while it runs: where it is, and the two things he can do about it.
 *
 * A batch is minutes to hours of work on a phone, so it is not something to leave without a way out. Cancel stops it
 * after the page it is on and says what that leaves behind; what it does not reach is not thrown away, so the sheet
 * offers to carry on from there. No "don't ask again" anywhere: the user asked for a question, not a remembered answer.
 */
@Composable
internal fun BatchProgressSheet(
    progress: MihonViewModel.Progress,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onCarryOn: () -> Unit,
    onDismiss: () -> Unit,
    onHide: () -> Unit,
    onPickSaveFolder: () -> Unit = {},
    onSaveWithFailed: () -> Unit = {},
) {
    // Closing the sheet only puts it away: the batch keeps going, and the line on the screen brings it back.
    StudioSheet(onDismiss = onHide, closeOnlyByButton = true) {
        BatchProgressSheetBody(progress, onPause, onResume, onCancel, onCarryOn, onDismiss, onPickSaveFolder, onSaveWithFailed)
    }
}

/** The sheet's content on its own, so it can be drawn without a sheet around it. */
@Composable
internal fun BatchProgressSheetBody(
    progress: MihonViewModel.Progress,
    onPause: () -> Unit = {},
    onResume: () -> Unit = {},
    onCancel: () -> Unit = {},
    onCarryOn: () -> Unit = {},
    onDismiss: () -> Unit = {},
    onPickSaveFolder: () -> Unit = {},
    onSaveWithFailed: () -> Unit = {},
) {
    val left = progress.size - progress.position + 1
    Column(Modifier.fillMaxWidth().heightIn(max = sheetCap()).padding(horizontal = 16.dp)) {
        // Where the batch is can carry several notes at once; they scroll, and the two things he can do about it stay
        // at the foot of the sheet where his thumb is.
        SheetScroller(Modifier.weight(1f, fill = false).fillMaxWidth()) {
            // Which series this batch is: a batch started while another runs waits its turn, and this sheet always
            // shows the one that is going, so it has to say whose pages those are.
            if (progress.title.isNotEmpty()) Text(
                progress.title, fontSize = 13.sp, color = Tokens.InkSoft, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 4.dp, top = 4.dp),
            )
            Text(
                numberedString(UiR.string.studio_batch_chapter, progress.position, progress.size),
                fontFamily = headingFont(), fontWeight = FontWeight.W800, fontSize = 20.sp, color = Tokens.Ink,
                modifier = Modifier.padding(start = 4.dp, top = 4.dp).semantics { heading() },
            )
            Text(
                numberedString(
                    UiR.string.studio_batch_pages,
                    progress.pagesDone,
                    progress.pagesTotal,
                    if (progress.pagesTotal > 0) progress.pagesDone * 100 / progress.pagesTotal else 0,
                ),
                fontSize = 14.sp, color = Tokens.InkSoft,
                // The sheet is open while the run moves; a reader watching it is told when the count changes rather than
                // having to walk back to the line to find out.
                modifier = Modifier.padding(start = 4.dp, top = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
            // What the copy-in could not bring in, said once on the sheet he is looking at: a chapter that arrives with
            // fewer pages than its folder holds is otherwise a silence, and he asked for the skips to be reported.
            if (progress.leftOut > 0) {
                Text(
                    numberedPlural(UiR.plurals.studio_progress_left_out, progress.leftOut, progress.leftOut),
                    fontSize = 12.sp, color = Tokens.MutedText, modifier = Modifier.padding(start = 4.dp, top = 2.dp),
                )
            }
            if (progress.paused) {
                Text(
                    stringResource(UiR.string.studio_progress_paused_note), fontSize = 12.sp, color = Tokens.MutedText,
                    modifier = Modifier.padding(start = 4.dp, top = 2.dp),
                )
            }
            // Why it is not moving, when the phone is what stopped it. The notification has always said this; the sheet
            // said nothing, so a batch held by heat looked like one that was simply slow.
            progress.pausedBy?.takeIf { it != PauseReason.USER }?.let { why ->
                Text(
                    pauseText(why), fontSize = 12.sp, color = Tokens.MutedText,
                    modifier = Modifier.padding(start = 4.dp, top = 2.dp),
                )
            }
            if (progress.canCarryOn) {
                Text(
                    numberedString(UiR.string.studio_progress_stopped_note, left), fontSize = 12.sp, color = Tokens.MutedText,
                    modifier = Modifier.padding(start = 4.dp, top = 2.dp),
                )
            }
            // A batch that ran with no save folder picked translated its chapters and wrote nothing anywhere. Saying
            // "done" for that is the one thing this sheet must not do: the count is what happened, and the picker is
            // the way out - the chapters are run again, reach the save step without a page being translated twice, and
            // are written where the new folder says.
            if (progress.notSaved.isNotEmpty()) {
                Text(
                    numberedPlural(UiR.plurals.studio_progress_not_saved, progress.notSaved.size, progress.notSaved.size),
                    fontSize = 12.sp, color = Tokens.MutedText, modifier = Modifier.padding(start = 4.dp, top = 2.dp),
                )
                TextAction(
                    stringResource(UiR.string.studio_problem_pick_folder), onClick = onPickSaveFolder,
                )
            }
            // A chapter that stopped over a page the engine could not translate was not written at all: the run ends
            // failed with that page, and only a finished run reaches the save step. The count above says what was
            // worked on, so this is the line that says why the chapter is not in the folder, and the two ways out.
            if (progress.failedPages > 0) {
                Text(
                    numberedString(UiR.string.studio_pages_failed, progress.failedPages),
                    fontSize = 12.sp, color = Tokens.MutedText, modifier = Modifier.padding(start = 4.dp, top = 2.dp),
                )
                TextAction(
                    stringResource(UiR.string.studio_batch_save_with_failed), onClick = onSaveWithFailed,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                if (progress.running) {
                    if (progress.paused) TextAction(stringResource(UiR.string.studio_progress_resume), onClick = onResume)
                    else TextAction(stringResource(UiR.string.studio_progress_pause), onClick = onPause)
                    TextAction(stringResource(UiR.string.studio_progress_cancel), onClick = onCancel)
                } else if (progress.canCarryOn) {
                    TextAction(stringResource(UiR.string.studio_progress_resume), onClick = onCarryOn)
                    TextAction(stringResource(UiR.string.studio_progress_done), onClick = onDismiss)
                } else {
                    TextAction(stringResource(UiR.string.studio_progress_done), onClick = onDismiss)
                }
            }
        }
        if (progress.running) {
            Text(
                stringResource(UiR.string.studio_progress_cancel_note), fontSize = 12.sp, color = Tokens.MutedText,
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 12.dp), textAlign = TextAlign.Center,
            )
        } else {
            Spacer(Modifier.height(12.dp))
        }
    }
}

/**
 * The question a cancel asks, every time it is pressed.
 *
 * He asked to be asked rather than given a remembered answer, and the two answers do different things to his library:
 * one leaves the chapters this batch wrote where they are, the other takes back exactly those and nothing else. So each
 * answer says what happens to the chapters, and the answer that keeps the batch running is the one under his thumb,
 * in the place the batch sheet puts its actions.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CancelAskSheet(saved: Int, onStop: () -> Unit, onStopAndRemove: () -> Unit, onKeep: () -> Unit) {
    StudioSheet(onDismiss = onKeep, closeOnlyByButton = true) {
        CancelAskSheetBody(saved, onStop, onStopAndRemove, onKeep)
    }
}

/** The question's content on its own, so it can be drawn without a sheet around it. */
@Composable
internal fun CancelAskSheetBody(
    saved: Int,
    onStop: () -> Unit = {},
    onStopAndRemove: () -> Unit = {},
    onKeep: () -> Unit = {},
) {
    Column(Modifier.fillMaxWidth().heightIn(max = sheetCap()).padding(horizontal = 16.dp)) {
        // The question and its answers scroll if they have to; "Keep it running" stays at the foot of the sheet, which
        // is where a thumb already is, and the sheet is only as tall as what it holds.
        SheetScroller(Modifier.weight(1f, fill = false).fillMaxWidth()) {
            Text(
                stringResource(UiR.string.studio_cancel_ask_title), fontFamily = headingFont(), fontWeight = FontWeight.W800,
                fontSize = 20.sp, color = Tokens.Ink, modifier = Modifier.padding(start = 4.dp, top = 4.dp),
            )
            Text(
                stringResource(UiR.string.studio_cancel_ask_note), fontSize = 14.sp, color = Tokens.InkSoft,
                modifier = Modifier.padding(start = 4.dp, top = 6.dp),
            )
            Spacer(Modifier.height(14.dp))
            CancelAskRow(
                stringResource(UiR.string.studio_cancel_ask_only),
                numberedPlural(UiR.plurals.studio_cancel_ask_only_note, saved, saved),
                onStop,
            )
            // Nothing to take back is not a choice to offer: with none of this batch's chapters in the library the
            // second answer would be a button that does nothing.
            if (saved > 0) {
                Spacer(Modifier.height(8.dp))
                CancelAskRow(
                    stringResource(UiR.string.studio_cancel_ask_remove),
                    numberedPlural(UiR.plurals.studio_cancel_ask_remove_note, saved, saved),
                    onStopAndRemove,
                    error = true,
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        PrimaryPill(
            text = stringResource(UiR.string.studio_cancel_ask_keep), onClick = onKeep,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
    }
}

/** One answer of the cancel question: what it does, and what it does to the chapters the batch saved. */
@Composable
private fun CancelAskRow(label: String, note: String, onClick: () -> Unit, error: Boolean = false) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Tokens.Bg)
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Text(
            label, fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 15.sp,
            color = if (error) Tokens.Error else Tokens.Ink,
        )
        Text(note, fontSize = 12.sp, color = Tokens.MutedText, modifier = Modifier.padding(top = 2.dp))
    }
}

/**
 * The question "Done" asks on a batch that did not finish everything it was given.
 *
 * The record a batch leaves behind is the only thing that knows which chapters were left, where they were copied from
 * and where they were to be written. Putting the batch away drops it, and those chapters have no way back afterwards, so
 * the answer that keeps them is the one under his thumb, in the place the sheet puts its actions.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DismissAskSheet(left: Int, onPutAway: () -> Unit, onKeep: () -> Unit, onDismiss: () -> Unit) {
    // The scrim and the back press close the question; they do not carry the batch on. They used to be wired to
    // [onKeep] because the pill and the question were the same callback, and a tap outside "put it away?" then started
    // a batch and spent engine credit on a gesture that reads as "go away".
    StudioSheet(onDismiss = onDismiss, closeOnlyByButton = true) {
        DismissAskSheetBody(left, onPutAway, onKeep)
    }
}

/** The question's content on its own, so it can be drawn without a sheet around it. */
@Composable
internal fun DismissAskSheetBody(
    left: Int,
    onPutAway: () -> Unit = {},
    onKeep: () -> Unit = {},
) {
    Column(Modifier.fillMaxWidth().heightIn(max = sheetCap()).padding(horizontal = 16.dp)) {
        SheetScroller(Modifier.weight(1f, fill = false).fillMaxWidth()) {
            Text(
                stringResource(UiR.string.studio_dismiss_ask_title), fontFamily = headingFont(),
                fontWeight = FontWeight.W800, fontSize = 20.sp, color = Tokens.Ink,
                modifier = Modifier.padding(start = 4.dp, top = 4.dp),
            )
            Text(
                numberedPlural(UiR.plurals.studio_dismiss_ask_note, left, left), fontSize = 14.sp, color = Tokens.InkSoft,
                modifier = Modifier.padding(start = 4.dp, top = 6.dp),
            )
            Spacer(Modifier.height(14.dp))
            CancelAskRow(
                stringResource(UiR.string.studio_dismiss_ask_away),
                stringResource(UiR.string.studio_dismiss_ask_away_note),
                onPutAway,
                error = true,
            )
        }
        Spacer(Modifier.height(16.dp))
        PrimaryPill(
            text = stringResource(UiR.string.studio_progress_resume), onClick = onKeep,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
    }
}

/**
 * The chapters a batch could not finish, kept where he can open them.
 *
 * A chapter that went wrong mid-run does not stop the batch, which is what he asked for, so the record is the only place
 * it is visible: it has to outlive the batch and stay reachable, and each entry has to offer a way out of the problem
 * rather than only describe it. Try again re-runs that one chapter; opening it in the Studio is for the case where the
 * pages themselves are what he needs to look at; skipping takes it off the list without touching the chapter.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProblemsSheet(
    problems: List<BatchProblem>,
    onRetry: (BatchProblem) -> Unit,
    onOpenChapter: (Long) -> Unit,
    onSkip: (BatchProblem) -> Unit,
    onDismiss: () -> Unit,
    onPickFolder: (BatchProblem) -> Unit = {},
    autoRetry: StudioBatchRunner.AutoRetry? = null,
    onCancelWait: () -> Unit = {},
) {
    StudioSheet(onDismiss = onDismiss, closeOnlyByButton = true) {
        ProblemsSheetBody(
            problems = problems,
            onRetry = onRetry,
            onOpenChapter = onOpenChapter,
            onSkip = onSkip,
            onDismiss = onDismiss,
            onPickFolder = onPickFolder,
            autoRetry = autoRetry,
            onCancelWait = onCancelWait,
        )
    }
}

/** The single action a problem row offers, chosen so that it can actually fix that problem. */
private enum class ProblemFix {
    /** Ask again: the failure was one that can end differently the next time. */
    RETRY,

    /** Choose the save folder again: the destination is what went wrong, and a retry writes into the same dead folder. */
    PICK_FOLDER,

    /** Start the chapters the batch left, once the shared cause is fixed. */
    CARRY_ON,

    /** Nothing the app can do: the fix is outside it, and the row says what it is. */
    NOTHING,
}

/**
 * What this problem's row can offer.
 *
 * A retry is only offered where it can end differently: a folder that is gone, a full phone, and a page that could not be
 * read from the file all fail the same way every time, so those rows carry the action that fits instead - the folder
 * picker, or nothing but the sentence and the way to open the chapter.
 */
private fun fixFor(problem: BatchProblem): ProblemFix = when (problem.kind) {
    ProblemKind.RUN_STOPPED -> ProblemFix.CARRY_ON
    // The batch stopped because the destination went away: the folder has to come back before the remainder can run,
    // and the picker's answer runs it.
    ProblemKind.SAVE_STOPPED -> ProblemFix.PICK_FOLDER
    // The batch did not start, and the folder that would not go is the whole story: nothing here can remove it for him,
    // so the row says which folder it is and offers no action that would fail again.
    ProblemKind.DELETE_FAILED -> ProblemFix.NOTHING
    // Nothing was copied and nothing ran: the chapter holds no page, which is not something the app can fix for him.
    ProblemKind.CHAPTER_EMPTY -> ProblemFix.NOTHING
    // Nothing of it reached the Studio: the file it is copied from is what failed, and a retry reads that file again.
    ProblemKind.CHAPTER_COPY_FAILED -> ProblemFix.RETRY
    ProblemKind.SAVE_FAILED -> when (problem.failure) {
        SaveFailure.NO_LOCAL, SaveFailure.NO_SERIES_FOLDER, SaveFailure.NO_CHAPTER_FOLDER -> ProblemFix.PICK_FOLDER
        // A full phone is not a dead end: the picker is the one answer that can put the chapter somewhere with room,
        // and its own answer runs the remainder, which is what the row's sentence already tells him to do.
        SaveFailure.NO_SPACE -> ProblemFix.PICK_FOLDER
        SaveFailure.WRITE_FAILED, SaveFailure.PAGE_FAILED -> ProblemFix.RETRY
        null -> ProblemFix.RETRY
    }
    ProblemKind.PAGES_FAILED -> if (problem.pageFailure == PageFailure.SOURCE) ProblemFix.NOTHING else ProblemFix.RETRY
    ProblemKind.CHAPTER_FAILED -> ProblemFix.RETRY
}

/**
 * The format a chapter could not be read as, in a word.
 *
 * The enum name leaked onto the screen ("cannot be read as FOLDER"), which reads like a code rather than a sentence. A
 * folder is the one format whose name means nothing to a reader, so it gets a word; an archive is already known by its
 * own name, so it is passed as it is.
 */
@Composable
private fun formatWord(format: ChapterFormat): String = when (format) {
    ChapterFormat.FOLDER -> stringResource(UiR.string.studio_format_folder)
    ChapterFormat.SEVEN_Z -> "7z"
    else -> format.name
}

/** What went wrong with one chapter, in the words the screen shows for its [ProblemKind]. */
@Composable
internal fun problemLine(problem: BatchProblem): String = when (problem.kind) {
    ProblemKind.SAVE_FAILED -> problem.failure?.let { stringResource(saveFailureLine(it)) }
        ?: stringResource(UiR.string.studio_problem_save_failed)
    // The reason the run stopped, where the record has one: "stopped before it was finished" says the same thing about
    // an engine that was refused and a page that could not be read, and those are not the same problem.
    ProblemKind.CHAPTER_FAILED -> if (problem.detail.isNotEmpty()) {
        stringResource(UiR.string.studio_problem_chapter_failed_why, problem.detail)
    } else {
        stringResource(UiR.string.studio_problem_chapter_failed)
    }
    ProblemKind.CHAPTER_COPY_FAILED -> stringResource(UiR.string.studio_problem_chapter_copy)
    // A page the app could not read from the file will fail the same way every time, so that row says what is wrong
    // instead of counting pages that a retry would lose again.
    ProblemKind.PAGES_FAILED -> if (problem.pageFailure == PageFailure.SOURCE) {
        stringResource(UiR.string.studio_problem_pages_source)
    } else {
        numberedPlural(UiR.plurals.studio_problem_pages_failed, problem.pages, problem.pages)
    }
    ProblemKind.RUN_STOPPED ->
        numberedPlural(UiR.plurals.studio_problem_run_stopped, problem.pages, problem.pages)
    ProblemKind.SAVE_STOPPED ->
        numberedPlural(UiR.plurals.studio_problem_save_stopped, problem.pages, problem.pages)
    ProblemKind.DELETE_FAILED -> stringResource(UiR.string.studio_problem_delete_failed, problem.detail)
    ProblemKind.CHAPTER_EMPTY -> stringResource(UiR.string.studio_problem_chapter_empty)
}

/** Why a write failed, in words: a code on the screen is not a message, and these are the failures he can act on. */
private fun saveFailureLine(failure: SaveFailure): Int = when (failure) {
    SaveFailure.NO_LOCAL -> UiR.string.studio_problem_save_no_local
    SaveFailure.NO_SERIES_FOLDER -> UiR.string.studio_problem_save_no_series
    SaveFailure.NO_CHAPTER_FOLDER -> UiR.string.studio_problem_save_no_chapter
    SaveFailure.WRITE_FAILED -> UiR.string.studio_problem_save_write
    SaveFailure.NO_SPACE -> UiR.string.studio_problem_save_space
    SaveFailure.PAGE_FAILED -> UiR.string.studio_problem_save_page
}

/** The list on its own, so it can be drawn without a sheet around it. */
@Composable
internal fun ProblemsSheetBody(
    problems: List<BatchProblem>,
    onRetry: (BatchProblem) -> Unit = {},
    onOpenChapter: (Long) -> Unit = {},
    onSkip: (BatchProblem) -> Unit = {},
    onDismiss: () -> Unit = {},
    onPickFolder: (BatchProblem) -> Unit = {},
    /** The wait before a refused batch carries on by itself, drawn as a countdown he can stop. */
    autoRetry: StudioBatchRunner.AutoRetry? = null,
    onCancelWait: () -> Unit = {},
) {
    Column(Modifier.fillMaxWidth().heightIn(max = sheetCap()).padding(horizontal = 16.dp)) {
        Text(
            stringResource(UiR.string.studio_problems_title), fontFamily = headingFont(), fontWeight = FontWeight.W800,
            fontSize = 20.sp, color = Tokens.Ink,
            modifier = Modifier.padding(start = 4.dp, top = 4.dp).semantics { heading() },
        )
        Text(
            stringResource(UiR.string.studio_problems_note), fontSize = 12.sp, color = Tokens.MutedText,
            modifier = Modifier.padding(start = 4.dp, top = 2.dp),
        )
        // The provider refused the batch and it is waiting to carry on by itself: the countdown says so, and stopping it
        // leaves the row below - nothing happens behind his back without this line on the screen saying when.
        autoRetry?.let { wait ->
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    numberedString(UiR.string.studio_retry_wait, wait.secondsLeft),
                    fontSize = 13.sp, color = Tokens.Ink, modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onCancelWait) { Text(stringResource(UiR.string.action_cancel), fontSize = 13.sp) }
            }
        }
        Spacer(Modifier.height(10.dp))
        SheetScroller(
            Modifier.weight(1f, fill = false).fillMaxWidth(),
            arrangement = Arrangement.spacedBy(12.dp),
        ) {
            problems.forEach { problem ->
                Column(Modifier.fillMaxWidth()) {
                    // One entry can cover several chapters (a batch that stopped), so the header names the first and
                    // counts the rest: "Ch 016 and 3 more" reads at a glance where the sentence has to be read.
                    val more = (problem.chapterIds.size - 1).coerceAtLeast(0)
                    Text(
                        listOf(problem.series, problem.chapter).filter { it.isNotEmpty() }.joinToString(" · "),
                        fontSize = 15.sp, color = Tokens.Ink,
                        fontWeight = FontWeight.W600, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                    // The count of the chapters behind this one goes on its own line. Appended to a Latin series name it
                    // read "Solo Leveling · Ch 016 و3 غيرها": one run of text switching direction mid-sentence, which an
                    // Arabic reader parses backwards.
                    if (more > 0) Text(
                        numberedString(UiR.string.studio_problems_and_more, more),
                        fontSize = 12.sp, color = Tokens.InkSoft, modifier = Modifier.padding(start = 4.dp, top = 1.dp),
                    )
                    Text(
                        problemLine(problem), fontSize = 13.sp, color = Tokens.InkSoft,
                        modifier = Modifier.padding(start = 4.dp, top = 2.dp),
                    )
                    // The reason the record already holds, in its own words: which folder refused the write, or which
                    // page could not be drawn. Without it every save failure reads as the same sentence, so "no space"
                    // and "the folder is gone" are told apart by nothing. A run stopped for the whole batch is left
                    // out: its sentence already names the cause, and its detail is only the failure's class name. The
                    // same goes for a folder that would not be deleted: its sentence already names it.
                    if (problem.detail.isNotEmpty() && problem.kind != ProblemKind.RUN_STOPPED &&
                        problem.kind != ProblemKind.DELETE_FAILED && problem.kind != ProblemKind.CHAPTER_FAILED
                    ) {
                        Text(
                            problem.detail, fontSize = 11.sp, color = Tokens.MutedText,
                            modifier = Modifier.padding(start = 4.dp, top = 1.dp),
                        )
                    }
                    // FlowRow, not Row: three actions whose words are long in one language and short in another
                    // squeezed the last one onto a broken line ("Ski / p it") in English. Wrapped as units, each
                    // action keeps its own words whole in every language.
                    FlowRow(
                        Modifier.fillMaxWidth().padding(start = 4.dp, top = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        // One action that can actually fix this problem, in the words for what it does. A row whose
                        // fix is outside the app carries no action at all: a link that cannot work is worse than none.
                        when (fixFor(problem)) {
                            ProblemFix.RETRY ->
                                TextAction(stringResource(UiR.string.studio_problems_retry), onClick = { onRetry(problem) })
                            ProblemFix.PICK_FOLDER ->
                                TextAction(stringResource(UiR.string.studio_problem_pick_folder), onClick = { onPickFolder(problem) })
                            ProblemFix.CARRY_ON ->
                                TextAction(stringResource(UiR.string.studio_progress_resume), onClick = { onRetry(problem) })
                            ProblemFix.NOTHING -> Unit
                        }
                        // Nothing to look at in the Studio for chapters that were never started, nor for a batch that
                        // stopped on the save folder: the chapter to look at is not the point there, the folder is. And
                        // a chapter that was never copied in has no screen to open at all: its id is not one.
                        if (problem.kind != ProblemKind.RUN_STOPPED && problem.kind != ProblemKind.SAVE_STOPPED &&
                            problem.kind != ProblemKind.CHAPTER_COPY_FAILED && problem.chapterId != 0L
                        ) {
                            TextAction(stringResource(UiR.string.studio_problems_open), onClick = { onOpenChapter(problem.chapterId) })
                        }
                        TextAction(stringResource(UiR.string.studio_problems_skip), onClick = { onSkip(problem) })
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        // "Done" closes the sheet, so it wears the pill the app gives every final action instead of the text action the
        // rows use. Drawn as one more row link it read as belonging to the last chapter above it: same size, same
        // colour, same weight, and the row links are what it sat beside.
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            PrimaryPill(stringResource(UiR.string.studio_problems_done).uppercase(), onClick = onDismiss, letterSpaced = true)
        }
        Spacer(Modifier.height(12.dp))
    }
}

/**
 * The pre-flight's questions, before anything is written.
 *
 * A batch reads both sides first, the chapters it would take and the folder it would write into, and every thing it
 * cannot decide on its own comes here as one list rather than as a surprise halfway through a run. The list is shown
 * whole: what was found, in the order it was found, and the two answers there are, start anyway or not at all.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GateSheet(
    questions: List<BatchPreflight.Question>,
    canStart: Boolean = true,
    onChoice: (MihonViewModel.GateChoice) -> Unit,
    answers: Map<Int, BatchPreflight.Option?> = emptyMap(),
    onAnswer: (Int, BatchPreflight.Option) -> Unit = { _, _ -> },
    covers: List<CoverCandidate> = emptyList(),
    online: List<OnlineCover> = emptyList(),
    onlineThumbs: Map<String, Bitmap> = emptyMap(),
    onlineLoading: Boolean = false,
    onlineAsked: Boolean = false,
    onlineReached: Boolean = true,
    onlineStopped: Boolean = false,
    onlineQuery: String = "",
    chosenCover: CoverPick? = null,
    onChooseCover: (CoverPick?, Float, Float) -> Unit = { _, _, _ -> },
    onCancelSearch: () -> Unit = {},
    onSearchAgain: () -> Unit = {},
    initialScroll: Int = 0,
    chosenFolder: String? = null,
    onChooseFolder: (String?) -> Unit = {},
    folder: BatchPreflight.FolderChoice? = null,
    coverPreview: suspend (CoverCandidate, Int) -> Bitmap? = { _, _ -> null },
    pictures: List<WebPicture> = emptyList(),
    pictureThumbs: Map<String, Bitmap> = emptyMap(),
) {
    StudioSheet(onDismiss = { onChoice(MihonViewModel.GateChoice.CANCEL) }, closeOnlyByButton = true) {
        GateSheetBody(
            questions = questions,
            canStart = canStart,
            onChoice = onChoice,
            answers = answers,
            onAnswer = onAnswer,
            covers = emptyList(),
            online = online,
            onlineThumbs = onlineThumbs,
            onlineLoading = onlineLoading,
            onlineAsked = onlineAsked,
            onlineReached = onlineReached,
            onlineStopped = onlineStopped,
            onlineQuery = onlineQuery,
            chosenCover = chosenCover,
            onChooseCover = onChooseCover,
            onCancelSearch = onCancelSearch,
            onSearchAgain = onSearchAgain,
            chosenFolder = chosenFolder,
            onChooseFolder = onChooseFolder,
            folder = folder,
            coverPreview = coverPreview,
            pictures = pictures,
            pictureThumbs = pictureThumbs,
        )
    }
}

/** The sheet's content on its own, so it can be rendered without a sheet around it (the batch sheet's body does the same). */
@Composable
internal fun GateSheetBody(
    questions: List<BatchPreflight.Question>,
    canStart: Boolean = true,
    onChoice: (MihonViewModel.GateChoice) -> Unit = {},
    answers: Map<Int, BatchPreflight.Option?> = emptyMap(),
    onAnswer: (Int, BatchPreflight.Option) -> Unit = { _, _ -> },
    covers: List<CoverCandidate> = emptyList(),
    online: List<OnlineCover> = emptyList(),
    onlineThumbs: Map<String, Bitmap> = emptyMap(),
    onlineLoading: Boolean = false,
    onlineAsked: Boolean = false,
    onlineReached: Boolean = true,
    onlineStopped: Boolean = false,
    onlineQuery: String = "",
    chosenCover: CoverPick? = null,
    onChooseCover: (CoverPick?, Float, Float) -> Unit = { _, _, _ -> },
    onCancelSearch: () -> Unit = {},
    onSearchAgain: () -> Unit = {},
    chosenFolder: String? = null,
    onChooseFolder: (String?) -> Unit = {},
    folder: BatchPreflight.FolderChoice? = null,
    initialScroll: Int = 0,
    coverPreview: suspend (CoverCandidate, Int) -> Bitmap? = { _, _ -> null },
    pictures: List<WebPicture> = emptyList(),
    pictureThumbs: Map<String, Bitmap> = emptyMap(),
) {
    // The answer that cannot be taken back is asked for twice: the chip picks it, and this holds it until he says yes.
    // Nothing else on the sheet asks again, because nothing else on it removes a file of his.
    var asking by remember { mutableStateOf<Pair<Int, BatchPreflight.Option.DeleteForever>?>(null) }
    // As tall as the questions need and no taller, up to the sheet's cap: the questions scroll inside the sheet and the
    // answers stay at its foot, so the primary button lands in the same place whether there is one question or twenty.
    // The cover is a screen of its own when it is the only thing to decide, with the words Marwan approved for it: a
    // count of "1 thing to decide" over a picture grid reads like a warning about the grid, which is not what it is.
    val coverOnly = folder == null && questions.size == 1 && questions[0] is BatchPreflight.Question.CoverChoice
    // One cover screen, two callers: the batch gate shows the same screen the series screen shows, and only the footer
    // below the pictures differs, because only the answer differs. So the gate hands the screen its pictures and stops
    // drawing a grid of its own.
    if (coverOnly) {
        GateCoverScreen(
            covers = emptyList(),
            online = online,
            thumbs = onlineThumbs,
            loading = onlineLoading,
            asked = onlineAsked,
            reached = onlineReached,
            stopped = onlineStopped,
            chosen = chosenCover,
            onChoose = onChooseCover,
            onCancelSearch = onCancelSearch,
            onSearchAgain = onSearchAgain,
            onChoice = onChoice,
            coverPreview = coverPreview,
            pictures = pictures,
            pictureThumbs = pictureThumbs,
            folderExists = folder != null,
        )
        return
    }
    // The grid records where its rows end so the scroll can stop in a gap rather than through a picture. A new record per
    // content, because clearing it in an effect would wipe the edges the layout had just written.
    val gridRows = remember(questions, covers, online) { SheetRows() }
    Column(Modifier.fillMaxWidth().heightIn(max = sheetCap()).padding(horizontal = 16.dp)) {
            Text(
                stringResource(UiR.string.studio_gate_title),
                fontFamily = headingFont(), fontWeight = FontWeight.W800,
                fontSize = 20.sp, color = Tokens.Ink,
                modifier = Modifier.padding(start = 4.dp, top = 4.dp).semantics { heading() },
            )
            Text(
                stringResource(UiR.string.studio_gate_note),
                fontSize = 12.sp, color = Tokens.MutedText,
                modifier = Modifier.padding(start = 4.dp, top = 2.dp),
            )
            // How many there are, in the sheet's own words: with the list scrolling at the cap, the count is what tells
            // him the list he can see is not the whole of it. The cover screen has one question by construction.
            Text(
                numberedPlural(UiR.plurals.studio_gate_questions, questions.size, questions.size),
                fontSize = 12.sp, color = Tokens.InkSoft, modifier = Modifier.padding(start = 4.dp, top = 6.dp),
            )
            Spacer(Modifier.height(10.dp))
            SheetScroller(
                Modifier.weight(1f, fill = false).fillMaxWidth(),
                arrangement = Arrangement.spacedBy(8.dp),
                rows = gridRows,
                initialScroll = initialScroll,
            ) {
                // Where the batch writes is the first thing on the sheet when the series already has a folder, because
                // every other answer is about chapters that land in it.
                if (folder != null) {
                    // The line says only what is true of this sheet: with a " trans" folder already in the way there is
                    // no second folder to keep, so the promise about "both folders" would be a lie on the screen.
                    Text(
                        stringResource(
                            if (folder.canChooseTrans) UiR.string.studio_gate_folder_line else UiR.string.studio_gate_folder_line_alone,
                            folder.folder,
                        ),
                        fontSize = 14.sp, color = Tokens.Ink, modifier = Modifier.padding(start = 4.dp),
                    )
                    if (folder.canChooseTrans) {
                        FolderChoice(folder.folder, folder.trans, chosenFolder, onChooseFolder)
                    } else {
                        Text(
                            numberedString(UiR.string.studio_gate_trans_line, folder.trans, folder.transChapters ?: 0),
                            fontSize = 12.sp, color = Tokens.MutedText, modifier = Modifier.padding(start = 4.dp, top = 2.dp),
                        )
                    }
                }
                questions.forEachIndexed { index, question ->
                    Text(gateLine(question), fontSize = 14.sp, color = Tokens.Ink, modifier = Modifier.padding(start = 4.dp))
                    // The answers this row can keep its word about, drawn as chips with the chosen one ringed: the run
                    // follows the rows now, so a row with two answers has to say which of them it will take. A row
                    // whose answers are not built yet draws none rather than one that would fail.
                    val offered = BatchPreflight.options(question).filter { BatchPreflight.wired(it) }
                    if (offered.size > 1) {
                        val picked = answers[index]
                        FlowRow(
                            Modifier.fillMaxWidth().padding(start = 4.dp, top = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            offered.forEach { option ->
                                AnswerChip(
                                    text = answerLabel(option),
                                    picked = picked == option,
                                    onClick = {
                                        // Removing a chapter of his is the one answer here that cannot be undone, so it
                                        // is asked for again by the folder's own name before the row takes it.
                                        if (option is BatchPreflight.Option.DeleteForever) {
                                            asking = index to option
                                        } else {
                                            onAnswer(index, option)
                                        }
                                    },
                                )
                            }
                        }
                    }
                    if (question is BatchPreflight.Question.CoverChoice) {
                        CoverGrid(
                            covers = covers,
                            online = online,
                            thumbs = onlineThumbs,
                            loading = onlineLoading,
                            asked = onlineAsked,
                            reached = onlineReached,
                            stopped = onlineStopped,
                            query = onlineQuery,
                            chosen = chosenCover,
                            // The gate's own step is the cover screen now; this grid stays for the mixed sheet, where the
                            // cover is one question among others, and a tile there has no crop to carry yet.
                            onChoose = { pick -> onChooseCover(pick, 0f, 0f) },
                            onCancelSearch = onCancelSearch,
                            onSearchAgain = onSearchAgain,
                            rowEdges = gridRows,
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            // The choices, each saying what happens to the chapters it is about and to the rest. What can be offered
            // is the questions' call, not this sheet's: a folder only the user can choose blocks everything, and
            // leaving chapters out is only offered when there are chapters to leave out.
            val result = BatchPreflight.Result(questions)
            asking?.let { (index, option) ->
                ConfirmDialog(
                    title = stringResource(UiR.string.studio_gate_delete_title),
                    message = stringResource(UiR.string.studio_gate_delete_ask, option.target),
                    confirm = stringResource(UiR.string.studio_gate_delete_confirm),
                    onDismiss = { asking = null },
                    onConfirm = { onAnswer(index, option) },
                )
            }
            // The way out comes first and the primary answer sits at the foot of the sheet, where the thumb already
            // is, which is the shape the batch sheet has: its actions are the last thing above the note. The two
            // sheets are one gesture apart in the same flow, so they answer in the same place.
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                TextAction(stringResource(UiR.string.studio_gate_cancel), onClick = { onChoice(MihonViewModel.GateChoice.CANCEL) })
            }
            Text(
                stringResource(UiR.string.studio_gate_cancel_note), fontSize = 12.sp, color = Tokens.MutedText,
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(12.dp))
            // One answer for the whole sheet, because every row above already answers for itself: Start runs what the
            // rows say. The words about the cover and the folder stay, since those two are chosen by their own controls
            // rather than by a row.
            val asks = questions.any { it is BatchPreflight.Question.CoverChoice || it is BatchPreflight.Question.CoverNotOurs }
            val keepsOurs = questions.any { it is BatchPreflight.Question.CoverNotOurs }
            val start = when {
                // Where the batch writes is the answer that changes what runs, so the button says it before it says
                // anything about the cover.
                folder != null && chosenFolder != null -> numberedString(UiR.string.studio_gate_start_in, folder.trans)
                folder != null -> numberedString(UiR.string.studio_gate_start_in, folder.folder)
                chosenCover != null -> stringResource(UiR.string.studio_gate_start_cover)
                keepsOurs -> stringResource(UiR.string.studio_gate_start_keep_cover)
                // The grid always offers "No cover" now, so an untouched grid is that answer already given.
                asks -> stringResource(UiR.string.studio_gate_start_no_cover)
                else -> stringResource(UiR.string.studio_gate_start_batch)
            }
            PrimaryPill(
                text = start,
                onClick = { onChoice(MihonViewModel.GateChoice.START) },
                enabled = canStart && !result.blocking,
                modifier = Modifier.fillMaxWidth(),
            )
            // The note says what the sheet will do with the rows he left alone, because the chapters named above are
            // not a warning any more: each one carries the answer the run will take.
            Text(
                stringResource(UiR.string.studio_gate_start_answers_note), fontSize = 12.sp, color = Tokens.MutedText,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
    }
}

/**
 * Where this batch writes when the save folder already holds a folder for the series: into that one, or into a new
 * folder beside it named with " trans". Both answers are drawn as folders he picks between, because the folder is the
 * thing being decided, and the one that is already there is not touched by either.
 */
@Composable
private fun FolderChoice(folder: String, trans: String, chosen: String?, onChoose: (String?) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = 4.dp, top = 2.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FolderOption(folder, picked = chosen == null, onClick = { onChoose(null) })
        FolderOption(trans, picked = chosen == trans, onClick = { onChoose(trans) })
    }
}

/** The words for one answer, in the row's own terms. Only the answers the sheet draws reach this. */
@Composable
private fun answerLabel(option: BatchPreflight.Option): String = when (option) {
    is BatchPreflight.Option.Skip -> stringResource(UiR.string.studio_gate_answer_skip)
    is BatchPreflight.Option.RunAnyway -> stringResource(UiR.string.studio_gate_answer_run_anyway)
    is BatchPreflight.Option.RunBoth -> stringResource(UiR.string.studio_gate_answer_run_both)
    is BatchPreflight.Option.RunFirst -> stringResource(UiR.string.studio_gate_answer_run_first, option.name)
    is BatchPreflight.Option.KeepName -> stringResource(UiR.string.studio_gate_answer_keep_name)
    is BatchPreflight.Option.CopyBeside -> stringResource(UiR.string.studio_gate_answer_copy_beside)
    is BatchPreflight.Option.DeleteForever -> stringResource(UiR.string.studio_gate_answer_delete)
    // Every other answer is kept off the sheet by BatchPreflight.wired until its work exists, so there are no words
    // for it here: a label with nothing behind it would be the failing answer this sheet must not show.
    else -> ""
}

/**
 * One answer to one row, ringed when it is the one the run will take.
 *
 * The ring is what makes Start predictable: with every row carrying its own answer, a row with two chips and no mark
 * would leave him guessing which one runs.
 */
@Composable
private fun AnswerChip(text: String, picked: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(20.dp))
            .border(if (picked) 2.dp else 1.dp, if (picked) Tokens.Ink else Tokens.Border, RoundedCornerShape(20.dp))
            .selectable(selected = picked, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text, fontSize = 12.sp,
            color = if (picked) Tokens.Ink else Tokens.InkSoft,
            fontWeight = if (picked) FontWeight.W700 else FontWeight.W500,
        )
    }
}

/** One of the two folders, ringed when it is the one the batch will write into. */
@Composable
private fun FolderOption(name: String, picked: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
            .border(if (picked) 2.dp else 1.dp, if (picked) Tokens.Ink else Tokens.Border, RoundedCornerShape(12.dp))
            .selectable(selected = picked, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            numberedString(UiR.string.studio_gate_folder_option, name),
            fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 14.sp, color = Tokens.Ink,
            modifier = Modifier.weight(1f),
        )
        if (picked) {
            Text(stringResource(UiR.string.studio_gate_folder_picked), fontSize = 12.sp, color = Tokens.InkSoft)
        }
    }
}

// This block documents CoverGrid, further down: the gate's own cover step was added between the doc and the function it
// belongs to, so it reads as a doc for the wrong function.
/**
 * The cover grid: three pictures from the catalogues, three from the folder's own pages, and one answer that is not a
 * picture at all.
 *
 * The order is the point. A catalogue's cover is the series' actual cover rather than whichever page came first, so it
 * takes the front of the grid; the folder's pages follow, because they are what is certainly there when the catalogues
 * know nothing. "No cover" is a full-width answer of its own rather than a seventh tile, since it is not a picture and
 * must not be read as one: it says the folder keeps whatever it has.
 */
@Composable
/**
 * The gate's cover step, drawn by the cover screen the series screen uses.
 *
 * The pictures come from the folder this batch is about to read and from the catalogue it searched, and the footer is the
 * one thing the gate adds: start the batch with what he chose, or leave the folder's cover alone and start anyway. He can
 * also leave the whole thing, which is why the way out sits beside the primary rather than replacing it.
 */
private fun GateCoverScreen(
    covers: List<CoverCandidate>,
    online: List<OnlineCover>,
    thumbs: Map<String, Bitmap>,
    loading: Boolean,
    asked: Boolean,
    reached: Boolean,
    stopped: Boolean,
    chosen: CoverPick?,
    onChoose: (CoverPick?, Float, Float) -> Unit,
    onCancelSearch: () -> Unit,
    onSearchAgain: () -> Unit,
    onChoice: (MihonViewModel.GateChoice) -> Unit,
    coverPreview: suspend (CoverCandidate, Int) -> Bitmap?,
    pictures: List<WebPicture> = emptyList(),
    pictureThumbs: Map<String, Bitmap> = emptyMap(),
    /** Whether the folder this batch writes into already exists, and so may already hold something. */
    folderExists: Boolean = false,
) {
    val webOptions = online.map { cover ->
        CoverOption(
            // The catalogue and the entry, not the entry alone: two catalogues number their own entries.
            key = WEB_KEY + cover.key,
            caption = cover.display,
            badge = if (cover.anime) stringResource(UiR.string.studio_cover_anime) else null,
            // A catalogue cover is already framed, so its window starts centred; the tiles are decoded once, by the
            // search that found them, so the option hands back what is already there instead of fetching it again.
            preview = { _ -> thumbs[cover.key] },
        )
    }
    val pageOptions = covers.map { candidate ->
        CoverOption(
            key = PAGE_KEY + candidate.uri,
            caption = coverTitle(candidate),
            // A page's own top edge is where its title sits, so a page starts there.
            biasY = -1f,
            preview = { px -> coverPreview(candidate, px) },
        )
    }
    val pictureOptions = pictures.map { picture ->
        CoverOption(
            key = PICTURE_KEY + picture.imageUrl,
            caption = stringResource(UiR.string.studio_cover_picture_caption),
            preview = { _ -> pictureThumbs[picture.imageUrl] },
        )
    }
    val picked = when (chosen) {
        is CoverPick.FromFolder -> PAGE_KEY + chosen.uri
        is CoverPick.FromCatalogue -> WEB_KEY + chosen.cover.key
        is CoverPick.FromPicture -> PICTURE_KEY + chosen.url
        null -> null
    }
    var bias by remember(picked) {
        mutableStateOf(0f to (pageOptions.firstOrNull { it.key == picked }?.biasY ?: 0f))
    }
    CoverScreen(
        web = webOptions,
        // A search that has not been asked for yet is a search about to start, and the screen says so in its own words
        // rather than claiming the catalogue had nothing.
        webState = when {
            stopped -> WebState.Stopped
            loading || !asked -> WebState.Loading
            !reached -> WebState.Failed
            online.isEmpty() -> WebState.Empty
            else -> WebState.Ready
        },
        pages = pageOptions,
        pictures = pictureOptions,
        current = picked,
        onPick = { key, bx, by ->
            bias = bx to by
            // The crop goes out with the pick, in the same breath: the caller stores both, so a picture and the window
            // it was framed in can never be remembered separately and disagree later.
            onChoose(
                when {
                    key == null -> null
                    key.startsWith(WEB_KEY) -> online.firstOrNull { WEB_KEY + it.key == key }
                        ?.let(CoverPick::FromCatalogue)
                    key.startsWith(PICTURE_KEY) -> CoverPick.FromPicture(key.removePrefix(PICTURE_KEY))
                    else -> covers.firstOrNull { PAGE_KEY + it.uri == key }?.let { CoverPick.FromFolder(it.uri) }
                },
                bx,
                by,
            )
        },
        onStopSearch = onCancelSearch,
        onRetrySearch = onSearchAgain,
        onDismiss = { onChoice(MihonViewModel.GateChoice.CANCEL) },
        // Fewer than the six he asked for, said on the screen that shows them: nothing is padded with another series, and
        // three results must not look like all the catalogues have.
        webNote = if (asked && online.size in 1..5) {
            numberedString(UiR.string.studio_cover_only_found, online.size)
        } else {
            null
        },
    ) { ready ->
        // The crop lives in the screen, so the button waits for it: a start pressed before the picture is decoded would
        // save the crop the screen has not drawn yet.
        Column(Modifier.fillMaxWidth()) {
            PrimaryPill(
                text = stringResource(
                    if (chosen != null) UiR.string.studio_gate_start_cover else UiR.string.studio_gate_start_no_cover,
                ),
                onClick = { onChoice(MihonViewModel.GateChoice.START) },
                enabled = chosen == null || ready,
                modifier = Modifier.fillMaxWidth(),
            )
            Box(Modifier.fillMaxWidth().padding(top = 6.dp), contentAlignment = Alignment.Center) {
                TextAction(
                    stringResource(UiR.string.studio_cover_cancel),
                    onClick = { onChoice(MihonViewModel.GateChoice.CANCEL) },
                )
            }
            // Said only when there is a folder that could hold something. On a new folder the line was a statement
            // about nothing, which reads as the app warning him about a folder that does not exist yet.
            if (folderExists) {
                Text(
                    stringResource(UiR.string.studio_cover_keep_note), fontSize = 12.sp, color = Tokens.MutedText,
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun CoverGrid(
    covers: List<CoverCandidate>,
    online: List<OnlineCover>,
    thumbs: Map<String, Bitmap>,
    loading: Boolean,
    asked: Boolean,
    reached: Boolean,
    stopped: Boolean = false,
    query: String,
    chosen: CoverPick?,
    onChoose: (CoverPick?) -> Unit,
    onCancelSearch: () -> Unit = {},
    onSearchAgain: () -> Unit = {},
    rowEdges: SheetRows? = null,
) {
    val gapPx = with(LocalDensity.current) { 8.dp.toPx() }
    // The chosen cover's own key, so a catalogue that reuses another's entry number cannot show as the picked one.
    val pickedOnline = (chosen as? CoverPick.FromCatalogue)?.cover?.key
    val pickedFolder = (chosen as? CoverPick.FromFolder)?.uri
    // Where this grid sits inside the scrolling content. The rows measure against the grid, so without this their edges
    // would all start at the grid's top and the scroll would stop in the wrong place.
    var gridTop by remember { mutableFloatStateOf(0f) }
    Column(
        Modifier.fillMaxWidth().padding(top = 2.dp)
            .onGloballyPositioned { gridTop = it.positionInParent().y },
    ) {
        if (loading) {
            // A search waits on a catalogue that can take as long as it likes, so the line that says it is looking
            // carries the way to stop looking.
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(UiR.string.studio_cover_searching), fontSize = 12.sp, color = Tokens.InkSoft,
                    modifier = Modifier.weight(1f),
                )
                TextAction(stringResource(UiR.string.studio_cover_search_stop), Tokens.Ink, onCancelSearch)
            }
        } else if (stopped) {
            // His own stop, said as his own: not the catalogue being down, and with the way back beside it.
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(UiR.string.studio_cover_search_stopped), fontSize = 12.sp, color = Tokens.InkSoft,
                    modifier = Modifier.weight(1f),
                )
                TextAction(stringResource(UiR.string.studio_cover_web_retry), Tokens.Ink, onSearchAgain)
            }
        } else if (asked && online.size in 1..5) {
            // Fewer than the six he asked for, said as it is: nothing is padded with a picture of another series.
            Text(
                numberedString(UiR.string.studio_cover_only_found, online.size),
                fontSize = 12.sp, color = Tokens.InkSoft,
                modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
            )
        } else if (asked && online.isEmpty()) {
            // Two different facts, two different sentences: a catalogue that answered with nothing, and a catalogue
            // nobody could reach. Saying "nothing found" for the second would blame the series for a dead network.
            Text(
                if (reached) numberedString(UiR.string.studio_cover_none_found, query)
                else stringResource(UiR.string.studio_cover_unreachable),
                fontSize = 12.sp, color = Tokens.InkSoft,
                modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
            )
        }
        // Six, and all from the catalogues: he asked for six internet covers and no page row at all. The chain
        // fills six and the grid used to cut them to three, which is why he only ever saw three.
        val catalogueTiles = online.take(6)
        val rows = catalogueTiles.map { it as Any }.chunked(3)
        rows.forEach { row ->
            // Every card in a row ends on the same line: a row of pictures whose bottoms stair-step reads as a
            // loading glitch, and the third name in a row is often the one that wraps.
            Row(
                Modifier.fillMaxWidth().padding(bottom = 8.dp).height(IntrinsicSize.Max)
                    .onGloballyPositioned { box ->
                        rowEdges?.record(gridTop + box.positionInParent().y + box.size.height + gapPx)
                    },
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                row.forEach { item ->
                    when (item) {
                        is OnlineCover -> CoverTile(
                            picked = item.key == pickedOnline,
                            onClick = {
                                val same = item.key == pickedOnline
                                onChoose(if (same) null else CoverPick.FromCatalogue(item))
                            },
                            modifier = Modifier.weight(1f),
                            picture = thumbs[item.key]?.let { bitmap -> { CoverBitmap(bitmap) } },
                            title = item.display,
                            meta = listOfNotNull(item.year?.toString(), item.service.label()).joinToString(" · "),
                        )
                        is CoverCandidate -> CoverTile(
                            picked = pickedFolder != null && pickedFolder == item.uri,
                            onClick = {
                                val same = pickedFolder != null && pickedFolder == item.uri
                                onChoose(if (same) null else CoverPick.FromFolder(item.uri))
                            },
                            modifier = Modifier.weight(1f),
                            picture = { Cover(item.uri, Modifier.matchParentSize(), fit = true) },
                            title = coverTitle(item),
                            meta = stringResource(UiR.string.studio_cover_from_folder),
                        )
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        // What he picked, spelled out under the grid: the tiles carry only what tells two of them apart, and the other
        // name a catalogue lists belongs here, where it has a whole line and cannot be cut to "Na Honjaman Lev…".
        val pickedLine = when {
            pickedOnline != null -> online.firstOrNull { it.key == pickedOnline }?.let { cover ->
                val head = listOfNotNull(cover.display, cover.year?.toString(), cover.service.label()).joinToString(" · ")
                cover.alias?.let { head + " · " + numberedString(UiR.string.studio_cover_also, it) } ?: head
            }
            pickedFolder != null -> covers.firstOrNull { it.uri == pickedFolder }?.let { cover ->
                listOf(coverTitle(cover), stringResource(UiR.string.studio_cover_from_folder)).joinToString(" · ")
            }
            else -> null
        }
        if (pickedLine != null) {
            Text(
                pickedLine, fontSize = 11.sp, color = Tokens.InkSoft,
                modifier = Modifier.padding(start = 4.dp, top = 1.dp, bottom = 8.dp),
            )
        }
        // Under the grid and inside the scroll, which is where Marwan wants it: the grid holds pictures, the alias line
        // names the picked one, and this is the answer that keeps the folder's own cover. He accepts it sits below the
        // fold at rest rather than pinned beside the primary.
        NoCoverRectangle(picked = chosen == null) { onChoose(null) }
    }
}

/**
 * "No cover" as an answer of its own: a full-width rectangle, so it cannot be mistaken for a seventh picture and cannot
 * compete with the pictures for attention. Picking it is how the folder keeps whatever cover it already has.
 *
 * Marwan took it out of the scrolling grid and pinned it under the primary, where it stays reachable whatever the grid
 * is doing. The grid holds pictures only now, and this is a decision.
 */
@Composable
private fun NoCoverRectangle(picked: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(Radii.card))
            .border(if (picked) 2.dp else 1.dp, if (picked) Tokens.Yellow else Tokens.Border, RoundedCornerShape(Radii.card))
            .selectable(selected = picked, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        Text(
            stringResource(UiR.string.studio_cover_no_cover),
            fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 14.sp,
            color = if (picked) Tokens.Ink else Tokens.InkSoft,
        )
    }
}

/** One picture in the grid: the image when it is known, its catalogue name, and the line that tells two of them apart. */
@Composable
private fun CoverTile(
    picked: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    picture: (@Composable androidx.compose.foundation.layout.BoxScope.() -> Unit)?,
    title: String,
    meta: String,
) {
    Column(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(Radii.card))
            .border(if (picked) 2.dp else 1.dp, if (picked) Tokens.Yellow else Tokens.Border, RoundedCornerShape(Radii.card))
            .selectable(selected = picked, role = Role.RadioButton, onClick = onClick)
            .padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 6.dp),
    ) {
        // Portrait, 2:3, the shape a cover actually is: a wide box cut the top and bottom off every real cover, and the
        // title is the first thing a crop takes. The picture is fitted, so a different ratio is letterboxed instead.
        Box(
            Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp)).background(Tokens.Bg),
            contentAlignment = Alignment.Center,
        ) {
            picture?.invoke(this)
        }
        Text(
            title, fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 11.sp, color = Tokens.Ink,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp),
        )
        Text(
            meta, fontSize = 10.sp, color = Tokens.InkSoft, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The name of a folder picture: the page it is and the chapter it came from, because two first pages of two chapters
 * are otherwise the same tile with the same words. A series cover file has no chapter, so it keeps the series' name.
 */
@Composable
private fun coverTitle(cover: CoverCandidate): String =
    if (cover.page != null && cover.chapter != null) {
        numberedString(UiR.string.studio_cover_page_chapter, cover.page, cover.chapter)
    } else {
        cover.label
    }

/** A catalogue picture, drawn from the bytes the search already fetched: the grid never loads an image while scrolling. */
@Composable
private fun CoverBitmap(bitmap: Bitmap) {
    Image(
        bitmap = bitmap.asImageBitmap(), contentDescription = null,
        contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize(),
    )
}

/** The service's own name: these are proper nouns and stay as they are in every language. */
private fun CoverService.label(): String = when (this) {
    CoverService.ANILIST -> "AniList"
    CoverService.MANGADEX -> "MangaDex"
    CoverService.KITSU -> "Kitsu"
    CoverService.SHIKIMORI -> "Shikimori"
}

/** One question as the sentence it is; the strings carry the names, so a question never reads as a bare code. */
@Composable
private fun gateLine(question: BatchPreflight.Question): String = when (question) {
    is BatchPreflight.Question.SeriesFolderAmbiguous ->
        numberedString(UiR.string.studio_gate_series_ambiguous, question.candidates.joinToString(", "))
    is BatchPreflight.Question.CoverNotOurs ->
        numberedString(UiR.string.studio_gate_cover_not_ours, question.folder)
    is BatchPreflight.Question.ChapterExists ->
        numberedString(UiR.string.studio_gate_chapter_exists, question.number?.let(::chapterNumber) ?: "", question.folder)
    is BatchPreflight.Question.NumberUsedTwice ->
        numberedString(UiR.string.studio_gate_number_twice, chapterNumber(question.number), question.names.joinToString(", "))
    is BatchPreflight.Question.ChapterWithoutNumber ->
        numberedString(UiR.string.studio_gate_no_number, question.name)
    is BatchPreflight.Question.ChapterUnreadable ->
        numberedString(UiR.string.studio_gate_unreadable, question.name, formatWord(question.format))
    is BatchPreflight.Question.ChapterEmpty ->
        numberedString(UiR.string.studio_gate_empty, question.name)
    is BatchPreflight.Question.ChapterTooLong ->
        numberedString(UiR.string.studio_gate_too_long, question.name, question.pages)
    is BatchPreflight.Question.TooManyChapters ->
        numberedString(UiR.string.studio_gate_too_many, question.count, question.cap)
    is BatchPreflight.Question.CoverChoice ->
        stringResource(UiR.string.studio_gate_cover_choice)
}

/** One row that turns something on: the label on the left, a switch on the right, the whole row tappable. */
@Composable
private fun SheetSwitchRow(label: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(14.dp)).background(Tokens.Bg)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChecked)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 14.sp, color = Tokens.InkSoft, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** A chapter number as it is written: 7, not 7.0; 7.5 stays 7.5. */
internal fun chapterNumber(n: Float?): String = when {
    n == null -> "?"
    n % 1f == 0f -> n.toInt().toString()
    else -> n.toString()
}

/** Hours, minutes and seconds as one short line: the waiting a pause setting adds up to. */
private fun durationText(seconds: Long): String {
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val sec = seconds % 60
    return when {
        h > 0 -> "${h}h ${m}m"
        m > 0 -> "${m}m ${sec}s"
        else -> "${sec}s"
    }
}
