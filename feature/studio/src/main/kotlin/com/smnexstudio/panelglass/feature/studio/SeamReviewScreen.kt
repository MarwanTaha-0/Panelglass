package com.smnexstudio.panelglass.feature.studio

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.data.studio.SeamLayers
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.SeamRow
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.core.ui.Jakarta
import com.smnexstudio.panelglass.core.ui.TextAction
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.feature.studio.export.PageComposer
import com.smnexstudio.panelglass.feature.studio.translate.StudioTranslator
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * The route argument a unit's id travels in.
 *
 * One name, used by the route that declares it, the builder that writes it and this screen that reads it. Written as a
 * literal in each of the three places it was a mismatch waiting to happen, and it happened: the route declared `unit`,
 * the screen read `unitId`, so the id was always empty, the row lookup found nothing and every unit opened on "gone".
 */
const val SEAM_UNIT_ARG = "unit"

/**
 * The two pages the join sits between, carried in the route beside its id.
 *
 * The list that draws the unit already knows them, and the screen must not go looking for the unit to find out which
 * pages it joins: a unit whose row was pruned by a re-read is still a pair of pages he pressed, and the screen shows
 * that pair rather than nothing.
 */
const val SEAM_HOST_ARG = "host"
const val SEAM_BELOW_ARG = "below"

/**
 * What the review screen shows about one seam unit: the two pages it joins, the row that holds its state, the line it
 * carries, and the two pictures - the pages as they are, and the pages as the export writes them.
 */
data class SeamReview(
    val unit: SeamRow? = null,
    val above: StudioPage? = null,
    val below: StudioPage? = null,
    val source: String = "",
    val target: String = "",
    val before: Bitmap? = null,
    val after: Bitmap? = null,
    val composing: Boolean = false,
    /**
     * The unit changed under the screen: the row it was opened with is not in the chapter any more, because a run read
     * the pages again, or because the row that answered to that id belongs to another chapter. What is drawn is the pair
     * the list named and the sentence that says so - no line, because the row that made the line this unit's is gone -
     * and never "not found".
     */
    val changed: Boolean = false,
    val loaded: Boolean = false,
)

/**
 * What the screen shows before any picture is drawn: the unit the list pressed, or the honest state it is in when the
 * row is gone.
 *
 * The pair comes from the route, not from a search by the unit's id: the list that drew the row knew which pages it
 * joined, and a re-read that pruned the row leaves those pages exactly where they were. When the row is still there it
 * is the row, as it is now; when it is not, the screen says the unit changed instead of saying it was never there.
 */
internal suspend fun seamReviewOf(
    repo: StudioRepository, chapterId: Long, hostPageId: Long, belowPageId: Long, unitId: String,
): SeamReview {
    val hostPage = runCatching { repo.getPage(hostPageId) }.getOrNull()
    // The row is this screen's only when its host page is in the chapter the screen was opened for: a unit id is unique
    // per host page, and a page that moved to another chapter is not the unit this chapter's list pressed.
    val row = runCatching { repo.seamRow(hostPageId, unitId) }.getOrNull()
        ?.takeIf { hostPage != null && hostPage.chapterId == chapterId }
    val above = hostPage
    val below = runCatching { repo.getPage(row?.belowPageId ?: belowPageId) }.getOrNull()
    // The line lives beside the host page, in the language it was written for: what the export draws, or nothing. It is
    // only this unit's line while the row is: a file beside a page whose row was refused is not the unit on this screen.
    val layer = if (row == null) {
        null
    } else {
        above?.let { page ->
            runCatching { SeamLayers(repo.files).read(page.file).firstOrNull { it.id == unitId } }.getOrNull()
        }
    }
    return SeamReview(
        unit = row, above = above, below = below,
        source = if (row == null) "" else layer?.source ?: row.sourceText.orEmpty(),
        target = if (row == null) "" else layer?.target.orEmpty(),
        changed = row == null, loaded = true,
    )
}

/**
 * One unit, on its own screen.
 *
 * A unit is not a page - no index, no stages, no regions - so it does not open the page review screen: this is the light
 * one. It shows the element the join cut, the line it carries and the line it was translated into, which two pages it
 * joins, and its state with the reason it has no line; and it shows the join twice, as it is and as the export writes it,
 * because that second picture is the only honest answer to "will this line land where the bubble is".
 */
