package com.smnexstudio.panelglass.feature.studio.source

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.ImportTarget
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.ContextMode
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.MangaStatus
import com.smnexstudio.panelglass.core.model.Settings
import com.smnexstudio.panelglass.core.model.SfxMode
import com.smnexstudio.panelglass.feature.studio.importer.StudioImporter
import com.smnexstudio.panelglass.feature.studio.translate.StudioBatchRunner
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import com.smnexstudio.panelglass.core.data.source.SourceFolders
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** What the Mihon screen is showing. */
sealed interface MihonUi {
    data object Loading : MihonUi

    /** No folder picked yet, or the one picked lost its permission ([lost]). */
    data class NeedsFolder(val lost: Boolean) : MihonUi

    data object Scanning : MihonUi

    /** Every series the picked folder holds. */
    data class Library(val series: List<SourceSeries>) : MihonUi

    /** One series and its chapters. */
    data class Chapters(val series: SourceSeries) : MihonUi

    /** The folder holds no series in either layout. */
    data object Empty : MihonUi
}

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
) : ViewModel() {

    /** The settings the batch sheet shows; every row writes straight back through its setter. */
    val current: StateFlow<Settings> = settings.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Settings())

    fun setSfxMode(v: SfxMode) = viewModelScope.launch { settings.setSfxMode(v) }
    fun setContextMode(v: ContextMode) = viewModelScope.launch { settings.setContextMode(v) }
    fun setPatchQuality(v: Int) = viewModelScope.launch { settings.setPatchQuality(v) }
    fun setPagePixelBudget(v: Int) = viewModelScope.launch { settings.setPagePixelBudget(v) }

    /** What a started batch is doing, for the screen to show: null until one starts. */
    val batch get() = runner.queue
    val ui = MutableStateFlow<MihonUi>(MihonUi.Loading)

    /** The picked folder's own name for the screen; null until one is picked. */
    val folder = MutableStateFlow<String?>(null)

    /** The series found by the last scan, so leaving a series returns to the list without scanning again. */
    private var library: List<SourceSeries> = emptyList()
    private var uri: String? = null
    private var job: Job? = null

    init {
        refresh()
    }

    /** Keeps the folder the system picker returned (read-only) and scans it. */
    fun adopt(picked: Uri) {
        viewModelScope.launch {
            val kept = withContext(Dispatchers.IO) { folders.adopt(picked) }
            if (!kept) {
                ui.value = MihonUi.NeedsFolder(lost = true)
                return@launch
            }
            settings.setMihonTreeUri(picked.toString())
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
            uri = null
            library = emptyList()
            folder.value = null
            ui.value = MihonUi.NeedsFolder(lost = false)
        }
    }

    /** Scans the remembered folder again; a scan already running is replaced by this one. */
    fun refresh() {
        job?.cancel()
        job = viewModelScope.launch {
            val saved = settings.settings.first().mihonTreeUri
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
            ui.value = MihonUi.Scanning
            ui.value = try {
                val found = scan.library(Uri.parse(saved))
                library = found
                if (found.isEmpty()) MihonUi.Empty else MihonUi.Library(found)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A folder that was removed, an SD card that is gone: the picker is the way out, as for a lost grant.
                MihonUi.NeedsFolder(lost = true)
            }
        }
    }

    fun open(series: SourceSeries) {
        ui.value = MihonUi.Chapters(series)
    }

    /** Back from a series to the list the last scan found. */
    fun close() {
        ui.value = if (library.isEmpty()) MihonUi.Empty else MihonUi.Library(library)
    }

    /**
     * Copies [indexes] of [series]' chapters into the Studio, in numeric order, then starts a batch over them.
     *
     * A chapter is copied in when the batch reaches it rather than all of them up front: a whole series copied into app
     * storage is what a phone short of room cannot hold. A manga with the series' title is reused when the Studio
     * already has one, so translating a series twice does not make two mangas.
     */
    fun startBatch(series: SourceSeries, indexes: List<Int>) {
        if (indexes.isEmpty()) return
        viewModelScope.launch {
            val chosen = indexes.mapNotNull { series.chapters.getOrNull(it) }
            if (chosen.isEmpty()) return@launch
            val base = settings.settings.first()
            val info = series.info
            val template = Manga(
                title = series.name.trim(),
                altTitle = info?.localizedSeries.orEmpty().trim(),
                summary = info?.summary.orEmpty().trim(),
                author = info?.writer.orEmpty(),
                artist = info?.penciller.orEmpty(),
                genres = info?.genre.orEmpty(),
                status = info?.status ?: MangaStatus.UNKNOWN,
                srcLang = Lang.entries.firstOrNull { info != null && it.code.equals(info.languageIso, ignoreCase = true) } ?: base.defaultSourceLang,
                tgtLang = base.defaultTargetLang,
            )
            val existing = repo.allMangas().firstOrNull { it.title.trim().equals(template.title, ignoreCase = true) }
            var mangaId = existing?.id
            val chapterIds = ArrayList<Long>()
            for (chapter in chosen) {
                val pages = when (chapter.format) {
                    ChapterFormat.FOLDER -> importer.images(scan.pages(chapter)) { _, _ -> }.pages
                    else -> importer.archive(chapter.uri) { _, _ -> }.pages
                }.map { it.page }
                if (pages.isEmpty()) continue
                val row = Chapter(mangaId = 0, number = chapter.number, title = chapter.title)
                val open = mangaId
                val id = if (open == null) {
                    repo.import(ImportTarget.NewManga(template, row), pages).also { mangaId = repo.getChapter(it)?.mangaId }
                } else {
                    repo.import(ImportTarget.NewChapter(open, row), pages)
                }
                chapterIds += id
            }
            if (chapterIds.isNotEmpty()) runner.start(chapterIds)
        }
    }

}
