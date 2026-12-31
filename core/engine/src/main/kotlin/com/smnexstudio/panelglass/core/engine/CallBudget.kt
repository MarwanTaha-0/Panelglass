package com.smnexstudio.panelglass.core.engine

import kotlin.math.ceil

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
     *
     * [seamAt] is the queue position of a seam item that rides behind the page it belongs to. It joins this call when it
     * is the very next item and the call still has a text slot and a picture slot, because a call that stops one short
     * of it pays a whole call for one line: the item is the page's last one, and the page is what the call is for. A
     * full call is still a full call - the unit then goes with the next page's items, or on its own.
     */
    fun take(items: Int, seamAt: Int? = null, isImage: (Int) -> Boolean): Int {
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
        if (seamAt != null && seamAt == n && n < items && n < MAX_ITEMS && images < MAX_IMAGES) n++
        return n.coerceAtLeast(1)
    }

    /** Bubbles a page is assumed to hold before detection has run: an average manhwa page, for the pre-run estimate. */
    const val REGIONS_PER_PAGE = 10

    /**
     * Pages a chapter is assumed to hold: what a batch's selection counts, so the estimate before a run multiplies by
     * it. A manhwa chapter is about this long; the real count is only known once its files are read.
     */
    const val PAGES_PER_CHAPTER = 20

    /** Rough tokens one text item costs, in the prompt and in the reply. */
    const val TOKENS_PER_ITEM = 90

    /** Gemini's documented cost of one image up to 384 px, which `CropJpeg` stays near. */
    const val TOKENS_PER_IMAGE = 258

    /** The reply's own cap: the same number `LlmContract.MAX_OUTPUT_TOKENS` asks a provider for. */
    const val OUTPUT_CAP_PER_CALL = 8192

    /** The prompt itself (rules, glossary, notes), once per call. */
    const val TOKENS_PER_CALL = 400

    /** What [items] items, [images] of them pictures, are likely to cost. An estimate for a warning before a run. */
    fun estimate(items: Int, images: Int): Cost {
        val n = items.coerceAtLeast(0)
        if (n == 0) return Cost(0, 0, 0, 0)
        val pics = images.coerceIn(0, n)
        val calls = maxOf(1, ceil(pics.toDouble() / MAX_IMAGES).toInt(), ceil(n.toDouble() / MAX_ITEMS).toInt())
        val input = n * TOKENS_PER_ITEM + pics * TOKENS_PER_IMAGE + calls * TOKENS_PER_CALL
        // Mirrors LlmContract.outputBudget: 300 base + 120 per item, never more than 8192 per call.
        val output = minOf(calls.toLong() * OUTPUT_CAP_PER_CALL, calls.toLong() * 300 + n.toLong() * 120).toInt()
        return Cost(calls, pics, input, output)
    }

    /**
     * What [pages] pages are likely to cost before anything is read: [regionsPerPage] bubbles a page, and one picture
     * per bubble for an engine that reads the crops itself ([EngineId.readsCrops]). The bubble count is an assumption:
     * the real one is only known after detection.
     *
     * Pages never share a call: the translate stage builds every page's job with `immediate = true`, so a page's
     * bubbles go in their own request. Dividing the whole selection by [MAX_ITEMS] instead made a chapter of twenty
     * pages read as four calls where the run makes twenty, which is the number a paid engine bills.
     *
     * A page is not always one call either. A call carries at most [MAX_ITEMS] items and, for an engine that reads the
     * crops, at most [MAX_IMAGES] pictures - and every bubble of such a page carries one. A ten-bubble page is therefore
     * two calls, and the reply ceiling is the sum of the calls' own: the estimate used to count one call a page and one
     * page's ceiling, which read a chapter of ten-bubble pages as half the calls and half the output it would bill.
     */
    fun estimatePages(pages: Int, readsCrops: Boolean, regionsPerPage: Int = REGIONS_PER_PAGE): Cost {
        val n = pages.coerceAtLeast(0)
        if (n == 0) return Cost(0, 0, 0, 0)
        val perPage = regionsPerPage.coerceAtLeast(1)
        val items = n * perPage
        val pics = if (readsCrops) items else 0
        val byItems = (perPage + MAX_ITEMS - 1) / MAX_ITEMS
        val byPictures = if (readsCrops) (perPage + MAX_IMAGES - 1) / MAX_IMAGES else 1
        val callsPerPage = maxOf(1, byItems, byPictures)
        val calls = n * callsPerPage
        // The items one call of this page carries: what its own reply budget is sized for.
        val perCallItems = (perPage + callsPerPage - 1) / callsPerPage
        val input = items * TOKENS_PER_ITEM + pics * TOKENS_PER_IMAGE + calls * TOKENS_PER_CALL
        // Mirrors LlmContract.outputBudget for one call: 300 base + 120 per item, never more than 8192 a call.
        val output = calls.toLong() * minOf(OUTPUT_CAP_PER_CALL.toLong(), 300L + perCallItems.toLong() * 120L)
        return Cost(calls, pics, input, output.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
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

    /** An estimate's numbers: calls, pictures and tokens, and their sum. */
    class Cost(val calls: Int, val images: Int, val inputTokens: Int, val outputTokens: Int) {
        val totalTokens: Int get() = inputTokens + outputTokens
    }
}
