package com.smnexstudio.panelglass.feature.studio.source

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.studio.CoverPicker
import com.smnexstudio.panelglass.core.data.studio.CoverSearch
import com.smnexstudio.panelglass.core.data.studio.OnlineCover
import com.smnexstudio.panelglass.core.data.studio.OnlineCovers
import com.smnexstudio.panelglass.core.data.studio.WebPicture
import com.smnexstudio.panelglass.core.data.repo.ImportTarget
import com.smnexstudio.panelglass.core.model.BatchSource
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.model.BatchProblem
import com.smnexstudio.panelglass.core.model.BatchStatus
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.ChapterTranslation
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.NaturalOrder
import com.smnexstudio.panelglass.core.model.MangaStatus
import com.smnexstudio.panelglass.core.model.ProblemKind
import com.smnexstudio.panelglass.core.model.FontRole
import com.smnexstudio.panelglass.core.model.RoleFonts
import com.smnexstudio.panelglass.core.render.StudioFonts
import com.smnexstudio.panelglass.core.model.Settings
import com.smnexstudio.panelglass.core.model.SfxMode
import com.smnexstudio.panelglass.feature.studio.importer.ImportRefused
import com.smnexstudio.panelglass.feature.studio.importer.StudioImporter
import com.smnexstudio.panelglass.feature.studio.translate.PauseReason
import com.smnexstudio.panelglass.feature.studio.translate.StudioBatchRunner
import com.smnexstudio.panelglass.feature.studio.translate.StudioTranslator
import com.smnexstudio.panelglass.core.data.source.SourceFolders
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.LinkedHashMap
import javax.inject.Inject
import kotlin.coroutines.coroutineContext

/** What the Mihon screen is showing. */
sealed interface MihonUi {
    data object Loading : MihonUi

    /** No folder picked yet, or the one picked lost its permission ([lost]). */
    data class NeedsFolder(val lost: Boolean) : MihonUi

    /**
     * The folder is there and the grant is held, but reading it failed: a provider that refused a folder inside it, a
     * card that was taken out mid-walk, a folder that moved. Its own state rather than [NeedsFolder], because "pick it
     * again" is the wrong thing to ask for a folder that has not gone anywhere.
     */
    data class ScanFailed(val reason: String?) : MihonUi

    /**
     * The folder stopped answering part way through the read: a provider query or an archive read that has not come back
     * for a whole window. Its own state rather than a spinner, because the screen has to be able to say something and
     * offer the scan again instead of waiting on a call that may never return.
     */
    data object ScanStalled : MihonUi

    data object Scanning : MihonUi

    /** Every series the picked folder holds. */
    data class Library(val series: List<SourceSeries>) : MihonUi

    /** One series and its chapters. */
    data class Chapters(val series: SourceSeries) : MihonUi

    /** The folder holds no series in either layout. */
    data object Empty : MihonUi
}

/**
 * Which of the two folders the bar above the list is showing.
 *
 * They are the same layout read the same way: the Mihon library a batch copies out of, and the folder it writes into.
 * The screen needs both because the question "did it land?" is answered by looking at the second one, and the answer is
 * only worth anything when the two are one tap apart.
 */
enum class MihonSide {
    /** The Mihon library: read-only, where a batch reads from. */
    SOURCE,

    /** The save folder: where a batch writes, and where its chapters are read back from. */
    SAVE,
}

/**
 * What the screen shows after a scan is cancelled: whatever it showed before the scan started.
 *
 * A scan of a big folder takes minutes, so it can be stopped. What it had found so far is thrown away rather than
 * shown, because a half-read folder would say a series is missing when it is only not reached yet; the list from the
 * last finished scan is still true, and when there is none the screen says the folder holds nothing, which is what the
 * user can act on by scanning again.
 */
internal fun afterCancelScan(previous: MihonUi?, library: List<SourceSeries>): MihonUi = when (previous) {
    is MihonUi.Library -> previous
    is MihonUi.Chapters -> previous
    else -> if (library.isEmpty()) MihonUi.Empty else MihonUi.Library(library)
}

/**
 * What the screen shows for a scan that threw.
 *
 * Only a read that itself said the folder is gone asks for the picker again. Everything else - a provider refusing one
 * folder inside a readable tree, a card removed mid-walk, a folder that moved - is a scan that failed, and it says so
 * with what it said, instead of telling the user to pick a folder that is still there.
 */
internal fun uiForScanFailure(t: Throwable): MihonUi =
    if (t is SourceGone) MihonUi.NeedsFolder(lost = true)
    else MihonUi.ScanFailed(t.message?.takeIf { it.isNotBlank() } ?: t::class.java.simpleName)

/**
 * Says when the list below the bar is out of date because a batch just stopped.
 *
 * The save folder is the folder a batch changes, so the moment the batch stops is the moment the save side of the bar
 * is stale: the screen that wrote the chapters would otherwise show what was there before it wrote them, and "asked
 * for" would look the same as "done". It is its own object rather than three lines inside a collector so the edge
 * (running to not running, on the save side only) can be tested without standing up the whole view model.
 */
internal class BatchEndWatch(private val side: () -> MihonSide, private val rescan: () -> Unit) {
    private var wasActive = false

    /** Called with the queue's own `active` for every change; [active] is null when there is no batch at all. */
    fun onQueue(active: Boolean?) {
        val running = active == true
        if (wasActive && !running && side() == MihonSide.SAVE) rescan()
        wasActive = running
    }
}

/**
 * One start at a time on the Mihon screen.
 *
 * A start is the questions, the copy-in and the batch. Two of them at once is every chapter copied into the Studio twice,
 * the whole series translated twice on an engine he pays for, and two drivers handed the same chapters - and it is a tap
 * away, because the questions read both folders before anything on screen says a start is happening. `starting` cannot
 * be the guard: it is set inside the run, after the questions have already read the folder. Its own object rather than a
 * field on the view model so the rule can be tested without standing one up.
 */
internal class StartLatch {
    private var held = false

    /** Whether a start is in flight. */
    val busy: Boolean get() = held

    /** Takes the latch for a start that is about to run; false when one is already in flight, which is the second tap. */
    fun take(): Boolean {
        if (held) return false
        held = true
        return true
    }

    /** Lets the next start in: the batch is with the runner, the questions were cancelled, or the start failed. */
    fun release() {
        held = false
    }
}

/**
 * The folder a scan reads, given the half of the bar that is picked.
 *
 * It is one line and it is still a function, because the two folder settings look alike enough that swapping them would
 * compile: the list would then be the library while the bar said "save folder", which is the one lie this screen must
 * never tell. The two tests beside it pin each direction.
 */
internal fun rootFor(side: MihonSide, mihonTree: String?, saveTree: String?): String? =
    if (side == MihonSide.SAVE) saveTree else mihonTree

/**
 * The Mihon folder as the screen needs it: the folder the user picked (remembered between visits, read-only), what a
 * scan of it found, and the series whose chapters are on screen. Nothing here writes to the folder: the only change it
 * ever makes to the phone is to keep or drop the grant on it.
 */
