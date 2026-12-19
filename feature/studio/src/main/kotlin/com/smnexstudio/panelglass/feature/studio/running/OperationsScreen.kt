package com.smnexstudio.panelglass.feature.studio.running

import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.model.BatchQueue
import com.smnexstudio.panelglass.core.model.BatchStatus
import com.smnexstudio.panelglass.core.ui.Jakarta
import com.smnexstudio.panelglass.core.ui.LocalAppTheme
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.headingFont
import com.smnexstudio.panelglass.core.ui.themeBackground
// Unused today (the row counts with numberedString). Kept rather than deleted.
import com.smnexstudio.panelglass.core.ui.numberedPlural
import com.smnexstudio.panelglass.core.ui.numberedString
import com.smnexstudio.panelglass.core.ui.R as UiR
import com.smnexstudio.panelglass.feature.studio.translate.ChapterRun
import com.smnexstudio.panelglass.feature.studio.translate.PauseReason
import com.smnexstudio.panelglass.feature.studio.translate.StudioBatchRunner
import com.smnexstudio.panelglass.feature.studio.translate.StudioTranslator
import com.smnexstudio.panelglass.feature.studio.translate.pauseText
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** What one batch is doing, as the list tells it apart: working, waiting for its turn, or paused by the user. */
enum class OperationsState { RUNNING, WAITING, PAUSED }

/** One batch on the operations screen: which series, where in it, how far, and what he can do about it. */
data class OperationsRow(
    val chapterId: Long,
    val title: String,
    /** The chapter the batch is on, 1-based, and how many it holds. */
    val chapter: Int,
    val chapters: Int,
    val pagesDone: Int,
    val pagesTotal: Int,
    val state: OperationsState,
    /** When the batch was created: what a row's own cancel names, so the list can shift under it. */
    val startedAt: Long = 0,
    /**
     * Whether this batch is waiting behind another one rather than being the one the translator is on. A running batch
     * also reads as waiting between two chapters, and its cancel is the run's own: the two must not share a button.
     */
    val queued: Boolean = false,
    /** Chapters this batch has already written: what the stop question says it would keep. */
    val saved: Int = 0,
    /**
     * Whether this row is a batch the record still holds and nothing is driving: the process died under it, so no
     * queue in memory describes it. Its Resume carries on the record, and its Cancel drops it.
     */
    val stored: Boolean = false,
    /**
     * Why the phone is holding this batch, when it is: heat, a low battery, the charger, the network, the reader using the
     * on-device model. Null when it is moving, and when he is the one who paused it - a pause of his own is his to end,
     * and one the phone asked for ends when the phone is ready.
     */
    val pausedBy: PauseReason? = null,
)

/**
 * The batches that are running or paused, and nothing else.
 *
 * A batch that finishes leaves the list, because there is nothing left to watch or to stop; a batch that is paused
 * stays, because otherwise the only way back to it is through the series it belongs to, and a paused batch is exactly
 * the thing he would go looking for.
 *
 * One batch can work at a time - the translator takes one page at a time, so a second batch would only make both
 * slower - so a batch that has been started and is not working reads as waiting rather than pretending to run.
 */
@Composable
fun OperationsScreen(
    onOpenSeries: (Long) -> Unit = {},
    vm: OperationsViewModel = hiltViewModel(),
) {
    val rows by vm.rows.collectAsStateWithLifecycle()
    OperationsList(
        rows = rows,
        onPause = vm::pause,
        onResume = vm::resume,
        onStop = vm::stop,
        onAskStop = vm::askStop,
        onOpenSeries = onOpenSeries,
        onCancelWaiting = vm::cancelWaiting,
        onResumeStored = vm::resumeStored,
        onDismissStored = vm::dismissStored,
    )
    // The same question the batch sheet asks, drawn here because the sheet is not on this screen: the chip above only
    // raises it, and nothing stops until one of these answers is given.
    val cancelAsked by vm.cancelAsked.collectAsStateWithLifecycle()
    val running = rows.firstOrNull { it.state == OperationsState.RUNNING }
    if (cancelAsked && running != null) {
        com.smnexstudio.panelglass.feature.studio.source.CancelAskSheet(
            saved = running.saved,
            onStop = { vm.stop(running.startedAt) },
            onStopAndRemove = { vm.stop(running.startedAt, removeSaved = true) },
            onKeep = vm::keepRunning,
        )
    }
}