@HiltViewModel
class SeamReviewViewModel @Inject constructor(
    private val repo: StudioRepository,
    private val translator: StudioTranslator,
    private val composer: PageComposer,
    @ApplicationContext private val context: Context,
    handle: SavedStateHandle,
) : ViewModel() {
    private val chapterId: Long = handle.get<String>("chapterId")?.toLongOrNull() ?: 0L
    private val unitId: String = handle.get<String>(SEAM_UNIT_ARG).orEmpty()
    private val hostPageId: Long = handle.get<String>(SEAM_HOST_ARG)?.toLongOrNull() ?: 0L
    private val belowPageId: Long = handle.get<String>(SEAM_BELOW_ARG)?.toLongOrNull() ?: 0L

    private val _state = MutableStateFlow(SeamReview())
    val state: StateFlow<SeamReview> = _state

    init {
        viewModelScope.launch {
            val review = seamReviewOf(repo, chapterId, hostPageId, belowPageId, unitId)
            _state.value = review
            val row = review.unit
            if (row != null) pictures(row, review.above, review.below)
        }
    }

    fun file(rel: String): File = repo.files.file(rel)

    /** The language the chapter is exported in, which is the language the export draws this unit's line in. */
    private suspend fun exportLang(): Lang {
        val chapter = runCatching { repo.getChapter(chapterId) }.getOrNull()
        val manga = chapter?.let { runCatching { repo.getManga(it.mangaId) }.getOrNull() }
        return chapter?.language ?: manga?.tgtLang ?: Lang.EN
    }

    /**
     * The two pictures: the join as the pages are, and the join as the export writes it.
     *
     * The second is the composer's own output - the same pages, the same renderer, the same strip on each page's edge -
     * cropped to the unit's box. It is composed off the main thread and it is the slow half of this screen, so the screen
     * says it is working rather than showing the "before" as if it were the answer.
     */
    private suspend fun pictures(row: SeamRow, above: StudioPage?, below: StudioPage?) {
        val tgt = exportLang()
        val aboveFile = above?.let { file(it.file) }
        val belowFile = below?.let { file(it.file) }
        // The unit's own layer, read once for both pictures: its balloon's columns and its outline are what the crop is
        // cut to, so the two pictures are cut to the same box.
        val layer = above?.let { page ->
            runCatching { SeamLayers(repo.files).read(page.file).firstOrNull { it.id == row.unitId } }.getOrNull()
        }
        val before = withContext(Dispatchers.IO) {
            if (aboveFile == null || belowFile == null) null
            else SeamThumbs.load(row, aboveFile, belowFile, REVIEW_PX, layer)
        }
        _state.value = _state.value.copy(before = before, composing = true)
        val after = withContext(Dispatchers.IO) {
            runCatching {
                SeamPreviews.load(
                    row, above, below, tgt, REVIEW_PX, composer, File(context.cacheDir, "seam-preview"),
                    aboveStamp = above?.let { stampOf(it) }.orEmpty(), belowStamp = below?.let { stampOf(it) }.orEmpty(),
                    layer = layer,
                )
            }.getOrNull()
        }
        _state.value = _state.value.copy(after = after, composing = false)
    }

    /** A page as the disk has it now: a page rewritten in place is a new picture, and this is what says so. */
    private fun stampOf(page: StudioPage): String =
        "${page.id}@${page.file}@${runCatching { file(page.file).lastModified() }.getOrDefault(0L)}@${page.stages.size}@${page.failed}"

    /** The unit's own retry: one call for that unit alone, then the row and both pictures read back what came of it. */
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
        val below = repo.getPage(latest.belowPageId)
        val layer = above?.let { page ->
            runCatching { SeamLayers(repo.files).read(page.file).firstOrNull { it.id == unitId } }.getOrNull()
        }
        _state.value = _state.value.copy(
            unit = latest, above = above, below = below,
            source = layer?.source ?: latest.sourceText.orEmpty(), target = layer?.target.orEmpty(),
        )
        pictures(latest, above, below)
    }

    /**
     * He takes the ignore back: the join is the chapter's again, and the next run builds it.
     *
     * The answer is the only one on this screen he can undo - an acceptance is a page's answer and belongs to the page's
     * own sheet - so it is the one the screen offers back.
     */
    fun unignore() {
        val row = _state.value.unit ?: return
        viewModelScope.launch {
            repo.unignoreSeam(row.id)
            refresh(row)
        }
    }

    /**
     * He says the join is not wanted: it leaves the unfinished list, the export leaves both pages as they are, and the
     * run does not build it again in this chapter. The answer is stored, not one export's flag.
     */
    fun ignore() {
        val row = _state.value.unit ?: return
        viewModelScope.launch {
            repo.ignoreSeam(row.id)
            refresh(row)
        }
    }

    private companion object {
        /** The picture's width on this screen: the crop is decoded for it and no finer. */
        const val REVIEW_PX = 1080
    }
}

