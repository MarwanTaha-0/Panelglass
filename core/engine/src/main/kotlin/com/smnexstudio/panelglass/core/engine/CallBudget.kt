package com.smnexstudio.panelglass.core.engine

/**
 * How much one engine call may carry.
 *
 * A text item is a line of JSON in the reply; a crop is a picture the provider bills on top of that. The two are
 * capped separately: 60 text items fit one reply comfortably, while 60 crops in one request is a large bill and a slow
 * upload on a phone. [MAX_IMAGES] keeps the picture part of a call bounded whatever the page holds, so a page of 60
 * bubbles goes as 8 calls of 8 crops instead of one call of 60 (which is what it did: the only cap was [MAX_ITEMS]
 * items, and every item of a page a vision engine reads carries its own crop).
 */
object CallBudget {
    /** Text items per call: what `LlmContract.outputBudget` was sized for. */
    const val MAX_ITEMS = 60

    /** Crops per call. A crop is one Gemini image tile (~258 tokens), so this is ~2k input tokens of pictures. */
    const val MAX_IMAGES = 8

    /**
     * How many of [items] the next call takes: at most [MAX_ITEMS] items, and at most [MAX_IMAGES] of those that send
     * a picture. Never 0 for a non-empty list, so a lane always makes progress.
     */
    fun take(items: Int, isImage: (Int) -> Boolean): Int {
        if (items <= 0) return 0
        var n = 0
        var images = 0
        while (n < items && n < MAX_ITEMS) {
            if (isImage(n)) {
                if (images >= MAX_IMAGES) break
                images++
            }
            n++
        }
        return n.coerceAtLeast(1)
    }

    /** The per-call item counts [items] is split into, in order. Every item lands in exactly one call. */
    fun plan(items: Int, isImage: (Int) -> Boolean): List<Int> {
        val out = ArrayList<Int>()
        var done = 0
        while (done < items) {
            val take = take(items - done) { isImage(done + it) }
            out += take
            done += take
        }
        return out
    }
}