/** The list itself, without the view model: what the screen draws, so a test can draw it too. */
@Composable
internal fun OperationsList(
    rows: List<OperationsRow>,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onAskStop: () -> Unit = {},
    onStop: (Long) -> Unit,
    onOpenSeries: (Long) -> Unit = {},
    /** Stops one batch that is waiting its turn, named by the stamp it was created with. */
    onCancelWaiting: (Long) -> Unit = {},
    /** Carries on a batch the record holds and nothing is driving. */
    onResumeStored: () -> Unit = {},
    /** Drops that record, leaving the chapters it never reached where they are. */
    onDismissStored: () -> Unit = {},
) {
    Column(Modifier.fillMaxSize().themeBackground(LocalAppTheme.current)) {
        Text(
            stringResource(UiR.string.running_tab),
            fontFamily = headingFont(), fontWeight = FontWeight.W800, fontSize = 22.sp, color = Tokens.Ink,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp)
                .semantics { heading() },
        )
        if (rows.isEmpty()) {
            Text(
                stringResource(UiR.string.running_empty), fontSize = 13.sp, color = Tokens.MutedText,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            return@Column
        }
        // The list scrolls under the title and the bar stays where it is: the tab is a place he leaves open, not a
        // screen he reads once.
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Two rows can name the same chapter - the batch that is working, and one waiting its turn that sits on the
            // same chapter - so the key is the batch's own stamp rather than the chapter's id.
            items(rows, key = { "${it.startedAt}:${it.chapterId}" }) { row ->
                OperationsCard(row, onPause, onResume, onStop, onAskStop, onOpenSeries, onCancelWaiting, onResumeStored, onDismissStored)
            }
        }
    }
}

