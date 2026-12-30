package com.smnexstudio.panelglass.core.ocr

/**
 * Whether the ink inside one glyph's box is a question mark rather than a letter with a stem.
 *
 * A question mark is drawn as a shape above and a separate dot below, and a P's stem runs unbroken to the bottom of its
 * box. The rule looks for a blank row in the lower part of the glyph with a short, narrow blob under it, and the blob has
 * to sit inside the columns of the shape above. Anything else - a dot touching the shape, a stem reaching the bottom, a
 * box with no blank row at all - is not a question mark, and the recogniser's own reading is kept.
 *
 * The box is the one ML Kit reported for the symbol, which is not the glyph: a question mark read as a P comes back in a
 * box wide enough for the P's bowl, with the glyph's ink against the left edge. That is why the dot is measured against
 * the shape above it and not against the box.
 *
 * Measured before it was written: rendered question marks and P from seven fonts at ten sizes each, and the balloon that
 * was read as "LARGEP" - every question mark passed, no P did, and the balloon's other letters were left alone.
 */
internal object QuestionMarkInk {
    private const val BLACK = 0xFF000000.toInt()

    /** [argb] is the glyph's own box, row by row, [width] × [height] of it. */
    fun looksLikeQuestionMark(argb: IntArray, width: Int, height: Int): Boolean {
        if (width < 3 || height < 6 || argb.size != width * height) return false
        val ink = HighContrast.binarize(argb) ?: return false
        // The box is the one ML Kit reported for the symbol, and it is padded: taller and wider than the ink it holds.
        // Measured against the box, the blank rows under the glyph are the last rows of the box and the dot under them
        // is never found, so the glyph is measured where its ink actually is.
        var top = height
        var bottom = -1
        var left = width
        var right = -1
        for (y in 0 until height) for (x in 0 until width) if (ink[y * width + x] == BLACK) {
            if (y < top) top = y
            if (y > bottom) bottom = y
            if (x < left) left = x
            if (x > right) right = x
        }
        if (bottom < 0) return false
        val glyphHeight = bottom - top + 1
        val glyphWidth = right - left + 1
        if (glyphWidth < 3 || glyphHeight < 6) return false
        val rows = IntArray(glyphHeight)
        for (y in 0 until glyphHeight) {
            var n = 0
            for (x in 0 until glyphWidth) if (ink[(top + y) * width + left + x] == BLACK) n++
            rows[y] = n
        }
        // A blank row in the lower part of the glyph, with ink under it: the gap between the shape and the dot.
        val from = (glyphHeight * 45) / 100
        val lastBlank = (from until glyphHeight).lastOrNull { rows[it] == 0 } ?: return false
        val below = (lastBlank + 1 until glyphHeight).filter { rows[it] > 0 }
        if (below.isEmpty()) return false
        // The dot is short and narrow: a stem reaching the bottom is neither, and a serif is not a dot.
        if (below.last() - below.first() + 1 > (glyphHeight * 30) / 100) return false
        var aboveLeft = Int.MAX_VALUE
        var aboveRight = -1
        for (y in 0..lastBlank) for (x in 0 until glyphWidth) if (ink[(top + y) * width + left + x] == BLACK) {
            if (x < aboveLeft) aboveLeft = x
            if (x > aboveRight) aboveRight = x
        }
        if (aboveRight < 0) return false
        var dotLeft = Int.MAX_VALUE
        var dotRight = -1
        for (y in below) for (x in 0 until glyphWidth) if (ink[(top + y) * width + left + x] == BLACK) {
            if (x < dotLeft) dotLeft = x
            if (x > dotRight) dotRight = x
        }
        if (dotRight < 0) return false
        if (dotRight - dotLeft + 1 > (glyphWidth * 55) / 100) return false
        // Under the shape, not beside it: a mark at the edge of the box is not a question mark's dot.
        return dotLeft >= aboveLeft - 2 && dotRight <= aboveRight + 2
    }
}
