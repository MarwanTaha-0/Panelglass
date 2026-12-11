package com.smnexstudio.panelglass.core.model

/**
 * Which chapters of a series a batch takes.
 *
 * A series is worked in numeric order, never name order: chapter 10 comes after chapter 9, and a half chapter (10.5)
 * sits between them. A range is inclusive at both ends, so "3 to 5" takes 3, 3.5, 4, 5. A chapter the folder gave no
 * number at all cannot sit inside a range, so it is only taken when the whole series is.
 */
object ChapterSelection {

    /**
     * The indexes of [numbers] a batch takes, in the order they should be worked: [from] and [to] both null is the
     * whole series; otherwise the chapters whose number is between them, both ends included.
     */
    fun pick(numbers: List<Float?>, from: Float? = null, to: Float? = null): List<Int> {
        if (from == null || to == null) return order(numbers)
        val low = minOf(from, to)
        val high = maxOf(from, to)
        return order(numbers).filter { i -> numbers[i]?.let { it in low..high } == true }
    }

    /**
     * A place in the list a batch sheet shows: a chapter the folder holds, or a stretch of numbers it does not.
     *
     * A Mihon folder often has chapters missing, and a list that only showed what is there would number 1, 2, 3, 4 for
     * a series whose fourth chapter on disk is chapter 6. The gap has to hold its place, or the number beside every
     * chapter after it is a lie about which chapter he is choosing.
     */
    sealed interface Place {
        /** The chapter at [index] of the numbers list he was given. */
        data class Chapter(val index: Int) : Place

        /** Chapters [from] to [to] that the folder does not hold, both ends included. */
        data class Missing(val from: Int, val to: Int) : Place
    }

    /** How many missing chapters in a row are worth one row instead of one each. */
    const val MISSING_RUN = 3

    /**
     * The list to show, in the order it should read: every chapter the folder holds in numeric order, with the numbers
     * it skips shown in their places. A run of [MISSING_RUN] or more missing chapters is one row covering the run,
     * because a folder with fifty chapters missing should not push the chapters he has off the sheet; one or two are
     * shown one by one, where a single row per number says exactly which one is gone.
     *
     * Only the span the folder covers is listed: nothing is invented before its first chapter or after its last. A
     * chapter with no number cannot sit in a numbered place, so it comes last, as it does in a batch's order.
     */
    fun places(numbers: List<Float?>): List<Place> {
        val numbered = numbers.indices.filter { numbers[it] != null }.sortedBy { numbers[it] }
        val unnumbered = numbers.indices.filter { numbers[it] == null }
        if (numbered.isEmpty()) return unnumbered.map { Place.Chapter(it) }
        // The first whole number the folder covers is the first chapter's own whole part, rounded the same way
        // [byWhole] below keys its chapters: a series that opens on a half chapter (0.5, 10.5) lists that chapter
        // instead of starting at the whole number after it. Rounded up, the loop never reached the chapter's own key,
        // and the chapter was left out of the sheet altogether.
        val lowest = numbers[numbered.first()]!!.toInt()
        val highest = numbers[numbered.last()]!!.toInt()
        // A chapter number's whole part is the chapter it belongs to, so a half chapter sits with its own number
        // rather than opening a gap of its own.
        val byWhole = numbered.groupBy { numbers[it]!!.toInt() }
        val places = mutableListOf<Place>()
        var runFrom: Int? = null
        fun closeRun(at: Int) {
            val start = runFrom ?: return
            if (at - start + 1 >= MISSING_RUN) places += Place.Missing(start, at)
            else (start..at).forEach { places += Place.Missing(it, it) }
            runFrom = null
        }
        for (whole in lowest..highest) {
            val here = byWhole[whole]
            if (here == null) {
                if (runFrom == null) runFrom = whole
            } else {
                closeRun(whole - 1)
                here.forEach { places += Place.Chapter(it) }
            }
        }
        closeRun(highest)
        unnumbered.forEach { places += Place.Chapter(it) }
        return places
    }

    /** The indexes of [numbers] in numeric order, with the ones that have no number last, in the order given. */
    fun order(numbers: List<Float?>): List<Int> {
        val numbered = numbers.indices.filter { numbers[it] != null }.sortedBy { numbers[it] }
        val unnumbered = numbers.indices.filter { numbers[it] == null }
        return numbered + unnumbered
    }
}
