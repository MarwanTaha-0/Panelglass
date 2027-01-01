package com.smnexstudio.panelglass.core.render

import kotlin.math.max
import kotlin.math.min

/**
 * Where text fits inside a speech balloon whose stored shape is only its bounding rectangle (detection gives a box, not
 * the oval). The balloon's paper is flood-filled on the clean layer from the box's centre, and the largest centred
 * rectangle inside that paper is the text box. An oval's box corners are art, so text fitted to the box alone ran out
 * of the balloon there. Pure (pixels in, a rectangle out), so it is tested on the JVM.
 */
object BalloonFit {
    /** A pixel this light (0–255, by luma) is paper; the balloon's outline and the art around it are darker. */
    const val PAPER_LUMA = 200

    /** The paper must cover this share of the box, or it is not a balloon's inside (a caption on art, a dark panel). */
    const val MIN_SHARE = 0.25f

    /**
     * The most a pixel may sit from the balloon's own colour and still be its fill, on a balloon with no paper in it.
     *
     * The gap is taken from the box's own spread - a quarter of it, never more than this and never less than eight -
     * because a fixed gap swallows the art on a canvas that is one flat dark: the dark bubbles the chapter draws are
     * filled with ink of their own, and the art around them is dark too.
     */
    const val MAX_COLOUR_GAP = 24

    /** How many of the box's own colours are tried before a balloon with no paper in it is given up on. */
    private const val COLOUR_CANDIDATES = 4

    /**
     * The text rectangle inside the balloon in [pixels] (ARGB, [w] × [h], the balloon's box and nothing else), in those
     * pixels' coordinates; null when no balloon's inside is found from near the centre.
     */
    fun interior(pixels: IntArray, w: Int, h: Int, insetShare: Float = 0.04f): FRect? {
        if (w < 8 || h < 8 || pixels.size < w * h) return null
        val paper = BooleanArray(w * h) { luma(pixels[it]) >= PAPER_LUMA }
        val seed = seed(paper, w, h) ?: return null
        val inside = closeHoles(fill(paper, w, h, seed), w, h)
        var count = 0
        var sx = 0L
        var sy = 0L
        for (i in inside.indices) if (inside[i]) { count++; sx += i % w; sy += i / w }
        if (count < MIN_SHARE * w * h) return null
        // Centred on the paper's centroid, as wide and tall as the paper's spread allows, then shrunk until it fits.
        val cx = sx.toFloat() / count
        val cy = sy.toFloat() / count
        val hw = min(cx, w - 1 - cx)
        val hh = min(cy, h - 1 - cy)
        var lo = 0f
        var hi = 1f
        repeat(16) {
            val s = (lo + hi) / 2f
            if (fits(inside, w, h, cx, cy, hw * s, hh * s)) lo = s else hi = s
        }
        if (lo <= 0.05f) return null
        val r = FRect(cx - hw * lo, cy - hh * lo, cx + hw * lo, cy + hh * lo)
        return r.inset(min(r.width, r.height) * insetShare)
    }

    /**
     * The balloon's own outline in [pixels] (its box only, [w] × [h], text may still be in it): the paper flood-filled from
     * near the centre with its holes (the text) closed, then [points] rays from its centroid to where the paper ends,
     * pushed [grow] px out to reach the balloon's line. Box coordinates, clockwise from the right; null when no balloon's
     * inside is found (a caption on art, a dark panel), so the caller keeps its rectangle.
     */
    fun outline(pixels: IntArray, w: Int, h: Int, points: Int = 32, grow: Float = 2f): List<Pair<Float, Float>>? {
        if (w < 8 || h < 8 || pixels.size < w * h) return null
        // The balloon's paper first, which is what almost every balloon is, and the balloon's own colour after it for the
        // dark ones: a bubble filled with ink, on art that is dark too, has no paper in it at all, and the paper's own
        // test handed its rectangle back - the clean then ran over the whole crop and erased what sat in its margin.
        val inside = paperRegion(pixels, w, h) ?: colourRegion(pixels, w, h) ?: return null
        var count = 0
        var sx = 0L
        var sy = 0L
        for (i in inside.indices) if (inside[i]) { count++; sx += i % w; sy += i / w }
        if (count < MIN_SHARE * w * h) return null
        val cx = sx.toFloat() / count
        val cy = sy.toFloat() / count
        val reach = kotlin.math.hypot(w.toFloat(), h.toFloat())
        return (0 until points).map { k ->
            val a = 2.0 * Math.PI * k / points
            val dx = kotlin.math.cos(a).toFloat()
            val dy = kotlin.math.sin(a).toFloat()
            var r = 0f
            // Out along the ray while still inside the balloon.
            while (r < reach) {
                val x = (cx + dx * (r + 0.5f)).toInt()
                val y = (cy + dy * (r + 0.5f)).toInt()
                if (x !in 0 until w || y !in 0 until h || !inside[y * w + x]) break
                r += 0.5f
            }
            ((cx + dx * (r + grow)).coerceIn(0f, w.toFloat())) to ((cy + dy * (r + grow)).coerceIn(0f, h.toFloat()))
        }
    }

