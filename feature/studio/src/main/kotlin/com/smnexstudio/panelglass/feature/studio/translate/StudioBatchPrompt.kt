package com.smnexstudio.panelglass.feature.studio.translate

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.model.BatchQueue
import com.smnexstudio.panelglass.core.ui.R as UiR
import com.smnexstudio.panelglass.core.ui.numberedString
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the prompt tells the user about the batch the system stopped: which series, which chapter, how far it got. */
data class BatchPromptState(
    val series: String,
    val position: Int,
    val size: Int,
    val pagesDone: Int,
    val pagesTotal: Int,
) {
    companion object {
        /** The prompt's facts for [queue], with the series title read from the chapter it stopped on. */
        fun of(queue: BatchQueue, series: String?): BatchPromptState = BatchPromptState(
            series = series.orEmpty(),
            position = queue.position,
            size = queue.size,
            pagesDone = queue.pagesDone,
            pagesTotal = queue.pagesTotal,
        )
    }
}

/**
 * The question asked when the app opens and a batch was cut short: continue it or leave it. Nothing starts on its own;
 * [check] only asks the runner what it is holding, and the batch moves only when the user answers.
 */
@HiltViewModel
class StudioBatchPromptViewModel @Inject constructor(
    private val runner: StudioBatchRunner,
    private val repo: StudioRepository,
) : ViewModel() {
    private val _prompt = MutableStateFlow<BatchPromptState?>(null)
    val prompt: StateFlow<BatchPromptState?> = _prompt.asStateFlow()

    private var checked = false

    /** Once per process: a rotation asks again only because the batch is still waiting for an answer. */
    fun check() {
        if (checked) return
        checked = true
        viewModelScope.launch {
            val queue = runner.pendingResume() ?: return@launch
            val chapterId = queue.items.getOrNull(queue.current)?.chapterId
            val mangaId = chapterId?.let { repo.getChapter(it)?.mangaId }
            _prompt.value = BatchPromptState.of(queue, mangaId?.let { repo.getManga(it)?.title })
        }
    }

    /** Continue: the batch carries on from where it stopped. */
    fun resume() {
        _prompt.value = null
        runner.resumePending()
    }

    /** Not now: the batch stays where it is, to be picked up again from the studio. */
    fun dismiss() {
        _prompt.value = null
        runner.dismissPending()
    }
}

/** The prompt itself: what stopped, how far it got, and the two answers. No "don't ask again", by the user's rule. */
@Composable
fun BatchResumeDialog(state: BatchPromptState, onContinue: () -> Unit, onNotNow: () -> Unit) {
    AlertDialog(
        onDismissRequest = onNotNow,
        title = { Text(stringResource(UiR.string.batch_resume_title)) },
        text = {
            Text(
                if (state.series.isBlank()) {
                    numberedString(UiR.string.batch_resume_body, state.position, state.size, state.pagesDone, state.pagesTotal)
                } else {
                    numberedString(UiR.string.batch_resume_body_series, state.series, state.position, state.size, state.pagesDone, state.pagesTotal)
                },
            )
        },
        confirmButton = { TextButton(onClick = onContinue) { Text(stringResource(UiR.string.batch_resume_continue)) } },
        dismissButton = { TextButton(onClick = onNotNow) { Text(stringResource(UiR.string.batch_resume_later)) } },
    )
}
