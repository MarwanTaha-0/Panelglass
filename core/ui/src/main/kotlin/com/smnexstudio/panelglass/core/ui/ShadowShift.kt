package com.smnexstudio.panelglass.core.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection

/**
 * How far a shadow is pushed away from its card, on the side the card ends.
 *
 * The space for a shadow is reserved at `end`, and `end` is the right in English and the left in Arabic; an offset fixed
 * to one side therefore puts the shadow under the card and leaves a gap on the other edge. One function, so the cards
 * that draw a shadow cannot disagree about which side that is.
 */
internal fun shadowShift(distance: Dp, rtl: Boolean): Dp = if (rtl) -distance else distance

/** The same, read from the composition: what a card calls. */
internal fun shadowShift(distance: Dp, direction: LayoutDirection): Dp =
    shadowShift(distance, direction == LayoutDirection.Rtl)

