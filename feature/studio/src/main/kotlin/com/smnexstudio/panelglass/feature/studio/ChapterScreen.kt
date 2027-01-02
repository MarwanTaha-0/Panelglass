package com.smnexstudio.panelglass.feature.studio

import android.Manifest
import android.graphics.Bitmap
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
// Unused today. Kept rather than deleted.
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.data.repo.StudioDeleteRefused
import com.smnexstudio.panelglass.core.engine.mt.LanguagePackStore
import com.smnexstudio.panelglass.core.model.Bubble
import com.smnexstudio.panelglass.core.model.LegacyTranslations
import com.smnexstudio.panelglass.core.model.BatchQueue
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.Settings
import com.smnexstudio.panelglass.core.model.RunLog
import com.smnexstudio.panelglass.core.model.SeamRow
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.core.model.StudioStage
import com.smnexstudio.panelglass.core.ui.ChoiceSheet
import com.smnexstudio.panelglass.core.ui.DashedRow
import com.smnexstudio.panelglass.core.ui.Jakarta
import com.smnexstudio.panelglass.core.ui.LocalAppTheme
import com.smnexstudio.panelglass.core.ui.R as UiR
import com.smnexstudio.panelglass.core.ui.TextAction
import com.smnexstudio.panelglass.core.ui.DeleteRefusedDialog
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.numberedPlural
import com.smnexstudio.panelglass.core.ui.numberedString
import com.smnexstudio.panelglass.core.ui.themeBackground
import com.smnexstudio.panelglass.core.ui.widthClass
import com.smnexstudio.panelglass.feature.studio.translate.ChapterRun
import com.smnexstudio.panelglass.feature.studio.translate.StudioBatchRunner
import com.smnexstudio.panelglass.feature.studio.translate.StudioTranslator
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ChapterViewModel @Inject constructor(
    private val repo: StudioRepository,
    private val translator: StudioTranslator,
    private val packs: LanguagePackStore,
    private val settings: SettingsRepository,
    private val runner: StudioBatchRunner,
    handle: SavedStateHandle,
) : ViewModel() {
    val chapterId: Long = handle.get<String>("id")?.toLongOrNull() ?: 0L

    val chapter: StateFlow<Chapter?> = repo.chapter(chapterId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        // A unit's layer is written before its row, so a run cut off between the two leaves a line with no row saying it
        // exists. Opening the chapter is where that is put right: the file is the truth, and the row is what a list and
        // the chapter's gate read.
        viewModelScope.launch {
            runCatching { repo.backfillSeams(chapterId) }
                .onSuccess { if (it > 0) RunLog.add("seam: $it unit(s) picked up beside their pages") }
        }
    }

    /** True once the library has answered and the chapter is not there (a batch deletes the copy it saved). */
    val gone: StateFlow<Boolean> = repo.chapter(chapterId).map { it == null }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val manga: StateFlow<Manga?> = chapter.filterNotNull().flatMapLatest { repo.manga(it.mangaId) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val dragOrder = MutableStateFlow<List<Long>?>(null)
    val pages: StateFlow<List<StudioPage>> = combine(repo.pages(chapterId), dragOrder) { list, order ->
        if (order == null) list else {
            val rank = order.withIndex().associate { (i, id) -> id to i }
            list.sortedBy { rank[it.id] ?: Int.MAX_VALUE }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** One press of the card's retry for every unit at a time: a second press would ask every unit twice. */
    private val unitsRetrying = AtomicBoolean(false)

    /**
     * The chapter's seam units, in reading order: the line each join carries, and - for a unit with no line - the reason
     * its page is unfinished. Kept beside the pages because the grid draws each one between the two it joins.
     */
    val seams: StateFlow<List<SeamRow>> = repo.seams(chapterId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * One unit, asked on its own: the only path that makes a call for a unit alone, and it is his press that starts it.
     *
     * The unit's row stops being unfinished when the line comes back; nothing else in the chapter is asked again.
     */
    fun retryUnit(unit: SeamRow) {
        viewModelScope.launch {
            val line = translator.retryUnit(unit.hostPageId, unit.unitId)
            // A unit with a line is not what holds the chapter back any more. When it was the last thing unfinished the
            // chapter is written, by the batch that owns it - the same answer an accepted page gets, and for the same
            // reason: a chapter finished in the Studio and never written is a chapter he cannot read.
            if (line && needsRunAfterIgnore(translator.runs.value[chapterId]?.active == true) &&
                repo.chapterIsClear(chapterId)
            ) {
                runner.retry(listOf(chapterId), now = true)
            }
        }
    }

    /**
     * He accepts the unit as it is: it leaves the unfinished list, and the export draws nothing across that join.
     *
     * The last item answered is the chapter finished, and a finished chapter is written - the same answer a unit's retry
     * and an accepted page get, for the same reason: a chapter finished in the Studio and never written is a chapter he
     * cannot read.
     */
    fun acceptUnit(unit: SeamRow) {
        viewModelScope.launch {
            repo.acceptSeam(unit.id)
            if (needsRunAfterIgnore(translator.runs.value[chapterId]?.active == true) && repo.chapterIsClear(chapterId)) {
                runner.retry(listOf(chapterId), now = true)
            }
        }
    }

    /**
     * Every unit still without a line, from the card's one action: the same call [retryUnit] makes for a single row, one
     * after another, and then one run if that was the last thing the chapter was waiting on.
     *
     * One coroutine rather than one per unit: [retryUnit] starts a run of its own the moment the chapter is clear, and
     * twenty of those would be twenty runs over the same chapter.
     */
    fun retryUnits(units: List<SeamRow>) {
        // One press at a time: a second press while the first is still asking would send every unit's call twice, and
        // the second run it started would find the chapter already being run and be refused - a press that cost calls
        // and changed nothing on the screen.
        if (units.isEmpty() || !unitsRetrying.compareAndSet(false, true)) return
        // Released when the job ends, not inside it: a job cancelled before its body ever ran would leave the guard
        // closed for the life of this screen, and the card's retry would answer nothing from then on.
        viewModelScope.launch {
            var carried = false
            units.forEach { unit -> if (translator.retryUnit(unit.hostPageId, unit.unitId)) carried = true }
            if (carried && needsRunAfterIgnore(translator.runs.value[chapterId]?.active == true) &&
                repo.chapterIsClear(chapterId)
            ) {
                runner.retry(listOf(chapterId), now = true)
            }
        }.invokeOnCompletion { unitsRetrying.set(false) }
    }

    /** Accepts them all as they are: [acceptUnit]'s answer for every row that still has no line. */
    fun acceptUnits(units: List<SeamRow>) {
        if (units.isEmpty()) return
        viewModelScope.launch {
            units.forEach { repo.acceptSeam(it.id) }
            if (needsRunAfterIgnore(translator.runs.value[chapterId]?.active == true) && repo.chapterIsClear(chapterId)) {
                runner.retry(listOf(chapterId), now = true)
            }
        }
    }

    val selected = MutableStateFlow<Set<Long>?>(null)
    /** Chapters of the same manga the selection can move to. */
    val otherChapters = MutableStateFlow<List<Chapter>>(emptyList())

    fun file(rel: String): File = repo.files.file(rel)

    suspend fun hasCurrentClean(page: StudioPage): Boolean = !translator.needsCurrentClean(page)

    fun move(from: Any, to: Any) {
        val ids = dragOrder.value ?: pages.value.map { it.id }
        dragOrder.value = ids.moved(ids.indexOf(from as Long), ids.indexOf(to as Long))
    }

    fun drop() {
        val order = dragOrder.value ?: return
        viewModelScope.launch {
            repo.reorderPages(chapterId, order)
            dragOrder.value = null
        }
    }

    fun toggle(id: Long) {
        val s = selected.value.orEmpty()
        selected.value = if (id in s) s - id else s + id
    }

    fun startSelecting() { selected.value = emptySet() }
    fun stopSelecting() { selected.value = null }

    fun deleteSelected() = viewModelScope.launch {
        // The selection stays until the pages really went: a refused delete leaves them on screen, selected.
        try {
            repo.deletePages(selected.value.orEmpty())
            selected.value = null
        } catch (e: StudioDeleteRefused) {
            deleteRefused.value = e
        }
    }

    /** The delete the trash refused, or null: the screen says so and nothing was deleted. */
    val deleteRefused = MutableStateFlow<StudioDeleteRefused?>(null)

    fun dismissDeleteRefused() { deleteRefused.value = null }

    fun loadOtherChapters() = viewModelScope.launch {
        val c = chapter.value ?: return@launch
        otherChapters.value = repo.chapterList(c.mangaId).filter { it.id != chapterId }
    }

    fun moveSelected(to: Chapter) = viewModelScope.launch {
        repo.movePages(pages.value.map { it.id }.filter { it in selected.value.orEmpty() }, to.id)
        selected.value = null
    }

    fun save(c: Chapter) = viewModelScope.launch { repo.updateChapter(c) }

    // ---- translation -----------------------------------------------------------------------------

    // The batch choice in Settings: what a chapter run, a batch and a resume all translate with. Null until the store
    // has answered, because [Settings]'s own default is GOOGLE: the card drew that name for a frame before the engine
    // he had picked, which is the flash he saw. The card names nothing until this is known.
    val engine: StateFlow<EngineId?> = settings.settings.map { it.batchEngineId }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** How long a deleted page waits in the trash, for the delete dialog: a setting, so no number is written into it. */
    val trashDays: StateFlow<Int> = settings.settings.map { it.trashDays }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Settings().trashDays)
    val run: StateFlow<ChapterRun?> = translator.runs.map { it[chapterId] }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /**
     * The batch that is going, when one is: this chapter's own run ends when the batch moves to the next chapter, and the
     * card used to have nothing to draw at that moment although the work was still going. The batch is what says which
     * chapter it is on and how far it has got.
     */
    val batch: StateFlow<BatchQueue?> = runner.queue

    /**
     * Whether a stopped batch is behind this chapter, and null until that is known.
     *
     * The record is a store read and a parse, so it is not read on every emission of a batch that is going: it is read
     * once when the screen opens, and again only when the queue settles into a batch that is not running. Until the
     * answer is in, the card draws no button at all rather than the wrong one - it used to offer Continue and swap to
     * the batch a frame later.
     */
    private val batchBehind = MutableStateFlow<Boolean?>(null)
    val stoppedBatch: StateFlow<Boolean?> = batchBehind

    /** A press on the batch's button that found nothing stopped any more: said on the screen, never swallowed. */
    val batchGone = MutableStateFlow(false)

    init {
        viewModelScope.launch {
            // Two things change the answer: the queue settling, and the drive really ending. A cancel publishes an
            // inactive queue while the driver is still finishing and the record is still being written, so the queue
            // alone stuck on "no batch" for the rest of the screen's life - in exactly the case the button exists for.
            runner.queue.map { it?.active == true }.distinctUntilChanged()
                .combine(runner.driveEnds) { going, _ -> going }
                .collect { going ->
                    if (going) {
                        batchBehind.value = false
                    } else {
                        val waiting = runner.pendingResumeFor(chapterId) != null
                        batchBehind.value = waiting
                        // A batch that is waiting again is not "no longer stopped": that line cannot sit under a live
                        // button that carries the batch.
                        if (waiting) batchGone.value = false
                    }
                }
        }
    }

    val userPaused: StateFlow<Boolean> = translator.ownPaused
    fun translate() = translator.start(chapterId)
    fun translateRemaining(pageIds: Set<Long>) {
        viewModelScope.launch {
            // A page he asks for again is a page he wants tried, not one he has accepted: the ignore goes before the
            // run, so a page that fails again is counted as failed again rather than quietly passed over.
            settings.clearStudioIgnoredPages(chapterId, pageIds)
            // A chapter a stopped batch is holding is run by the batch: the batch is what writes a finished chapter
            // into the folder he chose. Run here on its own, the chapter finished and stayed in the Studio - the
            // chapter whose page he retried, that never appeared in the save folder.
            // now = true: the page he asked for runs as soon as the running batch reaches its next page boundary.
            if (runner.writesFor(chapterId)) runner.retry(listOf(chapterId), now = true)
            else translator.startRemainingPages(chapterId, pageIds)
        }
    }
    fun pause() = translator.pause()
    fun resume() = translator.resume()

    /**
     * Carries on the whole batch this chapter belongs to, from the chapter it stopped on.
     *
     * Re-checked at the press rather than trusted from the screen: the record can change while the screen is open, and a
     * press that quietly does nothing is worse than one that says what it found. Carried on, or said plainly that
     * nothing is stopped any more.
     */
    fun resumeStoppedBatch() {
        viewModelScope.launch {
            if (runner.resumeStoppedBatch(chapterId)) {
                batchGone.value = false
            } else {
                batchBehind.value = false
                batchGone.value = true
            }
        }
    }
    fun translateAgain(choice: LegacyTranslations?) = translator.start(chapterId, redo = true, legacyChoice = choice)
    fun cancel() = translator.cancel(chapterId)

    /**
     * The pages of this chapter he has accepted as they are. A page in here is not attempted again and is not a page
     * that failed, so a chapter whose only bad pages are these can finish and be written.
     */
    val ignoredPages: StateFlow<Set<Long>> = settings.studioIgnoredPagesFlow()
        .map { it.of(chapterId) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    /**
     * Accepts [ids] as they are and runs the chapter once more, so it can be written with those pages left as they are.
     *
     * The run is what writes a chapter: only a chapter that finishes is saved, and this one never finished. Its problem
     * row is what held it in the list, so it goes with the same tap; the run that replaces it is the batch's own retry,
     * with the folder and the answers that batch already has. Nothing is paid for the ignored pages: the run skips them.
     */
    fun ignorePages(ids: Set<Long>) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            settings.ignoreStudioPages(chapterId, ids)
            // The pages he accepted carry their units with them: a unit waiting on a page nobody will read again can
            // never be answered, and its line would stay in the source language with nothing saying so.
            repo.acceptSeamsOnPages(ids)
            settings.dropProblem { it.chapterId == chapterId || chapterId in it.chapterIds }
            // A chapter whose run is still going needs no run of its own: the run reads the accepted pages again before
            // it decides how the chapter ended, so the page he just accepted stops being a failed page and the chapter
            // finishes and is written. Starting one here stopped that run at its next page boundary and ran the whole
            // chapter again - and the batch that stood aside ran it a second time, from page one, after the first had
            // already written it.
            if (needsRunAfterIgnore(translator.runs.value[chapterId]?.active == true)) {
                runner.retry(listOf(chapterId), now = true)
            }
        }
    }

    /** A missing language pack can resume only the same work that asked for it. */
    fun downloadPacks(tags: List<String>) {
        val targetPageIds = translator.runs.value[chapterId]?.targetPageIds
        viewModelScope.launch {
            packFailed.value = false
            if (!packs.downloadNow(tags)) packFailed.value = true
            else if (targetPageIds != null) translator.startRemainingPages(chapterId, targetPageIds)
            else translator.start(chapterId)
        }
    }

    /** A pack download he asked for failed. */
    val packFailed = MutableStateFlow(false)

    // No caller: the review screen reads the same flow from the repository itself. Kept rather than deleted.
    fun bubbles(pageId: Long): Flow<List<Bubble>> = repo.bubbles(pageId)
}

@Composable
fun ChapterScreen(
    onBack: () -> Unit,
    onAddImages: (chapterId: Long) -> Unit,
    /** Settings; with an engine, straight to that engine's key sheet. */
    onOpenSettings: (keyFor: EngineId?) -> Unit,
    /** The review editor at a page (0-based). */
    onReview: (chapterId: Long, pageIndex: Int) -> Unit,
    onOpenSeam: (chapterId: Long, unitId: String, hostPageId: Long, belowPageId: Long) -> Unit = { _, _, _, _ -> },
    /** The export flow with this chapter ticked. */
    onExport: (mangaId: Long, chapterId: Long) -> Unit,
    vm: ChapterViewModel = hiltViewModel(),
) {
    val chapter by vm.chapter.collectAsStateWithLifecycle()
    val gone by vm.gone.collectAsStateWithLifecycle()
    val manga by vm.manga.collectAsStateWithLifecycle()
    val pages by vm.pages.collectAsStateWithLifecycle()
    val seams by vm.seams.collectAsStateWithLifecycle()
    val selected by vm.selected.collectAsStateWithLifecycle()
    val deleteRefused by vm.deleteRefused.collectAsStateWithLifecycle()
    val others by vm.otherChapters.collectAsStateWithLifecycle()
    val engine by vm.engine.collectAsStateWithLifecycle()
    val run by vm.run.collectAsStateWithLifecycle()
    val batch by vm.batch.collectAsStateWithLifecycle()
    val stoppedBatch by vm.stoppedBatch.collectAsStateWithLifecycle()
    val batchGone by vm.batchGone.collectAsStateWithLifecycle()
    val packFailed by vm.packFailed.collectAsStateWithLifecycle()
    val ignoredPages by vm.ignoredPages.collectAsStateWithLifecycle()
    val trashDays by vm.trashDays.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf(false) }
    // The chapter's unsaved fields, kept while the sheet is closed; saved or discarded, the draft goes.
    val chapterDrafts = remember { SheetDrafts<ChapterDraft>() }
    var confirmAgain by remember { mutableStateOf(false) }
    val userPaused by vm.userPaused.collectAsStateWithLifecycle()
    // A run goes on in the background with a progress notification: Android 13+ asks for it once, on the first run.
    // The run starts whatever the answer; without the permission its notification is only hidden.
    val context = LocalContext.current
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { vm.translate() }
    val translate: () -> Unit = {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS) else vm.translate()
    }
    var pendingPageIds by rememberSaveable { mutableStateOf(LongArray(0)) }
    val askRemainingNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        val ids = pendingPageIds.toSet()
        pendingPageIds = LongArray(0)
        if (ids.isNotEmpty()) vm.translateRemaining(ids)
    }
    val translateRemaining: (Set<Long>) -> Unit = { ids ->
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingPageIds = ids.toLongArray()
            askRemainingNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else vm.translateRemaining(ids)
    }
    var moving by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val c = chapter
    if (c == null) {
        // The chapter left the library while its screen was open (a batch that saved it deletes the working copy):
        // say so and leave the way back.
        if (gone) RowGone(onBack)
        return
    }

    val grid = rememberLazyGridState()
    val reorder = rememberGridReorder(
        // Remembered: the page list re-emits once per page a batch saves, and this map runs over every page of the
        // chapter each time. The same list is also walked per visible tile by GridReorder.itemModifier.
        grid, keys = remember(pages) { pages.map { it.id } },
        movable = { it is Long && selected == null }, onMove = vm::move, onDrop = vm::drop,
    )

    Column(Modifier.fillMaxSize().themeBackground(LocalAppTheme.current)) {
        StudioTopBar(chapterName(c), onBack, subtitle = manga?.title) {
            if (pages.isNotEmpty()) IconButton(onClick = { onExport(c.mangaId, c.id) }) {
                Icon(Icons.Outlined.FileUpload, contentDescription = stringResource(UiR.string.studio_export), tint = Tokens.InkSoft)
            }
            IconButton(onClick = { editing = true }) {
                Icon(Icons.Outlined.Edit, contentDescription = stringResource(UiR.string.studio_edit_details), tint = Tokens.InkSoft)
            }
        }
        val sel = selected
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (sel == null) {
                Spacer(Modifier.weight(1f))
                if (pages.isNotEmpty()) TextAction(stringResource(UiR.string.studio_select), onClick = vm::startSelecting)
            } else {
                IconButton(onClick = vm::stopSelecting) { Icon(Icons.Filled.Close, stringResource(UiR.string.action_cancel), tint = Tokens.Ink) }
                Text(numberedString(UiR.string.studio_selected_count, sel.size), fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 14.sp, color = Tokens.Ink, modifier = Modifier.weight(1f))
                if (sel.isNotEmpty()) {
                    TextAction(stringResource(UiR.string.studio_move_to_chapter), onClick = { vm.loadOtherChapters(); moving = true })
                    TextAction(stringResource(UiR.string.action_delete), Tokens.Error, onClick = { deleting = true })
                }
            }
        }
        // A tablet or a laptop keeps the translation card and "Add images" in a column beside the pages.
        val wide = widthClass().wide
        val translation: @Composable () -> Unit = {
            manga?.let { m ->
                Column {
                    // The joins the run could not carry, in reading order: the card counts them and the two actions
                    // beside its pages' own act on every one of them.
                    val unfinishedUnits = seams.filter { it.failed != null && !it.accepted && !it.ignored }
                    TranslationCard(
                        engine = engine, src = m.srcLang, tgt = c.language ?: m.tgtLang, pages = pages, run = run,
                        batch = batch,
                        unfinishedUnits = unfinishedUnits.size,
                        onRetryUnits = { vm.retryUnits(unfinishedUnits) },
                        onIgnoreUnits = { vm.acceptUnits(unfinishedUnits) },
                        onTranslate = translate, onContinue = translateRemaining, onTranslateAgain = { confirmAgain = true }, onCancel = vm::cancel,
                        continueTheBatch = stoppedBatch, onContinueBatch = vm::resumeStoppedBatch,
                        ignoredPages = ignoredPages, onIgnore = vm::ignorePages,
                        userPaused = userPaused, onPause = vm::pause, onResume = vm::resume,
                        onChangeEngine = { onOpenSettings(null) }, onAddKey = { onOpenSettings(it) }, onDownloadPacks = vm::downloadPacks,
                        onReview = { onReview(c.id, pages.firstOrNull { !it.reviewed }?.index ?: 0) },
                    )
                    // A pack download that failed: without this the card looks exactly as it did before the tap.
                    if (packFailed) Text(
                        stringResource(UiR.string.pack_failed), fontSize = 13.sp, color = Tokens.ErrorText,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                    // A press on the batch's button that found the batch no longer stopped: the same rule as the line
                    // above, a press that changes nothing on the screen reads as a broken button.
                    if (batchGone) Text(
                        stringResource(UiR.string.studio_batch_no_longer_stopped), fontSize = 13.sp, color = Tokens.InkSoft,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            }
        }
        // The chapter in reading order, each join's unit between the two pages it joins: a unit belongs to no page, and
        // the grid of pages is where he looks for the chapter's lines.
        val entries: List<Any> = remember(pages, seams) {
            buildList {
                for (p in pages) {
                    add(p)
                    for (unit in seams) if (unit.hostPageId == p.id) add(unit)
                }
            }
        }
        Row(Modifier.fillMaxSize()) {
        if (wide && sel == null) Column(
            Modifier.width(380.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(start = 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            translation()
            DashedRow(stringResource(UiR.string.studio_add_images_row), onClick = { onAddImages(c.id) })
        }
        LazyVerticalGrid(
            GridCells.Adaptive(if (wide) 132.dp else 104.dp), state = grid, modifier = Modifier.weight(1f).fillMaxHeight().reorderable(reorder),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // In the grid from the first frame, even before the manga has loaded: an item added above the first visible
            // one later would be scrolled out of sight (the grid keeps its first visible item where it is).
            if (sel == null && !wide) item(key = "translate", span = { GridItemSpan(maxLineSpan) }) { translation() }
            if (pages.size > 1 && sel == null) item(key = "hint", span = { GridItemSpan(maxLineSpan) }) {
                Text(stringResource(UiR.string.studio_reorder_hint), style = MaterialTheme.typography.bodySmall, color = Tokens.MutedText, modifier = Modifier.padding(horizontal = 4.dp))
            }
            // Counted rather than listed so one entry can be a unit: it takes a cell of its own, the size of a page's,
            // and is told apart by its colour and by what it draws - not by being wider than the pages it joins.
            items(
                count = entries.size,
                key = { i -> (entries[i] as? StudioPage)?.id ?: "seam-" + (entries[i] as SeamRow).id },
            ) { i ->
                when (val entry = entries[i]) {
                    is SeamRow -> SeamTile(
                        entry, pages.firstOrNull { it.id == entry.hostPageId },
                        pages.firstOrNull { it.id == entry.belowPageId },
                        // A press opens the unit on its own light screen - its crop, both lines, its state and its two
                        // answers - and nothing at all while he is selecting pages: a unit is not one of them, and it is
                        // not dragged either.
                        onClick = { if (sel == null) onOpenSeam(c.id, entry.unitId, entry.hostPageId, entry.belowPageId) },
                        aboveFile = pages.firstOrNull { it.id == entry.hostPageId }?.let { vm.file(it.file) },
                        belowFile = pages.firstOrNull { it.id == entry.belowPageId }?.let { vm.file(it.file) },
                        onRetry = { vm.retryUnit(entry) }.takeIf { sel == null },
                        onIgnore = { vm.acceptUnit(entry) }.takeIf { sel == null },
                    )
                    is StudioPage -> {
                        val hasCleanStage = StudioStage.CLEANED in entry.stages
                        val cleanKey = entry.file to hasCleanStage
                        val currentClean by produceState<Pair<String, Boolean>?>(null, cleanKey) {
                            value = cleanKey.takeIf { vm.hasCurrentClean(entry) }
                        }
                        Box(reorder.itemModifier(entry.id)) {
                            PageTile(
                                entry, vm.file(entry.file), currentClean = hasCleanStage && currentClean == cleanKey,
                                selected = sel?.contains(entry.id),
                                ignored = entry.id in ignoredPages,
                                onClick = { if (sel != null) vm.toggle(entry.id) else onReview(c.id, entry.index) },
                                onRetry = { vm.translateRemaining(setOf(entry.id)) },
                                onIgnore = { vm.ignorePages(setOf(entry.id)) },
                            )
                        }
                    }
                }
            }
            if (sel == null && !wide) item(key = "add", span = { GridItemSpan(maxLineSpan) }) {
                DashedRow(stringResource(UiR.string.studio_add_images_row), onClick = { onAddImages(c.id) }, modifier = Modifier.padding(vertical = 4.dp))
            }
        }
        }
    }

    if (editing) ChapterSheet(
        initial = c, mangaLang = manga?.tgtLang ?: com.smnexstudio.panelglass.core.model.Lang.EN,
        draft = chapterDrafts.shownOrNull(c.id),
        onDraft = { chapterDrafts.keep(c.id, it) },
        onDiscard = { chapterDrafts.drop(c.id) },
        onDismiss = { editing = false },
    ) { chapterDrafts.drop(c.id); editing = false; vm.save(it) }
    if (moving) {
        val names = others.associate { it.id to chapterName(it) }
        ChoiceSheet<Chapter?>(
            stringResource(UiR.string.studio_move_to_chapter), others, null, render = { it?.let { ch -> names[ch.id] }.orEmpty() },
            onPick = { to -> to?.let(vm::moveSelected) }, onDismiss = { moving = false },
        )
    }
    if (confirmAgain) ChapterRetranslateDialog(
        title = stringResource(UiR.string.studio_retranslate_chapter),
        message = stringResource(UiR.string.studio_retranslate_chapter_confirm),
        // The same sentence the chapter row's menu shows, so the two ways in ask the same question.
        scope = numberedString(UiR.string.studio_retranslate_chapter_scope, chapterName(c)),
        confirm = stringResource(UiR.string.studio_retranslate_chapter),
        chapter = c,
        onDismiss = { confirmAgain = false },
        onConfirm = vm::translateAgain,
    )
    if (deleting) ConfirmDialog(
        stringResource(UiR.string.studio_delete_pages),
        numberedString(
            UiR.string.studio_delete_pages_confirm,
            numberedPlural(UiR.plurals.studio_trash_keep_days, trashDays, trashDays),
        ),
        stringResource(UiR.string.action_delete), onDismiss = { deleting = false },
    ) { vm.deleteSelected() }
    // A delete the trash refused: the pages are still here, and this is what says so.
    deleteRefused?.let { refused ->
        DeleteRefusedDialog(refused.dirs.size, refused.unreadable, onDismiss = vm::dismissDeleteRefused)
    }
}

@Composable
private fun stageLabel(p: StudioPage, currentClean: Boolean): Pair<String, Boolean>? {
    val failed = p.failed
    return when {
        failed != null -> pageFailureLabel(failed) to true
        StudioStage.REVIEWED in p.stages -> stringResource(UiR.string.studio_stage_reviewed) to true
        currentClean -> stringResource(UiR.string.studio_stage_cleaned) to false
        StudioStage.TRANSLATED in p.stages -> stringResource(UiR.string.studio_stage_translated) to false
        else -> null
    }
}

/**
 * One unit in the chapter's grid: the line a join carries, in a cell the size of a page's own.
 *
 * It is told apart by its colour and by what it draws, not by its shape: a cell wider than the pages read as a third
 * kind of thing in a grid of pages. The colour is the theme's own, thinned to a tint, so it sits in every one of the
 * eight themes without shouting in any of them, and the line across the cell is drawn where the cut really sits in the
 * band. Its state says whether the line is ready, accepted, or still missing - the last is what keeps its page
 * unfinished.
 */
@Composable
internal fun SeamTile(
    unit: SeamRow, above: StudioPage?, below: StudioPage?, onClick: () -> Unit = {},
    aboveFile: File? = null, belowFile: File? = null,
    onRetry: (() -> Unit)? = null, onIgnore: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(10.dp)
    // A cool ground against the pages' warm paper: a unit is not a page, and the difference is read before anything on
    // the cell is. The line and the frame are the theme's own cool accent, so all eight palettes keep the same reading.
    val tint = Tokens.SeamTint
    val edge = Tokens.SkyDeep
    val targetPx = with(LocalDensity.current) { 104.dp.roundToPx() }
    val thumb = rememberSeamThumb(unit, aboveFile, belowFile, targetPx)
    // Where the join sits inside the crop the cell draws, not inside the band it was measured in: the crop is the box
    // with its margin, so the band's own fraction put the line wherever the box happened to be. The cell then scales that
    // crop to cover it, so the last step is the cell's own: a page and a spread are drawn at different scales inside the
    // same cell, and the line follows the picture rather than the cell's height.
    Column {
        Box(
            Modifier.fillMaxWidth().aspectRatio(0.7f).clip(shape)
                .background(tint, shape)
                .border(1.dp, edge.copy(alpha = 0.55f), shape)
                .clickable(onClick = onClick),
        ) {
            // The element the join cut, out of the two pages it was cut from. The tint stays behind it, so a crop that
            // cannot be decoded leaves a cell that still reads as a unit and not as a hole.
            thumb?.let {
                Image(
                    it.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
            }
            Canvas(Modifier.fillMaxSize()) {
                val y = thumb?.let { SeamThumbs.cutInCell(unit, it.width, it.height, size.width, size.height) }
                if (y != null) drawLine(edge, Offset(0f, y), Offset(size.width, y), strokeWidth = 2f)
            }
            // The line it was meant to carry, when the run kept it: a unit with no layer has nowhere else to keep it.
            unit.sourceText?.takeIf { it.isNotBlank() }?.let {
                Text(
                    it, fontSize = 11.sp, color = Tokens.Ink, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.Center).padding(horizontal = 6.dp),
                )
            }
            Badge(
                when {
                    // His answer that the join is not wanted: the cell says so instead of calling it ready or line-less,
                    // because neither is what it is - the run will not build it again.
                    unit.ignored -> stringResource(UiR.string.studio_page_ignore)
                    unit.accepted -> stringResource(UiR.string.studio_seam_accepted)
                    unit.failed != null -> stringResource(UiR.string.studio_seam_no_line)
                    else -> stringResource(UiR.string.studio_seam_ready)
                },
                Modifier.align(Alignment.BottomStart).padding(6.dp),
                strong = unit.failed == null && !unit.accepted,
            )
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.Center) {
            Text(
                "${(above?.index ?: 0) + 1} ↔ ${(below?.index ?: 0) + 1}",
                fontFamily = Jakarta, fontWeight = FontWeight.W600, fontSize = 12.sp, color = Tokens.InkSoft,
            )
        }
        // The same two answers a failed page carries, on the unit that has no line: ask it on its own, or accept the
        // join as it is. A unit that is not unfinished has nothing to answer.
        if (unit.failed != null && !unit.accepted && onRetry != null && onIgnore != null) {
            Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                TileAction(stringResource(UiR.string.action_retry), onRetry, Modifier.weight(1f))
                TileAction(stringResource(UiR.string.studio_page_ignore), onIgnore, Modifier.weight(1f))
            }
        }
    }
}

/**
 * The unit's crop, decoded off the main thread and kept while the cell is on screen.
 *
 * The cache is the one that survives scrolling: [SeamThumbs] keys a picture on the unit, its box and both files as the
 * disk reports them, so a page replaced in place is a new picture and a cell that comes back costs nothing.
 */
@Composable
private fun rememberSeamThumb(unit: SeamRow, above: File?, below: File?, targetPx: Int): Bitmap? {
    val bmp by produceState(SeamThumbs.cached(unit, above, below), unit, above, below, targetPx) {
        value = SeamThumbs.cached(unit, above, below)
            ?: if (above != null && below != null) {
                withContext(Dispatchers.IO) { SeamThumbs.load(unit, above, below, targetPx) }
            } else {
                null
            }
    }
    return bmp
}

/**
 * What a failed page says on its tile: the reason that was stored with it, in the UI's language, so a dropped
 * connection reads differently from an engine that cannot be used. "Failed" alone, when no reason was kept, is the
 * one case left: a page written before the reason was stored, or a failure the run recorded without one.
 */
@Composable
internal fun pageFailureLabel(stored: String): String =
    StudioTranslator.decode(stored)?.let { failureText(it) } ?: stringResource(UiR.string.studio_stage_failed)

@Composable
internal fun PageTile(
    p: StudioPage, file: File, currentClean: Boolean, selected: Boolean?, onClick: () -> Unit, ignored: Boolean = false,
    onRetry: (() -> Unit)? = null, onIgnore: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(10.dp)
    Column {
        Box(
            Modifier.fillMaxWidth().aspectRatio(0.7f).clip(shape)
                .then(if (selected == true) Modifier.border(3.dp, Tokens.Ink, shape) else Modifier)
                .clickable(onClick = onClick),
        ) {
            PageThumb(file, Modifier.matchParentSize())
            // A page he has accepted as it is says so where it stands, so a chapter written with pages left as they are
            // can be read at a glance rather than remembered.
            if (ignored) Badge(stringResource(UiR.string.studio_ignored), Modifier.align(Alignment.BottomStart).padding(6.dp), false)
            else stageLabel(p, currentClean)?.let { (text, strong) -> Badge(text, Modifier.align(Alignment.BottomStart).padding(6.dp), strong) }
            if (selected == true) Icon(
                Icons.Filled.CheckCircle, contentDescription = stringResource(UiR.string.cd_selected), tint = Tokens.Ink,
                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
            )
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.Center) {
            Text((p.index + 1).toString(), fontFamily = Jakarta, fontWeight = FontWeight.W600, fontSize = 12.sp, color = Tokens.InkSoft)
            // A zero-width spacer: it takes no room and separates nothing. Left in place rather than deleted.
            Spacer(Modifier.width(0.dp))
        }
        // The two answers on the page that failed, where the page is: the card's own ignore covers the chapter, and a
        // tile that only carried the reason left him nothing to press on the page the reason is about.
        if (p.failed != null && !ignored && selected == null && onRetry != null && onIgnore != null) {
            Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                TileAction(stringResource(UiR.string.action_retry), onRetry, Modifier.weight(1f))
                TileAction(stringResource(UiR.string.studio_page_ignore), onIgnore, Modifier.weight(1f))
            }
        }
    }
}

/** One word of action under a page tile: small enough for the tile, and one of two halves of its width. */
@Composable
private fun TileAction(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Text(
        text, fontSize = 11.sp, fontWeight = FontWeight.W700, color = Tokens.Ink, maxLines = 1,
        overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
        modifier = modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onClick).padding(vertical = 4.dp, horizontal = 2.dp),
    )
}
