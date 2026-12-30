package com.smnexstudio.panelglass.feature.studio.source

import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smnexstudio.panelglass.core.ui.westernFileSize
import com.smnexstudio.panelglass.core.model.BatchProblem
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.RoleFonts
import com.smnexstudio.panelglass.core.ui.Jakarta
import com.smnexstudio.panelglass.core.ui.headingFont
import com.smnexstudio.panelglass.core.ui.numberedPlural
import com.smnexstudio.panelglass.core.ui.numberedString
import com.smnexstudio.panelglass.core.ui.LocalAppTheme
import com.smnexstudio.panelglass.core.ui.PrimaryPill
import com.smnexstudio.panelglass.core.ui.TextAction
import com.smnexstudio.panelglass.core.ui.fonts.FontChoices
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.feature.studio.hiddenBehindSheet
import com.smnexstudio.panelglass.core.ui.themeBackground
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.smnexstudio.panelglass.core.ui.R as UiR
import com.smnexstudio.panelglass.core.ui.bidiIsolated

/** A notification can ask while the progress sheet is tucked away. */
internal fun showMihonProgressSheet(hasProgress: Boolean, open: Boolean, cancelAsked: Boolean): Boolean =
    hasProgress && (open || cancelAsked)

/** Do not mount the picker and snapshot its default ticks before the library lookup has answered. */
internal fun canOpenMihonBatchPicker(translated: Set<Int>?): Boolean = translated != null

/**
 * The screen and its sheets: the content, and the sheets drawn over it.
 *
 * A sheet is a full-screen overlay drawn inside its host rather than in a window of its own. Drawn as a later child of
 * the same column as the list it gets no height at all, because a column gives what is left to what comes after it: the
 * control is pressed and nothing happens, with no sheet and no dim. That is exactly what the chapter picker did. Every
 * sheet on this screen is drawn in [sheets], beside the content rather than inside it, where it has the whole screen.
 */
@Composable
internal fun MihonScreenLayout(
    content: @Composable () -> Unit,
    sheets: @Composable () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        content()
        sheets()
    }
}

/**
 * The Mihon folder: pick it once, then see the series it holds and, inside a series, its chapters in the order they
 * are read. Read-only throughout — the screen names the folder, rescans it, and can forget it, and the grant it holds
 * is read-only, so nothing here can change a file.
 */
