package com.smnexstudio.panelglass.feature.studio.cover

import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import com.smnexstudio.panelglass.core.ui.Jakarta
import com.smnexstudio.panelglass.core.ui.SectionLabel
import com.smnexstudio.panelglass.core.ui.TextAction
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.feature.studio.source.SheetScroller
import com.smnexstudio.panelglass.feature.studio.source.StudioSheet
import com.smnexstudio.panelglass.feature.studio.source.COVER_SHEET_MAX
import com.smnexstudio.panelglass.feature.studio.source.sheetCap
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * One picture the cover screen can offer, with the caption that says where it came from.
 *
 * The screen draws candidates from the catalogue, from the folder a batch is about to read, and from the library, and it
 * has no business knowing which is which: it needs a key to remember the pick, a caption to show under the picture, the
 * crop each kind wants by default, and a way to get the picture. Everything else stays with the caller.
 */
internal class CoverOption(
    val key: String,
    val caption: String,
    /**
     * Where the 2 : 3 window starts on this picture. A page's own top edge is usually where its title is, so a page
     * starts at the top; a catalogue cover is already framed, so it starts centred.
     */
    val biasY: Float = 0f,
    /**
     * A word on the picture when it is not the kind the others are: an anime poster beside manga covers, so the choice is
     * not blind. Null for the kind the grid is mostly made of.
     */
    val badge: String? = null,
    val preview: suspend (targetPx: Int) -> Bitmap?,
)

/**
 * What the web search has to say right now, so the row of three is never silently blank.
 *
 * It lives beside the screen that draws it rather than beside the search that fills it: every state here is a sentence
 * on that screen, and the sheet this used to sit in is gone.
 */
enum class WebState { Loading, Ready, Empty, Failed, Stopped }

/**
 * The cover screen: what the cover will show, the pictures to choose from, and the caller's own footer.
 *
 * There is one of these and two callers. Starting a batch asks it before anything is written, and opening a series and
 * tapping its cover asks it to change one already there. The footer is the only difference, so it is the only thing the
 * caller supplies: the pictures, the search and the crop behave the same in both places, which is the point of one screen.
 *
 * The crop is part of the answer everywhere, because a cover cropped by a default is a cover he did not choose. What the
 * caller gets back is the picked key and the bias, never a picture: the picture is the screen's business, the file is not.
 */