@Composable
private fun OperationsCard(
    row: OperationsRow,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: (Long) -> Unit,
    onAskStop: () -> Unit,
    onOpenSeries: (Long) -> Unit,
    onCancelWaiting: (Long) -> Unit,
    onResumeStored: () -> Unit,
    onDismissStored: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        // A queue with no chapter in it has nothing to open, and chapterId 0 is not a screen: the card stops being a
        // way in rather than navigating to an id that was never there.
        Modifier.fillMaxWidth().clip(shape).background(Tokens.Card).border(1.dp, Tokens.Border, shape)
            .clickable(enabled = row.chapterId != 0L) { onOpenSeries(row.chapterId) }.padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                row.title, fontFamily = headingFont(), fontWeight = FontWeight.W800, fontSize = 16.sp, color = Tokens.Ink,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(Modifier.width(8.dp))
            // The state is written, not only coloured: a grey bar alone does not say whether a batch is paused or
            // waiting, and those are two different things he can do something about.
            Text(
                stringResource(
                    when (row.state) {
                        OperationsState.RUNNING -> UiR.string.running_working
                        OperationsState.WAITING -> UiR.string.running_waiting
                        OperationsState.PAUSED -> UiR.string.running_paused
                    },
                ),
                fontSize = 11.sp, color = Tokens.InkSoft,
                // The state is the one word that changes while this tab is open, and a batch moving from waiting to working
                // is the thing he came to see: read when it changes, without walking back to the card.
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            numberedString(UiR.string.running_chapter_of, row.chapter, row.chapters) + " · " +
                numberedString(UiR.string.running_pages, row.pagesDone, row.pagesTotal),
            fontFamily = Jakarta, fontSize = 12.5.sp, color = Tokens.InkSoft,
            // The page count is the line that moves: the same polite announcement as the state beside it.
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        // Why it is paused, when the phone is what stopped it. The row said "Working" for a batch the gate was holding,
        // while the notification beside it said the phone was too hot: one of the two was lying about the same batch.
        row.pausedBy?.takeIf { it != PauseReason.USER }?.let { why ->
            Spacer(Modifier.height(2.dp))
            Text(pauseText(why), fontFamily = Jakarta, fontSize = 12.sp, color = Tokens.InkSoft)
        }
        Spacer(Modifier.height(8.dp))
        // The bar is six dp of colour: without a range on it, the only thing that says how far a batch has come is the
        // line above, and a reader stepping through the card cannot hear the shape of it.
        val share = if (row.pagesTotal > 0) row.pagesDone.toFloat() / row.pagesTotal else 0f
        Box(
            Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(Tokens.Border)
                .semantics { progressBarRangeInfo = ProgressBarRangeInfo(share.coerceIn(0f, 1f), 0f..1f) },
        ) {
            Box(
                Modifier.fillMaxWidth(share.coerceIn(0f, 1f)).height(6.dp)
                    .background(if (row.state == OperationsState.PAUSED) Tokens.InkFaint else Tokens.Yellow),
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            when (row.state) {
                OperationsState.RUNNING -> {
                    RowChip(stringResource(UiR.string.studio_progress_pause), filled = true, onClick = onPause)
                    // It asks first, the way the sheet's own cancel does: stopping a batch is the one thing here that
                    // cannot be taken back, and a chip a thumb lands on between pages is not an answer.
                    RowChip(stringResource(UiR.string.studio_progress_cancel), filled = false, onClick = onAskStop)
                }
                OperationsState.PAUSED -> {
                    // A stored row is the record of a batch the process died under: its Resume carries the record on and
                    // its Cancel drops it, and neither is the running batch's own pause or stop.
                    //
                    // A pause the phone asked for is not his to end either: the gate lets it go when the phone is ready,
                    // so the only control it leaves is the way out.
                    if (row.pausedBy == null) {
                        RowChip(
                            stringResource(UiR.string.studio_progress_resume), filled = true,
                            onClick = { if (row.stored) onResumeStored() else onResume() },
                        )
                    }
                    RowChip(
                        stringResource(UiR.string.studio_progress_cancel), filled = false,
                        onClick = { if (row.stored) onDismissStored() else onStop(row.startedAt) },
                    )
                }
                // Nothing to pause or carry on, but the quiet way out stays: a batch he queued by mistake must not sit
                // there until its turn only to be droppable once it has started.
                // Two different things read as waiting: a batch queued behind another one, whose cancel drops that batch
                // and leaves the running one alone, and the running batch between two chapters, whose cancel stops it.
                OperationsState.WAITING -> RowChip(
                    stringResource(UiR.string.studio_progress_cancel), filled = false,
                    onClick = { if (row.queued) onCancelWaiting(row.startedAt) else onStop(row.startedAt) },
                )
            }
        }
    }
}

/** A control on a row: the one that moves the batch on is filled, the one that ends it is an outline. */
@Composable
private fun RowChip(text: String, filled: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    // Pause and Cancel are the two things a batch is steered with, and they were 33 dp tall: a thumb aimed at one of
    // them could land on the card behind it, which opens the series instead.
    Box(
        Modifier.heightIn(min = 48.dp).clip(shape)
            .then(if (filled) Modifier.background(Tokens.Yellow) else Modifier.border(1.dp, Tokens.Border, shape))
            .clickable(onClick = onClick).padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 12.5.sp,
            color = Tokens.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@HiltViewModel
class OperationsViewModel @Inject constructor(
    private val runner: StudioBatchRunner,
    private val repo: StudioRepository,
    private val settings: SettingsRepository,
    private val translator: StudioTranslator,
) : ViewModel() {

    /**
     * The batches the list shows: the one that is going, and every one waiting its turn behind it.
     *
     * The waiting ones used to be left out - the list read the runner's live queue and nothing else - so a batch he
     * started while another was running was accepted and then invisible: no row, no way to stop it, and it began by
     * itself when the first one ended.
     *
     * A batch that is done leaves here rather than being drawn as waiting: it keeps its queue until the summary is
     * closed, and a row offering to stop a batch that has already stopped is the one thing this screen must not show.
     */
    val rows: StateFlow<List<OperationsRow>> =
        combine(runner.queue, runner.waiting, settings.studioBatchFlow, translator.runs) { queue, waiting, saved, runs ->
        buildList<OperationsRow> {
            queue?.takeIf { it.active }?.let { add(rowOf(it, working = true, runs = runs)) }
            waiting.forEach { add(rowOf(it, working = false, runs = runs)) }
            // A batch the process died under is in the record and nowhere else: no queue in memory, no driver, and this
            // tab used to draw an empty list for it while the batch sat there half done. The record is read-only here;
            // the row says what can be done with it.
            if (isEmpty() && saved?.active == true) {
                add(rowOf(saved, working = false, runs = runs).copy(state = OperationsState.PAUSED, stored = true))
            }
        }
    // rowOf reads the chapter, its series' title and the batch's own row for every entry: Room queries on the thread
    // that draws the list, rebuilt whenever the runner reports progress.
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private suspend fun rowOf(queue: BatchQueue, working: Boolean, runs: Map<Long, ChapterRun>): OperationsRow {
        val item = queue.items.getOrNull(queue.current)
        val chapter = item?.chapterId?.let { repo.getChapter(it) }
        val title = chapter?.let { repo.getManga(it.mangaId)?.title }.orEmpty()
        // Why the run it is on is waiting, when the phone is what is holding it. The translator is the one that knows:
        // the batch's own record only carries the pause he gave it.
        val pausedBy = if (working) item?.chapterId?.let { id -> runs[id]?.paused } else null
        val state = when {
            // A batch that is not the one being driven is waiting its turn, whatever its own record says.
            !working -> OperationsState.WAITING
            queue.paused -> OperationsState.PAUSED
            // A batch the gate is holding is not working, whatever its items still say.
            pausedBy != null -> OperationsState.PAUSED
            queue.items.any { it.status == BatchStatus.RUNNING } -> OperationsState.RUNNING
            else -> OperationsState.WAITING
        }
        return OperationsRow(
            chapterId = item?.chapterId ?: 0L,
            title = title,
            chapter = queue.position,
            chapters = queue.size,
            pagesDone = queue.pagesDone,
            pagesTotal = queue.pagesTotal,
            state = state,
            startedAt = queue.startedAt,
            queued = !working,
            saved = queue.items.count { it.wrote != null },
            pausedBy = pausedBy,
        )
    }

    fun pause() = runner.pause()

    fun resume() = runner.resume()

    /** Raises the stop question for the running batch. Nothing stops until it is answered. */
    fun askStop() = runner.askCancel()

    /** Whether that question is up: it lives on the runner, so the notification's own Cancel asks it too. */
    val cancelAsked: StateFlow<Boolean> = runner.cancelAsked

    /** The question answered with "keep it running". */
    fun keepRunning() = runner.keepRunning()

    /** The cancel on a row: the batch that row was drawn for, by the stamp it was drawn with. */
    fun stop(startedAt: Long, removeSaved: Boolean = false) = runner.cancel(startedAt, removeSaved)

    /** The cancel on a waiting row: that batch goes, the one that is running is untouched. */
    fun cancelWaiting(startedAt: Long) = runner.cancelWaiting(startedAt)

    /** Carries on the batch the record holds and nothing is driving: the offer the prompt on open makes, answered here. */
    fun resumeStored() {
        viewModelScope.launch {
            runner.pendingResume()
            runner.resumePending()
        }
    }

    /** Drops that record: the chapters it never reached stay in the library, and the tab stops offering it. */
    fun dismissStored() {
        viewModelScope.launch {
            runner.dismissPending()
            runner.dismiss()
        }
    }
}