    /** The balloon's paper, its holes closed: null when the box has no balloon's worth of it, or none near its middle. */
    private fun paperRegion(pixels: IntArray, w: Int, h: Int): BooleanArray? {
        val paper = BooleanArray(w * h) { luma(pixels[it]) >= PAPER_LUMA }
        val seed = seed(paper, w, h) ?: return null
        val inside = closeHoles(fill(paper, w, h, seed), w, h)
        var count = 0
        for (i in inside.indices) if (inside[i]) count++
        return if (count < MIN_SHARE * w * h) null else inside
    }

    /**
     * The balloon filled with its own colour: the dark bubbles, and the shape of a balloon whose paper is not light.
     *
     * The colours of the box are tried by how much of it they are - the art around the balloon is usually the most, and
     * the balloon's flat fill comes next, ahead of every colour of a picture - and the first one that fills like a
     * balloon is the balloon. A colour that fills the whole box is the art itself and is refused: the box is the balloon
     * plus the crop's margin, so a real balloon stops short of at least one edge.
     */
    private fun colourRegion(pixels: IntArray, w: Int, h: Int): BooleanArray? {
        val gap = colourGap(pixels, w, h)
        val counts = HashMap<Int, Int>()
        for (i in 0 until w * h) counts[pixels[i]] = (counts[pixels[i]] ?: 0) + 1
        for (colour in counts.entries.sortedByDescending { it.value }.take(COLOUR_CANDIDATES).map { it.key }) {
            regionOf(pixels, w, h, colour, gap)?.let { return it }
        }
        return null
    }

    /** The pixels within [gap] of [colour] that fill from near the box's middle, if they fill like a balloon. */
    private fun regionOf(pixels: IntArray, w: Int, h: Int, colour: Int, gap: Int): BooleanArray? {
        val r0 = (colour shr 16) and 0xFF
        val g0 = (colour shr 8) and 0xFF
        val b0 = colour and 0xFF
        val match = BooleanArray(w * h) { i ->
            val c = pixels[i]
            kotlin.math.abs(((c shr 16) and 0xFF) - r0) <= gap &&
                kotlin.math.abs(((c shr 8) and 0xFF) - g0) <= gap &&
                kotlin.math.abs((c and 0xFF) - b0) <= gap
        }
        val seed = seed(match, w, h) ?: return null
        val inside = closeHoles(fill(match, w, h, seed), w, h)
        var count = 0
        for (i in inside.indices) if (inside[i]) count++
        if (count < MIN_SHARE * w * h) return null
        val left = (0 until h).any { inside[it * w] }
        val right = (0 until h).any { inside[it * w + w - 1] }
        val top = (0 until w).any { inside[it] }
        val bottom = (0 until w).any { inside[(h - 1) * w + it] }
        if (left && right && top && bottom) return null
        return inside
    }

    /** A quarter of the box's own spread of luma, at least eight and at most [MAX_COLOUR_GAP]. */
    private fun colourGap(pixels: IntArray, w: Int, h: Int): Int {
        var lo = 255
        var hi = 0
        for (i in 0 until w * h) {
            val l = luma(pixels[i])
            if (l < lo) lo = l
            if (l > hi) hi = l
        }
        return max(8, (hi - lo) / 4).coerceAtMost(MAX_COLOUR_GAP)
    }

    /** A balloon found from its paper: text rectangles of several shapes, and its outline (box coordinates). */
    class Shape(val boxes: List<FRect>, val outline: List<Pair<Float, Float>>)

