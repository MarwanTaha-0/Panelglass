package com.smnexstudio.panelglass.feature.studio.cover

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.feature.studio.source.StudioSheet
import com.smnexstudio.panelglass.feature.studio.source.SheetScroller
import com.smnexstudio.panelglass.feature.studio.source.sheetCap
import com.smnexstudio.panelglass.core.ui.Jakarta
import com.smnexstudio.panelglass.core.ui.PrimaryPill
import com.smnexstudio.panelglass.core.ui.SectionLabel
import com.smnexstudio.panelglass.core.ui.TextAction
import com.smnexstudio.panelglass.core.ui.Tokens
import java.io.File
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * The cover screen: three covers from the web and three from the manga's own pages, plus leaving it without one.
 *
 * The web three come from AniList by the series' name. A search can answer with several entries whose names are close,
 * so each candidate carries the name AniList gave it underneath - a wrong pick is then something he can see rather than
 * something the app decided for him. Nothing is downloaded to keep: a web cover is fetched to be looked at, and fetched
 * again when he saves it.
 */
@Composable
internal fun CoverChoicesSheet(
    web: List<CoverCandidate>,
    webState: WebState,
    pages: List<Pair<Chapter, File>>,
    current: CoverSource?,
    covers: Covers,
    onSave: (CoverSource, Float, Float) -> Unit,
    onNoCover: () -> Unit,
    onRetryWeb: () -> Unit,
    onCancelWeb: () -> Unit = {},
    onDismiss: () -> Unit,
) {
    var source by remember { mutableStateOf(current) }
    var biasX by remember { mutableFloatStateOf(0f) }
    var biasY by remember { mutableFloatStateOf(if (current is CoverSource.Page) -1f else 0f) }
    val bmp by produceState<Bitmap?>(null, source) { value = source?.let { covers.preview(source = it, targetPx = PREVIEW_PX) } }
    // The preview keeps a cover's 2 : 3 but takes its size from the height the phone has. A fixed 156dp preview pushed
    // the first row of candidates under the footer on a short screen, and a row cut by the footer is exactly what the
    // sheet must not show: one whole row of three has to be visible, with the rest scrolling below it.
    val previewH = (LocalConfiguration.current.screenHeightDp * 0.17f).coerceIn(96f, 156f).dp
    val tight = previewH < 140.dp

    StudioSheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().heightIn(max = sheetCap()).padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            SheetScroller(Modifier.weight(1f, fill = false).fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(UiR.string.studio_cover_title), style = MaterialTheme.typography.titleLarge, color = Tokens.Ink, modifier = Modifier.weight(1f))
                    TextAction(stringResource(UiR.string.action_cancel), Tokens.InkSoft, onDismiss)
                }
                Row(Modifier.padding(top = if (tight) 8.dp else 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CropPreview(
                        bmp, biasX, biasY, onBias = { x, y -> biasX = x; biasY = y },
                        modifier = Modifier.size(width = previewH * (2f / 3f), height = previewH),
                    )
                    Spacer(Modifier.width(16.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (source == null) {
                            Text(
                                stringResource(UiR.string.studio_cover_pick_prompt),
                                fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 15.sp, color = Tokens.Ink,
                            )
                        } else {
                            Text(
                                stringResource(UiR.string.studio_cover_a_page),
                                fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 15.sp, color = Tokens.Ink,
                            )
                            // The drag hint only once there is a picture to drag.
                            Text(stringResource(UiR.string.studio_cover_hint), fontFamily = Jakarta, fontSize = 12.sp, color = Tokens.InkSoft)
                        }
                    }
                }

                SectionLabel(stringResource(UiR.string.studio_cover_web), inset = 0.dp)
                when (webState) {
                    // A search waits on a catalogue that can take as long as it likes, so the line that says it is
                    // looking carries the way to stop looking, and stopping says it was his stop and not a dead network.
                    WebState.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Note(stringResource(UiR.string.studio_cover_web_loading), Modifier.weight(1f))
                        TextAction(stringResource(UiR.string.studio_cover_search_stop), Tokens.Ink, onCancelWeb)
                    }
                    WebState.Stopped -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Note(stringResource(UiR.string.studio_cover_search_stopped), Modifier.weight(1f))
                        TextAction(stringResource(UiR.string.studio_cover_web_retry), Tokens.Ink, onRetryWeb)
                    }
                    WebState.Failed -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Note(stringResource(UiR.string.studio_cover_web_failed), Modifier.weight(1f))
                        TextAction(stringResource(UiR.string.studio_cover_web_retry), Tokens.Ink, onRetryWeb)
                    }
                    WebState.Empty -> Note(stringResource(UiR.string.studio_cover_web_empty))
                    WebState.Ready -> if (web.isEmpty()) Note(stringResource(UiR.string.studio_cover_web_empty)) else Row(
                        Modifier.fillMaxWidth().padding(top = if (tight) 6.dp else 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        web.take(3).forEach { candidate ->
                            val src = CoverSource.Web(candidate.url)
                            Candidate(src, covers, selected = (source as? CoverSource.Web)?.url == candidate.url, caption = candidate.title, modifier = Modifier.weight(1f)) {
                                source = src
                                biasX = 0f
                                biasY = 0f
                            }
                        }
                    }
                }

                if (pages.isNotEmpty()) {
                    SectionLabel(stringResource(UiR.string.studio_cover_pages), inset = 0.dp)
                    Row(Modifier.fillMaxWidth().padding(top = if (tight) 6.dp else 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        pages.take(3).forEach { (chapter, file) ->
                            val src = CoverSource.Page(file)
                            Candidate(src, covers, selected = (source as? CoverSource.Page)?.file == file, caption = chapter.numberLabel?.let { stringResource(UiR.string.studio_chapter_short, it) }.orEmpty(), modifier = Modifier.weight(1f)) {
                                source = src
                                biasX = 0f
                                biasY = -1f
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                TextAction(stringResource(UiR.string.studio_cover_none), onClick = onNoCover)
                Spacer(Modifier.weight(1f))
                PrimaryPill(
                    stringResource(UiR.string.action_save).uppercase(), letterSpaced = true,
                    enabled = source != null && bmp != null, onClick = { source?.let { onSave(it, biasX, biasY) } },
                )
            }
        }
    }
}

/** What the web search has to say right now, so the row of three is never silently blank. */
enum class WebState { Loading, Ready, Empty, Failed, Stopped }

@Composable
private fun Note(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier.padding(top = 8.dp), fontFamily = Jakarta, fontSize = 13.sp, color = Tokens.InkSoft)
}