@Composable
fun MihonScreen(
    onBack: () -> Unit,
    onOpenChapter: (Long) -> Unit = {},
    /** The way to the My fonts screen, for the font browser's own link; the batch sheet does not open a second one. */
    onOpenFonts: () -> Unit = {},
    vm: MihonViewModel = hiltViewModel(),
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val folder by vm.folder.collectAsStateWithLifecycle()
    val side by vm.side.collectAsStateWithLifecycle()
    val sourceName by vm.sourceName.collectAsStateWithLifecycle()
    val saveName by vm.saveName.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { picked ->
        if (picked != null) vm.adopt(picked)
    }
    val savePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { picked ->
        if (picked != null) vm.adoptSave(picked)
    }
    // The save folder picker the progress sheet offers when a batch finished without writing anything: those chapters
    // run again into the folder it returns, without a page of them being translated twice.
    val saveFinishedPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { picked ->
        if (picked != null) vm.saveFinished(picked)
    }
    val pickShown: () -> Unit = { if (side == MihonSide.SAVE) savePicker.launch(null) else picker.launch(null) }
    val open = (ui as? MihonUi.Chapters)?.series
    val settings by vm.current.collectAsStateWithLifecycle()
    val fontFavourites by vm.fontFavourites.collectAsStateWithLifecycle(initialValue = emptyList())
    val gate by vm.gate.collectAsStateWithLifecycle()
    // The answers the rows carry: each one starts on what its row recommends, so Start runs the sheet as it is drawn.
    val gateAnswers by vm.gateAnswers.collectAsStateWithLifecycle()
    val starting by vm.starting.collectAsStateWithLifecycle()
    val nothingToRun by vm.nothingToRun.collectAsStateWithLifecycle()
    val startBlocked by vm.startBlocked.collectAsStateWithLifecycle()
    val problems by vm.problems.collectAsStateWithLifecycle()
    // The save folder picker for the problems sheet: the row asks, the system picker answers, and the chapters that
    // could not be written run into the folder it returned.
    var folderProblem by remember { mutableStateOf<BatchProblem?>(null) }
    val saveFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { picked ->
        val waiting = folderProblem
        folderProblem = null
        if (picked != null && waiting != null) vm.repickSaveFolder(waiting, picked)
    }
    val progress by vm.progress.collectAsStateWithLifecycle()
    val coverChoices by vm.coverChoices.collectAsStateWithLifecycle()
    val chosenCover by vm.chosenCover.collectAsStateWithLifecycle()
    val onlineCovers by vm.onlineCovers.collectAsStateWithLifecycle()
    val onlineThumbs by vm.onlineThumbs.collectAsStateWithLifecycle()
    val onlinePictures by vm.onlinePictures.collectAsStateWithLifecycle()
    val pictureThumbs by vm.pictureThumbs.collectAsStateWithLifecycle()
    val onlineLoading by vm.onlineLoading.collectAsStateWithLifecycle()
    val onlineAsked by vm.onlineAsked.collectAsStateWithLifecycle()
    val onlineQuery by vm.onlineQuery.collectAsStateWithLifecycle()
    val onlineReached by vm.onlineReached.collectAsStateWithLifecycle()
    val onlineStopped by vm.onlineStopped.collectAsStateWithLifecycle()
    val problemsOpen by vm.problemsOpen.collectAsStateWithLifecycle()

    /** The wait before a refused batch carries on by itself; null when nothing is waiting. */
    val autoRetry by vm.autoRetry.collectAsStateWithLifecycle()
    val cancelAsk by vm.cancelAsk.collectAsStateWithLifecycle()
    val dismissAsk by vm.dismissAsk.collectAsStateWithLifecycle()
    val folderChoice by vm.folderChoice.collectAsStateWithLifecycle()
    val grantNotKept by vm.grantNotKept.collectAsStateWithLifecycle()
    val chosenFolder by vm.chosenFolder.collectAsStateWithLifecycle()
    var batching by remember { mutableStateOf(false) }
    val batchTranslated by vm.batchTranslated.collectAsStateWithLifecycle()
    val backgroundGate by vm.backgroundGate.collectAsStateWithLifecycle()
    var showProgress by remember { mutableStateOf(true) }
    BackHandler(enabled = open != null && !batching) { vm.close() }
    LaunchedEffect(progress != null) { if (progress != null) showProgress = true }

    // Any of this screen's own sheets. The sheets are drawn inside this screen rather than in windows of their own, so
    // while one is up the content it covers leaves the semantics tree and a swipe cannot land on a control behind it.
    val progressSheetUp = showMihonProgressSheet(progress != null, showProgress, cancelAsk)
    val canChooseChapters = canOpenMihonBatchPicker(batchTranslated)
    val sheetUp = progressSheetUp || starting != null || backgroundGate || gate.isNotEmpty() || folderChoice != null ||
        (batching && open != null && canChooseChapters) || (problemsOpen && problems.isNotEmpty())

    // The problems sheet is drawn only while it holds a row, so the last Skip (or a retry that takes the last row) leaves
    // the sheet gone and the flag that opened it still set: the next problem that arrived would open the sheet by itself,
    // over whatever screen he was on. The flag goes when the list does.
    LaunchedEffect(problems.isEmpty()) { if (problems.isEmpty()) vm.closeProblems() }

    MihonScreenLayout(
        content = {
    Column(Modifier.fillMaxSize().themeBackground(LocalAppTheme.current).hiddenBehindSheet(sheetUp)) {
        Row(
            Modifier.fillMaxWidth()
                .padding(start = 4.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { if (open != null) vm.close() else onBack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(UiR.string.mihon_back), tint = Tokens.Ink)
            }
            Text(
                text = open?.title ?: stringResource(UiR.string.mihon_title),
                fontFamily = headingFont(), fontWeight = FontWeight.W800, fontSize = 22.sp, color = Tokens.Ink,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            if (open != null && canChooseChapters) {
                TextAction(stringResource(UiR.string.studio_batch_chapters), onClick = { batching = true })
                Spacer(Modifier.width(8.dp))
            }
            IconButton(onClick = vm::refresh) {
                Icon(Icons.Filled.Refresh, contentDescription = stringResource(UiR.string.mihon_refresh), tint = Tokens.Ink)
            }
        }

        val state = ui
        // The two folders, one tap apart: the library a batch reads and the folder it writes into. It stays on screen
        // when one of them is missing, because a bar that disappears with its folder hides the way to pick it again.
        FolderBar(
            side = side, sourceName = sourceName, saveName = saveName, onSide = vm::showSide,
            modifier = Modifier.hiddenBehindSheet(sheetUp),
        )
        // Android can refuse to keep a folder the picker just handed over. The folder still reads for this session, so
        // it is said beside the folder rather than in place of it: refusing the folder outright was the bug.
        if (grantNotKept) Text(
            stringResource(UiR.string.mihon_grant_not_kept),
            fontSize = 12.sp, color = Tokens.MutedText,
            modifier = Modifier.hiddenBehindSheet(sheetUp).padding(horizontal = 16.dp, vertical = 4.dp),
        )
        if (folder != null && state !is MihonUi.NeedsFolder) {
            FolderRow(
                folder = folder.orEmpty(),
                note = stringResource(if (side == MihonSide.SAVE) UiR.string.mihon_save_note else UiR.string.mihon_read_only),
                onChange = pickShown,
                // Forgetting the save folder is the same act as forgetting the source one, and it belongs where the
                // folder is named; the source side keeps the pair it always had.
                onForget = if (side == MihonSide.SAVE) ({ vm.forgetSave() }) else vm::forget,
                modifier = Modifier.hiddenBehindSheet(sheetUp),
            )
        }

        Box(Modifier.weight(1f)) {
            when (state) {
                MihonUi.Loading -> Note(stringResource(UiR.string.mihon_scanning))
                // A scan of a big folder runs for minutes: it says so and it can be stopped.
                MihonUi.Scanning -> ScanNote(onCancel = vm::cancelScan)
                is MihonUi.NeedsFolder -> NeedsFolder(
                    lost = state.lost,
                    save = side == MihonSide.SAVE,
                    onPick = pickShown,
                )
                is MihonUi.ScanFailed -> ScanFailedNote(state.reason, onRetry = vm::refresh)
                // The folder stopped answering part way through the read: not a failure of the folder and not his, and
                // the scan is worth running again. Its own line rather than a spinner with nothing under it.
                MihonUi.ScanStalled -> ScanFailedNote(
                    stringResource(UiR.string.mihon_scan_stalled), onRetry = vm::refresh,
                )
                MihonUi.Empty -> Note(stringResource(UiR.string.mihon_empty))
                is MihonUi.Library -> SeriesList(state.series, onOpen = vm::open)
                is MihonUi.Chapters -> ChapterList(state.series)
            }
        }

        // A batch runs for minutes: where it is, and the two answers to it, are always one tap away. The sheet can be
        // put away to look at the folder, and the line it leaves brings it back.
        val shown = progress
        if (shown != null) {
            if (progressSheetUp) {
                // The cancel asks in place of the progress sheet rather than on top of it: one question at a time, and
                // the sheet he was looking at comes back if he keeps the batch running. "Done" asks the same way when
                // the batch still holds chapters, because the record it would drop is the only way back to them.
                if (cancelAsk) {
                    CancelAskSheet(
                        saved = shown.saved,
                        onStop = { vm.cancelBatch(shown.startedAt, false) },
                        onStopAndRemove = { vm.cancelBatch(shown.startedAt, true) },
                        onKeep = vm::keepRunning,
                    )
                } else if (dismissAsk) {
                    DismissAskSheet(
                        left = shown.unfinished,
                        onPutAway = { vm.dismissForGood(); showProgress = false },
                        // "Carry on the batch" has to carry on: keepBatch only closes the question, and the same
                        // label on the progress sheet really resumes. carryOn() reads the record back when the queue
                        // is gone, which is the case this question is about, and returns early on a live batch.
                        onKeep = { vm.keepBatch(); vm.carryOnBatch() },
                        // Back and a tap outside close the question and nothing else: keepBatch alone drops the
                        // question and leaves the record where it is, so the batch is still his to resume.
                        onDismiss = { vm.keepBatch() },
                    )
                } else BatchProgressSheet(
                    progress = shown,
                    onPause = vm::pauseBatch,
                    onResume = vm::resumeBatch,
                    onCancel = vm::askCancel,
                    onCarryOn = vm::carryOnBatch,
                    onDismiss = { vm.dismissBatch() },
                    onPickSaveFolder = { saveFinishedPicker.launch(null) },
                    onSaveWithFailed = vm::saveWithFailedPages,
                    onHide = { showProgress = false },
                )
            } else {
                ProgressRow(shown, onOpen = { showProgress = true })
            }
        }

        // A chapter the batch could not finish stays on the screen until he opens it: the record is the only place it
        // shows, so it cannot be a line that scrolls away with the batch that raised it.
        if (problems.isNotEmpty() && !problemsOpen) {
            ProblemsRow(count = problems.size, onOpen = vm::openProblems)
        }

        // The pre-flight's questions come after the sheet closes: the batch it would start is held until they are answered.
        // Copying a series in can take minutes: it says so, and it can be cancelled.
        starting?.let { StartingSheet(starting = it, onCancel = vm::cancelStart) }

        // A start whose chapters all held no page copied nothing: there is no batch, and this is the only place that says
        // so rather than closing the way a started batch does.
        nothingToRun?.let { count -> NothingToRunNote(count = count, onDismiss = vm::clearNothingToRun) }

        // A Start refused because those chapters are already in a batch: the press did nothing, and this is the only
        // place that says why rather than leaving the button looking broken.
        if (startBlocked) StartBlockedNote(onDismiss = vm::clearStartBlocked)
    }
        },
        sheets = {
        // The folder choice opens the gate on its own when there is nothing else to ask: it is a real question about
        // this batch, not a note on someone else's.
        if (backgroundGate) {
            BackgroundSheet(
                onOpenSettings = vm::openBackgroundSettings,
                onStartAnyway = vm::startAnyway,
                onDismiss = vm::dismissBackgroundGate,
            )
        }

        if (gate.isNotEmpty() || folderChoice != null) {
            GateSheet(
                questions = gate,
                canStart = vm.gateHasChapters(gate, gateAnswers),
                onChoice = vm::confirmGate,
                answers = gateAnswers,
                onAnswer = vm::answerGate,
                covers = coverChoices,
                online = onlineCovers,
                onlineThumbs = onlineThumbs,
                onlineLoading = onlineLoading,
                onlineAsked = onlineAsked,
                onlineQuery = onlineQuery,
                onlineReached = onlineReached,
                onlineStopped = onlineStopped,
                chosenCover = chosenCover,
                onChooseCover = vm::chooseCover,
                // The gate's folder pages are pictures on the phone, not files the screen could read itself: the view
                // model decodes them small, the same way it does for the series screen.
                coverPreview = vm::coverPreview,
                pictures = onlinePictures,
                pictureThumbs = pictureThumbs,
                onCancelSearch = vm::cancelCoverSearch,
                onSearchAgain = vm::searchCoversAgain,
                chosenFolder = chosenFolder,
                onChooseFolder = vm::chooseFolder,
                folder = folderChoice,
            )
        }

        if (problemsOpen && problems.isNotEmpty()) {
            ProblemsSheet(
                problems = problems,
                onRetry = vm::retryProblem,
                onOpenChapter = { id -> vm.closeProblems(); onOpenChapter(id) },
                onSkip = vm::dismissProblem,
                onDismiss = vm::closeProblems,
                onPickFolder = { p -> folderProblem = p; saveFolderPicker.launch(null) },
                // The wait before a refused batch carries on by itself, with the way to stop it.
                autoRetry = autoRetry,
                onCancelWait = vm::cancelAutoRetry,
            )
        }

        if (batching && open != null && canChooseChapters) {
            BatchSheet(
                series = open,
                settings = settings,
                // The lettering target is the app's own: one font choice covers every batch, and Auto inside it follows
                // each page's language.
                tgt = settings.defaultTargetLang,
                fonts = RoleFonts(settings.fontDialogue, settings.fontCaption, settings.fontSfx),
                translated = batchTranslated.orEmpty(),
                fontChoices = FontChoices(fontFavourites, null, vm::toggleFontFavourite, onManage = onOpenFonts),
                onSetFont = vm::setFontFor,
                onSetSfx = vm::setSfxMode,

                onSetQuality = vm::setPatchQuality,
                onSetBudget = vm::setPagePixelBudget,
                onStart = { chosen, seams ->
                    batching = false
                    // The sheet's own choice for this batch, which may differ from the stored setting.
                    vm.startBatch(open, chosen, seams)
                },
                onDismiss = { batching = false },
            )
        }
        },
    )
}

/** The Studio home's way in: a tile beside the new-manga one, saying what it does and that it changes nothing. */
@Composable
internal fun MihonTile(onClick: () -> Unit) {
    Column(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Tokens.YellowTint.copy(alpha = 0.5f))
            .border(1.dp, Tokens.YellowDeep, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Filled.AutoStories, contentDescription = null, tint = Tokens.YellowDeep)
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(UiR.string.mihon_tile),
            fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 12.sp,
            color = Tokens.Ink, textAlign = TextAlign.Center,
        )
        Text(
            stringResource(UiR.string.mihon_tile_note),
            fontSize = 10.sp, color = Tokens.MutedText, textAlign = TextAlign.Center,
            maxLines = 3, overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The two folders above the list, and which of them the list belongs to.
 *
 * Both are named, so the bar answers "where am I looking" and "what else can I look at" in one glance. The folder that
 * is not picked stays a tappable segment rather than a disabled control, because getting to it is the whole point of
 * the bar. It is drawn even when one of the two has not been picked yet: the way to pick it is the segment itself.
 */
@Composable
internal fun FolderBar(
    side: MihonSide, sourceName: String?, saveName: String?, onSide: (MihonSide) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(50)
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(shape).border(1.dp, Tokens.Border, shape).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        FolderSegment(
            label = stringResource(UiR.string.mihon_title),
            name = sourceName,
            picked = side == MihonSide.SOURCE,
            modifier = Modifier.weight(1f),
            onClick = { onSide(MihonSide.SOURCE) },
        )
        FolderSegment(
            label = stringResource(UiR.string.mihon_side_save),
            name = saveName,
            picked = side == MihonSide.SAVE,
            modifier = Modifier.weight(1f),
            onClick = { onSide(MihonSide.SAVE) },
        )
    }
}

/** One half of the bar: what the folder is for, and its own name (or that it has not been picked). */
@Composable
private fun FolderSegment(label: String, name: String?, picked: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier = modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(50))
            .background(if (picked) Tokens.Ink.copy(alpha = 0.08f) else Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            label, fontFamily = Jakarta, fontWeight = if (picked) FontWeight.W800 else FontWeight.W700,
            fontSize = 13.sp, color = if (picked) Tokens.Ink else Tokens.InkSoft,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Text(
            name ?: stringResource(UiR.string.mihon_side_none),
            fontSize = 11.sp, color = Tokens.MutedText, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun FolderRow(
    folder: String, note: String, onChange: () -> Unit, onForget: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(folder, fontSize = 14.sp, fontWeight = FontWeight.W700, color = Tokens.Ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            TextAction(stringResource(UiR.string.mihon_change), onClick = onChange)
            Spacer(Modifier.width(12.dp))
            TextAction(stringResource(UiR.string.mihon_forget), color = Tokens.MutedText, onClick = onForget)
        }
        Text(note, fontSize = 12.sp, color = Tokens.MutedText)
    }
}

@Composable
private fun NeedsFolder(lost: Boolean, save: Boolean, onPick: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            stringResource(
                when {
                    lost -> UiR.string.mihon_gone
                    save -> UiR.string.mihon_no_save_folder
                    else -> UiR.string.mihon_no_folder
                },
            ),
            fontSize = 14.sp, color = Tokens.InkSoft, textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        PrimaryPill(stringResource(UiR.string.mihon_choose), onClick = onPick)
        Spacer(Modifier.height(10.dp))
        Text(
            stringResource(if (save) UiR.string.mihon_save_note else UiR.string.mihon_read_only),
            fontSize = 12.sp, color = Tokens.MutedText, textAlign = TextAlign.Center,
        )
    }
}

/**
 * A read of the folder that failed with the folder still there: the scan can be run again, and what the failure said is
 * under the line, because the next thing that happens to this screen is someone reporting it.
 */
@Composable
private fun ScanFailedNote(reason: String?, onRetry: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            stringResource(UiR.string.mihon_scan_failed), fontSize = 14.sp, color = Tokens.InkSoft, textAlign = TextAlign.Center,
        )
        if (!reason.isNullOrBlank()) Text(
            reason, fontSize = 12.sp, color = Tokens.MutedText, textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 6.dp),
        )
        Spacer(Modifier.height(14.dp))
        PrimaryPill(stringResource(UiR.string.mihon_refresh), onClick = onRetry)
    }
}

