package com.smnexstudio.panelglass.feature.studio.source

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.compose.ui.unit.dp
import com.smnexstudio.panelglass.core.ui.LocalAppTheme
import com.smnexstudio.panelglass.core.ui.TextAction
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * The share of the space a sheet may take before its content starts scrolling inside it.
 *
 * The sheet grows before anything inside it gives up size: at three quarters, a sheet whose content was a little too
 * tall folded through the middle of a row, and a caption sliced by the sheet's own edge reads as a broken screen even
 * though the row scrolls. At nine tenths the same content fits, and a sheet with short content still draws short,
 * because the cap only binds when the content reaches it.
 */
internal const val SHEET_MAX = 0.90f

/**
 * The share the cover screen's sheet may take.
 *
 * Six catalogue covers are two rows of three, and at nine tenths the second row was cut through the middle of its
 * pictures by the sheet's own edge. Marwan chose more height over smaller tiles: the covers keep their size, the sheet
 * grows, and scrolling through the six is fine with him.
 */
internal const val COVER_SHEET_MAX = 0.96f

/** The cap for a sheet drawn where the app's own height is not known: a render, a screenshot, a preview. */
@Composable
internal fun sheetCap(fraction: Float = SHEET_MAX): Dp = (LocalConfiguration.current.screenHeightDp * fraction).dp

/**
 * A sheet that carries the yellow primary button, drawn inside the screen rather than in a window of its own.
 *
 * The app's Sites / History / Studio / Settings bar stays visible while a sheet is open, which is why this is not a
 * modal sheet: a modal one covers the whole window, that bar included. The sheet is laid out over the screen's own
 * content instead, which the host already pads above the bar, so the space it measures against is the space above the
 * bar and three quarters of that is its cap. Short content gives a short sheet; longer content grows it to the cap and
 * then scrolls inside it, with the button still at the foot of the sheet.
 */
@Composable
internal fun StudioSheet(
    onDismiss: () -> Unit,
    /**
     * The sheet closes on its own Cancel button and on nothing else: a tap beside it and the back gesture are not ways
     * out. A window that is a step in a flow, rather than a glance at something, loses its place on a stray tap.
     */
    closeOnlyByButton: Boolean = false,
    /** How much of the room above the bar this sheet may take. The cover screen takes more than the rest. */
    capFraction: Float = SHEET_MAX,
    content: @Composable ColumnScope.() -> Unit,
) {
    // With a button of its own, back does not leave the screen behind the sheet either: the sheet is still the screen.
    BackHandler(onBack = if (closeOnlyByButton) ({}) else onDismiss)
    // The scrim is a full-screen target, so it has to say what it does: unnamed it was a button with no name at all, and
    // the one control that closes the sheet was the one thing a reader could not identify.
    val dismiss = stringResource(UiR.string.cd_dismiss)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val cap = maxHeight * capFraction
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.32f))
                .semantics {
                    contentDescription = dismiss
                    role = Role.Button
                }
                .clickable(enabled = !closeOnlyByButton, onClick = onDismiss),
        )
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(Tokens.Card)
                .heightIn(max = cap),
        ) {
            // The one way out of a sheet that closes only on its own button, at the top where it is looked for first.
            if (closeOnlyByButton) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextAction(stringResource(UiR.string.action_cancel), Tokens.InkSoft, onDismiss)
                }
            }
            content()
        }
    }
}

/**
 * Where the rows inside a scrolling sheet end, in the content's own coordinates.
 *
 * A sheet that scrolls holds rows of cards, and a scroll that stops anywhere cuts one of them in half: the reader sees
 * half a picture and cannot tell whether the list goes on. The rows record their own edges, the scroll settles on one of
 * them, and the shadow that says "there is more" is drawn in the gap under the last whole row, where it covers nothing.
 */
@Stable
internal class SheetRows {
    // The content's own coordinates, so an edge keeps its meaning while the list scrolls: a root position moves with
    // every scroll and leaves a trail of stale edges behind it.
    private val ends = mutableStateListOf<Float>()

    fun reset() { ends.clear() }

    /** The bottom of a row plus the gap under it: the line a scroll may stop on without cutting the row above. */
    fun record(end: Float) {
        if (ends.none { abs(it - end) < 0.5f }) {
            ends.add(end)
            ends.sort()
        }
    }

    /**
     * Scroll positions a stop may take: a row edge at the foot of the viewport, and the end of the list.
     *
     * The end and the start are stops as well. Without the end the settle pulls the reader back off the last row every
     * time, so the sheet can never rest where there is nothing more to see; without the start a small scroll snaps all
     * the way to the first row edge that fits, which throws the reader down the list for brushing it.
     */
    fun positions(viewport: Int, max: Int): List<Int> =
        (listOf(0) + ends.map { (it - viewport).roundToInt() } + max).filter { it in 0..max }.distinct().sorted()

