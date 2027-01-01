package com.smnexstudio.panelglass.feature.studio

import com.smnexstudio.panelglass.core.model.Settings
import android.graphics.Bitmap
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.smnexstudio.panelglass.core.ui.widthClass
import com.smnexstudio.panelglass.core.ui.Radii
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.smnexstudio.panelglass.core.model.MangaStatus
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
// Unused today. Kept rather than deleted.
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.smnexstudio.panelglass.core.data.db.ChapterSummary
import com.smnexstudio.panelglass.core.data.repo.GlossaryRepository
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.feature.studio.glossary.AutoGlossaryBuilder
import com.smnexstudio.panelglass.feature.studio.glossary.GlossaryBuildResult
import com.smnexstudio.panelglass.core.data.repo.StudioDeleteRefused
import com.smnexstudio.panelglass.core.model.LegacyTranslations
import com.smnexstudio.panelglass.core.model.BatchStatus
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.ComicInfo
import com.smnexstudio.panelglass.core.model.GlossaryEntry
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.core.ui.ChoiceSheet
import com.smnexstudio.panelglass.core.ui.DeleteRefusedDialog
import com.smnexstudio.panelglass.core.ui.IconTile
import com.smnexstudio.panelglass.core.ui.Jakarta
import com.smnexstudio.panelglass.core.ui.headingFont
import com.smnexstudio.panelglass.core.ui.numberedPlural
import com.smnexstudio.panelglass.core.ui.PrimaryPill
import com.smnexstudio.panelglass.core.ui.bidiIsolated
import com.smnexstudio.panelglass.core.ui.StickerDialog
import com.smnexstudio.panelglass.core.ui.SeriesMemorySheet
import com.smnexstudio.panelglass.core.ui.numberedString
import com.smnexstudio.panelglass.core.ui.LocalAppTheme
import com.smnexstudio.panelglass.core.ui.PanelCard
import com.smnexstudio.panelglass.core.ui.SectionLabel
import com.smnexstudio.panelglass.core.ui.TextAction
import com.smnexstudio.panelglass.core.ui.TokenCard
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.themeBackground
import com.smnexstudio.panelglass.feature.studio.cover.CoverSource
import com.smnexstudio.panelglass.feature.studio.cover.AniListCovers
import com.smnexstudio.panelglass.feature.studio.cover.CoverCandidate
import com.smnexstudio.panelglass.feature.studio.cover.CoverOption
import com.smnexstudio.panelglass.core.data.studio.OnlineCovers
import com.smnexstudio.panelglass.core.data.studio.CoverAnswer
import com.smnexstudio.panelglass.core.data.studio.WebPicture
import com.smnexstudio.panelglass.feature.studio.cover.PICTURE_KEY
import com.smnexstudio.panelglass.feature.studio.cover.CoverScreen
import com.smnexstudio.panelglass.feature.studio.cover.PAGE_KEY
import com.smnexstudio.panelglass.feature.studio.cover.WEB_KEY
import com.smnexstudio.panelglass.feature.studio.cover.WebState
import com.smnexstudio.panelglass.feature.studio.cover.Covers
import com.smnexstudio.panelglass.feature.studio.importer.ImportSource
import dagger.hilt.android.lifecycle.HiltViewModel
import android.net.Uri
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.source.SourceFolders
import com.smnexstudio.panelglass.feature.studio.source.MihonScan
import com.smnexstudio.panelglass.feature.studio.source.SeriesInfoFile
import com.smnexstudio.panelglass.feature.studio.translate.StudioTranslator
import com.smnexstudio.panelglass.feature.studio.source.SourceTree
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject
import com.smnexstudio.panelglass.core.ui.R as UiR

/** What the summary button is doing: translating, or done, or unable to. Null before he taps it. */
sealed interface SummaryText {
    data object Working : SummaryText
    data class Done(val text: String) : SummaryText
    data object Failed : SummaryText
}

/** The manga's cover: the custom one, else the first page of the first chapter; null when there is no page yet. */
data class MangaCover(val file: File?, val custom: Boolean)