@Composable
private fun ScanNote(onCancel: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            stringResource(UiR.string.mihon_scanning), fontSize = 14.sp, color = Tokens.InkSoft, textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(10.dp))
        TextAction(stringResource(UiR.string.mihon_scan_cancel), onClick = onCancel)
        Text(
            stringResource(UiR.string.mihon_scan_cancel_note), fontSize = 12.sp, color = Tokens.MutedText,
            textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp),
        )
    }
}

/**
 * A start that copied nothing, because every chapter it was given opened with no page in it.
 *
 * There is no batch behind it, so there is nothing on the progress sheet to explain: without this the screen looked the
 * same as one where a batch had started, and the chapters were simply not there.
 */
@Composable
private fun NothingToRunNote(count: Int, onDismiss: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(
            numberedPlural(UiR.plurals.studio_batch_nothing_to_run, count, count),
            fontSize = 13.sp, color = Tokens.Error,
        )
        TextAction(stringResource(UiR.string.studio_problems_done), onClick = onDismiss)
    }
}

/** A Start refused: the chapters it was given are already in a batch that is running or waiting its turn. */
@Composable
private fun StartBlockedNote(onDismiss: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(
            stringResource(UiR.string.studio_batch_already_queued),
            fontSize = 13.sp, color = Tokens.Error,
        )
        TextAction(stringResource(UiR.string.studio_problems_done), onClick = onDismiss)
    }
}

