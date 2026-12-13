package com.smnexstudio.panelglass.feature.studio.trash

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.data.repo.TrashDelete
import com.smnexstudio.panelglass.core.data.repo.TrashRestore
import com.smnexstudio.panelglass.core.model.Settings
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** What the trash screen has to say after an action: a restore that worked, or why one could not. */
sealed interface TrashNotice {
    data class Restored(val title: String) : TrashNotice
    data object SeriesGone : TrashNotice
    data object ChapterGone : TrashNotice
    data object SnapshotGone : TrashNotice
    data object PageFilesGone : TrashNotice
    data object DeleteIndexUnreadable : TrashNotice
    data object DeleteFilesStuck : TrashNotice
    data object DeleteIndexNotWritten : TrashNotice

    /** "Empty trash" left files on disk, so the trash is not empty and the screen must not say it is. */
    data object EmptyFilesStuck : TrashNotice

    /** "Empty trash" removed the files but could not save the list, so what the screen lists may be out of date. */
    data object EmptyIndexNotWritten : TrashNotice

    /** Its files could not be moved back, so nothing was put back and it is still in the trash. */
    data object FilesStuck : TrashNotice
}

/**
 * The trash screen: what is in it, what the limits removed since the last visit, and the two things that can be done
 * with an entry. Opening it applies the limits, so what it lists is what is really there.
 */
@HiltViewModel
class TrashViewModel @Inject constructor(
    private val repo: StudioRepository,
    /** Null only for a view model built without the app's settings (a test): the screen then shows the defaults. */
    settings: SettingsRepository? = null,
) : ViewModel() {
    val entries: StateFlow<List<com.smnexstudio.panelglass.core.data.studio.TrashEntry>> = repo.trashEntries
    val sweep: StateFlow<com.smnexstudio.panelglass.core.data.studio.TrashSweep> = repo.lastSweep
    private val _notice = MutableStateFlow<TrashNotice?>(null)
    val notice: StateFlow<TrashNotice?> = _notice.asStateFlow()

    /**
     * How long an entry waits, and how much the trash may hold, as Settings › Studio has them: what a row's "days left"
     * and the swept card's size are counted against. Read here rather than in the screen so a number he changes is the
     * one the list he is looking at was swept by.
     */
    val keepDays: StateFlow<Int> = (settings?.settings ?: flowOf(Settings())).map { it.trashDays }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Settings().trashDays)
    val capBytes: StateFlow<Long> = (settings?.settings ?: flowOf(Settings())).map { it.trashCapMb * 1024L * 1024L }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Settings().trashCapMb * 1024L * 1024L)

    init {
        viewModelScope.launch {
            repo.sweepTrash()
            repo.refreshTrash()
        }
    }

    /** Puts an entry back where it came from; a refused one stays listed with the reason it could not go back. */
    fun restore(id: String) = viewModelScope.launch {
        val title = entries.value.firstOrNull { it.id == id }?.title.orEmpty()
        _notice.value = when (repo.restoreTrashEntry(id)) {
            TrashRestore.DONE -> TrashNotice.Restored(title)
            TrashRestore.SERIES_GONE -> TrashNotice.SeriesGone
            TrashRestore.CHAPTER_GONE -> TrashNotice.ChapterGone
            TrashRestore.SNAPSHOT_GONE -> TrashNotice.SnapshotGone
            TrashRestore.PAGE_FILES_GONE -> TrashNotice.PageFilesGone
            TrashRestore.FILES_STUCK -> TrashNotice.FilesStuck
        }
    }

    fun deleteForever(id: String) = viewModelScope.launch {
        _notice.value = when (repo.deleteTrashEntry(id)) {
            TrashDelete.DONE -> null
            TrashDelete.INDEX_UNREADABLE -> TrashNotice.DeleteIndexUnreadable
            TrashDelete.FILES_STUCK -> TrashNotice.DeleteFilesStuck
            TrashDelete.INDEX_NOT_WRITTEN -> TrashNotice.DeleteIndexNotWritten
        }
    }

    /** "Empty trash": the button says what it actually did, the way "Delete forever" does for one entry. */
    fun empty() = viewModelScope.launch {
        _notice.value = when (repo.emptyTrash()) {
            TrashDelete.DONE -> null
            TrashDelete.INDEX_UNREADABLE -> TrashNotice.DeleteIndexUnreadable
            TrashDelete.FILES_STUCK -> TrashNotice.EmptyFilesStuck
            TrashDelete.INDEX_NOT_WRITTEN -> TrashNotice.EmptyIndexNotWritten
        }
    }

    fun dismiss() {
        _notice.value = null
    }
}
