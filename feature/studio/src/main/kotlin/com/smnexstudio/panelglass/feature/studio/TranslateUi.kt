package com.smnexstudio.panelglass.feature.studio

import com.smnexstudio.panelglass.core.ui.message
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
// Unused today: the sheet and the lazy column this card no longer draws. Kept rather than deleted.
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smnexstudio.panelglass.core.engine.mt.GoogleTranslateEngine
import com.smnexstudio.panelglass.core.engine.mt.LanguagePackStore
import com.smnexstudio.panelglass.core.model.BatchQueue
import com.smnexstudio.panelglass.core.model.Bubble
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.core.model.StudioStage
import com.smnexstudio.panelglass.core.ui.CardDivider
import com.smnexstudio.panelglass.core.ui.Jakarta
import com.smnexstudio.panelglass.core.ui.PrimaryPill
import com.smnexstudio.panelglass.core.ui.R as UiR
import com.smnexstudio.panelglass.core.ui.TextAction
import com.smnexstudio.panelglass.core.ui.TokenCard
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.numberedString
import com.smnexstudio.panelglass.core.ui.uiName
import com.smnexstudio.panelglass.feature.studio.translate.ChapterRun
import com.smnexstudio.panelglass.feature.studio.translate.RunNotifications
import com.smnexstudio.panelglass.feature.studio.translate.RunPhase
import com.smnexstudio.panelglass.feature.studio.translate.StudioTranslator
import java.io.File

/** A Google Translate pack's language, named in the UI's language. */
private fun packName(tag: String): String =
    Lang.entries.firstOrNull { GoogleTranslateEngine.tag(it) == tag }?.uiName() ?: LanguagePackStore.displayName(tag)

/**
 * What went wrong, in the app's words (the same messages Settings and the reader use). [EngineFailure.message] owns the
 * wording, including the English reasons the engine layer gives, so this screen cannot drift from the others.
 */
@Composable
internal fun failureText(f: EngineFailure): String =
    f.message(LocalContext.current, packNames = { tags -> tags.joinToString(", ") { packName(it) } })

/**
 * The chapter's translation: which engine and languages, how far it got, and the one action that fits (Translate,
 * Continue, Cancel, or what a failure needs: add the key, download the language pack).
 */