@Composable
private fun Note(text: String) {
    Text(text, fontSize = 14.sp, color = Tokens.InkSoft, modifier = Modifier.fillMaxWidth().padding(24.dp), textAlign = TextAlign.Center)
}

@Composable
internal fun SeriesList(series: List<SourceSeries>, onOpen: (SourceSeries) -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        items(series, key = { it.key }) { one ->
            Row(
                Modifier.fillMaxWidth().clickable { onOpen(one) }.padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Cover(one.cover, Modifier.size(width = 44.dp, height = 66.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(one.title, fontSize = 15.sp, fontWeight = FontWeight.W700, color = Tokens.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(seriesLine(one), fontSize = 12.sp, color = Tokens.MutedText)
                }
            }
            HorizontalDivider(thickness = 1.dp, color = Tokens.Border)
        }
    }
}

@Composable
private fun seriesLine(series: SourceSeries): String =
    numberedPlural(UiR.plurals.mihon_chapters, series.chapters.size, series.chapters.size) + " · " +
        // A series of archives has no page count until it is opened: saying zero would be a lie about a full folder.
        (if (series.pagesKnown) numberedPlural(UiR.plurals.mihon_pages, series.pages, series.pages) else "—") +
        " · " + shortSize(series.size)

@Composable
internal fun ChapterList(series: SourceSeries) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "meta") { SeriesMeta(series) }
        items(series.chapters, key = { it.uri.toString() }) { chapter ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    chapter.numberLabel ?: stringResource(UiR.string.mihon_no_number),
                    fontSize = 13.sp, fontWeight = FontWeight.W700, color = Tokens.AccentText,
                    textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(min = 52.dp),
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        chapter.title.ifBlank { chapter.name },
                        fontSize = 15.sp, color = Tokens.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(chapterLine(chapter), fontSize = 12.sp, color = Tokens.MutedText)
                }
            }
            HorizontalDivider(thickness = 1.dp, color = Tokens.Border)
        }
    }
}