    /** The last row edge inside the viewport, or null when none is. */
    fun lastEdgeInside(scroll: Int, viewport: Int): Float? = ends.lastOrNull { it <= scroll + viewport }
}

/**
 * Whether a scrolling sheet has anything left below it.
 *
 * A hint that says there is more, when there is not, is worse than no hint at all: at the end of the list the reader is
 * told to keep going and there is nowhere to go. The condition is a function so it can be checked without a screen.
 */
internal fun sheetSaysThereIsMore(scrollValue: Int, maxValue: Int): Boolean = scrollValue < maxValue

/**
 * Whether a scrolling sheet has anything hidden above it.
 *
 * The same cut happens at the top: a row half scrolled off says nothing about itself. It is drawn only once the list has
 * moved, because a sheet at its start is showing everything from its first row and an edge there would claim otherwise.
 */
internal fun sheetHidesSomethingAbove(scrollValue: Int): Boolean = scrollValue > 0

/**
 * The part of a sheet that scrolls, with a shadow at its foot while there is more below.
 *
 * A list that stops exactly at the sheet's cap looks finished: the last item it shows sits flush with the edge, so a
 * sheet holding twenty questions reads as a sheet holding eight, and the button underneath then asks about questions
 * the reader never saw. The old signal was a wash of the sheet's own colour, which on a white card is white on white and
 * tells nobody anything; this is an edge instead, drawn in the border colour so it reads the same on the white card and
 * on the dark one, and placed in the gap under the last whole row so it never dims a card, a picture or an option.
 */
@Composable
internal fun SheetScroller(
    modifier: Modifier = Modifier,
    arrangement: Arrangement.Vertical = Arrangement.Top,
    rows: SheetRows? = null,
    initialScroll: Int = 0,
    content: @Composable ColumnScope.() -> Unit,
) {
    // Zero in the app: a sheet opens at its top. A capture passes a position inside a row, which is how the settle gets
    // looked at without a finger.
    val scroll = rememberScrollState(initialScroll)
    var viewport by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val gap = 8.dp
    // The shadow under a row the edge cuts. Dark grey over a light card reads as depth; the same grey over a dark card
    // is a pale smear, so a dark theme gets black at a higher alpha, which deepens the card instead of washing it out.
    // Subtle either way: it says "more below" without drawing a border under the row.
    val cutShadow = if (LocalAppTheme.current.dark) Color.Black.copy(alpha = 0.45f) else Color.Black.copy(alpha = 0.16f)
    val gapPx = with(density) { gap.toPx() }
    // The maximum is zero until the content has been measured, so the first frame that knows shows the shadow.
    val more = sheetSaysThereIsMore(scroll.value, scroll.maxValue)

    // Settle on a row edge once the finger is off: a stop anywhere else cuts a card in half.
    LaunchedEffect(rows, scroll.isScrollInProgress, scroll.value, viewport) {
        if (rows == null || scroll.isScrollInProgress || scroll.maxValue <= 0 || viewport <= 0) return@LaunchedEffect
        val target = rows.positions(viewport, scroll.maxValue).minByOrNull { abs(it - scroll.value) }
        if (target != null && target != scroll.value) scroll.animateScrollTo(target)
    }

    Box(modifier.onSizeChanged { viewport = it.height }) {
        Column(Modifier.fillMaxWidth().verticalScroll(scroll), verticalArrangement = arrangement, content = content)
        if (sheetHidesSomethingAbove(scroll.value)) {
            // The mirror of the foot, at the very top of the scroller: darkest at the edge the content disappears under,
            // then away to the card's colour, so the row that is cut there is signalled without being outlined.
            Box(
                Modifier.align(Alignment.TopStart).fillMaxWidth().height(gap)
                    .background(Brush.verticalGradient(listOf(cutShadow, Color.Transparent))),
            )
        }
        if (more) {
            // With rows recorded the edge goes in the gap under the last whole row. Without them (a sheet of text) it
            // goes at the very foot of the viewport, which is the only line that sheet knows about.
            val edge = rows?.lastEdgeInside(scroll.value, viewport)
            val topPx = if (edge != null) edge - gapPx - scroll.value else (viewport - gapPx).toFloat()
            if (topPx >= 0f && topPx <= viewport.toFloat()) {
                Box(
                    Modifier.offset { IntOffset(0, topPx.roundToInt()) }.fillMaxWidth().height(gap)
                        // Darkest exactly at the cut, fading upward into the row it belongs to. The other way round drew
                        // a grey line floating a few pixels above the edge with a bright sliver under it, which is the
                        // border look the shadow exists to avoid.
                        .background(Brush.verticalGradient(listOf(Color.Transparent, cutShadow))),
                )
            }
        }
    }
}
