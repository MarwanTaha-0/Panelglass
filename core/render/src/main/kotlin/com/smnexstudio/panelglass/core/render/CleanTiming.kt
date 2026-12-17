package com.smnexstudio.panelglass.core.render

/**
 * Where a page's cleaning time went, filled by [PageCleaner] as it works so the run can write one line with the whole
 * page in it: the decode and the PNG write happen outside the cleaner, the pixels, the eraser and the model inside it.
 *
 * Milliseconds, measured with [System.nanoTime] around each step, so they are a measurement rather than a guess. What is
 * not timed here is the work around them - the database reads, the scaling of bubbles and strokes, the mark at the end -
 * and the run's line carries that as `other`, the total minus these parts, so the numbers add up instead of leaving a
 * gap that could be mistaken for a step.
 *
 * [fill], [inpaint], [halo] and [mask] are the same counts the cleaner has always logged: how many bubbles took each
 * erase path, which is what says whether a page's time went into the model or into a flood fill. [strokeClean] and
 * [strokeRestore] count the brush strokes, which take two paths of their own and are otherwise invisible in a count of
 * bubbles: a page can reach every erase path and never once apply a stroke.
 */
class CleanTiming {
    /** Reading the page's pixels into the pass's own array and writing them back. */
    var pixelsMs = 0L

    /** The eraser over every bubble's crop: the flood fills, the grey passes, the ray fills and the gates. */
    var eraseMs = 0L

    /** The cleanup model, every fill on the page together. */
    var lamaMs = 0L

    var fill = 0
    var inpaint = 0
    var halo = 0
    var mask = 0

    /** Of the [mask] bubbles, the ones the eraser refused because the fill would have smeared the art. */
    var rejected = 0

    /** Of the [mask] bubbles, the ones where the eraser found no text to remove at all. */
    var none = 0

    /** Strokes that inpainted what they cover. */
    var strokeClean = 0

    /** Strokes that brought the page's own pixels back. */
    var strokeRestore = 0

    internal fun addErase(method: EraseResult.Method) {
        when (method) {
            EraseResult.Method.CONTAINER_FILL -> fill++
            EraseResult.Method.INPAINT -> inpaint++
            EraseResult.Method.HALO_FILL -> halo++
            EraseResult.Method.REJECTED_SMEAR -> { mask++; rejected++ }
            else -> { mask++; none++ }
        }
    }
}