@Composable
private fun chapterLine(chapter: SourceChapter): String {
    val pages = if (chapter.pagesKnown) {
        numberedPlural(UiR.plurals.mihon_pages, chapter.pages, chapter.pages)
    } else {
        // An archive the list did not open: its count is read when the series is opened, and a zero here would say the
        // chapter is empty.
        "—"
    }
    val format = if (chapter.readable) formatName(chapter.format) else formatName(chapter.format) + " · " + stringResource(UiR.string.mihon_not_readable)
    return pages + " · " + format + " · " + shortSize(chapter.size)
}

@Composable
private fun SeriesMeta(series: SourceSeries) {
    val info = series.info
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        info?.writer?.trim()?.takeIf { it.isNotEmpty() }?.let { MetaLine(stringResource(UiR.string.mihon_author), it) }
        info?.penciller?.trim()?.takeIf { it.isNotEmpty() }?.let { MetaLine(stringResource(UiR.string.mihon_artist), it) }
        info?.genre?.trim()?.takeIf { it.isNotEmpty() }?.let { MetaLine(stringResource(UiR.string.mihon_genres), it) }
        info?.publishingStatus?.trim()?.takeIf { it.isNotEmpty() }?.let { MetaLine(stringResource(UiR.string.mihon_status), it) }
        info?.languageIso?.trim()?.takeIf { it.isNotEmpty() }?.let { MetaLine(stringResource(UiR.string.mihon_language), languageName(it)) }
        info?.summary?.trim()?.takeIf { it.isNotEmpty() }?.let {
            Text(stringResource(UiR.string.mihon_summary), fontSize = 11.sp, fontWeight = FontWeight.W700, color = Tokens.MutedText, modifier = Modifier.padding(top = 8.dp))
            // The summary is whatever the file says, in whatever language it was written in: isolated, so an English
            // sentence inside this Arabic screen keeps its full stop at its own end instead of the paragraph's.
            Text(bidiIsolated(it), fontSize = 13.sp, color = Tokens.InkSoft, maxLines = 6, overflow = TextOverflow.Ellipsis)
        }
        Text(seriesLine(series), fontSize = 12.sp, color = Tokens.MutedText, modifier = Modifier.padding(top = 8.dp))
    }
    HorizontalDivider(thickness = 1.dp, color = Tokens.Border)
}