/**
 * The unit on its own screen: the join twice - as it is, and as the export writes it - then the two lines, the pair it
 * joins, and its state with the reason it has no line.
 *
 * The picture zooms and pans under two fingers; the page canvas is bound to the page review's own model and does not come
 * apart, so this one carries its own.
 */
@Composable
fun SeamReviewScreen(onBack: () -> Unit, vm: SeamReviewViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    SeamReviewContent(
        state, onBack = onBack, onRetry = vm::retry, onIgnore = vm::ignore, onUnignore = vm::unignore,
    )
}

/**
 * A unit whose row is gone: the pair it joined, the line the file still holds, and the one honest sentence about it.
 *
 * There is nothing to answer here - the row that carried its state is not in the chapter any more - so the two answers
 * are not drawn at all rather than drawn dead.
 */
@Composable
private fun ChangedUnit(state: SeamReview) {
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            stringResource(UiR.string.studio_seam_changed), fontSize = 13.sp, color = Tokens.Ink,
            fontFamily = Jakarta, fontWeight = FontWeight.W600,
        )
        val above = state.above
        val below = state.below
        if (above != null && below != null) {
            Text(
                stringResource(UiR.string.studio_seam_between, (above.index + 1).toString(), (below.index + 1).toString()),
                fontSize = 13.sp, color = Tokens.InkSoft,
            )
        } else {
            // One page of the pair is gone, or both: there is no pair left to name, and a number made up for the missing
            // one would be a page he never pressed.
            Text(stringResource(UiR.string.studio_seam_gone), fontSize = 13.sp, color = Tokens.InkSoft)
        }
        if (state.source.isNotBlank()) {
            Text(state.source, fontSize = 14.sp, color = Tokens.Ink, style = TextStyle(textDirection = TextDirection.Content))
        }
    }
}

/**
 * The screen without its model: the unit, the two pictures and the two answers, drawn from [state] alone.
 *
 * Kept apart from the model so the same drawing can be captured and looked at, which is the only way a picture that is
 * meant to be read is checked at all.
 */