@Composable
internal fun CoverScreen(
    web: List<CoverOption>,
    webState: WebState,
    pages: List<CoverOption>,
    /**
     * Pictures a plain image search returned. They sit below the catalogues on purpose: a picture that matched the
     * words of a folder name has not found this series, so a catalogue cover must always be the one he sees first.
     */
    pictures: List<CoverOption> = emptyList(),
    current: String?,
    /**
     * Whether the series already has a cover that this screen is not offering as a candidate.
     *
     * The cover it has now is not one of the pictures to choose from - a series' own cover file is neither a page nor a
     * catalogue answer - so without this the screen could only say "pick a cover" over a series that has one, and the
     * footer's action, which there means "keep it as it is", had nothing to be ready for.
     */
    currentKept: Boolean = false,
    /** The picture the cover shows now, drawn in the preview so the screen is looking at something. */
    currentPreview: (suspend (Int) -> Bitmap?)? = null,
    onPick: (key: String?, biasX: Float, biasY: Float) -> Unit,
    onStopSearch: () -> Unit,
    onRetrySearch: () -> Unit,
    onDismiss: () -> Unit,
    /**
     * A line under the catalogues' section label, when the caller has something to say about what came back.
     *
     * The gate used to say "only N of six covers were found" in its own grid; that grid is gone - the cover step is this
     * screen now - and the sentence went with it, so a search that returned three looked like three was all there is.
     */
    webNote: String? = null,
    /** The caller's own actions. It is told whether the pick is ready to be used, which needs the picture decoded. */
    footer: @Composable (ready: Boolean) -> Unit,
) {
    // The bias follows the pick rather than the other way round: choosing a candidate resets the window to the crop that
    // kind of picture wants, and dragging moves it from there. It is kept here because the preview has to follow the
    // finger, and it goes out through onPick so the caller can save exactly what is on screen.
    // Resolved on every pass rather than remembered: the lists arrive after the first frame (a folder's pages, a
    // search's answers), and a pick resolved against an empty list once stayed unresolved for the life of the screen.
    // That left the preview empty and the footer's action disabled over a cover that was in fact chosen. A picture
    // from the plain image search is a pick like the others and is looked up here too: without it, picking one showed
    // a tick on the tile and nothing anywhere else, with no way forward but choosing something different.
    val picked = web.firstOrNull { it.key == current }
        ?: pages.firstOrNull { it.key == current }
        ?: pictures.firstOrNull { it.key == current }
    var biasX by remember(current) { mutableFloatStateOf(0f) }
    // Keyed on the pick as well as on [current]: the crop a kind of picture wants is only known once it resolves.
    var biasY by remember(current, picked?.key) { mutableFloatStateOf(picked?.biasY ?: 0f) }
    // Same reason: a decode that could not start has to start when the pick resolves, or the footer never enables.
    // What it draws is the pick, or the cover the series already has when that is not one of the pictures on offer: a
    // screen that drew nothing over a series that has a cover read as a series without one. A picture that cannot be read
    // has to say so - the footer waits for the decode, so without a word it was a dead button and no reason for it.
    val shown: (suspend (Int) -> Bitmap?)? = picked?.preview ?: if (currentKept) currentPreview else null
    var unreadable by remember(current, picked?.key) { mutableStateOf(false) }
    val bmp by produceState<Bitmap?>(null, current, picked?.key) {
        val loaded = runCatching { shown?.invoke(PREVIEW_PX) }.getOrNull()
        unreadable = shown != null && loaded == null
        value = loaded
    }
    // The preview keeps a cover's 2 : 3 but takes its size from the height the phone has. A fixed 156dp preview pushed
    // the first row of candidates under the footer on a short screen, and a row cut by the footer is exactly what this
    // screen must not show: one whole row of three has to be visible, with the rest scrolling below it.
    val previewH = (LocalConfiguration.current.screenHeightDp * 0.17f).coerceIn(96f, 156f).dp
    val tight = previewH < 140.dp

    StudioSheet(onDismiss = onDismiss, closeOnlyByButton = true, capFraction = COVER_SHEET_MAX) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = sheetCap(COVER_SHEET_MAX))
                .padding(horizontal = 20.dp).padding(bottom = 24.dp),
        ) {
            // The title and the preview sit above the scroll rather than inside it, so the preview can give height back
            // when the sheet reaches its cap. A weighted child is measured against what the pictures leave, which is a
            // share of the room and not a number worked out from a layout this screen has already drawn: the earlier
            // attempts measured their own result and re-opened the same gap every frame. The title comes out with the
            // preview because a header that scrolled away under a preview that stayed put would be the wrong half moving.
            // One way out, not two. The sheet's own Cancel at the top right is the one that closes this window, because
            // this window closes on its own button and nothing else; the header used to repeat it beside the title, and
            // Marwan saw the pair in a screenshot and called it broken.
            Text(
                stringResource(UiR.string.studio_cover_title), style = MaterialTheme.typography.titleLarge,
                color = Tokens.Ink, modifier = Modifier.semantics { heading() },
            )
            // One fifth of what the title and the footer leave goes to the preview, and the pictures take the rest: what
            // has to stay whole is a row of three with its captions, and the preview is the only part whose size is a
            // choice. It never grows past the size the screen asked for, and never shrinks past the floor, which is
            // below anything a phone this sheet runs on would hand it anyway.
            BoxWithConstraints(
                Modifier.weight(1f, fill = false).fillMaxWidth().padding(top = if (tight) 8.dp else 12.dp),
            ) {
                val room = minOf(maxHeight, previewH).coerceAtLeast(minOf(PREVIEW_FLOOR, maxHeight))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CropPreview(
                        bmp, biasX, biasY, onBias = { x, y -> biasX = x; biasY = y; onPick(current, x, y) },
                        modifier = Modifier.size(width = room * (2f / 3f), height = room),
                        // With nothing picked there is no window to move: the preview shows the cover as it stands.
                        draggable = picked != null,
                    )
                    Spacer(Modifier.width(16.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (picked == null) {
                            // A series that has a cover is told so, rather than asked to pick one it already has.
                            Text(
                                stringResource(if (currentKept) UiR.string.studio_cover_current else UiR.string.studio_cover_pick_prompt),
                                fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 15.sp, color = Tokens.Ink,
                            )
                            if (unreadable) Text(
                                stringResource(UiR.string.studio_error_unreadable), fontFamily = Jakarta, fontSize = 12.sp,
                                color = Tokens.ErrorText,
                            )
                        } else {
                            // The line names what was actually picked: "a page of this manga" over a catalogue cover
                            // or a web picture described the wrong thing, and the option's own caption says which it is.
                            Text(
                                if (picked.key.startsWith(PAGE_KEY)) stringResource(UiR.string.studio_cover_a_page) else picked.caption,
                                fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 15.sp, color = Tokens.Ink,
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                            // The drag hint only once there is a picture to drag: until the decode lands it would promise
                            // a gesture over an empty box, and a decode that failed is said in its own line.
                            if (bmp != null) Text(
                                stringResource(UiR.string.studio_cover_hint), fontFamily = Jakarta, fontSize = 12.sp,
                                color = Tokens.InkSoft,
                            ) else if (unreadable) Text(
                                stringResource(UiR.string.studio_error_unreadable), fontFamily = Jakarta, fontSize = 12.sp,
                                color = Tokens.ErrorText,
                            )
                        }
                    }
                }
            }
            // Four shares of the room for the pictures to the preview's one. Both are fill = false, so a sheet whose
            // content is short still draws short: a share is a ceiling, not a height.
            SheetScroller(Modifier.weight(4f, fill = false).fillMaxWidth()) {
                SectionLabel(stringResource(UiR.string.studio_cover_web), inset = 0.dp)
                webNote?.let { Note(it) }
                when (webState) {
                    // A search waits on a catalogue that can take as long as it likes, so the line that says it is
                    // looking carries the way to stop looking, and stopping says it was his stop and not a dead network.
                    WebState.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Note(stringResource(UiR.string.studio_cover_web_loading), Modifier.weight(1f))
                        TextAction(stringResource(UiR.string.studio_cover_search_stop), Tokens.Ink, onStopSearch)
                    }
                    WebState.Stopped -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Note(stringResource(UiR.string.studio_cover_search_stopped), Modifier.weight(1f))
                        TextAction(stringResource(UiR.string.studio_cover_web_retry), Tokens.Ink, onRetrySearch)
                    }
                    // A failure that still left pictures on the screen says so differently: naming the catalogues as
                    // unreachable and then showing web pictures under that sentence would read as if the pictures were
                    // the catalogues' answer. So the sentence changes with what is actually below it.
                    WebState.Failed -> if (pictures.isEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Note(stringResource(UiR.string.studio_cover_web_failed), Modifier.weight(1f))
                            TextAction(stringResource(UiR.string.studio_cover_web_retry), Tokens.Ink, onRetrySearch)
                        }
                    } else {
                        // The way to try again stays: a catalogue that was down a minute ago may answer now, and the
                        // pictures below are a consolation, not a reason to stop him asking.
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Note(stringResource(UiR.string.studio_cover_pictures_only), Modifier.weight(1f))
                            TextAction(stringResource(UiR.string.studio_cover_web_retry), Tokens.Ink, onRetrySearch)
                        }
                    }
                    WebState.Empty -> Note(stringResource(UiR.string.studio_cover_web_empty))
                    WebState.Ready -> if (web.isEmpty()) {
                        Note(stringResource(UiR.string.studio_cover_web_empty))
                    } else {
                        OptionRow(
                            options = web, current = current, tight = tight,
                            onPick = { option -> biasX = 0f; biasY = option.biasY; onPick(option.key, biasX, biasY) },
                        )
                    }
                }

                if (pictures.isNotEmpty()) {
                    SectionLabel(stringResource(UiR.string.studio_cover_pictures), inset = 0.dp)
                    OptionRow(
                        options = pictures, current = current, tight = tight,
                        onPick = { option -> biasX = 0f; biasY = 0f; onPick(option.key, biasX, biasY) },
                    )
                }

                if (pages.isNotEmpty()) {
                    SectionLabel(stringResource(UiR.string.studio_cover_pages), inset = 0.dp)
                    OptionRow(
                        options = pages, current = current, tight = tight,
                        onPick = { option -> biasX = 0f; biasY = option.biasY; onPick(option.key, biasX, biasY) },
                    )
                }
            }
            // Ready means there is something to act on: a pick whose picture is decoded, or a cover that is already there
            // and needs no change. A pick whose picture could not be read is neither.
            Box(Modifier.fillMaxWidth().padding(top = 16.dp)) { footer(if (picked != null) bmp != null else currentKept) }
        }
    }
}