@Composable
private fun MetaLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.W700, color = Tokens.MutedText, modifier = Modifier.widthIn(min = 84.dp))
        Text(value, fontSize = 13.sp, color = Tokens.InkSoft, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun languageName(iso: String): String =
    Lang.entries.firstOrNull { it.code.equals(iso, ignoreCase = true) }?.displayName ?: iso

@Composable
private fun formatName(format: ChapterFormat): String = when (format) {
    ChapterFormat.FOLDER -> stringResource(UiR.string.mihon_format_folder)
    ChapterFormat.CBZ -> "CBZ"
    ChapterFormat.ZIP -> "ZIP"
    ChapterFormat.CB7 -> "CB7"
    ChapterFormat.SEVEN_Z -> "7z"
    ChapterFormat.RAR -> "RAR"
    ChapterFormat.OTHER -> "?"
}

@Composable
private fun shortSize(n: Long): String = westernFileSize(LocalContext.current, n)

/** A series' cover, decoded small so a shelf of them costs little; a placeholder when there is none. */
@Composable
internal fun Cover(uri: Uri?, modifier: Modifier = Modifier, fit: Boolean = false) {
    val context = LocalContext.current
    val bitmap by produceState<ImageBitmap?>(null, uri) {
        value = uri?.let { withContext(Dispatchers.IO) { decodeSmall(context, it) } }
    }
    Box(
        modifier.clip(RoundedCornerShape(6.dp)).background(Tokens.Card).border(1.dp, Tokens.Border, RoundedCornerShape(6.dp)),
        contentAlignment = Alignment.Center,
    ) {
        val image = bitmap
        if (image != null) {
            Image(
                image, contentDescription = null, modifier = Modifier.fillMaxSize(),
                contentScale = if (fit) ContentScale.Fit else ContentScale.Crop,
            )
        } else {
            Icon(Icons.Filled.AutoStories, contentDescription = null, tint = Tokens.InkFaint, modifier = Modifier.size(20.dp))
        }
    }
}

/** [uri] decoded to about [max] pixels wide: a cover is shown small, so decoding it whole would be wasteful. */
private fun decodeSmall(context: Context, uri: Uri, max: Int = 120): ImageBitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    runCatching { context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } }
    if (bounds.outWidth <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= max) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    return runCatching {
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options)?.asImageBitmap() }
    }.getOrNull()
}

