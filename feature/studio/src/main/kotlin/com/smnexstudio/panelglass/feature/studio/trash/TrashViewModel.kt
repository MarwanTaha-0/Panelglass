package com.smnexstudio.panelglass.feature.studio.trash

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.data.repo.TrashRestore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** What the trash screen has to say after an action: a restore that worked, or why one could not. */
sealed interface TrashNotice {
    data class Restored(val title: String) : TrashNotice
    data object SeriesGone : TrashNotice
    data object ChapterGone : TrashNotice
    data object SnapshotGone : TrashNotice

    /** Its files could not be moved back, so nothing was put back and it is still in the trash. */
    data object FilesStuck : TrashNotice
}

/**
 * The trash screen: what is in it, what the limits removed since the last visit, and the two things that can be done
 * with an entry. Opening it applies the limits, so what it lists is what is really there.
 */
@HiltViewModel
class TrashViewModel @Inject constructor(private val repo: StudioRepository) : ViewModel() {
    val entries: StateFlow<List<com.smnexstudio.panelglass.core.data.studio.TrashEntry>> = repo.trashEntries
    val sweep: StateFlow<com.smnexstudio.panelglass.core.data.studio.TrashSweep> = repo.lastSweep
    private val _notice = MutableStateFlow<TrashNotice?>(null)
    val notice: StateFlow<TrashNotice?> = _notice.asStateFlow()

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
            TrashRestore.FILES_STUCK -> TrashNotice.FilesStuck
        }
    }

    fun deleteForever(id: String) = viewModelScope.launch {
        repo.deleteTrashEntry(id)
        _notice.value = null
    }

    fun empty() = viewModelScope.launch {
        repo.emptyTrash()
        _notice.value = null
    }

    fun dismiss() {
        _notice.value = null
    }
}