    /**
     * [interior] and [outline] from one flood fill, with the largest centred rectangle for each width : height ratio in
     * [aspects] (null: the box's own) instead of the box's shape alone: a spiky or slanted balloon holds a wide or square
     * rectangle far larger than one shaped like its box. Null when no balloon's inside is found from near the centre.
     */
    fun shape(pixels: IntArray, w: Int, h: Int, aspects: List<Float?>, insetShare: Float = 0.04f, points: Int = 32, grow: Float = 2f): Shape? {
        if (w < 8 || h < 8 || pixels.size < w * h) return null
        val paper = BooleanArray(w * h) { luma(pixels[it]) >= PAPER_LUMA }
        val seed = seed(paper, w, h) ?: return null
        val inside = closeHoles(fill(paper, w, h, seed), w, h)
        var count = 0
        var sx = 0L
        var sy = 0L
        for (i in inside.indices) if (inside[i]) { count++; sx += i % w; sy += i / w }
        if (count < MIN_SHARE * w * h) return null
        val cx = sx.toFloat() / count
        val cy = sy.toFloat() / count
        val roomW = min(cx, w - 1 - cx)
        val roomH = min(cy, h - 1 - cy)
        val boxes = aspects.mapNotNull { aspect ->
            var hw = roomW
            var hh = roomH
            if (aspect != null && roomH > 0f) { if (roomW / roomH > aspect) hw = roomH * aspect else hh = roomW / aspect }
            var lo = 0f
            var hi = 1f
            repeat(16) {
                val s = (lo + hi) / 2f
                if (fits(inside, w, h, cx, cy, hw * s, hh * s)) lo = s else hi = s
            }
            if (lo <= 0.05f) null
            else FRect(cx - hw * lo, cy - hh * lo, cx + hw * lo, cy + hh * lo).let { it.inset(min(it.width, it.height) * insetShare) }
        }
        val reach = kotlin.math.hypot(w.toFloat(), h.toFloat())
        val outline = (0 until points).map { k ->
            val a = 2.0 * Math.PI * k / points
            val dx = kotlin.math.cos(a).toFloat()
            val dy = kotlin.math.sin(a).toFloat()
            var r = 0f
            while (r < reach) {
                val x = (cx + dx * (r + 0.5f)).toInt()
                val y = (cy + dy * (r + 0.5f)).toInt()
                if (x !in 0 until w || y !in 0 until h || !inside[y * w + x]) break
                r += 0.5f
            }
            ((cx + dx * (r + grow)).coerceIn(0f, w.toFloat())) to ((cy + dy * (r + grow)).coerceIn(0f, h.toFloat()))
        }
        return Shape(boxes, outline)
    }

    private fun luma(c: Int): Int = (((c shr 16) and 0xFF) * 299 + ((c shr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000

    /** The paper pixel nearest the centre (the cleaned text may leave a speck right on it). */
    private fun seed(paper: BooleanArray, w: Int, h: Int): Int? {
        val cx = w / 2
        val cy = h / 2
        val reach = min(w, h) / 4
        for (r in 0..reach) for (dy in -r..r) for (dx in -r..r) {
            if (max(kotlin.math.abs(dx), kotlin.math.abs(dy)) != r) continue
            val x = cx + dx
            val y = cy + dy
            if (x in 0 until w && y in 0 until h && paper[y * w + x]) return y * w + x
        }
        return null
    }

    /** Four-way flood fill over paper from [seed] (an explicit stack: no recursion on a large balloon). */
    private fun fill(paper: BooleanArray, w: Int, h: Int, seed: Int): BooleanArray {
        val inside = BooleanArray(w * h)
        val stack = IntArray(w * h)
        var top = 0
        stack[top++] = seed
        inside[seed] = true
        while (top > 0) {
            val i = stack[--top]
            val x = i % w
            val y = i / w
            if (x > 0) push(i - 1, paper, inside, stack, top).let { if (it) top++ }
            if (x < w - 1) push(i + 1, paper, inside, stack, top).let { if (it) top++ }
            if (y > 0) push(i - w, paper, inside, stack, top).let { if (it) top++ }
            if (y < h - 1) push(i + w, paper, inside, stack, top).let { if (it) top++ }
        }
        return inside
    }

    /**
     * The balloon with its holes filled: whatever the paper encloses (a speck the cleanup left, a heart drawn in the
     * balloon) is inside too. The outside is what the box's border reaches through non-paper; the rest is the balloon.
     */
    private fun closeHoles(inside: BooleanArray, w: Int, h: Int): BooleanArray {
        val open = BooleanArray(w * h) { !inside[it] }
        val outside = BooleanArray(w * h)
        val stack = IntArray(w * h)
        var top = 0
        fun seed(i: Int) { if (open[i] && !outside[i]) { outside[i] = true; stack[top++] = i } }
        for (x in 0 until w) { seed(x); seed((h - 1) * w + x) }
        for (y in 0 until h) { seed(y * w); seed(y * w + w - 1) }
        while (top > 0) {
            val i = stack[--top]
            val x = i % w
            val y = i / w
            if (x > 0) seed(i - 1)
            if (x < w - 1) seed(i + 1)
            if (y > 0) seed(i - w)
            if (y < h - 1) seed(i + w)
        }
        return BooleanArray(w * h) { !outside[it] }
    }

    private fun push(j: Int, paper: BooleanArray, inside: BooleanArray, stack: IntArray, top: Int): Boolean {
        if (!paper[j] || inside[j]) return false
        inside[j] = true
        stack[top] = j
        return true
    }

    /** Every point of a 9 × 9 grid over the rectangle (edges included) is inside the balloon. */
    private fun fits(inside: BooleanArray, w: Int, h: Int, cx: Float, cy: Float, hw: Float, hh: Float): Boolean {
        for (i in 0..8) for (j in 0..8) {
            val x = (cx - hw + 2 * hw * i / 8f).toInt()
            val y = (cy - hh + 2 * hh * j / 8f).toInt()
            if (x !in 0 until w || y !in 0 until h || !inside[y * w + x]) return false
        }
        return true
    }
}
