package com.smnexstudio.panelglass.feature.studio.source

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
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
) : ViewModel() {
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
}
