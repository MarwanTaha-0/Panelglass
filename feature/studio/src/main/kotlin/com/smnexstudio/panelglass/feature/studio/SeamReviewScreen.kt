package com.smnexstudio.panelglass.feature.studio

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.data.studio.SeamLayers
import com.smnexstudio.panelglass.core.model.SeamRow
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.feature.studio.translate.StudioTranslator
import com.smnexstudio.panelglass.core.ui.Jakarta
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.TextAction
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * What the review screen shows about one seam unit: the two pages it joins, the row that holds its state, and the line
 * it carries when it has one.
 */
data class SeamReview(
    val unit: SeamRow? = null,
    val above: StudioPage? = null,
    val below: StudioPage? = null,
    val source: String = "",
    val target: String = "",
    val loaded: Boolean = false,
)

/**
 * One unit, on its own screen.
 *
 * A unit is not a page - no index, no stages, no regions - so it does not open the page review screen: this is the light
 * one. It shows the element the join cut, the line it carries and the line it was translated into, which two pages it
 * joins, and its state with the reason it has no line; and it carries the same two answers the cell does.
 */
@HiltViewModel
class SeamReviewViewModel @Inject constructor(
    private val repo: StudioRepository,
    private val translator: StudioTranslator,
    handle: SavedStateHandle,
) : ViewModel() {
    private val chapterId: Long = handle.get<String>("chapterId")?.toLongOrNull() ?: 0L
    private val unitId: String = handle.get<String>("unitId").orEmpty()

    private val _state = MutableStateFlow(SeamReview())
    val state: StateFlow<SeamReview> = _state

    init {
        viewModelScope.launch {
            val row = runCatching { repo.seamsOf(chapterId).firstOrNull { it.unitId == unitId } }.getOrNull()
            val above = row?.let { repo.getPage(it.hostPageId) }
            val below = row?.let { repo.getPage(it.belowPageId) }
            // The line lives beside the host page, in the language it was written for: what the export draws, or nothing.
            val layer = above?.let { page ->
                runCatching { SeamLayers(repo.files).read(page.file).firstOrNull { it.id == unitId } }.getOrNull()
            }
            _state.value = SeamReview(
                unit = row, above = above, below = below,
                source = layer?.source ?: row?.sourceText.orEmpty(), target = layer?.target.orEmpty(), loaded = true,
            )
        }
    }

    fun file(rel: String): File = repo.files.file(rel)

    /** The unit's own retry: one call for that unit alone, then the row reads back what came of it. */
    fun retry() {
        val row = _state.value.unit ?: return
        viewModelScope.launch {
            val ok = runCatching { translator.retryUnit(row.hostPageId, row.unitId) }.getOrDefault(false)
            if (ok) refresh(row)
        }
    }

    private suspend fun refresh(row: SeamRow) {
        val latest = runCatching { repo.seamRow(row.hostPageId, row.unitId) }.getOrNull() ?: return
        val above = repo.getPage(latest.hostPageId)
        val layer = above?.let { page ->
            runCatching { SeamLayers(repo.files).read(page.file).firstOrNull { it.id == unitId } }.getOrNull()
        }
        _state.value = _state.value.copy(unit = latest, source = layer?.source ?: latest.sourceText.orEmpty(), target = layer?.target.orEmpty())
    }

    /** He accepts the unit as it is: it leaves the unfinished list, and the export draws nothing across that join. */
    fun accept() {
        val row = _state.value.unit ?: return
        viewModelScope.launch {
            repo.acceptSeam(row.id)
            refresh(row)
        }
    }
}

/**
 * The unit on its own screen: the element the join cut, the two lines, the pair it joins, and its state.
 *
 * The picture zooms and pans under two fingers - the page canvas is bound to the page review's own model and does not
 * come apart, so this one carries its own - and everything else is one column he can read without a bar to hunt in.
 */
@Composable
internal fun SeamReviewScreen(onBack: () -> Unit, vm: SeamReviewViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().background(Tokens.Bg)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(UiR.string.action_cancel), tint = Tokens.Ink)
                }
                Text(
                    stringResource(UiR.string.studio_seam_review_title),
                    fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 16.sp, color = Tokens.Ink,
                    modifier = Modifier.weight(1f),
                )
            }
            if (!state.loaded) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Tokens.Ink) }
                return@Column
            }
            val unit = state.unit
            if (unit == null) {
                Text(
                    stringResource(UiR.string.studio_seam_gone), fontSize = 13.sp, color = Tokens.InkSoft,
                    modifier = Modifier.padding(16.dp),
                )
                return@Column
            }
            ZoomableUnit(
                unit = unit,
                above = state.above?.let { vm.file(it.file) },
                below = state.below?.let { vm.file(it.file) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 220.dp, max = 420.dp).padding(horizontal = 12.dp),
            )
            Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(
                        UiR.string.studio_seam_between, (state.above?.index ?: 0) + 1, (state.below?.index ?: 0) + 1,
                    ),
                    fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 14.sp, color = Tokens.Ink,
                )
                Line(stringResource(UiR.string.studio_seam_source), state.source)
                Line(stringResource(UiR.string.studio_seam_target), state.target.ifBlank { "—" })
                Line(
                    stringResource(UiR.string.studio_seam_state),
                    when {
                        unit.accepted -> stringResource(UiR.string.studio_seam_accepted)
                        unit.failed != null -> unit.failed.orEmpty()
                        else -> stringResource(UiR.string.studio_seam_ready)
                    },
                )
                if (unit.failed != null && !unit.accepted) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TextAction(stringResource(UiR.string.action_retry), onClick = vm::retry)
                        TextAction(stringResource(UiR.string.studio_page_ignore), Tokens.InkSoft, onClick = vm::accept)
                    }
                }
            }
    }
}

@Composable
private fun Line(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, fontSize = 11.sp, color = Tokens.InkSoft, fontFamily = Jakarta, fontWeight = FontWeight.W600)
        Text(value, fontSize = 14.sp, color = Tokens.Ink)
    }
}

/** The unit's crop, under two fingers: pinch to zoom, drag to move, and a double tap to put it back. */
@Composable
private fun ZoomableUnit(unit: SeamRow, above: File?, below: File?, modifier: Modifier = Modifier) {
    var scale by remember(unit.id) { mutableStateOf(1f) }
    var offsetX by remember(unit.id) { mutableStateOf(0f) }
    var offsetY by remember(unit.id) { mutableStateOf(0f) }
    val bitmap by produceState(SeamThumbs.cached(unit, above, below), unit, above, below) {
        value = SeamThumbs.cached(unit, above, below)
            ?: if (above != null && below != null) withContext(Dispatchers.IO) { SeamThumbs.load(unit, above, below, 1024) } else null
    }
    Box(
        modifier.clip(RoundedCornerShape(12.dp)).background(Tokens.SeamTint)
            .pointerInput(unit.id) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scale = (scale * zoom).coerceIn(1f, 6f)
                    offsetX += pan.x
                    offsetY += pan.y
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        bitmap?.let {
            Image(
                it.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    scaleX = scale; scaleY = scale; translationX = offsetX; translationY = offsetY
                },
            )
        } ?: Box(Modifier.size(0.dp))
    }
}