@Composable
internal fun SeamReviewContent(
    state: SeamReview,
    onBack: () -> Unit,
    onRetry: () -> Unit = {},
    onIgnore: () -> Unit = {},
    onUnignore: () -> Unit = {},
    /** Which picture opens: the export's, because that is the question the screen was opened to answer. */
    startOnAfter: Boolean = true,
) {
    var showAfter by remember { mutableStateOf(startOnAfter) }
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
            // The row the list pressed is gone - a run read the pages again - so the screen shows the pair he pressed and
            // says what happened, rather than a screen that says the unit was never there.
            ChangedUnit(state)
            return@Column
        }
        // The two pictures as a choice rather than as two half-width pictures: the join is one element, and what changes
        // between the two is whether the line is on it.
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PictureTab(stringResource(UiR.string.studio_seam_before), !showAfter) { showAfter = false }
            PictureTab(stringResource(UiR.string.studio_seam_after), showAfter) { showAfter = true }
        }
        // The picture keeps its own shape: a fixed 220..420dp box letterboxed a crop that is wide and short, and the
        // lettering was squeezed into a band of the space it had. The width is the screen's, the height follows the
        // image's own aspect, and the cap is only there so a very tall element does not take the screen.
        val shown = if (showAfter) state.after else state.before
        val aspect = if (shown != null && shown.height > 0) shown.width.toFloat() / shown.height else 1f
        Box(Modifier.fillMaxWidth().heightIn(max = 420.dp).padding(12.dp)) {
            ZoomableUnit(
                unit = unit,
                bitmap = shown,
                composing = showAfter && state.composing,
                modifier = Modifier.fillMaxWidth().aspectRatio(aspect).align(Alignment.Center),
            )
        }
        // The details scroll: they were a plain column under the picture, so on a short screen the two answers were cut
        // off and a unit could not be answered at all from the screen it was opened on.
        Column(
            Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val abovePage = state.above
            val belowPage = state.below
            // Only a pair that is really there is named: a page that was deleted is not page one, and a number made up
            // for it would be a page he never pressed.
            if (abovePage != null && belowPage != null) {
                Text(
                    // Western digits, like the cell's own "2 ↔ 3": a page number is a label, not a quantity, and the
                    // Arabic-Indic forms a %d would give it here do not match the number on the page.
                    stringResource(
                        UiR.string.studio_seam_between, (abovePage.index + 1).toString(), (belowPage.index + 1).toString(),
                    ),
                    fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 14.sp, color = Tokens.Ink,
                )
            }
            Line(stringResource(UiR.string.studio_seam_source), state.source)
            Line(stringResource(UiR.string.studio_seam_target), state.target.ifBlank { "—" })
            Line(
                stringResource(UiR.string.studio_seam_state),
                // The stored reason is an encoded failure, not a sentence: the tile decodes it the same way, so the
                // screen says "the engine could not be used" rather than printing the JSON at him. Read through the
                // property rather than a smart cast - `failed` is another module's, and Kotlin will not narrow it.
                when {
                    // An ignored unit has an answer of its own: it is not a page kept as it is, and it is not a line
                    // waiting to be read either. Without this it read "ready" while the run would never build it.
                    unit.ignored -> stringResource(UiR.string.studio_page_ignore)
                    unit.accepted -> stringResource(UiR.string.studio_seam_accepted)
                    else -> unit.failed?.let { pageFailureLabel(it) } ?: stringResource(UiR.string.studio_seam_ready)
                },
            )
            if (unit.ignored) {
                // The one answer on this screen he can take back: the join is the chapter's again and the next run
                // builds it, which is what "not wanted" has to be able to stop being.
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextAction(stringResource(UiR.string.studio_restore_bubble), onClick = onUnignore)
                }
            } else if (!unit.accepted) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    // Retrying is only a question for a unit with no line: a unit that has one has nothing to ask again.
                    if (unit.failed != null) TextAction(stringResource(UiR.string.action_retry), onClick = onRetry)
                    // Ignore is not accept: accept keeps the page as it is for this export, ignore says the join is not
                    // wanted at all - the run does not build it again, and both pages stay exactly as they are. It is
                    // offered on every unit, not only on one that failed: a line he does not want is not a failure.
                    TextAction(stringResource(UiR.string.studio_page_ignore), Tokens.InkSoft, onClick = onIgnore)
                }
            }
        }
    }
}

/** Which of the two pictures is showing: a small pill, in the unit's own cool colour. */
@Composable
private fun PictureTab(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        Modifier.clip(shape)
            .background(if (selected) Tokens.SeamTint else Tokens.Bg)
            .border(1.dp, if (selected) Tokens.SkyDeep.copy(alpha = 0.6f) else Tokens.InkSoft.copy(alpha = 0.25f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Text(
            label, fontSize = 12.sp, fontFamily = Jakarta, fontWeight = FontWeight.W600,
            color = if (selected) Tokens.Ink else Tokens.InkSoft,
        )
    }
}

@Composable
private fun Line(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, fontSize = 11.sp, color = Tokens.InkSoft, fontFamily = Jakarta, fontWeight = FontWeight.W600)
        // The line is in the pages' language, not the screen's: drawn with the layout's direction, an English line's
        // closing "?" jumped to the front of it in an Arabic screen. The content decides its own direction.
        Text(value, fontSize = 14.sp, color = Tokens.Ink, style = TextStyle(textDirection = TextDirection.Content))
    }
}

/** The unit's crop, under two fingers: pinch to zoom, drag to move. The same box for both pictures, so they can be compared. */
@Composable
private fun ZoomableUnit(unit: SeamRow, bitmap: Bitmap?, composing: Boolean, modifier: Modifier = Modifier) {
    var scale by remember(unit.id) { mutableStateOf(1f) }
    var offsetX by remember(unit.id) { mutableStateOf(0f) }
    var offsetY by remember(unit.id) { mutableStateOf(0f) }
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
        if (bitmap != null) {
            Image(
                bitmap.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    scaleX = scale; scaleY = scale; translationX = offsetX; translationY = offsetY
                },
            )
        } else if (composing) {
            CircularProgressIndicator(color = Tokens.Ink, modifier = Modifier.size(28.dp))
        }
    }
}