/** One row of up to three candidates, in the 2 : 3 shape a cover takes; a longer list carries on below it. */
@Composable
private fun OptionRow(
    options: List<CoverOption>,
    current: String?,
    tight: Boolean,
    onPick: (CoverOption) -> Unit,
) {
    // Every candidate gets a tile. The folder hands this screen six pictures (CoverChoices.MOST, "what fits on one row
    // of thumbnails") and the row used to draw the first three and drop the rest, so half of what the gate found could
    // not be chosen at all. A tile keeps a third of the width whatever the row holds, which is why a short last row is
    // padded with empty weights instead of stretching its tiles.
    options.chunked(3).forEach { row ->
        Row(
            Modifier.fillMaxWidth().padding(top = if (tight) 6.dp else 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            row.forEach { option ->
                OptionTile(
                    option = option,
                    selected = option.key == current,
                    modifier = Modifier.weight(1f),
                    onPick = { onPick(option) },
                )
            }
            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

/** One candidate: its picture, a tick when it is the one chosen, and what it is called where it came from. */
@Composable
private fun OptionTile(
    option: CoverOption,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onPick: () -> Unit,
) {
    val bmp by produceState<Bitmap?>(null, option.key) { value = option.preview(THUMB_PX) }
    // The tap is on the whole candidate, caption included: on the picture alone the caption was a stop of its own and every
    // candidate read as an unnamed button next to a line of text.
    Column(modifier.semantics { this.selected = selected }.clickable(onClick = onPick)) {
        Box(
            // A cover is 2 : 3, the same proportion the library cards use, so a candidate is drawn in the shape it will
            // take. The picture is cropped to fill that shape, so a wide web image fills the box instead of sitting in it
            // with bars.
            Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(10.dp))
                .border(if (selected) 3.dp else 1.dp, if (selected) Tokens.Yellow else Tokens.Border, RoundedCornerShape(10.dp))
                .background(Tokens.Border),
        ) {
            CropPreview(bmp, 0f, 0f, onBias = { _, _ -> }, modifier = Modifier.matchParentSize(), draggable = false)
            // The tick and the badge are lettering on the accent, so both are drawn in the accent's own colour
            // ([Tokens.OnAccent]). [Tokens.Ink] is the theme's text colour, and on the yellow chip it reads at about
            // 1.3:1 in the four dark themes and 1.5:1 on Paper & Ink's indigo: a mark nobody can see.
            if (selected) Box(
                Modifier.align(Alignment.TopEnd).padding(5.dp).size(20.dp).clip(CircleShape).background(Tokens.Yellow),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.Check, null, tint = Tokens.OnAccent, modifier = Modifier.size(13.dp)) }
            // The kind of picture, said on the picture: an anime poster and a manga cover of one series are two different
            // pictures, and which is which is the whole reason both are offered.
            option.badge?.let { badge ->
                Box(
                    Modifier.align(Alignment.TopStart).padding(5.dp).clip(RoundedCornerShape(6.dp))
                        .background(Tokens.Yellow).padding(horizontal = 5.dp, vertical = 2.dp),
                ) {
                    Text(
                        badge, fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 9.sp, color = Tokens.OnAccent,
                    )
                }
            }
        }
        Text(
            option.caption, modifier = Modifier.padding(top = 5.dp), fontFamily = Jakarta, fontSize = 11.sp,
            color = Tokens.InkSoft, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Note(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier.padding(top = 8.dp), fontFamily = Jakarta, fontSize = 13.sp, color = Tokens.InkSoft)
}

/**
 * How a pick is named while the screen is open: by what it is, not by where it came from, because the batch gate and the
 * series screen both hand the same key space to the screen. The key never leaves the screen's caller.
 */
internal const val WEB_KEY = "web:"

internal const val PAGE_KEY = "page:"

/** A picture from a plain image search: its own key space, because it is not a cover of the series. */
internal const val PICTURE_KEY = "picture:"

private const val PREVIEW_PX = 600

/** The smallest the preview may get when the sheet is at its cap: a cover still has to be recognisable as a cover. */
private val PREVIEW_FLOOR = 96.dp

private const val THUMB_PX = 320
