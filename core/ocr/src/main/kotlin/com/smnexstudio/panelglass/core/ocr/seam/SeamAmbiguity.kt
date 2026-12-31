package com.smnexstudio.panelglass.core.ocr.seam

import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.RegionKind

/** One crossing of a boundary, with the ink it is made of: band indices, row-major, at the band's own width. */
data class SeamCrossingInk(val rect: IntRect, val pixels: IntArray = IntArray(0))

/**
 * What a boundary with more than one crossing is worth, once the two pages' own detections are known.
 *
 * More than one line over one seam has no single element to carry, and the verdict says so rather than quietly taking the
 * biggest one. But the crossings are not all elements: on a page that is a slice of a larger picture, art, lettering and
 * a balloon's edge can all meet the join. What separates them is what the app's own reader found there, and the question
 * is asked by consequence rather than by kind: a crossing is a cut when the ink it is made of sits inside something this
 * run will translate or erase. A balloon cut by the join is the case this whole pass exists for, and it is a cut whether
 * the reader called it ENCLOSED (a bright balloon), CAPTION (a flat dark one) or FREE (lettering with no balloon at all,
 * which is common in manhwa and is translated and cleaned just the same).
 *
 * A sound effect is the one kind that is not automatically content: it is a kind the reader assigns from the text it
 * read, and English lettering never becomes one, so a rule built on the kind alone would miss every English sound effect
 * in a chapter and take every Japanese one. It counts when the run's own setting replaces sound effects, because then
 * the run will erase it, and it does not count when the setting leaves them alone.
 */
object SeamAmbiguity {

    /**
     * The letters in a region's text, by the one rule the whole seam pass counts by: letters and digits, nothing else.
     *
     * "CAPTAIN..." is seven, "P!" is one, and a line of punctuation is nothing however long it is drawn. One definition,
     * because the same number is asked in three places and they have to agree.
     */
    fun lettersIn(text: String): Int = text.count { it.isLetterOrDigit() }

    /**
     * One box the page's reader found: the kind it gave it, its text box, and the balloon around that text when it found
     * one. A balloon whose text neither half could read has no text box worth the name and only its container survives,
     * so the container is what the crossing is measured against.
     */
    data class Detected(
        val kind: RegionKind,
        val box: IntRect,
        val container: IntRect? = null,
        /**
         * The letters the reader got out of it: spaces and punctuation are not letters, and a sound effect has few.
         *
         * A region the reader could not read has none. A failure is not evidence of a line, so it takes the bottom step
         * of the ladder with every other line of nothing, rather than passing for want of a count.
         */
        val letters: Int = 0,
    ) {
        /** The space the run will letter or erase: the balloon when there is one, the text box otherwise. */
        val space: IntRect get() = container ?: box

        /** The reader found a balloon around this text, and a balloon is a line worth carrying however short it is. */
        val ballooned: Boolean get() = container != null
    }

    /**
     * Why a boundary was or was not built, in one word a row can hold.
     *
     * [CONTAINER] is about where the ink is, not about what came of it: a balloon whose own region held no letters answers
     * [CONTAINER] and still builds nothing, because a unit with no line in it is a unit the run would pay for and could
     * not letter.
     */
    enum class Why { CONTAINER, LENGTH_PASS, LENGTH_SKIP, CONFIG_VETO, NO_CROSSING }

    /**
     * What the policy decided, and on what numbers.
     *
     * [count] is the largest single region's letters over the crossing's ink - never a sum, because the seam cuts the
     * line itself - and [regions] is how many regions held that ink at all. [components] and [height] are the detector's
     * own numbers, kept beside the count so a later change to the threshold can be judged from what was recorded
     * instead of from another pass over the chapters.
     */
    data class Decision(
        val cut: Boolean,
        val why: Why,
        val count: Int = 0,
        val regions: Int = 0,
        val components: Int = 0,
        val height: Float = 0f,
    )

    /**
     * Whether an ambiguous boundary is a cut: the ink of one of its crossings sits inside something the run will
     * translate or erase on one of the two pages.
     *
     * [above] and [below] are the boxes the two pages' readers found, in their own page pixels, and [work] carries the
     * band's geometry, so a band pixel lands on the page row it really came from. [sfxTranslated] is the run's own sound
     * effect setting: when it replaces them, a sound effect is content like the rest and counts.
     */
    fun isCut(work: SeamPageWork, above: List<Detected>, below: List<Detected>, sfxTranslated: Boolean): Boolean =
        decide(work, above, below, sfxTranslated).cut

    /** The decision itself, with the reason and the numbers it was made on. */
    fun decide(work: SeamPageWork, above: List<Detected>, below: List<Detected>, sfxTranslated: Boolean): Decision {
        if (work.crossings.isEmpty()) return Decision(false, Why.NO_CROSSING)
        // The crossings are asked in order and the first one that answers decides; a boundary is a cut when any of them
        // is. The record is the answering crossing's, which is the one the unit is being built for.
        var skipped = Decision(false, Why.NO_CROSSING)
        for (crossing in work.crossings) {
            val d = judge(work.band, crossing, above, below, sfxTranslated)
            if (d.cut) return d.copy(components = work.crossings.size, height = heightShare(crossing, work.band))
            // Any crossing that answered keeps its answer, including the one that says where the ink is and still builds
            // nothing: a balloon holding no letters is [Why.CONTAINER] with a cut of false, and the pass reads that word
            // to know which floor to apply. Only a crossing that found no holder at all leaves the initial answer.
            if (d.why == Why.NO_CROSSING) continue
            // A balloon's answer is never overwritten by a later crossing that answered "not long enough": the ink is in
            // a balloon, and that is the fact the floor is chosen on, whichever crossing answered last.
            if (skipped.why == Why.CONTAINER) continue
            skipped = d
        }
        return skipped.copy(components = work.crossings.size, height = heightShare(work.crossings.first(), work.band))
    }