@HiltViewModel
class MihonViewModel @Inject constructor(
    private val scan: MihonScan,
    private val folders: SourceFolders,
    private val settings: SettingsRepository,
    private val repo: StudioRepository,
    private val importer: StudioImporter,
    private val runner: StudioBatchRunner,
    private val translator: StudioTranslator,
    private val saveDestination: SaveDestination,
    private val chapters: ChapterImport,
    private val covers: CoverChoices,
    private val online: OnlineCovers,
    private val copy: BatchCopy,
    private val background: BackgroundGuard,
) : ViewModel() {

    /** The settings the batch sheet shows; every row writes straight back through its setter. */
    val current: StateFlow<Settings> = settings.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Settings())

    fun setSfxMode(v: SfxMode) = viewModelScope.launch { settings.setSfxMode(v) }

    fun setPatchQuality(v: Int) = viewModelScope.launch { settings.setPatchQuality(v) }
    fun setPagePixelBudget(v: Int) = viewModelScope.launch { settings.setPagePixelBudget(v) }

    init {
        // Every drawing path asks StudioFonts what Auto means, so the object is kept in step with the settings rather
        // than each path reading them: one place, and a choice applies to the next page drawn.
        viewModelScope.launch {
            settings.settings.collect { s ->
                StudioFonts.roleFonts = RoleFonts(s.fontDialogue, s.fontCaption, s.fontSfx).takeUnless { it.isAuto }
            }
        }
    }

    /** The Studio's favourite fonts, for the font browser's star. */
    val fontFavourites: Flow<List<String>> = settings.fontFavourites

    /** The font one text type is lettered with; null is Auto, the comic font for the target language. */
    fun setFontFor(role: FontRole, id: String?) = viewModelScope.launch { settings.setFontFor(role, id) }

    fun toggleFontFavourite(id: String) = viewModelScope.launch { settings.toggleFontFavourite(id) }

    /** What a started batch is doing, for the screen to show: null until one starts. */
    val batch get() = runner.queue

    /**
     * The batch as the progress sheet needs it: where it is, how far, and which answers make sense right now. A batch
     * that is not running but still has chapters left (a cancel, a shared failure) offers to carry on; a running one
     * offers pause and cancel; a finished one only to be put away.
     */
    data class Progress(
        /**
         * The series the batch on the sheet is about. Two batches can be alive at once (one running, one waiting its
         * turn) and this screen draws the one that is running, so a sheet that only said "Chapter 3 of 12" left him
         * guessing which series the pause and the cancel under it belonged to. Empty when the batch's series is not in
         * the folder this screen last read.
         */
        val title: String = "",
        val position: Int,
        val size: Int,
        val pagesDone: Int,
        val pagesTotal: Int,
        val paused: Boolean,
        val running: Boolean,
        val canCarryOn: Boolean,
        /**
         * Files the copy-in left out because they could not be read as pages. He asked for a report of what was
         * skipped and why, and the copy-in is the only place that knows: the scan counts pages without opening them,
         * so a chapter can look complete and still arrive with fewer pages than it holds.
         */
        val leftOut: Int = 0,
        /**
         * Chapters of this batch whose writing is still in the library, counted from the entries the batch recorded as
         * its own. The cancel question says this number, because a cancel that removes is only allowed to take back
         * what the batch itself wrote.
         */
        val saved: Int = 0,
        /**
         * Chapters of this batch that did not finish: what a "Done" on it would drop the record of, and the number the
         * question it asks instead says.
         */
        val unfinished: Int = 0,
        /**
         * Chapters of this batch that stopped without finishing: their run ended with a page it could not translate,
         * or the batch could not write them. A cancel is not one of these - a cancelled batch could be carried on
         * already - and the difference is the whole reason the sheet had no way out of a chapter that failed.
         */
        val stopped: List<Long> = emptyList(),
        /**
         * Pages of those chapters the engine could not translate. A chapter with one of them is not written at all,
         * so a sheet that only counted pages could say 77 of 77 and leave the chapter out of the folder.
         */
        val failedPages: Int = 0,
        /**
         * Chapters the batch translated and never wrote anywhere, because no save folder is picked. They are done as far
         * as the Studio is concerned and they are the only copy of their pages, so the sheet says so and offers the one
         * answer that puts them in a folder.
         */
        val notSaved: List<Long> = emptyList(),
        /**
         * Why the run is waiting, when it is the phone that stopped it rather than him: heat, a low battery, the charger,
         * the network, the reader using the on-device model. Null while it is moving, and while he is the one who paused.
         */
        val pausedBy: PauseReason? = null,
        /**
         * The stamp of the batch this state was drawn from: what a press on the sheet is about, so the cancel it
         * answers stops that batch and not whichever one is running by the time the answer lands.
         */
        val startedAt: Long = 0,
    )

    /** Files the copy-in left out of the batch that is running; 0 until a copy-in skips something. */
    private val leftOut = MutableStateFlow(0)

    val progress: StateFlow<Progress?> = combine(runner.queue, leftOut, translator.runs) { q, skipped, runs ->
        q?.let {
            Progress(
                // The series' own title from the scan: the batch carries the series' uri, not its name.
                title = it.sourceSeries?.let { uri -> library.firstOrNull { s -> s.uri.toString() == uri }?.title }.orEmpty(),
                position = it.position,
                size = it.size,
                pagesDone = it.pagesDone,
                pagesTotal = it.pagesTotal,
                paused = it.paused,
                running = it.active,
                // A chapter that failed is carried on the same way a cancelled one is: it is unfinished, its record
                // is here, and the only way to finish it is to run it again.
                canCarryOn = !it.active && it.items.any { item ->
                    item.status == BatchStatus.CANCELLED || item.status == BatchStatus.FAILED
                },
                leftOut = skipped,
                saved = it.items.count { item -> item.wrote != null },
                unfinished = it.items.count { item -> item.status != BatchStatus.DONE },
                stopped = it.items.filter { item -> item.status == BatchStatus.FAILED }.map { item -> item.chapterId },
                failedPages = it.items.filter { item -> item.status == BatchStatus.FAILED }
                    .sumOf { item -> runs[item.chapterId]?.failedPages ?: 0 },
                notSaved = it.items.filter { item -> item.status == BatchStatus.DONE && !item.written }
                    .map { item -> item.chapterId },
                // The gate's own reason, read from the run it is holding: the sheet says what the notification says,
                // rather than looking like a batch that is simply working.
                pausedBy = it.items.getOrNull(it.current)?.chapterId?.let { id -> runs[id]?.paused },
                startedAt = it.startedAt,
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /**
     * Whether the cancel is asking first. He asked to be asked every time, so the cancel is a question and not a tap:
     * stop only, or stop and take back what this batch wrote. No answer is remembered, and no answer is assumed.
     *
     * The question lives on the runner rather than here, because the notification's Cancel asks it too, and that one has
     * no view model behind it: the sheet reads the same answer wherever the question came from.
     */
    val cancelAsk: StateFlow<Boolean> = runner.cancelAsked

    fun askCancel() = runner.askCancel()

    /** The question answered with "keep it running": nothing is stopped. */
    fun keepRunning() = runner.keepRunning()

    /**
     * Stops the batch after the page it is on; the chapters already done stay, and the rest can be carried on later.
     * With [removeSaved] it first takes back the chapters this batch wrote, and only those.
     *
     * [startedAt] is the batch the sheet was drawn from. A batch that has ended since is not stopped by this, and
     * neither is the one behind it.
     */
    fun cancelBatch(startedAt: Long, removeSaved: Boolean = false) = runner.cancel(startedAt, removeSaved)

    /** Holds the batch between pages, and lets it go again. */
    fun pauseBatch() = runner.pause()
    fun resumeBatch() = runner.resume()

    /**
     * Carries on a batch that stopped with chapters left, from the first of them.
     *
     * The chapters that stopped are named: a carry-on puts back the cancelled ones on its own, and a chapter whose
     * run ended with a page it could not translate is not one of those. Naming it is what makes this tap do something
     * for a failed chapter instead of bringing the sheet back to the same 100% and the same "done".
     */
    fun carryOnBatch() = runner.carryOn(retry = stoppedChapters())

    /** The chapters of the batch that stopped without finishing: the ones a carry-on has to put back in the queue. */
    private fun stoppedChapters(): List<Long> =
        runner.queue.value?.items?.filter { item -> item.status == BatchStatus.FAILED }?.map { item -> item.chapterId }
            .orEmpty()

    /**
     * Writes the chapters that stopped over pages the engine could not translate, leaving those pages as they are.
     *
     * The Studio already has the answer for a chapter with a bad page: a page he has accepted is not a page that
     * failed, so the run that follows skips it and ends finished, and a finished run is the only kind that is written.
     * This is that answer from the batch's own sheet, so a page the engine refused cannot leave the chapter, and the
     * batch, with no way out of the screen it stopped on.
     */
    fun saveWithFailedPages() = viewModelScope.launch {
        val stopped = runner.queue.value?.items?.filter { item -> item.status == BatchStatus.FAILED }.orEmpty()
        if (stopped.isEmpty()) return@launch
        for (item in stopped) {
            val failed = withContext(Dispatchers.IO) {
                repo.pageList(item.chapterId).filter { page -> page.failed != null }.map { page -> page.id }
            }
            // A chapter that failed at its write and not at a page has nothing to accept: it is simply run again.
            if (failed.isEmpty()) continue
            settings.ignoreStudioPages(item.chapterId, failed.toSet())
            repo.acceptSeamsOnPages(failed.toSet())
            settings.dropProblem { problem -> problem.chapterId == item.chapterId || item.chapterId in problem.chapterIds }
        }
        runner.carryOn(retry = stopped.map { item -> item.chapterId })
    }

    /**
     * Whether putting the batch away is asking first: it still holds chapters that only its record can bring back.
     */
    val dismissAsk = MutableStateFlow(false)

    /**
     * Puts a finished batch away. The problem list keeps whatever it could not finish.
     *
     * A batch that still holds chapters asks first: the record is what knows which chapters were left, where they came
     * from and where they were going, and a batch the app forgets cannot be carried on.
     */
    fun dismissBatch() {
        if (runner.dismiss()) return
        if (runner.queue.value != null) dismissAsk.value = true
    }

    /** The question answered with "put it away anyway": the chapters it did not finish go with the record. */
    fun dismissForGood() {
        dismissAsk.value = false
        runner.dismissForGood()
    }

    /** The question answered with "keep it": nothing is put away, and the batch is where it was. */
    fun keepBatch() { dismissAsk.value = false }
    /**
     * The pre-flight's questions, waiting for the user's word: empty when there is nothing to ask. A batch does not
     * start while this is not empty, and nothing is written until it is answered, which is the point of asking first.
     */
    val gate = MutableStateFlow<List<BatchPreflight.Question>>(emptyList())

    /**
     * What each row on the sheet is set to, by the question's place in the list.
     *
     * Every row starts on the answer it recommends, so a batch can start without him touching a row he agrees with, and
     * only the rows he changes are his answers rather than the sheet's. The list is indexed rather than keyed by the
     * question itself because two rows can be about the same thing in different words.
     */
    val gateAnswers = MutableStateFlow<Map<Int, BatchPreflight.Option?>>(emptyMap())

    /** His answer for one row: the one the row draws as chosen, and the one the run follows. */
    fun answerGate(index: Int, option: BatchPreflight.Option?) {
        gateAnswers.value = gateAnswers.value + (index to option)
    }

    /** The cover pictures the gate offers, and the one he picked; empty and null when there is nothing to choose. */
    val coverChoices = MutableStateFlow<List<CoverCandidate>>(emptyList())
    val chosenCover = MutableStateFlow<CoverPick?>(null)

    /**
     * Whether the cover now in [chosenCover] is one he picked in this visit, rather than a default the app put there.
     *
     * A cover is a file written into his library, so only a picture he chose is written: the remembered cover and the
     * catalogue's best guess are shown in the window as defaults, and neither reaches the folder until he confirms it.
     * A batch started without opening that window writes no cover at all.
     */
    val coverConfirmed = MutableStateFlow(false)

    /**
     * Where the 2 : 3 window sits on the cover he picked, from the cover screen.
     *
     * It is kept beside the pick rather than inside it, because a pick is also remembered between batches and a remembered
     * cover keeps the crop it was written with; the crop for this batch is his choice now.
     */
    val coverCrop = MutableStateFlow(0f to 0f)

    /**
     * The catalogue's covers for this series, and whether the search is still running.
     *
     * They are asked for when the sheet opens rather than when it is drawn, because the answer comes over the network
     * and a sheet that waited for it would open blank on a slow connection.
     */
    val onlineCovers = MutableStateFlow<List<OnlineCover>>(emptyList())
    val onlineLoading = MutableStateFlow(false)

    /** True when he stopped the cover search himself, so the grid says that instead of blaming the catalogue. */
    val onlineStopped = MutableStateFlow(false)

    /** The search in flight, so stopping it stops the work rather than only hiding the spinner. */
    private var onlineJob: kotlinx.coroutines.Job? = null

    /** The series the grid is about, kept so a stopped search can be asked again. */
    private var onlineSeries: SourceSeries? = null
    /** True once a search has answered, so the sheet can tell "nothing found" from "not asked yet". */
    val onlineAsked = MutableStateFlow(false)
    /** False when no catalogue could be reached: the sheet then says it could not check, not that nothing exists. */
    val onlineReached = MutableStateFlow(true)
    /** The name the catalogue was asked about: the series' own, which is what the folder is named after. */
    val onlineQuery = MutableStateFlow("")

    /** The catalogue pictures themselves, decoded once per search and keyed by catalogue id for their tiles. */
    val onlineThumbs = MutableStateFlow<Map<String, android.graphics.Bitmap>>(emptyMap())

    /**
     * The series folder this batch writes into when the gate offered a choice beside a folder that is already there:
     * the " trans" name he picked, or null for the series' own folder. It belongs to the batch, not to settings, so the
     * next batch asks again.
     */
    val chosenFolder = MutableStateFlow<String?>(null)

    /**
     * Which of the two folders this batch writes into, and every statement on the sheet with it.
     *
     * The questions were asked once, about the folder the series already has. Choosing the other one left them
     * describing that folder: a chapter the old folder holds made a new, empty " trans" folder look occupied, the sheet
     * listed the old folder's cover and chapters, and the start button stayed dead because the only selected chapter
     * was skipped as already there. The destination he chose is the one every line, and the button, now come from.
     */
    /** The sheet's way to the setting that lets a batch keep running after he leaves the app. */
    fun openBackgroundSettings() {
        background.openSettings()
    }

    /** "Start anyway": his answer for this visit, and the batch he asked for runs. */
    fun startAnyway() {
        backgroundAnswered = true
        backgroundGate.value = false
        val (series, indexes) = held ?: return
        held = null
        startBatch(series, indexes)
    }

    /** Leaves the question unanswered and the batch unstarted; the next start asks again. */
    fun dismissBackgroundGate() {
        backgroundGate.value = false
        held = null
    }

    fun chooseFolder(folder: String?) {
        chosenFolder.value = folder
        val (series, indexes) = held ?: return
        viewModelScope.launch {
            val now = settings.current()
            val save = withContext(Dispatchers.IO) {
                (saveDestination.ready(now.studioSaveTreeUri, now.studioSaveFormat) as? SaveDestination.Ready.Ok)?.save
            } ?: return@launch
            val chosen = indexes.mapNotNull { series.chapters.getOrNull(it) }
            if (chosen.isEmpty()) return@launch
            // A folder that is not in the save folder yet answers null: nothing is in it, which is what a new one is.
            val dest = save.destination(folder ?: series.name)
            // The cover question is asked again for the folder he just chose. Without it the choice dropped the cover
            // step: on a new, empty folder preflight had nothing to say, the sheet fell back to the folder control and
            // the batch started with no cover screen at all.
            val asked = preflight(chosen, dest) + coverQuestion(series, save, dest)
            gate.value = asked
            gateAnswers.value = asked.mapIndexed { index, question -> index to BatchPreflight.recommended(question) }.toMap()
        }
    }

    /** Where this batch can write when the series already has a folder in the save folder; null when there is no choice. */
    val folderChoice = MutableStateFlow<BatchPreflight.FolderChoice?>(null)

    /** True while the sheet that asks for the background permission is up, before a batch starts. */
    val backgroundGate = MutableStateFlow(false)

    /** "Start anyway" answers for this visit: the device is unchanged and he is not asked again until the app restarts. */
    private var backgroundAnswered = false

    /**
     * Asks the catalogues for this series' covers, once per opening, and fills the grid.
     *
     * Nothing it finds is selected for him. A cover is a file written into his library, and a tile that arrives ticked
     * with the button reading "start with this cover" is a choice he never made; the grid opens with nothing selected.
     * A pick he already made is never overwritten either: the remembered answer is his, and the search only fills the grid.
     */
    /** Pictures a plain image search returned for this series, shown under the catalogues and captioned for what they are. */
    val onlinePictures = MutableStateFlow<List<WebPicture>>(emptyList())

    /** Those pictures, decoded once for their tiles: a tile that fetched its own would hit the network on every draw. */
    val pictureThumbs = MutableStateFlow<Map<String, android.graphics.Bitmap>>(emptyMap())

    private fun searchOnline(series: SourceSeries, fresh: Boolean = false) {
        onlineSeries = series
        onlineQuery.value = series.name
        onlineAsked.value = false
        onlineReached.value = true
        onlineStopped.value = false
        onlineCovers.value = emptyList()
        onlinePictures.value = emptyList()
        pictureThumbs.value = emptyMap()
        onlineLoading.value = true
        // A search asked for again replaces the one before it: two answers writing the same grid left the older search's
        // pictures arriving after the newer one had drawn, and his own stop covered only the search he stopped.
        onlineJob?.cancel()
        onlineJob = viewModelScope.launch {
            val answer = runCatching { online.coversFor(series.name, fresh) }.getOrNull()
            coroutineContext.ensureActive()
            // A failure here is the phone being offline or a catalogue being down, which is not an answer about the
            // series; the sheet is told which of the two happened so it never says "nothing found" for a dead network.
            onlineReached.value = answer?.reached ?: false
            val found = answer?.covers.orEmpty()
            // One tile at a time: each candidate is fetched, its picture printed, and the tile shown the moment it passes
            // the repeat check. Waiting for the whole list would keep the grid empty until the slowest picture arrived, and
            // a picture that fails to arrive leaves no hole - the next candidate takes the place.
            val picker = CoverPicker(OnlineCovers.TILES)
            // The whole answer is walked even after the grid is full, because the sharper copy of a picture already on it
            // can be the one that arrives last: the catalogues serve one artwork at different sizes, and stopping at the
            // sixth tile would keep the small copy whenever the large one came from a catalogue asked later.
            for (cover in found) {
                coroutineContext.ensureActive()
                if (picker.alreadyKnown(cover)) continue
                val bytes = runCatching { online.image(cover.imageUrl) }.getOrNull() ?: continue
                val print = online.coverPrint(cover.imageUrl, bytes)
                val thumb = covers.bitmap(bytes, 200) ?: continue
                // A repeat of a picture already on the grid is not a second tile, but it can be the sharper copy of that
                // picture: his rule is to keep the better one, so the tile it repeats is redrawn in its own place and the
                // grid does not grow. The thumb goes with it, or the tile would show the old picture.
                val offer = picker.offer(cover, print, bytes.size)
                when (offer.verdict) {
                    CoverPicker.Verdict.TAKEN -> {
                        onlineCovers.value = onlineCovers.value + cover
                        onlineThumbs.value = onlineThumbs.value + (cover.key to thumb)
                    }
                    CoverPicker.Verdict.REPLACED -> {
                        val before = onlineCovers.value.getOrNull(offer.index)
                        val tiles = onlineCovers.value.toMutableList()
                        if (offer.index in tiles.indices) tiles[offer.index] = cover
                        onlineCovers.value = tiles
                        onlineThumbs.value = onlineThumbs.value - before?.key.orEmpty() + (cover.key to thumb)
                    }
                    CoverPicker.Verdict.REFUSED -> Unit
                }
            }
            // The last stage: a plain image search, asked only when the catalogues gave nothing to choose from. Its
            // pictures are kept apart from the covers, because a search that matched a name has not found this series.
            coroutineContext.ensureActive()
            onlinePictures.value = if (picker.size == 0) {
                runCatching { online.picturesFor(series.name) }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            pictureThumbs.value = onlinePictures.value.mapNotNull { picture ->
                runCatching { online.image(picture.imageUrl) }.getOrNull()
                    ?.let { bytes -> covers.bitmap(bytes, 200)?.let { picture.imageUrl to it } }
            }.toMap()
            coroutineContext.ensureActive()
            onlineAsked.value = true
            onlineLoading.value = false
            // Nothing here is ticked for him. A cover written into his library is his choice, and a tile that arrives
            // already selected - with the button reading "start with this cover" - is a choice he never made. The grid
            // opens with no cover selected, and the answer to start without one is already on it.
        }
    }

    /**
     * Stops the cover search he started, without losing what had already arrived.
     *
     * A search waits on a catalogue that can take as long as it likes, so it carries its own way out. Stopping keeps the
     * pictures already on screen pickable and leaves the grid able to ask again; it is not the same answer as "the
     * catalogue could not be reached", which would blame the network for a search he chose to end.
     */
    fun cancelCoverSearch() {
        onlineJob?.cancel()
        onlineJob = null
        // Stopping stops the whole chain: the pictures a search would have offered are not fetched after his stop.
        onlinePictures.value = emptyList()
        pictureThumbs.value = emptyMap()
        onlineLoading.value = false
        onlineAsked.value = true
        onlineStopped.value = true
    }

    /** Asks the same series again after a stop, without reopening the sheet. */
    fun searchCoversAgain() {
        val series = onlineSeries ?: return
        // Asking again asks the catalogues again: re-reading what was remembered would show him the same short grid and
        // charge a tap for it.
        searchOnline(series, fresh = true)
    }

    /** Picks a cover, or clears the pick: a second tap on the same picture, and "leave it as it is", both clear it. */
    /** A candidate's picture at the size a tile asks for, for the cover screen the gate shows. */
    suspend fun coverPreview(candidate: CoverCandidate, targetPx: Int): android.graphics.Bitmap? =
        covers.preview(candidate.uri, targetPx)

    fun chooseCover(pick: CoverPick?, biasX: Float = 0f, biasY: Float = 0f) {
        chosenCover.value = pick
        // His tap, or the same tap again to clear it: either way the app now knows this is not a default.
        coverConfirmed.value = pick != null
        coverCrop.value = biasX to biasY
    }

    /** A folder picture as a pick, for the callers that still hold a Uri (the sheet's folder tiles). */
    fun chooseFolderCover(uri: Uri?) = chooseCover(uri?.let { CoverPick.FromFolder(it) })

    /** The chapters waiting behind the gate, in the order the sheet picked them. */
    private var held: Pair<SourceSeries, List<Int>>? = null

    /**
     * The sheet's seam answer for the batch waiting behind the gate.
     *
     * The gate hands the start on rather than ending it, so the answer has to outlive the sheet: held here beside the
     * chapters it belongs to, and read again when the answers come back. Without it a batch that turned the switch on
     * at the sheet and then had a question to answer started with the stored setting instead - the choice was lost at
     * the one point it could not be seen.
     */
    private var heldSeams: Boolean? = null

    /**
     * The copy-in before a batch starts, while it is happening: the series, and how many of its chapters are in. Null
     * when nothing is being copied. Copying a long series takes minutes, so the screen says so and offers a cancel.
     */
    data class Starting(val series: String, val done: Int, val total: Int, val copying: Boolean = false)

    val starting = MutableStateFlow<Starting?>(null)

    /**
     * How many chapters a start could not copy in at all, so nothing ran; null when there is nothing to say.
     *
     * A series whose chapters all opened with no page in them used to start a batch of nothing and say nothing about it,
     * which reads exactly like a batch that worked.
     */
    val nothingToRun = MutableStateFlow<Int?>(null)

    fun clearNothingToRun() { nothingToRun.value = null }

    /**
     * A Start refused because the chapters it was given are already in a batch that is running or waiting its turn.
     *
     * The screen says so rather than closing the way a started batch does: the press did nothing, and a press that does
     * nothing reads as a broken button.
     */
    val startBlocked = MutableStateFlow(false)

    fun clearStartBlocked() { startBlocked.value = false }

    private var startingJob: Job? = null

    /** Whether a start is already in flight: the questions, the copy-in and the batch it leads to are one start. */
    private val startInFlight = StartLatch()

    /**
     * The chapter the copy-in is on right now, so a copy-in that throws can name it.
     *
     * The importer refuses a chapter it can stage no page of - no room on the phone, an archive it cannot open, a file it
     * cannot read - and the folder itself can go away under a copy. Those throw before the runner holds the batch and has
     * a record of its own, so the chapter is kept here to be named on the row that says what happened.
     */
    private var copying: SourceChapter? = null

    /**
     * Stops the start: the questions it is reading, or the copy-in, and the chapters the copy-in already imported are
     * taken back, so nothing is left to tidy up.
     */
    fun cancelStart() {
        startingJob?.cancel()
    }

    /**
     * The chapters a batch could not finish, newest first. They stay until he deals with them: a batch that ends, or is
     * dismissed, leaves work he still has to answer for, so the record is kept apart from the queue.
     */
    val problems = settings.studioProblemsFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Whether the problem list is open; the item that opens it stays on the screen while there is one. */
    val problemsOpen = MutableStateFlow(false)

    /** The wait before a batch the provider refused carries on by itself, or null when nothing is waiting. */
    val autoRetry = runner.autoRetry

    /** Stops the wait and leaves the batch where it is: the problem row is still there, with Try again on it. */
    fun cancelAutoRetry() = runner.cancelAutoRetry()

    fun openProblems() { problemsOpen.value = true }
    fun closeProblems() { problemsOpen.value = false }

    /** Takes a chapter off the list: the chapter stays in the Studio, it is just no longer waiting to be answered. */
    fun dismissProblem(problem: BatchProblem) = viewModelScope.launch {
        settings.dropProblem { it.sameAs(problem) }
    }

    /**
     * Tries a problem again: it comes off the list and the batch runs what it covers. One chapter for a chapter that
     * went wrong on its own (the run resumes at the first page without its translation, so a retry costs the pages that
     * failed, not the whole chapter), and the whole remainder for a batch that stopped on a shared failure, which is
     * what brings those chapters back once the key or the connection is fixed.
     *
     * The remainder is carried on as the batch it already is rather than started as a new one: the new queue a retry
     * used to build had no folder, no sources and none of the gate's answers, so the chapters it ran were written into
     * the series' own folder instead of the one he chose, and the record they came back from was overwritten.
     */
    fun retryProblem(problem: BatchProblem) = viewModelScope.launch {
        val ids = if (problem.chapterIds.isNotEmpty()) problem.chapterIds else listOf(problem.chapterId)
        when (problem.kind) {
            // A stop that was the whole batch's: the batch is still the one he has, so it is carried on from where it
            // stopped, the chapter it stopped on included.
            ProblemKind.RUN_STOPPED, ProblemKind.SAVE_STOPPED -> {
                dismissProblem(problem)
                runner.carryOn(ids)
            }
            // A chapter the copy-in could not bring in has no chapter in the Studio to run again: the copy-in is what
            // has to happen again, and it starts from the series the row names. A row the record made (the batch knew
            // the chapter and the file it came from) is copied back in by the batch that holds it.
            ProblemKind.CHAPTER_COPY_FAILED -> {
                val series = (ui.value as? MihonUi.Chapters)?.series?.takeIf { open ->
                    open.name == problem.series && library.count { it.name == problem.series } <= 1
                }
                val index = series?.chapters?.indexOfFirst { it.name == problem.chapter } ?: -1
                when {
                    problem.chapterId != 0L -> {
                        dismissProblem(problem)
                        runner.retry(ids)
                    }
                    series != null && index >= 0 -> {
                        dismissProblem(problem)
                        startBatch(series, listOf(index))
                    }
                    // Neither the series nor a chapter the record holds: there is nothing here to start. The row stays
                    // rather than dropping itself, because a "Try again" that removes the row and runs nothing is the
                    // one thing this button must not do; opening the series and starting it there is the way back.
                    else -> Unit
                }
            }
            else -> {
                // A chapter that failed on its own runs again as a batch of its own, with the same folder and the same
                // answers. One that is no longer in the Studio cannot: a batch of it would start on nothing, so the row
                // stays for Skip to clear instead of disappearing as though it had been dealt with.
                val live = ids.filter { repo.getChapter(it) != null }
                if (live.isNotEmpty()) {
                    dismissProblem(problem)
                    runner.retry(live)
                }
            }
        }
    }
    /**
     * The problems sheet's folder action: keep the folder the system picker returned as the save folder and run what
     * could not be written into the one before it. A retry without this would write into the same dead folder, which is
     * why the row offers the picker instead of a retry.
     */
    fun repickSaveFolder(problem: BatchProblem, picked: Uri) = viewModelScope.launch {
        settings.setStudioSaveTreeUri(picked.toString())
        readLists.remove(MihonSide.SAVE)
        retryProblem(problem)
    }

    val ui = MutableStateFlow<MihonUi>(MihonUi.Loading)

    /** The picked folder's own name for the screen; null until one is picked. */
    val folder = MutableStateFlow<String?>(null)

    /** Which folder the bar is showing, and so which folder the list below it belongs to. */
    val side = MutableStateFlow(MihonSide.SOURCE)

    /**
     * Both folders' own names, for the bar.
     *
     * They are read on every scan rather than remembered, because either can be changed somewhere else on the phone
     * (a batch that has to ask for a save folder, the picker in this screen) and a bar that names a folder the app no
     * longer holds would be the one place the screen lies.
     */
    val sourceName = MutableStateFlow<String?>(null)
    val saveName = MutableStateFlow<String?>(null)

    /**
     * Whether the picked folder's grant could not be kept across restarts. The folder still reads for this session, so
     * the screen says so beside it instead of refusing the folder it was just given.
     */
    val grantNotKept = MutableStateFlow(false)

    /** The series found by the last scan, so leaving a series returns to the list without scanning again. */
    private var library: List<SourceSeries> = emptyList()
    private var uri: String? = null
    private var job: Job? = null
    private val folderScan = MihonFolderScan()

    private val batchEnd = BatchEndWatch(side = { side.value }, rescan = { refresh() })

    init {
        refresh()
        // A batch that stops is the one moment the save folder's list changes without the user doing anything on this
        // screen: it is read again then, so what he sees is what the batch wrote.
        viewModelScope.launch { runner.queue.collect { batchEnd.onQueue(it?.active) } }
    }

    /**
     * Keeps the folder the system picker returned (read-only) and scans it.
     *
     * The folder is remembered even when Android would not persist the grant. The grant the pick itself carries lasts
     * this session, so the folder can be read right now, and refusing it outright is what a phone showed for every
     * folder it was offered: a message saying a folder it had just taken could not be read, and the pick thrown away so
     * the next attempt started from the same place. [grantNotKept] says the grant did not land, in the screen's words.
     */
    fun adopt(picked: Uri) {
        viewModelScope.launch {
            val grant = withContext(Dispatchers.IO) { folders.adopt(picked) }
            settings.setMihonTreeUri(picked.toString())
            // A different folder is a different list: what the source side held before says nothing about this one.
            readLists.remove(MihonSide.SOURCE)
            grantNotKept.value = !grant.kept
            refresh()
        }
    }

    /**
     * Shows the other folder's list.
     *
     * The list is read again rather than remembered from an earlier visit: a batch may have written chapters since,
     * and this screen is where he checks that it did.
     */
    fun showSide(next: MihonSide) {
        if (side.value == next) return
        side.value = next
        // The list this side last read is shown at once: a tap on the bar is a look at the other folder, not a request to
        // read it again, and the refresh control at the top is where reading again lives. The cache is dropped when the
        // folder it was read from changes (a new pick, a forget, a batch that had to ask for a save folder) and replaced
        // whenever a scan finishes, so it is never a list of a folder the bar no longer names.
        val read = readLists[next]
        if (read != null) {
            job?.cancel()
            library = read.series
            folder.value = read.folderName
            beforeScan = null
            ui.value = if (read.series.isEmpty()) MihonUi.Empty else MihonUi.Library(read.series)
            return
        }
        refresh()
    }

    /** What a side's folder held the last time it was read, and the folder that answer belongs to. */
    private class ReadList(val folderName: String?, val series: List<SourceSeries>)

    private val readLists = mutableMapOf<MihonSide, ReadList>()

    /** Keeps the save folder the system picker returned (read and write) and shows its list. */
    fun adoptSave(picked: Uri) {
        viewModelScope.launch {
            val kept = withContext(Dispatchers.IO) { saveDestination.choose(picked.toString()) }
            if (!kept) {
                ui.value = MihonUi.NeedsFolder(lost = true)
                return@launch
            }
            settings.setStudioSaveTreeUri(picked.toString())
            readLists.remove(MihonSide.SAVE)
            refresh()
        }
    }

    /** Drops the grant and forgets the folder. The folder and everything in it is left untouched. */
    fun forget() {
        val saved = uri
        job?.cancel()
        viewModelScope.launch {
            withContext(Dispatchers.IO) { if (saved != null) folders.forget(saved) }
            settings.setMihonTreeUri(null)
            sourceName.value = null
            readLists.remove(MihonSide.SOURCE)
            uri = null
            library = emptyList()
            folder.value = null
            ui.value = MihonUi.NeedsFolder(lost = false)
        }
    }

    /**
     * Forgets the save folder: the grant is dropped and nothing in the folder is touched.
     *
     * A batch that runs afterwards writes nothing back until another folder is picked, which the bar then says in its
     * own words rather than failing at the end of a chapter.
     */
    fun forgetSave() {
        job?.cancel()
        viewModelScope.launch {
            val saved = settings.settings.first().studioSaveTreeUri
            withContext(Dispatchers.IO) { if (saved != null) folders.forget(saved) }
            settings.setStudioSaveTreeUri(null)
            saveName.value = null
            readLists.remove(MihonSide.SAVE)
            folder.value = null
            ui.value = MihonUi.NeedsFolder(lost = false)
        }
    }

    /** What the screen showed before the scan now running, so a cancel can put it back instead of showing half a folder. */
    private var beforeScan: MihonUi? = null

    /**
     * Stops the scan that is running. Nothing is kept from it: a folder read halfway would show series as missing that
     * the scan simply had not reached, and the list it had before is still the truth about the folder.
     */
    fun cancelScan() {
        if (ui.value !is MihonUi.Scanning) return
        job?.cancel()
        ui.value = afterCancelScan(beforeScan, library)
        beforeScan = null
    }

    /** Scans the remembered folder again; a scan already running is replaced by this one. */
    fun refresh() {
        job?.cancel()
        val pickedSide = side.value
        job = viewModelScope.launch {
            val now = settings.settings.first()
            sourceName.value = now.mihonTreeUri?.let { withContext(Dispatchers.IO) { folders.name(it) } }
            saveName.value = now.studioSaveTreeUri?.let { withContext(Dispatchers.IO) { folders.name(it) } }
            val saved = rootFor(pickedSide, mihonTree = now.mihonTreeUri, saveTree = now.studioSaveTreeUri)
            uri = saved
            if (saved == null) {
                folder.value = null
                ui.value = MihonUi.NeedsFolder(lost = false)
                return@launch
            }
            folder.value = withContext(Dispatchers.IO) { folders.name(saved) }
            if (!withContext(Dispatchers.IO) { folders.granted(saved) }) {
                ui.value = MihonUi.NeedsFolder(lost = true)
                return@launch
            }
            beforeScan = ui.value.takeIf { it !is MihonUi.Scanning && it !is MihonUi.Loading }
            ui.value = MihonUi.Scanning
            ui.value = try {
                // Each series is shown the moment the scan reaches it: a folder of many gigabytes is useful in the first
                // seconds rather than after the last folder has been read. What is published here is what has been found,
                // and the finished list replaces it when the walk ends.
                val streamed = LinkedHashMap<String, SourceSeries>()
                fun publish() {
                    if (ui.value !is MihonUi.Scanning) return
                    val soFar = streamed.values.sortedWith(Comparator { a, b -> NaturalOrder.compare(a.name, b.name) })
                    if (soFar.isNotEmpty()) ui.value = MihonUi.Library(soFar)
                }
                val found = folderScan.read(viewModelScope, pickedSide) { step ->
                    scan.library(Uri.parse(saved), step) { one -> streamed[one.key] = one; publish() }
                }
                if (found == null) {
                    MihonUi.ScanStalled
                } else {
                    library = found
                    readLists[pickedSide] = ReadList(folder.value, found)
                    backfill(pickedSide, found)
                    if (found.isEmpty()) MihonUi.Empty else MihonUi.Library(found)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Throwable, not Exception: an archive the scan reads can take the heap with it, and an Error that
                // nothing here caught left the screen on Scanning with no way out and nothing to report.
                // "The grant is gone" and "the read failed" are different answers, and the screen says which.
                uiForScanFailure(e)
            }
        }
    }

    /** The read of [translatedIn] for the series on screen, so the next series can stop it rather than race it. */
    private var translatedJob: Job? = null

    /** The read of a series' archive counts and ComicInfo files, stopped the same way. */
    private var detailJob: Job? = null

    /** The same read for the whole list, a chapter at a time, so no row stays blank after a scan. */
    private var backfillJob: Job? = null

    /**
     * Fills in the page counts the list pass deliberately left unread.
     *
     * The list is drawn from names and sizes in the first seconds, and then this walks the series behind it: each
     * chapter is indexed one at a time and the list is redrawn as each one lands, so a row fills in rather than staying
     * blank until the end. It stops when the folder is rescanned, when a series is opened (that read takes over for the
     * one on screen) and when the screen goes.
     */
    private fun backfill(side: MihonSide, series: List<SourceSeries>) {
        backfillJob?.cancel()
        if (series.none { !it.pagesKnown }) return
        backfillJob = viewModelScope.launch {
            for (one in series) {
                if (one.pagesKnown) continue
                if ((ui.value as? MihonUi.Chapters)?.series?.key == one.key) continue
                try {
                    scan.detail(one, emit = { partial -> publishDetail(side, partial) })
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // One series whose archives cannot be indexed is one series without counts: the rest still fill in.
                    continue
                }
            }
        }
    }

    /** Puts a series' newly read counts into the list it belongs to, and into the screen when that list is on it. */
    private fun publishDetail(side: MihonSide, series: SourceSeries) {
        val read = readLists[side] ?: return
        val updated = read.series.map { if (it.key == series.key) series else it }
        readLists[side] = ReadList(read.folderName, updated)
        if (this.side.value != side) return
        library = updated
        if (ui.value is MihonUi.Library) ui.value = MihonUi.Library(updated)
    }

    fun open(series: SourceSeries) {
        // The set the last series left is not this one's: a query that answered after the screen had moved on left another
        // series' chapters unticked in this one's sheet, so the batch either skipped them or translated them twice.
        translatedJob?.cancel()
        batchTranslated.value = null
        ui.value = MihonUi.Chapters(series)
        // The list's own backfill stops for this series: the read below is the same work, for the one on screen.
        backfillJob?.cancel()
        backfillJob = null
        // The list pass does not open archives, so a series of them has no page counts yet: they are read here, for this
        // one series, and the chapter list fills in behind the names it already shows.
        detailJob?.cancel()
        if (!series.pagesKnown) detailJob = viewModelScope.launch {
            val full = try {
                scan.detail(series, emit = { partial ->
                    // The chapter list fills in under the names it already shows, one chapter at a time.
                    if ((ui.value as? MihonUi.Chapters)?.series?.uri == series.uri) ui.value = MihonUi.Chapters(partial)
                })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A series whose archives cannot be indexed still lists: the counts stay unread rather than the screen
                // failing on a folder the user can see.
                series
            }
            if ((ui.value as? MihonUi.Chapters)?.series?.uri == series.uri) ui.value = MihonUi.Chapters(full)
        }
        translatedJob = viewModelScope.launch {
            val found = try {
                translatedIn(series)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A library read that fails is not a series the app should die on: every chapter reads as new, which is
                // the same answer as a series the Studio has never seen.
                emptySet()
            }
            // Only for the series the screen is still on: the set is about one series' chapters and no other's.
            if ((ui.value as? MihonUi.Chapters)?.series == series) batchTranslated.value = found
        }
    }

    /**
     * The chapters of the open series the library already holds translated, by index into the series' own chapter list:
     * what the batch sheet leaves unticked, so "ترجمة فصول جديدة" is about the chapters that are actually new.
     *
     * The library is matched the way a batch matches it - the manga whose title is the series' title, then the chapter
     * with the same number - and a chapter it does not hold, or holds with pages still to translate, is not in the set.
     * The answer is read when the series is opened, before anything is copied, so the sheet is honest about the state
     * the batch would start from.
     */
    private suspend fun translatedIn(series: SourceSeries): Set<Int> {
        val title = series.name.trim()
        val manga = repo.allMangas().firstOrNull { it.title.trim().equals(title, ignoreCase = true) } ?: return emptySet()
        val rows = repo.chapters(manga.id).first()
        return series.chapters.mapIndexedNotNull { index, chapter ->
            val number = chapter.number ?: return@mapIndexedNotNull null
            val row = rows.firstOrNull { it.chapter.number == number } ?: return@mapIndexedNotNull null
            if (ChapterTranslation.isTranslated(repo.pageList(row.chapter.id))) index else null
        }.toSet()
    }

    /** Null while the library is being read; an empty result means there are no previously translated chapters. */
    val batchTranslated = MutableStateFlow<Set<Int>?>(null)

    /** Back from a series to the list the last scan found. */
    fun close() {
        // Nothing is going to look at that series' translated set once the list is back: the read is stopped rather than
        // left to write over the next series' answer.
        translatedJob?.cancel()
        translatedJob = null
        detailJob?.cancel()
        detailJob = null
        // Back to the list: the counts it has not read yet are read again behind it.
        if (library.any { !it.pagesKnown }) backfill(side.value, library)
        ui.value = if (library.isEmpty()) MihonUi.Empty else MihonUi.Library(library)
    }

    /**
     * Copies [indexes] of [series]' chapters into the Studio, in numeric order, then starts a batch over them.
     *
     * A chapter is copied in when the batch reaches it rather than all of them up front: a whole series copied into app
     * storage is what a phone short of room cannot hold. A manga with the series' title is reused when the Studio
     * already has one, so translating a series twice does not make two mangas.
     */
    /**
     * Starts a batch. [seams] is the sheet's choice for this run only: it may differ from the stored setting, and it is
     * carried with the batch rather than written back.
     */
    fun startBatch(series: SourceSeries, indexes: List<Int>, seams: Boolean = false) {
        if (indexes.isEmpty()) return
        // Taken before the questions read anything: tapping Start, backing into chapter selection and tapping it again
        // inside that window used to copy every chapter in twice and run the whole series twice on the engine.
        if (!startInFlight.take()) return
        // The sheet comes up before the questions are answered, so it covers the whole start: reading a series' covers
        // walks every chapter's folder, and on a big series that takes as long as the copy-in it leads to.
        starting.value = Starting(series.name, 0, indexes.size)
        launchStart(series) {
            val chosen = indexes.mapNotNull { series.chapters.getOrNull(it) }
            if (chosen.isEmpty()) return@launchStart
            // A batch that already holds these chapters is running or waiting its turn: starting them again would import
            // each of them a second time and pay the engine for every page twice. Refused, and said on the screen.
            if (BatchOverlap.count(series.name, chosen, runner.queue.value, runner.waiting.value) > 0) {
                startBlocked.value = true
                return@launchStart
            }
            startBlocked.value = false
            // A batch stops when he leaves the app unless the phone lets it keep running, and the app cannot promise
            // that for him: asked before anything is copied, with the way to the setting on the same screen.
            if (!backgroundAnswered && !background.mayRunInBackground()) {
                held = series to indexes
                heldSeams = seams
                startInFlight.release()
                backgroundGate.value = true
                return@launchStart
            }
            // Both sides are read before anything is copied or written, so a question about what is already in the
            // folder is asked while the folder is still untouched. The save folder is listed once for all three
            // questions: each of them used to read the same destination for itself, on the thread drawing the screen,
            // and every listing is a binder call per entry.
            val now = settings.current()
            val save = withContext(Dispatchers.IO) {
                (saveDestination.ready(now.studioSaveTreeUri, now.studioSaveFormat) as? SaveDestination.Ready.Ok)?.save
            }
            val destination = save?.destination(series.name)
            val asked = preflight(chosen, destination) + coverQuestion(series, save, destination)
            // Where the batch writes is asked as well when the series already has a folder, even with nothing else to
            // ask: it is a choice he makes for this batch, not a rule the app keeps.
            val where = folderQuestion(series, save, destination)
            if (asked.isNotEmpty() || where != null) {
                held = series to indexes
                heldSeams = seams
                // The observed gate signals must never publish before their selected chapters are available.
                folderChoice.value = where
                gate.value = asked
                gateAnswers.value = asked.mapIndexed { index, question ->
                    index to BatchPreflight.recommended(question)
                }.toMap()
                // The questions hand the start on rather than ending it: the answer runs the batch and takes the latch
                // again. Letting go here is what keeps a gate he walks away from from locking the screen.
                startInFlight.release()
                return@launchStart
            }
            folderChoice.value = null
            runBatch(
                series, chosen, chosenCover.value.takeIf { coverConfirmed.value }, coverCrop.value, chosenFolder.value,
                seams = seams,
            )
        }
    }

    /** What the user chose behind the gate. The gate states what it found; the choice is his. */
    enum class GateChoice { START, CANCEL }

    /**
     * The user's answer to the sheet: run what the rows say, or run nothing at all. Every row already carries its own
     * answer - the recommended one unless he changed it - so there is no longer one answer for all of them.
     */
    fun gateHasChapters(questions: List<BatchPreflight.Question>, answers: Map<Int, BatchPreflight.Option?>): Boolean {
        val (series, indexes) = held ?: return false
        return BatchPreflight.canStart(questions, answers, indexes.mapNotNull { series.chapters.getOrNull(it) })
    }

    fun confirmGate(choice: GateChoice) {
        val (series, indexes) = held ?: return
        held = null
        val seams = heldSeams
        heldSeams = null
        val questions = gate.value
        val answers = gateAnswers.value
        gate.value = emptyList()
        gateAnswers.value = emptyMap()
        folderChoice.value = null
        // A cover he confirmed is written, and so is the one he starts with: pressing a button that says "start with
        // this cover" is the choice, and a remembered cover put back on the screen is his too. The tick he sees and the
        // value the write reads were two different things, so a cover he chose was dropped without a word.
        val cover = chosenCover.value.takeIf { coverConfirmed.value || choice == GateChoice.START }
        val crop = coverCrop.value
        val folder = chosenFolder.value
        cancelCoverSearch()
        onlineSeries = null
        coverChoices.value = emptyList()
        chosenCover.value = null
        coverConfirmed.value = false
        coverCrop.value = 0f to 0f
        chosenFolder.value = null
        if (choice == GateChoice.CANCEL) return
        val chosen = indexes.mapNotNull { series.chapters.getOrNull(it) }
        if (chosen.isEmpty()) return
        // The rows decide which chapters run; a row he did not touch runs the answer it recommends, so nothing here
        // can start on an answer nobody gave.
        val plan = BatchPreflight.plan(questions, questions.indices.map { answers[it] }, chosen)
        if (plan.chapters.isEmpty()) return
        viewModelScope.launch { settings.setStudioCover(series.key, cover?.remembered()) }
        // The answer is the start now, so it takes what the questions let go of: two taps on the sheet are one batch.
        if (!startInFlight.take()) return
        starting.value = Starting(series.name, 0, plan.chapters.size)
        launchStart(series) {
            runBatch(series, plan.chapters, cover, crop, folder, plan.beside, plan.delete, plan.replace, seams)
        }
    }

    /**
     * What the pre-flight has to ask about this series before its batch starts. The destination is read from the
     * folder a batch would write into; with no save folder picked there is nothing there to ask about, and the batch
     * runs without writing back, which is what the save step reports for every chapter anyway.
     */
    /**
     * The cover question, when there is a cover to choose: the save folder holds none for this series, and the series has
     * pictures to offer. The remembered pick is put back on the sheet, so the answer he gave last time is visible rather
     * than silently reapplied.
     */
    private suspend fun coverQuestion(
        series: SourceSeries,
        save: LocalSave?,
        destination: BatchPreflight.Destination?,
    ): List<BatchPreflight.Question> {
        if (save == null) return emptyList()
        val state = destination?.cover
        // Nothing to choose when a cover of someone else's is already there; a borrowed first page is worth offering.
        if (state != null && state != BatchPreflight.CoverState.NONE && state != BatchPreflight.CoverState.BORROWED_FIRST_PAGE) {
            return emptyList()
        }
        val found = covers.of(series)
        coverChoices.value = found
        // The remembered cover is the default, not an override: a cover he picked before the gate opened stays picked.
        if (chosenCover.value == null) {
            chosenCover.value = covers.remembered(settings.studioCover(series.key))?.let { CoverPick.FromFolder(it) }
        }
        // Asked either way: a folder with no cover of its own, and chapters whose first page could not be read, is
        // exactly the case the catalogues are for. Asking nothing there left him with no cover step at all and no word
        // about why. The grid shows what the search finds as it arrives, and says which kind of nothing it was when the
        // catalogues answer with none or cannot be reached.
        searchOnline(series)
        return listOf(BatchPreflight.Question.CoverChoice(found.size))
    }

    private fun preflight(chosen: List<SourceChapter>, destination: BatchPreflight.Destination?): List<BatchPreflight.Question> =
        BatchPreflight.run(chosen, destination).questions

    /**
     * The folder the batch would write into, when the save folder already holds one for this series: the folder that is
     * there, or a new one named "<series> trans" beside it. Null when there is no folder yet, because then there is
     * nothing to choose.
     *
     * A " trans" folder that already holds chapters is read too: the sheet then says it will not write into it instead
     * of merging this batch into work that is already in the library.
     */
    private suspend fun folderQuestion(
        series: SourceSeries,
        save: LocalSave?,
        destination: BatchPreflight.Destination?,
    ): BatchPreflight.FolderChoice? {
        if (save == null || destination == null) return null
        val trans = BatchPreflight.transName(destination.folderName)
        val held = if (save.hasFolder(trans)) save.destination(trans)?.chapters?.size ?: 0 else null
        return BatchPreflight.folderChoice(destination, held)
    }

    /**
     * Picks a save folder for the chapters a batch finished without writing, and writes them.
     *
     * Running with no save folder picked is a real answer - the pages stay in the Studio to be saved later - but the batch
     * used to end every chapter as "done" with nothing written anywhere and no word about it. Those chapters run again as
     * a batch of their own: their pages are already translated, so the run reaches the save step without paying an engine
     * for a page, and each one is written into the folder the picker returned.
     */
    fun saveFinished(picked: Uri) = viewModelScope.launch {
        val ids = progress.value?.notSaved.orEmpty()
        if (ids.isEmpty()) return@launch
        val kept = withContext(Dispatchers.IO) { saveDestination.choose(picked.toString()) }
        if (!kept) {
            ui.value = MihonUi.NeedsFolder(lost = true)
            return@launch
        }
        settings.setStudioSaveTreeUri(picked.toString())
        readLists.remove(MihonSide.SAVE)
        refresh()
        runner.retry(ids)
    }

    /**
     * Runs one start - the questions, the copy-in and the batch - as a single job, and keeps a failure inside it from
     * ending the app.
     *
     * The copy-in runs before the runner holds the queue: it copies each chapter into the Studio and asks the folder for
     * its pages, so the importer's refusals (no room on the phone, an archive it cannot open, a file it cannot read)
     * throw here rather than inside the runner, which has a catch of its own for everything after the hand-off. Without
     * this the exception left the coroutine and took the app with it, and the chapters already copied stayed behind with
     * no record that anything had been started. One row is written instead, naming the chapter the copy-in was on.
     *
     * One job and not two: the Starting sheet's cancel stops this, so the questions a start reads before the copy are
     * covered by the same cancel as the copy itself.
     */
    private fun launchStart(series: SourceSeries, block: suspend () -> Unit) {
        startingJob = viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                // A cancel is the user's, and the copy-in has already taken its chapters back: nothing to record.
                throw e
            } catch (t: Throwable) {
                // The questions read both folders and walk the series' chapters for their covers, so a grant that was
                // revoked, a folder that moved or a card that was taken out throws here rather than answering "no
                // covers", and the screen used to die instead of asking for the folder again. The picker is the way out,
                // which is the answer refresh() already gives for a scan of the same folder.
                if (copying == null || t is SourceGone) ui.value = MihonUi.NeedsFolder(lost = true)
                // A chapter the copy-in could not stage has no other place to be said; a row about the folder would have
                // no chapter to name. The record is all that is left to write here, so a write that fails has nowhere
                // to be reported.
                copying?.let { chapter ->
                    runCatching { runner.recordCopyFailed(series.name, chapter.name, whyCopyFailed(t)) }
                }
            } finally {
                copying = null
                starting.value = null
                // The batch is with the runner from here, or the start failed, or he cancelled it: either way the next
                // one is his to start.
                startInFlight.release()
            }
        }
    }

    /** Why a copy-in threw, in the words the problem row keeps: the importer's own reason, or the exception's name. */
    private fun whyCopyFailed(t: Throwable): String = when (t) {
        is ImportRefused -> t.reason.name
        else -> t::class.simpleName.orEmpty()
    }

    /** Copies the chosen chapters in and starts the batch over them. */
    private suspend fun runBatch(
        series: SourceSeries,
        chosen: List<SourceChapter>,
        cover: CoverPick?,
        crop: Pair<Float, Float>,
        folder: String?,
        beside: List<String> = emptyList(),
        delete: List<String> = emptyList(),
        replace: List<String> = emptyList(),
        /** The sheet's seam answer for this batch: true or false when he set it, null to follow the stored setting. */
        seams: Boolean? = null,
    ) {
        // The rows answered "delete it for good" are carried out before a chapter is copied: a folder that could not be
        // removed stops the batch here, with the problem list naming it, rather than after the work of copying a series.
        if (runner.remove(series.name, delete) != null) return
        starting.value = Starting(series.name, 0, chosen.size)
        // The chapters the copy-in had to leave behind, by the name their source gave them: a chapter that opens and holds
        // no page never reaches the queue, so this is the only place it can be reported.
        val dropped = mutableListOf<SourceChapter>()
        val sources = try {
            copy.into(
                series = series,
                chosen = chosen,
                cover = cover,
                crop = crop,
                folder = folder,
                onProgress = { done, total -> starting.value = Starting(series.name, done, total, copying = true) },
                onSkipped = { leftOut.value = it },
                onDropped = { dropped += it },
                onChapter = { copying = it },
            )
        } finally {
            starting.value = null
        }
        if (dropped.isNotEmpty()) runner.recordUnread(series.name, dropped.map { it.name })
        if (sources.isNotEmpty()) {
            runner.start(
                sources.keys.toList(), folder, sources, sourceSeries = series.uri.toString(),
                beside = beside, replace = replace, seams = seams,
            )
        } else if (dropped.isNotEmpty()) {
            // Nothing was copied, so there is no batch at all: the screen says how many chapters held no page rather than
            // closing as though a batch had started.
            nothingToRun.value = dropped.size
        }
    }

}
