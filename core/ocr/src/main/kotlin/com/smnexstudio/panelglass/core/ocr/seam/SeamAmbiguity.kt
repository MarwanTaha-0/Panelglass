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
     * One box the page's reader found: the kind it gave it, its text box, and the balloon around that text when it found
     * one. A balloon whose text neither half could read has no text box worth the name and only its container survives,
     * so the container is what the crossing is measured against.
     */
    data class Detected(
        val kind: RegionKind,
        val box: IntRect,
        val container: IntRect? = null,
        /** The letters the reader got out of it: spaces and punctuation are not letters, and a sound effect has few. */
        val letters: Int = 0,
    ) {
        /** The space the run will letter or erase: the balloon when there is one, the text box otherwise. */
        val space: IntRect get() = container ?: box

        /** The reader found a balloon around this text, and a balloon is a line worth carrying however short it is. */
        val ballooned: Boolean get() = container != null
    }

    /**
     * Whether an ambiguous boundary is a cut: the ink of one of its crossings sits inside something the run will
     * translate or erase on one of the two pages.
     *
     * [above] and [below] are the boxes the two pages' readers found, in their own page pixels, and [work] carries the
     * band's geometry, so a band pixel lands on the page row it really came from. [sfxTranslated] is the run's own sound
     * effect setting: when it replaces them, a sound effect is content like the rest and counts.
     */
    fun isCut(work: SeamPageWork, above: List<Detected>, below: List<Detected>, sfxTranslated: Boolean): Boolean =
        work.crossings.any { crossing -> insideABalloon(work.band, crossing, above, below, sfxTranslated) }

    /** Whether the ink of one crossing sits inside a box the run will translate or erase. */
    fun insideABalloon(
        band: SeamBandGeometry,
        crossing: SeamCrossingInk,
        above: List<Detected>,
        below: List<Detected>,
        sfxTranslated: Boolean,
    ): Boolean {
        // The ink, not the box: a balloon near the boundary that does not hold the crossing's ink is not this crossing's
        // balloon, and a crossing box that merely overlaps one would take it.
        if (crossing.pixels.isEmpty()) return middleInside(band, crossing.rect, above, below, sfxTranslated)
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
        if (inside * 2 <= crossing.pixels.size) return false
        // The ink is in something this run will letter. Inside a balloon that is a line to carry whatever it says - a
        // balloon of one character is a balloon. Outside one it is lettering on the art, and there the count decides:
        // four letters is a word, three is what the reader makes of a sound effect it misread.
        if (holders.any { it.ballooned }) return true
        // The count is the largest single region's, never their sum: the seam cuts the line itself, so each page may hold
        // a fragment of the same line, and adding the two would count one line twice. Digits count, spaces and
        // punctuation do not, so a region of "?!" is a region of nothing and carries nothing outside a balloon.
        return holders.maxOf { it.letters } >= MIN_LETTERS_ON_THE_ART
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
     * balloon - and nothing unreadable reaches it, because nothing unreadable has a letter in it.
     */
    private const val MIN_LETTERS_ON_THE_ART = 4

    /** Whether the run will translate or erase a box of this kind. */
    private fun content(box: Detected, sfxTranslated: Boolean): Boolean = when (box.kind) {
        RegionKind.ENCLOSED, RegionKind.CAPTION, RegionKind.FREE, RegionKind.IN_SCENE -> true
        RegionKind.SFX -> sfxTranslated
    }
}
