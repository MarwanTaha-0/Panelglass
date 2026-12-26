package com.smnexstudio.panelglass.feature.studio.export

import android.graphics.Canvas
import android.graphics.Paint

/**
 * The mark a page carries when he accepted it as it is: one small badge in the top-right corner, two-tone so it reads on
 * any art, sized against the page so it keeps the same weight at any resolution.
 *
 * Two tones because one colour disappears: a white ring is lost on white paper and a black one on black ink. The badge
 * is a light disc with a dark rim and a dark diagonal, so on light art the rim and the stroke carry it, and on dark art
 * the disc does. It is drawn on the written image only, never on the source, the clean layer on disk or the page he
 * reviews, and never before the lettering, so it cannot sit under a bubble it was meant to sit beside.
 */
internal object AcceptedMark {
    /** The badge's diameter as a fraction of the page's width: 3.2% is 26 px on an 800 px page, 51 px at 1600. */
    private const val FRACTION = 0.032f
    private const val MIN_PX = 18f
    private const val MAX_PX = 96f
    /** Its distance from the page's edge, as a fraction of its own diameter. */
    private const val MARGIN = 0.7f
    /** The rim's thickness, as a fraction of the diameter. */
    private const val RING = 0.16f
    /** The disc: the app's paper tone, light enough to stand on black ink. */
    private const val FILL = 0xFFF5F0E6.toInt()
    /** The rim and the stroke: near-black, dark enough to stand on white paper. */
    private const val INK = 0xE6000000.toInt()

    /** The badge's diameter for a page [pageWidth] pixels wide, after the floor and the ceiling. */
    fun diameter(pageWidth: Int): Float = (pageWidth * FRACTION).coerceIn(MIN_PX, MAX_PX)

    fun draw(canvas: Canvas, pageWidth: Int) {
        val d = diameter(pageWidth)
        val r = d / 2f
        val margin = d * MARGIN
        val cx = pageWidth - margin - r
        val cy = margin + r
        val ring = (d * RING).coerceAtLeast(1.5f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.style = Paint.Style.FILL
        paint.color = FILL
        canvas.drawCircle(cx, cy, r, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = ring
        paint.color = INK
        canvas.drawCircle(cx, cy, r - ring / 2f, paint)
        // The diagonal, inside the rim: the shape reads as "passed over" at a glance and needs no glyph in any language.
        val k = r * 0.55f
        paint.strokeWidth = ring
        paint.strokeCap = Paint.Cap.ROUND
        canvas.drawLine(cx - k, cy + k, cx + k, cy - k, paint)
    }
}