/**
 * The item that keeps unfinished chapters in front of him: a line with the count that opens the list, shown on both the
 * series list and inside a series, so leaving the series does not hide the work.
 */
@Composable
private fun ProblemsRow(count: Int, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(10.dp)).background(Tokens.Card).clickable(onClick = onOpen)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            numberedPlural(UiR.plurals.studio_problems_item, count, count),
            fontSize = 14.sp, color = Tokens.Ink, fontWeight = FontWeight.W600, modifier = Modifier.weight(1f),
        )
        TextAction(stringResource(UiR.string.studio_problems_open_list), onClick = onOpen)
    }
}

/** The batch as a line, for when the sheet is put away: where it is, and a tap to bring the sheet back. */
@Composable
private fun ProgressRow(progress: MihonViewModel.Progress, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(10.dp)).background(Tokens.Card).clickable(onClick = onOpen)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            numberedString(UiR.string.studio_batch_chapter, progress.position, progress.size),
            fontSize = 14.sp, color = Tokens.Ink, fontWeight = FontWeight.W600, modifier = Modifier.weight(1f),
        )
        Text(
            numberedString(
                UiR.string.studio_batch_pages, progress.pagesDone, progress.pagesTotal,
                if (progress.pagesTotal > 0) progress.pagesDone * 100 / progress.pagesTotal else 0,
            ),
            fontSize = 12.sp, color = Tokens.MutedText,
        )
    }
}