/** One candidate in the grid: its picture, a tick when it is the one chosen, and what it is called where it came from. */
@Composable
private fun Candidate(
    source: CoverSource,
    covers: Covers,
    selected: Boolean,
    caption: String,
    modifier: Modifier = Modifier,
    onPick: () -> Unit,
) {
    val bmp by produceState<Bitmap?>(null, source) { value = covers.preview(source = source, targetPx = THUMB_PX) }
    Column(modifier) {
        Box(
            // A cover is 2 : 3, the same proportion the library cards use, so a candidate is drawn in the shape it will
            // take. The picture is cropped to fill that shape (CropPreview draws the 2 : 3 window), so a wide web image
            // fills the box instead of sitting in it with bars.
            Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(10.dp))
                .border(if (selected) 3.dp else 1.dp, if (selected) Tokens.Yellow else Tokens.Border, RoundedCornerShape(10.dp))
                .background(Tokens.Border).clickable(onClick = onPick),
        ) {
            CropPreview(bmp, 0f, 0f, onBias = { _, _ -> }, modifier = Modifier.matchParentSize(), draggable = false)
            if (selected) Box(
                Modifier.align(Alignment.TopEnd).padding(5.dp).size(20.dp).clip(CircleShape).background(Tokens.Yellow),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.Check, null, tint = Tokens.Ink, modifier = Modifier.size(13.dp)) }
        }
        Text(
            caption, modifier = Modifier.padding(top = 5.dp), fontFamily = Jakarta, fontSize = 11.sp, color = Tokens.InkSoft,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

private const val PREVIEW_PX = 600

private const val THUMB_PX = 320
