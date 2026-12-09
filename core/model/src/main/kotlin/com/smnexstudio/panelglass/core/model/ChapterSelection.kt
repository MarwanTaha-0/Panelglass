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

    /** The indexes of [numbers] in numeric order, with the ones that have no number last, in the order given. */
    fun order(numbers: List<Float?>): List<Int> {
        val numbered = numbers.indices.filter { numbers[it] != null }.sortedBy { numbers[it] }
        val unnumbered = numbers.indices.filter { numbers[it] == null }
        return numbered + unnumbered
    }
}