@HiltViewModel
class MangaViewModel @Inject constructor(
    private val repo: StudioRepository,
    private val failures: SeriesFailureActions,
    val covers: Covers,
    private val anilist: AniListCovers,
    private val online: OnlineCovers,
    private val folders: SourceFolders,
    private val tree: SourceTree,
    private val scan: MihonScan,
    private val seriesInfo: SeriesInfoFile,
    private val translator: StudioTranslator,
    private val settings: SettingsRepository,
    private val glossary: GlossaryRepository,
    private val glossaryBuild: AutoGlossaryBuilder,
    handle: SavedStateHandle,
) : ViewModel() {
    val mangaId: Long = handle.get<String>("id")?.toLongOrNull() ?: 0L

    /** How long a deleted series waits in the trash, for the delete dialog: it is a setting, so no number is written into it. */
    val trashDays: StateFlow<Int> = settings.settings.map { it.trashDays }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Settings().trashDays)

    val manga: StateFlow<Manga?> = repo.manga(mangaId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /**
     * The series' failed pages, chapter by chapter: what the bar above the chapter list counts and acts on. A page he
     * accepted is not in here, and a page that translated on a later run has left it.
     */
    val seriesFailures: StateFlow<SeriesFailures> = failures.failures(mangaId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SeriesFailures())

    /**
     * Tries the series' unfinished pages again, and only them: the batch is given the chapters that still hold one, and
     * the pages already translated or accepted are skipped by the run itself. With [selected], only those pages.
     */
    fun retryFailed(selected: Set<Long>? = null) = viewModelScope.launch { failures.retry(seriesFailures.value, selected) }

    /** One unit's own retry: a solo call, which is the only way a unit is asked on its own. */
    fun retryUnit(seam: UnfinishedSeam) = viewModelScope.launch { failures.retryUnit(seam) }

    /** One unit accepted as it is, from the list. */
    fun acceptUnit(seam: UnfinishedSeam) = viewModelScope.launch { failures.acceptUnit(seam) }

    /**
     * The sheet's one press for "try again": the ticked units asked one at a time, then the ticked pages' run started.
     *
     * One call, not two launches: the two answers belong to one press and have an order, and a batch started before the
     * unit calls would run beside them.
     */
    fun retrySelected(pages: Set<Long>, units: List<UnfinishedSeam>) =
        viewModelScope.launch { failures.retryAll(seriesFailures.value, units, pages) }

    /** The sheet's one press for "not wanted": the ticked pages accepted and the ticked units answered, then one run. */
    fun ignoreSelected(pages: Set<Long>, units: List<UnfinishedSeam>) =
        viewModelScope.launch { failures.ignoreAll(seriesFailures.value, units, pages) }

    /** Accepts the series' unfinished pages as they are, then runs their chapters so they finish and are written. */
    fun ignoreFailed(selected: Set<Long>? = null) = viewModelScope.launch { failures.ignore(seriesFailures.value, selected) }

    /**
     * Tries [selected] again and accepts the rest of their chapters: the pages he ticked are retried, the other
     * unfinished pages of those same chapters are left as drawn, so the chapters finish and are written.
     */
    fun retryFailedAndIgnoreRest(selected: Set<Long>) =
        viewModelScope.launch { failures.retryAndIgnoreRest(seriesFailures.value, selected) }

    /** A page's image on disk, for the sheet's thumbnail. */
    fun pageFile(rel: String): File = repo.files.file(rel)

    // ---- the series' names and terms -----------------------------------------------------------------

    /** The series' glossary as the sheet lists it: the terms he wrote and the ones the app found, marked automatic. */
    val terms: StateFlow<List<GlossaryEntry>> = glossary.observe(GlossaryEntry.studioKey(mangaId))
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val seriesNotes: StateFlow<String> = glossary.observeNotes(GlossaryEntry.studioKey(mangaId)).map { it.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "")

    /**
     * Writes a term as his: an automatic term he edits becomes his own, so the app's next build leaves it alone.
     */
    fun saveTerm(entry: GlossaryEntry) = viewModelScope.launch {
        glossary.upsert(entry.asHisOwn().copy(seriesKey = GlossaryEntry.studioKey(mangaId)))
    }

    fun deleteTerm(entry: GlossaryEntry) = viewModelScope.launch { glossary.delete(entry) }

    /** Takes the rendering the app proposed for one of his terms: it becomes his, and the proposal goes. */
    fun useSuggestion(entry: GlossaryEntry, offered: String) = viewModelScope.launch {
        glossary.takeSuggestion(GlossaryEntry.studioKey(mangaId), entry, offered)
    }

    fun saveSeriesNotes(text: String) = viewModelScope.launch { glossary.setNotes(GlossaryEntry.studioKey(mangaId), text) }

    /** What the last build answered, for the line under the button; null until he asks for one. */
    val glossaryResult = MutableStateFlow<GlossaryBuildResult?>(null)

    /** Whether a build is running, so the button says so instead of starting a second one. */
    val glossaryBuilding = MutableStateFlow(false)

    /** Asks the engine for the series' automatic glossary now, whatever the last build saw. */
    fun buildGlossary() {
        if (glossaryBuilding.value) return
        viewModelScope.launch {
            glossaryBuilding.value = true
            glossaryResult.value = runCatching { glossaryBuild.build(mangaId) }
                .getOrElse { GlossaryBuildResult.Failed(it.message.orEmpty()) }
            glossaryBuilding.value = false
        }
    }

    /**
     * True once the library has answered and the series is not there. False before the first answer, so a screen that
     * is still loading does not read as a series that is gone.
     */
    val gone: StateFlow<Boolean> = repo.manga(mangaId).map { it == null }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /**
     * The series' own `ComicInfo.xml`, read from the folder when this screen opens: null when the library is not
     * picked, the folder cannot be read, or the series has no file. The screen shows the file's words when it has them
     * and the database copy when it does not, and says which one it is showing.
     */
    val fileInfo = MutableStateFlow<ComicInfo?>(null)

    init {
        viewModelScope.launch {
            val title = manga.first()?.title?.trim().orEmpty()
            if (title.isEmpty()) return@launch
            val saved = settings.settings.first().mihonTreeUri ?: return@launch
            if (!withContext(Dispatchers.IO) { folders.granted(saved) }) return@launch
            val root = runCatching { Uri.parse(saved) }.getOrNull() ?: return@launch
            fileInfo.value = seriesInfo.read(root, title)
        }
    }

    /** The chapter order while a drag is in progress; null otherwise (the database order shows). */
    private val dragOrder = MutableStateFlow<List<Long>?>(null)

    val chapters: StateFlow<List<ChapterSummary>> = combine(repo.chapters(mangaId), dragOrder) { list, order ->
        if (order == null) list else {
            val rank = order.withIndex().associate { (i, id) -> id to i }
            list.sortedBy { rank[it.chapter.id] ?: Int.MAX_VALUE }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * The chapters the last batch was stopped on.
     *
     * Read from the batch record rather than guessed from page counts: a chapter with some pages translated and some not
     * looks the same whether a batch stopped on it or he translated part of it by hand, and a row that called the second
     * one stopped would be saying something untrue about his own work.
     */
    val stoppedChapters: StateFlow<Set<Long>> = settings.studioBatchFlow()
        .map { batch -> batch?.items.orEmpty().filter { it.status == BatchStatus.CANCELLED }.map { it.chapterId }.toSet() }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    val cover: StateFlow<MangaCover> = combine(repo.chapters(mangaId), covers.version) { list, _ ->
        val custom = covers.custom(mangaId)
        MangaCover(custom ?: list.firstNotNullOfOrNull { it.coverFile }?.let(repo.files::file), custom != null)
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MangaCover(null, false))

    /** The picture picked for the cover could not be read. */
    val coverFailed = MutableStateFlow(false)

    /** The cover is in the app but the series folder would not take it: said under the cover, not left silent. */
    val coverNotWritten = MutableStateFlow(false)

    /**
     * The summary in the series' own target language, for the button on the card.
     *
     * Held for this visit only: a translation kept across visits would need somewhere to live in the database, and a
     * summary translated once and never again is not worth a schema change. Null until he asks.
     */
    val summaryTranslation = MutableStateFlow<SummaryText?>(null)

    /** Translates the summary he is reading - the folder's words when the folder has them - into the series' target. */
    fun translateSummary() {
        if (summaryTranslation.value is SummaryText.Working) return
        summaryTranslation.value = SummaryText.Working
        viewModelScope.launch {
            val source = fileInfo.value?.summary?.trim()?.takeIf { it.isNotEmpty() }
                ?: manga.value?.summary?.trim().orEmpty()
            val target = manga.value?.tgtLang
            summaryTranslation.value = if (source.isEmpty() || target == null) {
                SummaryText.Failed
            } else {
                translator.translateText(source, mangaId, target).fold(
                    onSuccess = { SummaryText.Done(it) },
                    onFailure = { SummaryText.Failed },
                )
            }
        }
    }

    /** Other manga a chapter can move to, loaded when the sheet opens. */
    val otherMangas = repo.mangas.map { rows -> rows.map { it.manga }.filter { it.id != mangaId } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun file(rel: String): File = repo.files.file(rel)

    fun move(from: Any, to: Any) {
        val ids = dragOrder.value ?: chapters.value.map { it.chapter.id }
        val a = ids.indexOf(from as Long)
        val b = ids.indexOf(to as Long)
        dragOrder.value = ids.moved(a, b)
    }

    fun drop() {
        val order = dragOrder.value ?: return
        viewModelScope.launch {
            repo.reorderChapters(mangaId, order)
            dragOrder.value = null
        }
    }

    /**
     * The covers the catalogues offer for this series, through the same chain the batch gate uses: AniList first, then
     * MangaDex, then Kitsu, and each one asked only when the one before it left a gap. One screen, one chain: a series
     * opened from the library must not be limited to a catalogue the gate would have moved past.
     */
    suspend fun webCovers(title: String): CoverAnswer = online.coversFor(title)

    /** Pictures from a plain image search, asked only when the catalogues had nothing to give. */
    suspend fun webPictures(title: String): List<WebPicture> = online.picturesFor(title)

    /**
     * The cover screen's online search, held here rather than in the composition so it can be stopped.
     *
     * A search launched from a composable is cancelled only by leaving the screen, which leaves him with a spinner he
     * cannot end while he sits and watches it. Holding the job here gives the screen a cancel that ends the work itself.
     */
    val coverWeb = MutableStateFlow(WebState.Loading)
    val coverWebCovers = MutableStateFlow<List<CoverCandidate>>(emptyList())

    /** Pictures a plain image search returned, kept apart from the covers because they are not covers of this series. */
    val coverWebPictures = MutableStateFlow<List<WebPicture>>(emptyList())
    private var coverSearchJob: Job? = null

    fun startCoverSearch(title: String) {
        coverSearchJob?.cancel()
        coverWeb.value = WebState.Loading
        coverWebCovers.value = emptyList()
        coverWebPictures.value = emptyList()
        coverSearchJob = viewModelScope.launch {
            val answer = runCatching { webCovers(title) }
            val covers = answer.getOrNull()?.covers.orEmpty()
            coverWebCovers.value = covers.mapIndexed { i, cover -> CoverCandidate(i, cover.display, cover.imageUrl) }
            // The last stage only when the catalogues gave nothing to choose from, which is the same rule the gate
            // follows: a named cover always comes first.
            coverWebPictures.value = if (covers.isEmpty()) {
                runCatching { webPictures(title) }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            // Three different answers, said as three: nothing was found, nobody could be reached, or he stopped it.
            coverWeb.value = answer.fold(
                onSuccess = { if (it.covers.isEmpty() && coverWebPictures.value.isEmpty()) WebState.Empty else WebState.Ready },
                onFailure = { WebState.Failed },
            )
            // A chain nobody answered is a failure whatever came back after it, and the screen says so in its own words.
            if (answer.getOrNull()?.reached == false) coverWeb.value = WebState.Failed
        }
    }

    /** Ends the search itself, not just the spinner: the request is cancelled and the row says he stopped it. */
    fun cancelCoverSearch() {
        coverSearchJob?.cancel()
        coverSearchJob = null
        // Stopping stops the whole chain, pictures included: nothing further is asked for a search he ended.
        coverWebPictures.value = emptyList()
        coverWeb.value = WebState.Stopped
    }

    /** The first page of up to three chapters: the three the cover screen offers from the manga itself. */
    suspend fun coverPages(): List<Pair<Chapter, File>> = coverChoices().take(3).mapNotNull { (chapter, pages) ->
        pages.firstOrNull()?.let { chapter to file(it.file) }
    }

    /** Every chapter with its pages, for the cover sheet's page picker. */
    suspend fun coverChoices(): List<Pair<Chapter, List<StudioPage>>> =
        repo.chapterList(mangaId).map { it to repo.pageList(it.id) }.filter { it.second.isNotEmpty() }

    fun saveCover(source: CoverSource, biasX: Float, biasY: Float) = viewModelScope.launch {
        coverFailed.value = !covers.save(mangaId, source, biasX, biasY)
        if (!coverFailed.value) placeCover()
    }

    /**
     * The series in the Mihon library whose folder takes this manga's cover: the one named like the manga, the same
     * match a batch uses to find what it already translated. Null when the library is not picked, cannot be read, or
     * holds no series by that name, which is every case where there is nothing to write into.
     */
    private suspend fun librarySeries(): Uri? {
        val title = manga.value?.title?.trim().orEmpty()
        if (title.isEmpty()) return null
        val saved = withContext(Dispatchers.IO) { settings.settings.first().mihonTreeUri } ?: return null
        if (!withContext(Dispatchers.IO) { folders.granted(saved) }) return null
        val root = runCatching { Uri.parse(saved) }.getOrNull() ?: return null
        val found = withContext(Dispatchers.IO) { runCatching { scan.library(root) }.getOrNull() } ?: return null
        return found.firstOrNull { it.name.trim().equals(title, ignoreCase = true) }?.uri
    }

    /**
     * Puts the cover the user just picked into the series folder, so the picture is the one Mihon shows too. The write
     * needs a grant that can write: when the library's grant is read-only it asks once ([coverWriteAsk]) rather than
     * taking a permission in the background, and a folder that cannot be written leaves the cover where it is, in the
     * app's own storage, which is what the screen already shows.
     */
    private suspend fun placeCover() {
        val series = librarySeries() ?: return
        val saved = withContext(Dispatchers.IO) { settings.settings.first().mihonTreeUri } ?: return
        if (!withContext(Dispatchers.IO) { folders.canWrite(saved) }) {
            coverWriteAsk.value = manga.value?.title.orEmpty()
            return
        }
        writeCover(series)
    }

    /** The app's own copy of the cover, written into the series folder; a folder that refuses keeps the app's copy. */
    private suspend fun writeCover(series: Uri) {
        val bytes = withContext(Dispatchers.IO) {
            covers.file(mangaId).takeIf { it.isFile }?.readBytes()
        } ?: return
        // The folder's own answer is reported: a cover that never landed in Mihon must not look as if it had.
        if (!withContext(Dispatchers.IO) { tree.writeCover(series, bytes) }) coverNotWritten.value = true
    }

    /** The series name while the one ask for the write grant is up; null when it is not. */
    val coverWriteAsk = MutableStateFlow<String?>(null)

    /** The library folder he already picked, so the grant is asked for on that folder rather than a new one. */
    val libraryTree: StateFlow<String?> = settings.settings
        .map { it.mihonTreeUri }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /**
     * He agreed: the write grant is taken on the folder he picked, once, and everything inside it is covered from then
     * on - which is why the pick is checked rather than trusted. The check is on the document path, not on the URI as
     * text: a folder whose name only starts the same way ("Mihon2" beside "Mihon") is not inside the library, and a
     * grant taken on it would leave the cover unwritten with nothing said.
     *
     * The library's own root is never changed from here. A cover is not a reason to make the app read a wider tree,
     * and the root is what the scan, the batch and the "never write inside Mihon's downloads" rule all follow.
     */
    fun allowCoverWrite(picked: Uri) = viewModelScope.launch {
        coverWriteAsk.value = null
        val series = librarySeries() ?: return@launch
        if (!coversSeries(picked, series)) return@launch
        if (withContext(Dispatchers.IO) { folders.adoptWriting(picked) }) writeCover(series)
    }

    /** Whether the tree he picked really holds [document]: same provider, and the document id under the tree's own. */
    private fun coversSeries(tree: Uri, document: Uri): Boolean {
        if (tree.authority != document.authority) return false
        val root = runCatching { android.provider.DocumentsContract.getTreeDocumentId(tree) }.getOrNull() ?: return false
        val doc = runCatching { android.provider.DocumentsContract.getDocumentId(document) }.getOrNull() ?: return false
        return doc == root || doc.startsWith(root.trimEnd('/') + "/")
    }

    /** Not now: nothing is written and the cover stays the app's own copy. */
    fun skipCoverWrite() {
        coverWriteAsk.value = null
    }

    fun autoCover() = viewModelScope.launch { covers.clear(mangaId) }

    fun save(m: Manga) = viewModelScope.launch { repo.updateManga(m) }
    fun save(c: Chapter) = viewModelScope.launch { repo.updateChapter(c) }

    /**
     * The delete the trash refused, or null when the last one went through.
     *
     * The library is untouched when this is set - the repository puts back whatever it had already moved, and refuses
     * before moving anything when the trash's own index cannot be read - so the screen's only job is to say so and
     * leave the series where it is.
     */
    val deleteRefused = MutableStateFlow<StudioDeleteRefused?>(null)

    fun dismissDeleteRefused() { deleteRefused.value = null }

    /** Runs one delete; a refused one is reported instead of finishing the delete or failing the screen silently. */
    private suspend fun delete(block: suspend () -> Unit): Boolean = try {
        block()
        true
    } catch (e: StudioDeleteRefused) {
        deleteRefused.value = e
        false
    }

    fun deleteChapter(c: Chapter) = viewModelScope.launch { delete { repo.deleteChapter(c) } }

    /**
     * Translates the chapter again from its own pages, replacing what is there.
     *
     * The same call the chapter screen's own "again" makes, reachable from the row so a chapter does not have to be
     * opened to be done over. The confirmation is the screen's, not this function's, because the words are the screen's.
     */
    fun retranslate(c: Chapter, choice: LegacyTranslations?) = translator.start(c.id, redo = true, legacyChoice = choice)
    fun deleteManga(then: () -> Unit) = viewModelScope.launch {
        val m = manga.value ?: return@launch
        // Back to the library only once the series really went: a refused delete leaves the screen where it is.
        if (delete { repo.deleteManga(m) }) then()
    }
    fun moveChapter(c: Chapter, to: Manga) = viewModelScope.launch { repo.moveChapter(c.id, to.id) }
}

@Composable
internal fun RemoveSeriesCoverDialog(onDismiss: () -> Unit, onRemove: () -> Unit) {
    ConfirmDialog(
        stringResource(UiR.string.studio_remove_cover_title),
        stringResource(UiR.string.studio_remove_cover_message),
        stringResource(UiR.string.action_delete), onDismiss, onRemove,
    )
}

/**
 * The one ask for writing in the library: the cover he picked goes into the series folder so Mihon shows it too, and
 * the answer is his to give at the picker. No "don't ask again": a folder that keeps its read-only grant simply asks
 * the next time a cover is picked, which is the only moment the permission would be used.
 */
@Composable
internal fun CoverWriteDialog(series: String, onAllow: () -> Unit, onNotNow: () -> Unit) {
    StickerDialog(onNotNow) { CoverWriteAsk(series, onAllow, onNotNow) }
}

/**
 * The ask itself, in the app's own dialog shape, kept as its own composable so a frame can draw it: a dialog is a
 * window of its own and the frame test cannot give it a direction, while this can be drawn inside one.
 */
@Composable
internal fun CoverWriteAsk(series: String, onAllow: () -> Unit, onNotNow: () -> Unit) {
    Text(stringResource(UiR.string.cover_write_title), fontFamily = headingFont(), fontWeight = FontWeight.W800, fontSize = 20.sp, color = Tokens.Ink)
    Spacer(Modifier.height(10.dp))
    Text(numberedString(UiR.string.cover_write_body, series), style = MaterialTheme.typography.bodyMedium, color = Tokens.InkSoft)
    Spacer(Modifier.height(16.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
        TextAction(stringResource(UiR.string.cover_write_later), Tokens.InkSoft, onNotNow)
        Spacer(Modifier.width(8.dp))
        PrimaryPill(stringResource(UiR.string.cover_write_allow), onClick = onAllow)
    }
}

private enum class ChapterAction { RETRANSLATE, EDIT, MOVE, DELETE }

/** Move is only an option once the library is known to have another destination. */
internal fun canMoveChapter(otherMangas: List<Manga>?): Boolean = !otherMangas.isNullOrEmpty()

/** Prefixes that keep a picked candidate's key unambiguous between the catalogue and the manga's own pages. */
/** The sheet's ticked pages as the entry's saved state: a set is not saveable, the ids are. */
private val PickedPagesSaver = listSaver<Set<Long>, Long>(save = { it.toList() }, restore = { it.toSet() })

/** The units he ticked, saved the same way: a unit is picked by its host page and its own id. */
private val PickedUnitsSaver = listSaver<Set<String>, String>(save = { it.toList() }, restore = { it.toSet() })

@Composable
fun MangaScreen(
    onBack: () -> Unit,
    onOpenChapter: (Long) -> Unit,
    onImport: (ImportSource, mangaId: Long) -> Unit,
    onExport: (mangaId: Long) -> Unit,
    onReview: (chapterId: Long, page: Int) -> Unit,
    vm: MangaViewModel = hiltViewModel(),
) {
    val manga by vm.manga.collectAsStateWithLifecycle()
    val chapters by vm.chapters.collectAsStateWithLifecycle()
    val stopped by vm.stoppedChapters.collectAsStateWithLifecycle()
    val failed by vm.seriesFailures.collectAsStateWithLifecycle()
    // The first page each chapter is still missing, by chapter: the row says which page a chapter is waiting for, so
    // the chapter that did not finish is found without opening it.
    val missingPage = remember(failed) {
        failed.pages.groupBy { it.chapterId }.mapValues { (_, pages) -> pages.minOf { it.index + 1 } }
    }
    val cover by vm.cover.collectAsStateWithLifecycle()
    val coverFailed by vm.coverFailed.collectAsStateWithLifecycle()
    val gone by vm.gone.collectAsStateWithLifecycle()
    val coverNotWritten by vm.coverNotWritten.collectAsStateWithLifecycle()
    val coverWriteAsk by vm.coverWriteAsk.collectAsStateWithLifecycle()
    val libraryTree by vm.libraryTree.collectAsStateWithLifecycle()
    // The write grant is the system picker's to give, and it opens on the library folder he already chose: the grant is
    // on that folder as a whole, so what he is doing here is confirming it, not choosing a new one.
    val writeGrant = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { picked ->
        if (picked != null) vm.allowCoverWrite(picked)
    }
    val others by vm.otherMangas.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf(false) }
    // Edits to the series that are not saved yet, kept while the sheet is closed: closing a sheet is a way to look at the
    // page, not a decision to throw away what was typed. Saved or discarded, the draft goes. Chapters edited from this
    // screen keep theirs the same way.
    val sheetDrafts = remember { SheetDrafts<Manga>() }
    val chapterDrafts = remember { SheetDrafts<ChapterDraft>() }
    var changingCover by remember { mutableStateOf(false) }
    var glossaryOpen by remember { mutableStateOf(false) }
    val terms by vm.terms.collectAsStateWithLifecycle()
    val seriesNotes by vm.seriesNotes.collectAsStateWithLifecycle()
    val glossaryResult by vm.glossaryResult.collectAsStateWithLifecycle()
    val buildingGlossary by vm.glossaryBuilding.collectAsStateWithLifecycle()
    var removingCover by remember { mutableStateOf(false) }
    var choosingSource by remember { mutableStateOf(false) }
    var deletingManga by remember { mutableStateOf(false) }
    val trashDays by vm.trashDays.collectAsStateWithLifecycle()
    var menuFor by remember { mutableStateOf<Chapter?>(null) }
    var editingChapter by remember { mutableStateOf<Chapter?>(null) }
    var movingChapter by remember { mutableStateOf<Chapter?>(null) }
    var deletingChapter by remember { mutableStateOf<Chapter?>(null) }
    var retranslatingChapter by remember { mutableStateOf<Chapter?>(null) }
    // The list of unfinished pages, and the pages ticked in it. The selection is page ids: an action from the sheet is
    // about those pages and no others, while the two buttons above it stay about all of them.
    // Saved, not remembered: a page opened from the sheet is a different destination, and this composition goes away
    // while it is up. Coming back, the sheet is open again with the pages he had ticked - and the list where he left it.
    var unfinishedOpen by rememberSaveable { mutableStateOf(false) }
    var unfinishedPicked by rememberSaveable(stateSaver = PickedPagesSaver) { mutableStateOf(emptySet<Long>()) }
    var unfinishedPickedUnits by rememberSaveable(stateSaver = PickedUnitsSaver) { mutableStateOf(emptySet<String>()) }
    val unfinishedList = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    // A page that translated, or that he accepted, is no longer an unfinished page: it leaves the list and the selection
    // with it, so the actions are never about a page the sheet no longer shows.
    LaunchedEffect(failed) {
        val kept = pickedStillUnfinished(unfinishedPicked, failed.pages)
        if (kept.size != unfinishedPicked.size) unfinishedPicked = kept
        // The same for the units: one that got its line, or that he answered, is not an unfinished unit any more.
        val units = failed.units.mapTo(HashSet()) { it.pickKey }
        val keptUnits = unfinishedPickedUnits.filterTo(linkedSetOf()) { it in units }
        if (keptUnits.size != unfinishedPickedUnits.size) unfinishedPickedUnits = keptUnits
    }
    val m = manga
    if (m == null) {
        // The series left the library while its screen was open: say so and leave the way back, rather than a blank
        // screen with nothing on it to press.
        if (gone) RowGone(onBack)
        return
    }

    val grid = rememberLazyGridState()
    val reorder = rememberGridReorder(
        // Remembered: the chapter list re-emits while a batch saves pages, and a fresh List<Long> on every one of
        // those emissions is a map over every chapter of the series, on the frame that draws them.
        grid, keys = remember(chapters) { chapters.map { it.chapter.id } },
        movable = { it is Long }, onMove = vm::move, onDrop = vm::drop,
    )
    val pages = chapters.sumOf { it.pageCount }
    val reviewed = chapters.sumOf { it.reviewedCount }

    Column(Modifier.fillMaxSize().themeBackground(LocalAppTheme.current).hiddenBehindSheet(changingCover)) {
        StudioTopBar("", onBack) {
            IconButton(onClick = { deletingManga = true }) {
                Icon(Icons.Outlined.Delete, contentDescription = stringResource(UiR.string.studio_delete_manga), tint = Tokens.InkSoft)
            }
        }
        // The manga's details: the whole top of the list on a phone, a column of their own beside the chapters on a
        // tablet or a laptop.
        val details: @Composable ColumnScope.() -> Unit = {
            Hero(m, cover, onChangeCover = { changingCover = true })
            if (m.genres.isNotBlank()) Genres(m.genres)
            Stats(chapters.size, pages, reviewed)
            SummaryCard(
                m,
                fromFile = vm.fileInfo.collectAsStateWithLifecycle().value,
                translation = vm.summaryTranslation.collectAsStateWithLifecycle().value,
                onEdit = { editing = true },
                onChangeCover = { changingCover = true },
                onTranslate = vm::translateSummary,
            )
            if (coverFailed) Text(
                stringResource(UiR.string.studio_cover_failed), style = MaterialTheme.typography.bodySmall, color = Tokens.ErrorText,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            if (coverNotWritten) Text(
                stringResource(UiR.string.studio_cover_not_written), style = MaterialTheme.typography.bodySmall, color = Tokens.ErrorText,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BigButton(stringResource(UiR.string.studio_import_chapter), Icons.Outlined.FileDownload, filled = true, modifier = Modifier.weight(1f)) { choosingSource = true }
                BigButton(stringResource(UiR.string.studio_export), Icons.Outlined.FileUpload, filled = false, enabled = pages > 0, modifier = Modifier.weight(1f)) { onExport(m.id) }
            }
            GlossaryActionsRow(
                building = buildingGlossary,
                result = glossaryResult,
                onOpen = { glossaryOpen = true },
                onBuild = { vm.buildGlossary() },
            )
        }
        val chapterList: androidx.compose.foundation.lazy.grid.LazyGridScope.() -> Unit = {
            // The series' failed pages, directly above the chapters they belong to: one count and the two things that can
            // be done with them across the whole series. Above the list rather than beside Import and Export, because
            // those two are about getting chapters in and out and these are about the work already in it.
            item(key = "failed") {
                SeriesFailuresBar(
                    pages = failed.pages.size,
                    units = failed.units.size,
                    onOpen = { unfinishedPicked = emptySet(); unfinishedOpen = true },
                    onRetry = { vm.retryFailed() },
                    onIgnore = { vm.ignoreFailed() },
                )
            }
            item(key = "label") {
                Row(verticalAlignment = Alignment.Bottom) {
                    SectionLabel(stringResource(UiR.string.studio_chapters_section), Modifier.weight(1f))
                    if (chapters.size > 1) Text(
                        stringResource(UiR.string.studio_reorder_hint), style = MaterialTheme.typography.bodySmall, color = Tokens.MutedText,
                        modifier = Modifier.padding(end = 20.dp, bottom = 8.dp),
                    )
                }
            }
            if (chapters.isEmpty()) item(key = "noChapters") {
                Text(stringResource(UiR.string.studio_no_chapters), style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
            }
            items(chapters, key = { it.chapter.id }) { c ->
                Box(reorder.itemModifier(c.chapter.id)) {
                    ChapterRow(
                        c, vm::file, stopped = c.chapter.id in stopped, missingPage = missingPage[c.chapter.id],
                        onOpen = { onOpenChapter(c.chapter.id) }, onMenu = { menuFor = c.chapter },
                    )
                }
            }
        }
        if (widthClass().wide) Row(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
            Column(Modifier.width(440.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) { details() }
            LazyVerticalGrid(
                GridCells.Fixed(1), state = grid, modifier = Modifier.weight(1f).fillMaxHeight().reorderable(reorder),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) { chapterList() }
        } else LazyVerticalGrid(
            GridCells.Fixed(1), state = grid, modifier = Modifier.fillMaxSize().reorderable(reorder),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            item(key = "details") { Column { details() } }
            chapterList()
        }
    }

    if (glossaryOpen) SeriesMemorySheet(
        scope = GlossaryEntry.studioKey(m.id),
        terms = terms,
        notes = seriesNotes,
        onSaveTerm = vm::saveTerm,
        onDeleteTerm = vm::deleteTerm,
        onNotes = vm::saveSeriesNotes,
        onDismiss = { glossaryOpen = false },
        // Taking the suggestion is his press: his term keeps its place, and the offered rendering becomes his own.
        onUseSuggestion = vm::useSuggestion,
    )

    if (unfinishedOpen) UnfinishedPagesSheet(
        failures = failed,
        picked = unfinishedPicked,
        pickedUnits = unfinishedPickedUnits,
        pageFile = vm::pageFile,
        onToggle = { id -> unfinishedPicked = if (id in unfinishedPicked) unfinishedPicked - id else unfinishedPicked + id },
        onToggleUnit = { seam ->
            val key = seam.pickKey
            unfinishedPickedUnits =
                if (key in unfinishedPickedUnits) unfinishedPickedUnits - key else unfinishedPickedUnits + key
        },
        onPickAll = {
            // Both kinds in one press, and both cleared in one press: a list where everything is ticked and one thing is
            // not is a list where "select all" is still the thing to press. A list with only pages in it clears too.
            val all = unfinishedPicked.size == failed.pages.size && unfinishedPickedUnits.size == failed.units.size &&
                (failed.pages.isNotEmpty() || failed.units.isNotEmpty())
            unfinishedPicked = if (all) emptySet() else failed.pages.mapTo(linkedSetOf()) { it.pageId }
            unfinishedPickedUnits = if (all) emptySet() else failed.units.mapTo(linkedSetOf()) { it.pickKey }
        },
        onRetry = {
            vm.retrySelected(unfinishedPicked, failed.units.filter { it.pickKey in unfinishedPickedUnits })
            unfinishedOpen = false
        },
        onIgnore = {
            vm.ignoreSelected(unfinishedPicked, failed.units.filter { it.pickKey in unfinishedPickedUnits })
            unfinishedOpen = false
        },
        onRetryAndIgnoreRest = { vm.retryFailedAndIgnoreRest(unfinishedPicked); unfinishedOpen = false },
        onOpenPage = { chapterId, page -> onReview(chapterId, page) },
        onRetryUnit = vm::retryUnit,
        onAcceptUnit = vm::acceptUnit,
        listState = unfinishedList,
        onDismiss = { unfinishedOpen = false },
    )

    if (changingCover) {
        val title = m.title
        val pages by produceState<List<Pair<Chapter, File>>?>(null) { value = vm.coverPages() }
        val web by vm.coverWeb.collectAsStateWithLifecycle()
        val webCovers by vm.coverWebCovers.collectAsStateWithLifecycle()
        // Opened, the screen asks once; asking again is his tap, not a new key.
        LaunchedEffect(title) { vm.startCoverSearch(title) }
        // The screen is told about pictures, not about files: each candidate carries the key it is picked by and a way
        // to get its picture, so the same screen serves the batch gate, whose folder pages are not Files at all.
        val webOptions = webCovers.map { candidate ->
            CoverOption(
                key = WEB_KEY + candidate.url,
                caption = candidate.title,
                preview = { px -> vm.covers.preview(CoverSource.Web(candidate.url), px) },
            )
        }
        val pageOptions = pages.orEmpty().map { (chapter, file) ->
            CoverOption(
                key = PAGE_KEY + file.absolutePath,
                caption = chapter.numberLabel?.let { stringResource(UiR.string.studio_chapter_short, it) }.orEmpty(),
                // A page's own top edge is where its title sits, so a page starts there; a catalogue cover starts centred.
                biasY = -1f,
                preview = { px -> vm.covers.preview(CoverSource.Page(file), px) },
            )
        }
        val webPictures by vm.coverWebPictures.collectAsStateWithLifecycle()
        val pictureOptions = webPictures.map { picture ->
            CoverOption(
                key = PICTURE_KEY + picture.imageUrl,
                caption = stringResource(UiR.string.studio_cover_picture_caption),
                preview = { px -> vm.covers.preview(CoverSource.Web(picture.imageUrl), px) },
            )
        }
        val startKey = cover.file?.let { PAGE_KEY + it.absolutePath }
        var picked by remember { mutableStateOf(startKey) }
        var bias by remember { mutableStateOf(0f to -1f) }
        CoverScreen(
            web = webOptions,
            webState = web,
            pages = pageOptions,
            pictures = pictureOptions,
            current = picked,
            // The cover it has now is not offered as a choice, but the screen still shows it and the save has something
            // to keep, so opening this screen and closing it changes nothing.
            currentKept = cover.file != null,
            currentPreview = cover.file?.let { f ->
                val of: suspend (Int) -> Bitmap? = { px -> vm.covers.preview(CoverSource.Page(f), px) }
                of
            },
            onPick = { key, bx, by -> picked = key; bias = bx to by },
            onStopSearch = vm::cancelCoverSearch,
            onRetrySearch = { vm.startCoverSearch(title) },
            // Closing the screen ends its search too: a request still running for a screen he has left is work he did
            // not ask to keep paying for.
            onDismiss = { changingCover = false; vm.cancelCoverSearch() },
        ) { ready ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextAction(stringResource(UiR.string.studio_cover_none)) {
                    changingCover = false
                    vm.cancelCoverSearch()
                    if (cover.custom) removingCover = true else vm.autoCover()
                }
                Spacer(Modifier.weight(1f))
                PrimaryPill(
                    stringResource(UiR.string.action_save).uppercase(), letterSpaced = true,
                    enabled = ready,
                    onClick = {
                        val key = picked
                        // Nothing picked and nothing moved: the cover is already this picture, and saving it again would
                        // crop it and encode it a second time for no change at all.
                        if (key == null || (key == startKey && bias == (0f to -1f))) {
                            changingCover = false
                        } else {
                            val source = when {
                                key.startsWith(WEB_KEY) -> CoverSource.Web(key.removePrefix(WEB_KEY))
                                key.startsWith(PICTURE_KEY) -> CoverSource.Web(key.removePrefix(PICTURE_KEY))
                                else -> CoverSource.Page(File(key.removePrefix(PAGE_KEY)))
                            }
                            changingCover = false
                            vm.saveCover(source, bias.first, bias.second)
                        }
                    },
                )
            }
        }
    }
    if (editing) MangaSheet(
        initial = sheetDrafts.shown(m.id, m), saved = m, title = stringResource(UiR.string.studio_edit_manga),
        keepsDraftOnClose = true,
        onDraft = { sheetDrafts.keep(m.id, it) },
        onDiscard = { sheetDrafts.drop(m.id) },
        onDismiss = { editing = false },
    ) { edited, _ -> sheetDrafts.drop(m.id); editing = false; vm.save(edited) }
    if (choosingSource) ImportSourceSheet(onPick = { onImport(it, m.id) }, onDismiss = { choosingSource = false })
    coverWriteAsk?.let { series ->
        CoverWriteDialog(
            series,
            onAllow = { writeGrant.launch(libraryTree?.let { runCatching { Uri.parse(it) }.getOrNull() }) },
            onNotNow = vm::skipCoverWrite,
        )
    }
    if (removingCover) RemoveSeriesCoverDialog(
        onDismiss = { removingCover = false },
        onRemove = vm::autoCover,
    )
    if (deletingManga) ConfirmDialog(
        stringResource(UiR.string.studio_delete_manga),
        numberedString(UiR.string.studio_delete_manga_confirm, numberedPlural(UiR.plurals.studio_trash_keep_days, trashDays, trashDays)),
        stringResource(UiR.string.action_delete), onDismiss = { deletingManga = false },
    ) { vm.deleteManga(onBack) }
    // A delete the trash refused: nothing was deleted, and the dialog is the only thing that says so.
    vm.deleteRefused.collectAsStateWithLifecycle().value?.let { refused ->
        DeleteRefusedDialog(refused.dirs.size, refused.unreadable, onDismiss = vm::dismissDeleteRefused)
    }
    menuFor?.let { c ->
        val labels = mapOf(
            // First, because it is about the chapter's own pages: the rest are about the row.
            ChapterAction.RETRANSLATE to stringResource(UiR.string.studio_retranslate_chapter),
            ChapterAction.EDIT to stringResource(UiR.string.studio_edit_details),
            ChapterAction.MOVE to stringResource(UiR.string.studio_move_to_manga),
            ChapterAction.DELETE to stringResource(UiR.string.studio_delete_chapter),
        )
        ChoiceSheet<ChapterAction?>(
            chapterName(c), ChapterAction.entries.filter { it != ChapterAction.MOVE || canMoveChapter(others) }, null, render = { it?.let(labels::getValue).orEmpty() },
            onPick = { a ->
                when (a) {
                    ChapterAction.RETRANSLATE -> retranslatingChapter = c
                    ChapterAction.EDIT -> editingChapter = c
                    ChapterAction.MOVE -> movingChapter = c
                    ChapterAction.DELETE -> deletingChapter = c
                    null -> Unit
                }
            },
            onDismiss = { menuFor = null },
        )
    }
    editingChapter?.let { c ->
        ChapterSheet(
            initial = c, mangaLang = m.tgtLang,
            draft = chapterDrafts.shownOrNull(c.id),
            onDraft = { chapterDrafts.keep(c.id, it) },
            onDiscard = { chapterDrafts.drop(c.id) },
            onDismiss = { editingChapter = null },
        ) { chapterDrafts.drop(c.id); editingChapter = null; vm.save(it) }
    }
    movingChapter?.let { c ->
        ChoiceSheet<Manga?>(
            stringResource(UiR.string.studio_move_to_manga), others.orEmpty(), null, render = { it?.title.orEmpty() },
            onPick = { to -> to?.let { vm.moveChapter(c, it) } }, onDismiss = { movingChapter = null },
        )
    }
    retranslatingChapter?.let { c ->
        val row = chapters.firstOrNull { it.chapter.id == c.id }
        val chapter = row?.chapter ?: c
        ChapterRetranslateDialog(
            title = stringResource(UiR.string.studio_retranslate_chapter),
            message = stringResource(UiR.string.studio_retranslate_chapter_confirm),
            // What it redoes, said before the question: this chapter, every page of it.
            scope = numberedString(UiR.string.studio_retranslate_chapter_scope, chapterName(chapter)),
            confirm = stringResource(UiR.string.studio_retranslate),
            chapter = chapter,
            onDismiss = { retranslatingChapter = null },
        ) { choice -> vm.retranslate(c, choice) }
    }
    deletingChapter?.let { c ->
        ConfirmDialog(
            stringResource(UiR.string.studio_delete_chapter),
            numberedString(
                UiR.string.studio_delete_chapter_confirm,
                numberedPlural(UiR.plurals.studio_trash_keep_days, trashDays, trashDays),
            ),
            stringResource(UiR.string.action_delete), onDismiss = { deletingChapter = null },
        ) { vm.deleteChapter(c) }
    }
}

/** Cover on the left (with a camera button to change it), the manga's details on the right. */
@Composable
private fun Hero(m: Manga, cover: MangaCover, onChangeCover: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Box(Modifier.size(width = 132.dp, height = 198.dp)) {
            val shape = RoundedCornerShape(14.dp)
            // A shortcut, not a second control: the camera badge is the named one, and two unnamed-or-twice-named
            // targets over the same picture is one more stop for TalkBack and no new answer.
            Box(
                Modifier.matchParentSize().clip(shape).background(Tokens.Border).border(1.dp, Tokens.Border, shape)
                    .clearAndSetSemantics { }.clickable(onClick = onChangeCover),
            ) {
                if (cover.file != null) PageThumb(cover.file, Modifier.matchParentSize(), targetDp = 220)
                else Box(Modifier.matchParentSize(), contentAlignment = Alignment.Center) { IconTile(m.title, size = 56, radius = 14) }
                if (cover.file != null && !cover.custom) Badge(stringResource(UiR.string.studio_cover_page_badge), Modifier.align(Alignment.BottomStart).padding(8.dp))
            }
            Box(
                Modifier.align(Alignment.BottomEnd).padding(6.dp).size(36.dp).clip(CircleShape).background(Tokens.Yellow)
                    .border(2.dp, Tokens.Card, CircleShape).clickable(onClick = onChangeCover),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Outlined.PhotoCamera, contentDescription = stringResource(UiR.string.studio_cover_title), tint = Tokens.Ink, modifier = Modifier.size(18.dp)) }
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(m.title, fontFamily = headingFont(), fontWeight = FontWeight.W800, fontSize = 22.sp, lineHeight = 27.sp, color = Tokens.Ink, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (m.altTitle.isNotBlank()) Text(m.altTitle, fontFamily = headingFont(), fontSize = 14.sp, color = Tokens.InkSoft, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Detail(stringResource(UiR.string.studio_field_author), m.author, names = true)
                Detail(stringResource(UiR.string.studio_field_artist), m.artist, names = true)
                Detail(stringResource(UiR.string.studio_field_status), statusName(m.status), dot = statusColor(m.status))
            }
            Spacer(Modifier.height(12.dp))
            LangChips(m)
        }
    }
}

/**
 * "AUTHOR  qwerty": a small capitalised label beside its value; nothing when the value is blank. With [names],
 * several names (`A, B`) read "A, B": the comma is what tells two names from one long name that wraps.
 */
@Composable
private fun Detail(label: String, value: String, dot: Color? = null, names: Boolean = false) {
    val text = if (names) People.split(value).joinToString(", ") else value.trim()
    if (text.isEmpty()) return
    Row(verticalAlignment = Alignment.Top) {
        Text(
            label.uppercase(), fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 11.sp, letterSpacing = 1.sp,
            color = Tokens.MutedText, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(min = 66.dp).padding(end = 10.dp, top = 3.dp),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (dot != null) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
                Spacer(Modifier.width(6.dp))
            }
            Text(text, fontFamily = Jakarta, fontWeight = FontWeight.W600, fontSize = 15.sp, lineHeight = 20.sp, color = Tokens.Ink, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The status dot: green ongoing, blue completed, orange on hiatus, red cancelled, grey not set. */
@Composable
private fun statusColor(s: MangaStatus): Color = when (s) {
    MangaStatus.ONGOING -> Color(0xFF2E8B57)
    MangaStatus.COMPLETED -> Tokens.SkyDeep
    MangaStatus.HIATUS -> Tokens.Orange
    MangaStatus.CANCELLED -> Tokens.Error
    MangaStatus.UNKNOWN -> Tokens.InkFaint
}

/** `JA → EN`: the source language dark, the target yellow; read out as the full names. */
@Composable
private fun LangChips(m: Manga) {
    val pair = langPair(m)
    Row(Modifier.semantics(mergeDescendants = true) { contentDescription = pair }, verticalAlignment = Alignment.CenterVertically) {
        LangChip(m.srcLang.code.uppercase(), Tokens.Ink, Tokens.Card)
        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, tint = Tokens.InkSoft, modifier = Modifier.padding(horizontal = 8.dp).size(16.dp))
        LangChip(m.tgtLang.code.uppercase(), Tokens.Yellow, Tokens.Ink)
    }
}

@Composable
private fun LangChip(code: String, bg: Color, fg: Color) {
    Text(
        code, fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 13.sp, color = fg,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 12.dp, vertical = 6.dp).clearAndSetSemantics {},
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Genres(genres: String) {
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        genres.split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { g ->
            Text(
                g, fontFamily = Jakarta, fontWeight = FontWeight.W600, fontSize = 12.sp, color = Tokens.Ink,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(Tokens.Ink.copy(alpha = 0.06f))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun Stats(chapters: Int, pages: Int, reviewed: Int) {
    Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
        TokenCard {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(Modifier.fillMaxWidth()) {
                    Stat(chapters.toString(), stringResource(UiR.string.studio_stat_chapters), Modifier.weight(1f))
                    Stat(pages.toString(), stringResource(UiR.string.studio_stat_pages), Modifier.weight(1f))
                    // Built here rather than from a resource: it is two numbers and a slash, and an int's own text is
                    // Western digits in every language, which is what the card wants.
                    Stat("$reviewed/$pages", stringResource(UiR.string.studio_stat_reviewed), Modifier.weight(1f))
                }
                if (pages > 0) ProgressBar(reviewed.toFloat() / pages, Modifier.padding(top = 10.dp), height = 6.dp)
            }
        }
    }
}

@Composable
private fun Stat(value: String, label: String, modifier: Modifier) {
    Column(modifier) {
        Text(value, fontFamily = headingFont(), fontWeight = FontWeight.W800, fontSize = 20.sp, color = Tokens.Ink)
        Text(label, fontFamily = headingFont(), fontSize = 12.sp, color = Tokens.InkSoft)
    }
}

@Composable
internal fun SummaryCard(
    m: Manga,
    fromFile: ComicInfo?,
    translation: SummaryText?,
    onEdit: () -> Unit,
    onChangeCover: () -> Unit,
    onTranslate: () -> Unit,
) {
    Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
        TokenCard {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
                Text(stringResource(UiR.string.studio_field_summary), fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 13.sp, color = Tokens.InkSoft)
                // The folder's file wins over the app's copy: a summary edited outside the app is the newer truth, and
                // the line under it says where the words came from so the difference is never silent.
                val fileSummary = fromFile?.summary?.trim().orEmpty()
                val shown = fileSummary.ifBlank { m.summary }
                Text(
                    // Isolated, so a summary written in Latin inside an Arabic screen keeps its full stop at its own end
                    // instead of letting the paragraph's direction move it to the front of the sentence.
                    bidiIsolated(shown).ifBlank { stringResource(UiR.string.studio_summary_empty) },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (shown.isBlank()) Tokens.MutedText else Tokens.Ink, maxLines = 6, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (fileSummary.isNotBlank()) {
                    Text(
                        stringResource(UiR.string.studio_summary_from_file), fontFamily = Jakarta, fontSize = 11.sp,
                        color = Tokens.MutedText, modifier = Modifier.padding(top = 4.dp),
                    )
                }
                // The translation sits under the words it came from, never in place of them: he asked for the summary
                // in Arabic, not for the original to disappear.
                when (translation) {
                    is SummaryText.Done -> Text(
                        bidiIsolated(translation.text), style = MaterialTheme.typography.bodyMedium, color = Tokens.Ink,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    SummaryText.Working -> Text(
                        stringResource(UiR.string.studio_summary_translating), fontSize = 13.sp, color = Tokens.InkSoft,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    SummaryText.Failed -> Text(
                        stringResource(UiR.string.studio_summary_translate_failed), fontSize = 13.sp, color = Tokens.ErrorText,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    null -> Unit
                }
            }
            Row(Modifier.padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                TextAction(stringResource(UiR.string.studio_edit_details), onClick = onEdit)
                TextAction(stringResource(UiR.string.studio_cover_title), onClick = onChangeCover)
                // Quiet while it works, and gone only for that moment: the row must not move under his thumb.
                if (translation !is SummaryText.Working) {
                    TextAction(stringResource(UiR.string.studio_summary_translate), onClick = onTranslate)
                }
            }
        }
    }
}

/**
 * The series' own wording: the terms the engines are told, and the build that reads them back out of the chapters it has
 * already translated.
 *
 * Internal rather than private so a picture test draws the row on its own, in the width and direction the screen gives
 * it: the two buttons are the whole of what the screen added, and the line under them is what a build answered.
 */
@Composable
internal fun GlossaryActionsRow(building: Boolean, result: GlossaryBuildResult?, onOpen: () -> Unit, onBuild: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        // One above the other rather than side by side: "Build names & terms" was cut to "Build names & ter..." at half
        // the width, and English is not the longest of the sixteen.
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            BigButton(
                stringResource(UiR.string.studio_glossary_open), Icons.Outlined.Translate, filled = false,
                modifier = Modifier.fillMaxWidth(), onClick = onOpen,
            )
            BigButton(
                stringResource(UiR.string.studio_glossary_build), Icons.Outlined.Refresh, filled = false,
                enabled = !building, modifier = Modifier.fillMaxWidth(), onClick = onBuild,
            )
        }
        if (result != null) Text(
            glossaryResultLine(result),
            style = MaterialTheme.typography.bodySmall,
            color = if (result is GlossaryBuildResult.Failed) Tokens.ErrorText else Tokens.InkSoft,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
        )
    }
}

/** What a glossary build answered, in the screen's words rather than the failure's. */
@Composable
private fun glossaryResultLine(result: GlossaryBuildResult): String = when (result) {
    is GlossaryBuildResult.Built -> numberedString(UiR.string.studio_glossary_built, result.added, result.suggested)
    is GlossaryBuildResult.Skipped -> numberedString(UiR.string.studio_glossary_skipped, result.chapters)
    is GlossaryBuildResult.Failed ->
        if (result.reason == AutoGlossaryBuilder.NOT_A_CHAT_MODEL) stringResource(UiR.string.studio_glossary_needs_ai) else result.reason
}

/** A wide button: yellow and filled, or outlined. */
@Composable
private fun BigButton(text: String, icon: ImageVector, filled: Boolean, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    val fg = if (enabled) Tokens.Ink else Tokens.InkFaint
    Row(
        modifier.heightIn(min = 50.dp).clip(shape)
            .then(if (filled) Modifier.background(if (enabled) Tokens.Yellow else Tokens.Border) else Modifier.border(1.5.dp, fg, shape))
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, fontFamily = Jakarta, fontWeight = FontWeight.W800, fontSize = 14.sp, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * The series' unfinished pages: how many there are, the way into the list of them, and the two answers the whole series
 * can give at once.
 *
 * The count is a button of its own - a bordered row the height of a thumb, its number larger than the sentence around it,
 * with an arrow that says there is something behind it - because the list of which pages did not finish is the first
 * thing he asks when the count is not zero. Everything is drawn disabled at zero, so the bar says what the series' state
 * is instead of hiding when there is nothing to do: a screen that grew a row only on a bad day would move the chapter
 * list under his thumb.
 */
@Composable
internal fun SeriesFailuresBar(pages: Int, units: Int, onOpen: () -> Unit, onRetry: () -> Unit, onIgnore: () -> Unit) {
    // A page and a join are two different things to answer, so a bar that holds both says both: one number under a word
    // that says "pages" counted a failed join as a failed page.
    val any = pages + units > 0
    val shape = RoundedCornerShape(Radii.card)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(shape)
                .background(if (any) Tokens.YellowTint else Color.Transparent)
                .border(1.5.dp, if (any) Tokens.Ink else Tokens.Border, shape)
                .clickable(enabled = any, onClick = onOpen)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (any) {
                    if (units == 0) {
                        numberedString(UiR.string.studio_series_failed, pages)
                    } else {
                        stringResource(
                            UiR.string.studio_series_failed_both, pages.toString(), units.toString(),
                        )
                    }
                } else {
                    stringResource(UiR.string.studio_series_failed_none)
                },
                fontFamily = Jakarta, fontWeight = FontWeight.W800, fontSize = 15.sp,
                color = if (any) Tokens.Ink else Tokens.MutedText, modifier = Modifier.weight(1f),
            )
            if (any) Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null, tint = Tokens.Ink,
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            BigButton(
                stringResource(UiR.string.studio_series_retry_failed), Icons.Outlined.Refresh, filled = true,
                enabled = any, modifier = Modifier.weight(1f), onClick = onRetry,
            )
            BigButton(
                stringResource(UiR.string.studio_series_ignore_failed), Icons.Outlined.VisibilityOff, filled = false,
                enabled = any, modifier = Modifier.weight(1f), onClick = onIgnore,
            )
        }
    }
}

@Composable
internal fun ChapterRow(
    c: ChapterSummary,
    file: (String) -> File,
    /** Whether the last batch was stopped on this chapter: the row says so, so he can find it again. */
    stopped: Boolean = false,
    /** The first page of this chapter a run left unfinished, numbered as the chapter screen numbers it; null when none. */
    missingPage: Int? = null,
    onOpen: () -> Unit,
    onMenu: () -> Unit,
) {
    PanelCard(onClick = onOpen) {
        Icon(Icons.Filled.DragIndicator, contentDescription = null, tint = Tokens.InkFaint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Box(Modifier.size(width = 40.dp, height = 56.dp).clip(RoundedCornerShape(6.dp)).background(Tokens.Border)) {
            c.coverFile?.let { PageThumb(file(it), Modifier.matchParentSize(), targetDp = 56) }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(chapterName(c.chapter), fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 15.sp, color = Tokens.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (c.pageCount > 0 && c.reviewedCount == c.pageCount) {
                    Spacer(Modifier.width(6.dp))
                    Box(Modifier.size(18.dp).clip(CircleShape).background(Tokens.Yellow), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Check, contentDescription = stringResource(UiR.string.studio_stat_reviewed), tint = Tokens.Ink, modifier = Modifier.size(12.dp))
                    }
                }
                // A chapter a batch was stopped on says so here, in the list he comes back to: the batch sheet is the only
                // other place that knows, and it is gone once he closes it.
                if (stopped) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        stringResource(UiR.string.studio_chapter_stopped),
                        fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 11.sp, color = Tokens.Error,
                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Tokens.Error.copy(alpha = 0.12f)).padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                // A chapter a run could not finish says which page it is waiting for: the batch is not going to run it
                // again by itself, so this is how he finds it and what the row to press is about.
                if (missingPage != null) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        numberedString(UiR.string.studio_chapter_missing_page, missingPage),
                        fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 11.sp, color = Tokens.Error,
                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Tokens.Error.copy(alpha = 0.12f)).padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            Text(
                numberedPlural(UiR.plurals.studio_pages, c.pageCount, c.pageCount) + " · " +
                    numberedString(UiR.string.studio_reviewed, c.reviewedCount, c.pageCount) +
                    (c.chapter.volume?.let { " · " + numberedString(UiR.string.studio_volume_label, it) } ?: ""),
                fontFamily = Jakarta, fontSize = 12.5.sp, color = Tokens.InkSoft, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (c.pageCount > 0) ProgressBar(c.reviewedCount.toFloat() / c.pageCount, Modifier.padding(top = 6.dp))
        }
        IconButton(onClick = onMenu, modifier = Modifier.size(40.dp)) {
            Icon(Icons.Filled.MoreVert, contentDescription = stringResource(UiR.string.cd_more), tint = Tokens.InkSoft)
        }
    }
}
