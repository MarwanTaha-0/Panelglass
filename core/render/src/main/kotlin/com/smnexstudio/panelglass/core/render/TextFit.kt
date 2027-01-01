package com.smnexstudio.panelglass.core.render

import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import com.smnexstudio.panelglass.core.model.Lang

/**
 * Text fitting shared by the reader's [RegionRenderer] and the Studio's [StudioRenderer]: the largest size at which the
 * wrapped text fits a box, by binary search on two tests that only get harder as the size grows (the layout's height
 * fits; the widest unbreakable run fits the width). Reading line widths or break positions back from the layout made
 * sizes fail at random and drove text to ~10 px (CLAUDE.md), so nothing else is tested.
 */
internal object TextFit {
    const val LINE_SPACING = 0.95f

    /**
     * The line spacing a target language is drawn with: Arabic gets more air between its lines, every other language
     * keeps what it has always had.
     *
     * Arabic's lettering carries its marks above and below the line, and at the spacing that suits Latin and Japanese
     * they crowd the line under them. His number: 1.15 for Arabic, 0.95 for everything else. Nothing about the fit
     * itself changes; this is the multiplier and only the multiplier.
     */
    fun lineSpacingFor(lang: Lang): Float = if (lang == Lang.AR) 1.15f else LINE_SPACING

    /**
     * Largest text size whose wrapped layout fits [w]×[h] with every word whole on its line.
     *
     * [minSize] is a preference, not a licence: when nothing fits at it, the size goes below it until the line does fit,
     * because a line that overflows the shape it was given is worse than one that is smaller than the caller asked for.
     * A unit lettered at the readable floor of a 940 px page - 23 px - in a balloon whose half holds fourteen came back
     * with the Arabic running over the balloon's outline and onto the page beside it, which is what this rule stops.
     */
    fun fit(
        text: String, w: Int, h: Int, tp: TextPaint, maxSize: Float, minSize: Float, why: StringBuilder? = null,
        alignment: Layout.Alignment = Layout.Alignment.ALIGN_CENTER, rtl: Boolean = false,
        spacing: Float = LINE_SPACING,
    ): StaticLayout {
        var lo = minSize; var hi = maxSize
        var best: StaticLayout? = null
        repeat(8) {
            val mid = (lo + hi) / 2f
            tp.textSize = mid
            val l = layout(text, w, tp, alignment, rtl, spacing)
            val tall = l.height > h
            val wide = longestWord(text, tp) > w
            val fits = !tall && !wide
            why?.append(" ")?.append(mid.toInt())?.append(if (fits) "ok" else (if (tall) "T" else "") + (if (wide) "W" else ""))
            if (fits) { best = l; lo = mid } else hi = mid
        }
        if (best == null) {
            // Down from the floor, a pixel at a time: the first size that fits is the largest one that does, and a floor
            // that cannot be met is given up rather than drawn outside the box.
            var size = minSize
            while (size >= 1f) {
                tp.textSize = size
                if (longestWord(text, tp) <= w && layout(text, w, tp, alignment, rtl, spacing).height <= h) break
                size -= 1f
            }
            if (size < 1f) size = 1f
            tp.textSize = size
            best = layout(text, w, tp, alignment, rtl, spacing)
        } else {
            tp.textSize = lo
        }
        return best!!
    }

    /** Whether [text] at the paint's size lays out in [w]×[h] with no word split across lines. */
    fun fitsAt(text: String, w: Int, h: Int, tp: TextPaint): Boolean =
        longestWord(text, tp) <= w && layout(text, w, tp).height <= h

    /** Width of the widest unbreakable run of [text] at the paint's current size. */
    fun longestWord(text: String, tp: TextPaint): Float = RegionRenderer.longestRun(text) { s, e -> tp.measureText(text, s, e) }

    fun layout(
        text: String, w: Int, tp: TextPaint, alignment: Layout.Alignment = Layout.Alignment.ALIGN_CENTER, rtl: Boolean = false,
        spacing: Float = LINE_SPACING,
    ): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, tp, w.coerceAtLeast(1))
            .setAlignment(alignment)
            .setLineSpacing(0f, spacing)
            .setIncludePad(false)
            .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
            .setTextDirection(if (rtl) TextDirectionHeuristics.FIRSTSTRONG_RTL else TextDirectionHeuristics.FIRSTSTRONG_LTR)
            .build()
}
