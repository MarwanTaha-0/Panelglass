package com.smnexstudio.panelglass.feature.studio.translate

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.StudioStage
import com.smnexstudio.panelglass.core.ui.R as UiR
import com.smnexstudio.panelglass.core.ui.numberedString
import com.smnexstudio.panelglass.feature.studio.chapterName
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the prompt tells the user about the run the system stopped: which series, which chapter, how far it got. */
data class RunPromptState(
    val series: String,
    val chapter: Chapter,
    val pagesDone: Int,
    val pagesTotal: Int,
)

/**
 * The question asked when the app opens and a chapter run was cut short: continue it or leave it. Nothing starts on
 * its own; [check] only asks the translator what it is holding, and the run moves only when the user answers.
 *
 * A batch the system stopped has a prompt of its own, and the chapter it was on belongs to that one: this prompt stays
 * quiet while the batch is still waiting, so one run is never offered twice.
 */
@HiltViewModel
class StudioRunPromptViewModel @Inject constructor(
    private val translator: StudioTranslator,
    private val batch: StudioBatchRunner,
    private val repo: StudioRepository,
) : ViewModel() {
    private val _prompt = MutableStateFlow<RunPromptState?>(null)
    val prompt: StateFlow<RunPromptState?> = _prompt.asStateFlow()

    private var checked = false

    /** Once per process: a rotation asks again only because the run is still waiting for an answer. */
    fun check() {
        if (checked) return
        checked = true
        viewModelScope.launch {
            if (batch.waitingForAnswer()) return@launch
            val chapterId = translator.pendingResume() ?: return@launch
            val chapter = repo.getChapter(chapterId) ?: return@launch
            val pages = repo.pageList(chapterId)
            _prompt.value = RunPromptState(
                series = repo.getManga(chapter.mangaId)?.title.orEmpty(),
                chapter = chapter,
                pagesDone = pages.count { StudioStage.TRANSLATED in it.stages },
                pagesTotal = pages.size,
            )
        }
    }

    /** Continue: the run carries on from its first unfinished page. */
    fun resume() {
        _prompt.value = null
        translator.resumePending()
    }

    /** Not now: the chapter stays where it stopped, and the next open asks again. */
    fun dismiss() {
        _prompt.value = null
        translator.dismissPending()
    }
}

/** The prompt itself: what stopped, how far it got, and the two answers. */
@Composable
fun ChapterResumeDialog(state: RunPromptState, onContinue: () -> Unit, onNotNow: () -> Unit) {
    AlertDialog(
        onDismissRequest = onNotNow,
        title = { Text(stringResource(UiR.string.studio_run_resume_title)) },
        text = {
            Text(
                numberedString(
                    UiR.string.studio_run_resume_body, state.series, chapterName(state.chapter),
                    state.pagesDone, state.pagesTotal,
                ),
            )
        },
        confirmButton = { TextButton(onClick = onContinue) { Text(stringResource(UiR.string.batch_resume_continue)) } },
        dismissButton = { TextButton(onClick = onNotNow) { Text(stringResource(UiR.string.batch_resume_later)) } },
    )
}