@Composable
internal fun TranslationCard(
    /**
     * The engine the chapter translates with, or null until the settings have been read: a default named here is a name
     * he did not choose, and the card drew GOOGLE for a frame on every chapter before the engine he had picked.
     */
    engine: EngineId?,
    src: Lang,
    tgt: Lang,
    pages: List<StudioPage>,
    run: ChapterRun?,
    /** The batch that is going, if one is: the card's own run ends at the chapter boundary and the batch carries on. */
    batch: BatchQueue? = null,
    onTranslate: () -> Unit,
    onContinue: (Set<Long>) -> Unit,
    /**
     * Whether a stopped batch is behind this chapter: Continue then carries the batch on from where it stopped, and
     * says so, instead of running the pages of the one chapter he opened. Null while that is still being read, and the
     * card then draws no action at all: a button that says Review and swaps to the batch a frame later is worse than a
     * card that waits.
     */
    continueTheBatch: Boolean? = false,
    onContinueBatch: () -> Unit = {},
    onTranslateAgain: () -> Unit,
    onCancel: () -> Unit,
    /** The pages he has already accepted as they are, so the card does not offer to accept them twice. */
    ignoredPages: Set<Long> = emptySet(),
    /** Accepts failed pages as they are; the chapter is then run once more and written with them left alone. */
    onIgnore: (Set<Long>) -> Unit = {},
    /**
     * The chapter's units that have no line and that he has not answered: the joins the run could not carry.
     *
     * A unit is not a page, and a chapter of pages that all translated can still be missing the line across a join - so
     * the card says it, in the same words and with the same two answers a failed page gets.
     */
    unfinishedUnits: Int = 0,
    /** Asks every one of those units again, one call each, exactly as a press on its row does. */
    onRetryUnits: () -> Unit = {},
    /** Accepts them as they are: the export draws nothing across those joins and the chapter is not held by them. */
    onIgnoreUnits: () -> Unit = {},
    userPaused: Boolean = false,
    onPause: () -> Unit = {},
    onResume: () -> Unit = {},
    onChangeEngine: () -> Unit,
    onAddKey: (EngineId) -> Unit,
    onDownloadPacks: (List<String>) -> Unit,
    onReview: () -> Unit,
) {
    val remaining = pages.filterNot { StudioStage.TRANSLATED in it.stages }
    val translated = pages.size - remaining.size
    // The pages that failed and that he has not already accepted: what the ignore action is about. A page he accepted is
    // still marked failed on its row, which is the truth about it, so it has to be taken out here rather than counted.
    val failedPages = pages.filter { it.failed != null && it.id !in ignoredPages }
    val reviewed = pages.count { it.reviewed }
    // Inside the page grid, whose own padding lines it up with the page tiles.
    Column(Modifier.padding(vertical = 6.dp)) {
        TokenCard {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    // Nothing at all until the settings have been read: a name here would be the app's default, not the
                    // engine he picked. The line keeps its height either way, so the card does not jump when it lands.
                    Text(engine?.uiName().orEmpty(), fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 15.sp, color = Tokens.Ink)
                    // The same pair the series screen draws: the arrow follows the layout direction, and a hard-coded
                    // "→" put it on the wrong side of an Arabic line.
                    Text(langPair(src, tgt), fontFamily = Jakarta, fontSize = 12.5.sp, color = Tokens.InkSoft)
                }
                if (run?.active != true) TextAction(stringResource(UiR.string.studio_change), onClick = onChangeEngine)
            }
            CardDivider()
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                // The joins the run could not carry belong to the chapter, not to one branch of this card: said here,
                // above the run's or the batch's own line, so a chapter a batch is working through still says which
                // joins it is missing. It used to sit inside the branch that draws when nothing is running, which is
                // the one branch a working batch never reaches - so the count disappeared exactly when he asked.
                if (unfinishedUnits > 0) Text(
                    numberedString(UiR.string.studio_units_failed, unfinishedUnits),
                    style = MaterialTheme.typography.bodyMedium, color = Tokens.ErrorText,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
                when {
                    // This chapter's run is over but a batch is still going: the batch is the work that is happening, and
                    // the card said nothing about it - the screen went empty at exactly the moment the batch moved on.
                    run?.active != true && batch?.active == true -> {
                        Text(
                            numberedString(UiR.string.studio_batch_chapter, batch.position, batch.size),
                            style = MaterialTheme.typography.bodyMedium, color = Tokens.Ink,
                        )
                        Spacer(Modifier.height(8.dp))
                        if (batch.pagesTotal > 0) LinearProgressIndicator(
                            progress = { batch.pagesDone.toFloat() / batch.pagesTotal }, modifier = Modifier.fillMaxWidth(),
                            color = Tokens.Ink, trackColor = Tokens.Ink.copy(alpha = 0.12f),
                        ) else LinearProgressIndicator(Modifier.fillMaxWidth(), color = Tokens.Ink, trackColor = Tokens.Ink.copy(alpha = 0.12f))
                        Spacer(Modifier.height(6.dp))
                        Text(
                            numberedString(
                                UiR.string.studio_batch_pages, batch.pagesDone, batch.pagesTotal,
                                if (batch.pagesTotal > 0) batch.pagesDone * 100 / batch.pagesTotal else 0,
                            ),
                            fontSize = 12.sp, color = Tokens.InkSoft,
                        )
                    }
                    run != null && run.active -> {
                        val context = LocalContext.current
                        val label = when {
                            // Why it waits first (the phone too hot, the reader using the model…), then a pause to come.
                            run.paused != null -> RunNotifications.pausedText(context, run.paused)
                            !run.batchOwned && userPaused -> stringResource(UiR.string.studio_pausing)
                            else -> when (run.phase) {
                            RunPhase.READING -> numberedString(UiR.string.studio_reading_progress, run.done + 1, run.total)
                            RunPhase.TRANSLATING -> numberedString(UiR.string.studio_translating_progress, run.done + 1, run.total)
                            RunPhase.CLEANING -> numberedString(UiR.string.studio_cleaning_progress, run.done + 1, run.total)
                            // A chapter waiting its turn is queued, not waiting for another chapter to finish.
                            RunPhase.QUEUED -> stringResource(UiR.string.studio_queued)
                            else -> stringResource(UiR.string.studio_waiting)
                            }
                        }
                        // What the run did not pay for: a page the cache answered is a page the engine never saw.
                        val labelWithCache = if (run.cachedPages > 0) {
                            label + " · " + numberedString(UiR.string.studio_run_cached, run.cachedPages)
                        } else label
                        Text(labelWithCache, style = MaterialTheme.typography.bodyMedium, color = Tokens.Ink)
                        Spacer(Modifier.height(8.dp))
                        if (run.total > 0) LinearProgressIndicator(
                            progress = { run.done.toFloat() / run.total }, modifier = Modifier.fillMaxWidth(),
                            color = Tokens.Ink, trackColor = Tokens.Ink.copy(alpha = 0.12f),
                        ) else LinearProgressIndicator(Modifier.fillMaxWidth(), color = Tokens.Ink, trackColor = Tokens.Ink.copy(alpha = 0.12f))
                        Spacer(Modifier.height(6.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextAction(stringResource(UiR.string.action_cancel), Tokens.InkSoft, onCancel)
                            Spacer(Modifier.width(4.dp))
                            if (!run.batchOwned) {
                                if (userPaused) TextAction(stringResource(UiR.string.action_resume), onClick = onResume)
                                else TextAction(stringResource(UiR.string.action_pause), onClick = onPause)
                            }
                        }
                        if (run.batchOwned) Text(
                            stringResource(UiR.string.studio_chapter_batch_pause_note, stringResource(UiR.string.running_tab)),
                            style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft,
                        )
                    }
                    else -> {
                        Text(
                            numberedString(UiR.string.studio_translated_count, translated, pages.size) + " · " +
                                numberedString(UiR.string.studio_reviewed, reviewed, pages.size),
                            fontFamily = Jakarta, fontSize = 13.sp, color = Tokens.InkSoft,
                        )
                        val failure = run?.failure
                        when {
                            run?.phase == RunPhase.FAILED && failure != null && run.failedPages <= 1 && StudioTranslator.stopsTheRun(failure) ->
                                Text(failureText(failure), style = MaterialTheme.typography.bodyMedium, color = Tokens.ErrorText, modifier = Modifier.padding(top = 6.dp))
                            run?.phase == RunPhase.FAILED && run.failedPages > 0 ->
                                Text(
                                    numberedString(UiR.string.studio_pages_failed, run.failedPages) + (failure?.let { "\n" + failureText(it) }.orEmpty()),
                                    style = MaterialTheme.typography.bodyMedium, color = Tokens.ErrorText, modifier = Modifier.padding(top = 6.dp),
                                )
                            run?.phase == RunPhase.CANCELLED ->
                                Text(stringResource(UiR.string.studio_cancelled), style = MaterialTheme.typography.bodyMedium, color = Tokens.InkSoft, modifier = Modifier.padding(top = 6.dp))
                            // A chapter whose pages all translated and whose joins did not is not a finished chapter: the
                            // line across a join is part of the page's own reading, and saying "done" over it hid a unit
                            // nothing had carried.
                            run?.phase == RunPhase.DONE && translated == pages.size && unfinishedUnits == 0 ->
                                Text(stringResource(UiR.string.studio_translation_done), style = MaterialTheme.typography.bodyMedium, color = Tokens.Ink, modifier = Modifier.padding(top = 6.dp))
                        }
                        Spacer(Modifier.height(10.dp))
                        // Nothing is offered until the batch answer is in: not the pill, and not the actions beside it
                        // either - a row that changes under his finger is worse than a row that waits one frame.
                        if (continueTheBatch != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                            // One bad page he can accept on its own; several, in one action that accepts the rest. Both
                            // are offered only once the run is over: during a run a page that has not been reached yet
                            // is not a page that failed, and accepting it would be accepting nothing.
                            // The units first: a page can be retried from the grid, and a join has no page of its own to
                            // press. Both answers are the ones its row carries.
                            if (unfinishedUnits > 0 && run?.active != true) {
                                TextAction(stringResource(UiR.string.action_retry), Tokens.InkSoft) { onRetryUnits() }
                                Spacer(Modifier.width(8.dp))
                                TextAction(stringResource(UiR.string.studio_page_ignore), Tokens.InkSoft) { onIgnoreUnits() }
                                Spacer(Modifier.width(8.dp))
                            }
                            if (failedPages.isNotEmpty() && run?.active != true) {
                                TextAction(
                                    stringResource(
                                        if (failedPages.size > 1) UiR.string.studio_page_ignore_rest else UiR.string.studio_page_ignore,
                                    ),
                                    Tokens.InkSoft,
                                ) { onIgnore(failedPages.mapTo(linkedSetOf()) { it.id }) }
                                Spacer(Modifier.width(8.dp))
                            }
                            if (pages.isNotEmpty() && remaining.isEmpty()) {
                                TextAction(stringResource(UiR.string.studio_retranslate_chapter), Tokens.InkSoft, onTranslateAgain)
                                Spacer(Modifier.width(8.dp))
                            }
                            when (failure) {
                                is EngineFailure.MissingKey -> PrimaryPill(stringResource(UiR.string.action_add_key).uppercase(), letterSpaced = true, onClick = { onAddKey(failure.engine) })
                                is EngineFailure.PackMissing -> PrimaryPill(stringResource(UiR.string.action_download).uppercase(), letterSpaced = true, onClick = { onDownloadPacks(failure.tags) })
                                // A batch is behind this chapter whenever it has work left, and then this button is the
                                // batch's: it carries on the whole run from the chapter it stopped on, whether this
                                // chapter has pages left or is already done. Review is for a chapter with no batch.
                                else -> if (remaining.isNotEmpty() || continueTheBatch == true) {
                                    val fresh = run == null && translated == 0 && pages.none { StudioStage.DETECTED in it.stages || it.failed != null }
                                    PrimaryPill(
                                        stringResource(
                                            when {
                                                continueTheBatch == true -> UiR.string.studio_translate_continue_batch
                                                fresh -> UiR.string.studio_translate
                                                else -> UiR.string.studio_translate_continue
                                            },
                                        ).uppercase(),
                                        letterSpaced = true,
                                        onClick = {
                                            when {
                                                continueTheBatch == true -> onContinueBatch()
                                                fresh -> onTranslate()
                                                else -> onContinue(remaining.mapTo(linkedSetOf()) { it.id })
                                            }
                                        },
                                    )
                                } else if (pages.isNotEmpty()) PrimaryPill(stringResource(UiR.string.studio_review).uppercase(), letterSpaced = true, onClick = onReview)
                            }
                        }
                    }
                }
            }
        }
    }
}