    /** How tall the crossing is against the band: the detector's own number, recorded beside the count. */
    private fun heightShare(crossing: SeamCrossingInk, band: SeamBandGeometry): Float =
        if (band.rows <= 0) 0f else (crossing.rect.bottom - crossing.rect.top).toFloat() / band.rows

    /** Whether the ink of one crossing sits inside a box the run will translate or erase. */
    fun insideABalloon(
        band: SeamBandGeometry,
        crossing: SeamCrossingInk,
        above: List<Detected>,
        below: List<Detected>,
        sfxTranslated: Boolean,
    ): Boolean = judge(band, crossing, above, below, sfxTranslated).cut

    /** One crossing's answer, with the reason it got it. */
    fun judge(
        band: SeamBandGeometry,
        crossing: SeamCrossingInk,
        above: List<Detected>,
        below: List<Detected>,
        sfxTranslated: Boolean,
    ): Decision {
        // The ink, not the box: a balloon near the boundary that does not hold the crossing's ink is not this crossing's
        // balloon, and a crossing box that merely overlaps one would take it.
        if (crossing.pixels.isEmpty()) {
            val inside = middleInside(band, crossing.rect, above, below, sfxTranslated)
            return Decision(inside, if (inside) Why.CONTAINER else Why.LENGTH_SKIP)
        }
        var inside = 0
        val holders = LinkedHashSet<Detected>()
        for (pixel in crossing.pixels) {
            val x = pixel % band.width
            val row = pixel / band.width
            val (side, pageRow) = if (row < band.seamRowInBand) {
                above to band.abovePageHeight - band.seamRowInBand + row
            } else {
                below to row - band.seamRowInBand
            }
            val here = side.filter { content(it, sfxTranslated) && it.space.contains(x, pageRow) }
            if (here.isNotEmpty()) {
                inside++
                holders.addAll(here)
            }
        }
        if (inside * 2 <= crossing.pixels.size) return Decision(false, Why.NO_CROSSING)
        // The count is the largest single region's, never their sum: the seam cuts the line itself, so each page may
        // hold a fragment of the same line, and adding the two would count one line twice. Digits count, spaces and
        // punctuation do not, so a region of "?!" is a region of nothing.
        val count = if (holders.isEmpty()) 0 else holders.maxOf { it.letters }
        val ballooned = holders.any { it.ballooned }
        // The ladder, and it starts below the balloon question: nothing is carried for a line of no letters at all, in a
        // balloon or out. A unit whose line is nothing is a unit the run pays for and cannot letter, and a balloon is
        // exempt from the floor rather than from this.
        if (count == 0) return Decision(false, if (ballooned) Why.CONTAINER else Why.LENGTH_SKIP, count, holders.size)
        // The ink is in something this run will letter. Inside a balloon that is a line to carry whatever it says - a
        // balloon of one character is a balloon. Outside one it is lettering on the art, and there the count decides:
        // four letters is a word, three is what the reader makes of a sound effect it misread.
        if (ballooned) return Decision(true, Why.CONTAINER, count, holders.size)
        val pass = count >= MIN_LETTERS_ON_THE_ART
        return Decision(pass, if (pass) Why.LENGTH_PASS else Why.LENGTH_SKIP, count, holders.size)
    }

    /**
     * The middle of the crossing box, for a caller that kept no ink.
     *
     * The scan keeps the ink with every crossing, so this is the shape a stored or hand-built work falls back to; it is
     * the weaker question - a box can overlap a balloon without being in it - and it is only ever asked when there is
     * nothing better to ask.
     */
    private fun middleInside(
        band: SeamBandGeometry,
        box: IntRect,
        above: List<Detected>,
        below: List<Detected>,
        sfxTranslated: Boolean,
    ): Boolean {
        val x = (box.left + box.right) / 2
        val middle = (box.top + box.bottom) / 2
        val (side, pageRow) = if (middle < band.seamRowInBand) {
            above to band.abovePageHeight - band.seamRowInBand + middle
        } else {
            below to middle - band.seamRowInBand
        }
        return side.any { content(it, sfxTranslated) && it.space.contains(x, pageRow) }
    }

    /**
     * How many letters lettering on the art needs before it is worth a unit.
     *
     * His rule, and it is about what the reader does with a sound effect: English lettering on the art comes back as one
     * or two characters, and a word does not. A balloon is not held to it - a balloon of one character is still a
     * balloon - but a balloon of no letters is not a line, and that is the step below this one rather than an exception
     * to it.
     */
    private const val MIN_LETTERS_ON_THE_ART = 4

    /** Whether the run will translate or erase a box of this kind. */
    private fun content(box: Detected, sfxTranslated: Boolean): Boolean = when (box.kind) {
        RegionKind.ENCLOSED, RegionKind.CAPTION, RegionKind.FREE, RegionKind.IN_SCENE -> true
        RegionKind.SFX -> sfxTranslated
    }
}
