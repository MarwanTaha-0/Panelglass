package com.smnexstudio.panelglass.feature.studio.source

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smnexstudio.panelglass.core.model.ChapterSelection
import com.smnexstudio.panelglass.core.ui.PrimaryPill
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.headingFont
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * Which chapters this batch takes, one row per chapter, all of them listed.
 *
 * It exists because the batch sheet's one promise - "ترجمة فصول جديدة" - is about which chapters it will run, and a
 * promise about chapters needs the chapters in front of him. The rows open on the chapters with nothing translated in
 * them, and a chapter the library already holds translated is tagged مترجمة and left unticked rather than hidden: he
 * can tick it to run it again, and he can see that it is being skipped on purpose.
 */
@Composable
internal fun ChapterPickSheet(
    numbers: List<Float?>,
    ticked: Set<Int>,
    translated: Set<Int>,
    onToggle: (Int) -> Unit,
    onDone: () -> Unit,
    onDismiss: () -> Unit,
) {
    // The same order a batch runs in, so the list reads the way the work will happen.
    val order = remember(numbers) { ChapterSelection.order(numbers) }
    StudioSheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().heightIn(max = sheetCap()).padding(horizontal = 16.dp)) {
            Text(
                stringResource(UiR.string.studio_batch_chapters),
                fontFamily = headingFont(), fontWeight = FontWeight.W800, fontSize = 20.sp, color = Tokens.Ink,
                modifier = Modifier.padding(start = 4.dp, top = 12.dp),
            )
            Spacer(Modifier.height(8.dp))
            SheetScroller(
                Modifier.weight(1f, fill = false).fillMaxWidth(),
                arrangement = Arrangement.spacedBy(8.dp),
            ) {
                order.forEach { index ->
                    ChapterPickRow(
                        number = chapterNumber(numbers[index]),
                        ticked = index in ticked,
                        translated = index in translated,
                        onClick = { onToggle(index) },
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            // The count rides on the pill: every other number in the app is counted for him, and a tick list without
            // one would have him counting his own ticks before he trusts it.
            PrimaryPill(
                stringResource(UiR.string.studio_done) + " \u00B7 " + ticked.size,
                onClick = onDone,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
        }
    }
}

/** One chapter: its number, a box that says whether it is taken, and the tag when the library already has it. */
@Composable
private fun ChapterPickRow(number: String, ticked: Boolean, translated: Boolean, onClick: () -> Unit) {
    // The whole row is the target, so the row itself has to read as a thing he can tap rather than a line of text with a
    // box beside it: a tinted row on the sheet's own white, inset from both edges.
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Tokens.Bg).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TickBox(ticked)
        Spacer(Modifier.width(12.dp))
        Text(
            stringResource(UiR.string.studio_chapter_label, number),
            fontFamily = headingFont(), fontWeight = FontWeight.W700, fontSize = 15.sp, color = Tokens.Ink,
        )
        if (translated) {
            // The series screen's own mark for the same status: a small blue check and the word, so the two screens
            // cannot spell "already translated" two different ways.
            Spacer(Modifier.width(8.dp))
            Icon(Icons.Filled.Check, contentDescription = null, tint = Tokens.SkyDeep, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(3.dp))
            Text(stringResource(UiR.string.studio_chapter_translated), fontSize = 11.5.sp, color = Tokens.InkSoft)
        }
        Spacer(Modifier.weight(1f))
    }
}

/** The box itself: filled with the app's yellow and carrying a check when the chapter is taken, a plain outline when not. */
@Composable
private fun TickBox(ticked: Boolean) {
    val shape = RoundedCornerShape(6.dp)
    Box(
        Modifier.size(22.dp).clip(shape)
            .background(if (ticked) Tokens.Yellow else Tokens.Card)
            .border(1.5.dp, if (ticked) Tokens.Yellow else Tokens.Border, shape),
        contentAlignment = Alignment.Center,
    ) {
        if (ticked) Icon(Icons.Filled.Check, contentDescription = null, tint = Tokens.Ink, modifier = Modifier.size(16.dp))
    }
}
