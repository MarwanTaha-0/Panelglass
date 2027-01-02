package com.smnexstudio.panelglass.feature.studio.translate

import com.smnexstudio.panelglass.core.model.BubbleStyle

/**
 * Whether a style's own ink reads on [fill]: no colour of its own, no fill, or a real difference in brightness.
 *
 * A unit is lettered with the style of the page's own bubble, and the page's bubble can carry white lettering - set for
 * a dark balloon, or left over from one. Stored on a unit whose balloon is white, that style lettered the line in white
 * on white: he reported an invisible line on the same run as the doubled one. One rule, in one place, because three
 * answers now depend on it: the style a page bubble offers, the style a layer stored, and the style the export draws
 * with.
 */
internal fun styleReadsOn(style: BubbleStyle, fill: Int): Boolean {
    val ink = style.textColor ?: return true
    if ((fill ushr 24) and 0xFF == 0) return true
    fun luma(c: Int): Float =
        (((c ushr 16) and 0xFF) * 299 + ((c ushr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000f / 255f
    return kotlin.math.abs(luma(ink) - luma(fill)) >= 0.25f
}
