package com.smnexstudio.panelglass.core.ocr.seam

import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.RegionKind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * What a boundary with more than one crossing is worth once the pages' own detections are known.
 *
 * The question is asked by consequence: a crossing is a cut when the ink it is made of sits inside something this run
 * will translate or erase. A balloon cut by the join is the case the pass exists for, and it does not matter what the
 * reader called it - a bright balloon is ENCLOSED, a flat dark one CAPTION, dialogue with no balloon at all FREE, and all
 * three are lettered. A sound effect counts only when the run's own setting replaces them.
 *
 * What is carried is a ladder of three steps, and the count is the one rule that decides it: no letters carries nothing
 * anywhere, one to three carry only inside a balloon, and four carry anywhere. Inside a balloon a balloon of one
 * character is still a balloon; outside one the count separates a word from what the reader makes of a sound effect it
 * misread. A region the reader could not read has no letters, so a failure lands on the bottom step.
 */
class SeamAmbiguityTest {

    /** A band of the two 200-row pages: rows 0..15 are the page above's last rows, 16..31 the page below's first. */
    private val band = SeamBandGeometry(width = 300, rows = 32, seamRowInBand = 16, abovePageHeight = 200)

    /** A region with no balloon around it: lettering on the art, held to the letter count. */
    private fun box(left: Int, top: Int, right: Int, bottom: Int, kind: RegionKind = RegionKind.FREE, letters: Int = 0) =
        SeamAmbiguity.Detected(kind, IntRect(left, top, right, bottom), null, letters)

    /** A region inside a balloon: a line to carry whatever it says. */
    private fun balloon(left: Int, top: Int, right: Int, bottom: Int, kind: RegionKind = RegionKind.ENCLOSED, letters: Int = 1) =
        SeamAmbiguity.Detected(kind, IntRect(left, top, right, bottom), IntRect(left, top, right, bottom), letters)

    /** The ink of a box, as the scan keeps it: band indices, row-major at the band's width. */
    private fun ink(rect: IntRect): SeamCrossingInk {
        val pixels = ArrayList<Int>()
        for (y in rect.top until rect.bottom) for (x in rect.left until rect.right) pixels += y * band.width + x
        return SeamCrossingInk(rect, pixels.toIntArray())
    }

    private fun work(vararg crossings: SeamCrossingInk) = SeamPageWork(
        band = band,
        tight = IntRect(0, 0, 300, 32),
        unit = SeamUnit(
            SeamPage(java.io.File("above.png"), 300, 200), SeamPage(java.io.File("below.png"), 300, 200),
            IntRect(40, 10, 120, 22), SeamUnitSource.SPLIT_TEXT,
        ),
        crossings = crossings.toList(),
        ambiguous = true,
    )

    @Test
    fun aCrossingWhoseInkIsInsideABalloonIsACut() {
        // Band rows 8..13 of the upper page are its rows 192..197, inside a balloon that reaches the join.
        val work = work(ink(IntRect(50, 8, 90, 14)), ink(IntRect(150, 18, 200, 24)))
        val bubbleAbove = SeamAmbiguity.Detected(
            RegionKind.ENCLOSED, IntRect(40, 186, 110, 200), IntRect(30, 170, 120, 200), letters = 1,
        )
        assertTrue(SeamAmbiguity.isCut(work, listOf(bubbleAbove), emptyList(), sfxTranslated = false), "the ink is in a balloon")
    }

    @Test
    fun aDarkBalloonIsABalloon() {
        val work = work(ink(IntRect(50, 8, 90, 14)))
        val dark = SeamAmbiguity.Detected(RegionKind.CAPTION, IntRect(40, 186, 110, 200), IntRect(30, 170, 120, 200), 1)
        assertTrue(SeamAmbiguity.isCut(work, listOf(dark), emptyList(), sfxTranslated = false), "a caption box is lettered")
    }

    @Test
    fun freeDialogueCrossingIsACut() {
        // Dialogue drawn straight on the art has no balloon and is translated and cleaned like any bubble: a word is a
        // word.
        val work = work(ink(IntRect(50, 8, 90, 14)))
        val free = box(40, 186, 110, 200, RegionKind.FREE, letters = 7)
        assertTrue(SeamAmbiguity.isCut(work, listOf(free), emptyList(), sfxTranslated = false), "free dialogue is content")
    }

    @Test
    fun aShortLineOnTheArtIsNotACut() {
        // Three letters on the art is what the reader makes of a sound effect it misread, and the join is left alone.
        val work = work(ink(IntRect(50, 8, 90, 14)))
        assertFalse(
            SeamAmbiguity.isCut(work, listOf(box(40, 186, 110, 200, letters = 3)), emptyList(), sfxTranslated = false),
            "three letters on the art is not a word",
        )
        assertTrue(
            SeamAmbiguity.isCut(work, listOf(box(40, 186, 110, 200, letters = 4)), emptyList(), sfxTranslated = false),
            "four letters is",
        )
    }

    /**
     * The whole policy in one table: what the ink is inside, and how much the reader got out of it.
     *
     * Every row is a decision the rule makes, so a change to the precedence shows up as a row that flips rather than as
     * a case nobody thought to write.
     */
    @Test
    fun thePolicyIsOneTable() {
        data class Case(val balloon: Boolean, val letters: Int, val expected: Boolean, val why: String)
        val cases = listOf(
            Case(balloon = true, letters = 0, expected = false, why = "a balloon with no letters carries nothing"),
            Case(balloon = true, letters = 1, expected = true, why = "one character in a balloon"),
            Case(balloon = true, letters = 2, expected = true, why = "two characters in a balloon"),
            Case(balloon = true, letters = 3, expected = true, why = "three characters in a balloon"),
            Case(balloon = true, letters = 40, expected = true, why = "a long line in a balloon"),
            Case(balloon = false, letters = 0, expected = false, why = "nothing readable on the art"),
            Case(balloon = false, letters = 1, expected = false, why = "one letter on the art"),
            Case(balloon = false, letters = 3, expected = false, why = "three letters on the art"),
            Case(balloon = false, letters = 4, expected = true, why = "four letters is a word"),
            Case(balloon = false, letters = 6, expected = true, why = "six letters on the art"),
        )
        val work = work(ink(IntRect(50, 8, 90, 14)))
        for (case in cases) {
            val box = if (case.balloon) {
                balloon(40, 186, 110, 200, letters = case.letters)
            } else {
                box(40, 186, 110, 200, letters = case.letters)
            }
            assertEquals(
                case.expected,
                SeamAmbiguity.isCut(work, listOf(box), emptyList(), sfxTranslated = false),
                case.why,
            )
        }
    }

    @Test
    fun theCountIsOneRegionsAndNotTheirSum() {
        // The seam cuts the line itself, so each page may hold a fragment of the same line: two fragments of two
        // characters are one line of two, not a line of four. The ink straddles the seam - band rows 14..19 around row
        // 16 - so each box really does hold half of it; ink sitting wholly on one page would have tested nothing.
        val work = work(ink(IntRect(50, 14, 90, 20)))
        val aboveHalf = box(40, 186, 110, 200, letters = 2)
        val belowHalf = box(40, 0, 110, 10, letters = 2)
        assertFalse(
            SeamAmbiguity.isCut(work, listOf(aboveHalf), listOf(belowHalf), sfxTranslated = false),
            "two halves of one short line are one short line",
        )
        assertTrue(
            SeamAmbiguity.isCut(work, listOf(aboveHalf), listOf(box(40, 0, 110, 10, letters = 5)), sfxTranslated = false),
            "and the longer of the two answers",
        )
    }

    @Test
    fun aBalloonOfOneCharacterIsStillABalloon() {
        // The count is for lettering on the art. A balloon of one character is a line the reader put in a balloon, and
        // the join is cut through it just the same.
        val work = work(ink(IntRect(50, 8, 90, 14)))
        assertTrue(
            SeamAmbiguity.isCut(work, listOf(balloon(40, 186, 110, 200, letters = 1)), emptyList(), sfxTranslated = false),
            "one character in a balloon is a balloon",
        )
    }

    @Test
    fun artWithNoTextIsNotACut() {
        // Nothing readable on the crossing at all: nothing to carry, and the join belongs to the page.
        val work = work(ink(IntRect(50, 8, 90, 14)))
        assertFalse(
            SeamAmbiguity.isCut(work, listOf(box(40, 186, 110, 200, letters = 0)), emptyList(), sfxTranslated = false),
            "no letters, no unit",
        )
    }

    /**
     * A balloon whose text neither half could read is a balloon with no letters in it, and it builds nothing.
     *
     * Marwan's rule (31 December, 6:53 PM): "لو صفر حرف ميعملش وحدة" - a unit whose line is nothing is a unit the run
     * pays for and cannot letter. The container is still where the ink is, which is why the answer is [Why.CONTAINER]
     * with a cut of false rather than "not a balloon": the pass reads that word to know which floor to apply, and a
     * letterless balloon is the one place the floor itself is what refuses it.
     */
    @Test
    fun anEmptyContainerBuildsNothing() {
        val work = work(ink(IntRect(50, 8, 90, 14)))
        val empty = SeamAmbiguity.Detected(RegionKind.CAPTION, IntRect(0, 0, 1, 1), IntRect(35, 180, 120, 200), 0)
        val decision = SeamAmbiguity.decide(work, listOf(empty), emptyList(), sfxTranslated = false)
        assertFalse(decision.cut, "a balloon with no letters in it carries nothing")
        assertEquals(SeamAmbiguity.Why.CONTAINER, decision.why, "the ink is still in a balloon")
    }

    /**
     * A balloon's answer survives a boundary's other crossings, whichever order they are asked in.
     *
     * A boundary can have several crossings, and the answer the pass acts on is a single word. A balloon whose own region
     * held no letters answers [SeamAmbiguity.Why.CONTAINER] with a cut of false - the ink is in a balloon and there is
     * nothing in it to carry - and the pass reads that word to choose the floor: one letter inside a balloon, four on the
     * art. Read as "not long enough" instead, a letterless balloon would be held to the art's floor, and the record would
     * say the ink was on the art when it was in a balloon.
     */
    @Test
    fun aBalloonsAnswerOutlastsTheBoundarysOtherCrossings() {
        val balloonInk = ink(IntRect(50, 8, 90, 14))
        val artInk = ink(IntRect(150, 18, 200, 24))
        val letterlessBalloon = balloon(40, 186, 110, 200, letters = 0)
        val shortArt = box(140, 0, 210, 10, letters = 3)

        val balloonFirst = SeamAmbiguity.decide(
            work(balloonInk, artInk), listOf(letterlessBalloon), listOf(shortArt), sfxTranslated = false,
        )
        assertEquals("the balloon's answer is the one kept", SeamAmbiguity.Why.CONTAINER, balloonFirst.why)
        assertFalse("and it still builds nothing", balloonFirst.cut)

        val artFirst = SeamAmbiguity.decide(
            work(artInk, balloonInk), listOf(letterlessBalloon), listOf(shortArt), sfxTranslated = false,
        )
        assertEquals("and the order they are asked in does not change it", SeamAmbiguity.Why.CONTAINER, artFirst.why)
        assertFalse("and it still builds nothing", artFirst.cut)

        // The same boundary with no balloon at all: the short line on the art is what the answer is then.
        val noBalloon = SeamAmbiguity.decide(
            work(artInk, balloonInk), listOf(box(40, 186, 110, 200, letters = 0)), listOf(shortArt), sfxTranslated = false,
        )
        assertEquals("with no balloon the answer is the floor", SeamAmbiguity.Why.LENGTH_SKIP, noBalloon.why)
        assertFalse("and it builds nothing either", noBalloon.cut)
    }

    @Test
    fun aSoundEffectCountsOnlyWhenTheRunReplacesIt() {
        val work = work(ink(IntRect(50, 8, 90, 14)))
        val sfx = SeamAmbiguity.Detected(RegionKind.SFX, IntRect(40, 186, 110, 200), IntRect(35, 180, 120, 200), 1)
        assertFalse(SeamAmbiguity.isCut(work, listOf(sfx), emptyList(), sfxTranslated = false), "left alone, an effect is not carried")
        assertTrue(SeamAmbiguity.isCut(work, listOf(sfx), emptyList(), sfxTranslated = true), "replaced, it is")
    }

    @Test
    fun aBalloonThatDoesNotHoldTheInkIsNotThisCrossings() {
        // The box overlaps the crossing's box, and none of its ink: a balloon beside the boundary is not this element.
        val work = work(ink(IntRect(50, 8, 90, 14)))
        val elsewhere = SeamAmbiguity.Detected(RegionKind.ENCLOSED, IntRect(0, 180, 60, 200), IntRect(0, 175, 60, 200), 9)
        assertFalse(SeamAmbiguity.isCut(work, listOf(elsewhere), emptyList(), sfxTranslated = false), "the ink is not inside it")
    }

    @Test
    fun artCrossingAJoinBelongsToItsPage() {
        val work = work(ink(IntRect(50, 8, 90, 14)), ink(IntRect(150, 18, 200, 24)))
        assertFalse(SeamAmbiguity.isCut(work, emptyList(), emptyList(), sfxTranslated = false), "no box holds the ink")
    }

    @Test
    fun theBelowPageCountsToo() {
        val work = work(ink(IntRect(150, 18, 200, 24)))
        val below = SeamAmbiguity.Detected(RegionKind.ENCLOSED, IntRect(140, 0, 210, 10), IntRect(135, 0, 215, 12), 5)
        assertTrue(SeamAmbiguity.isCut(work, emptyList(), listOf(below), sfxTranslated = false), "a balloon on the page below is a balloon")
    }

    @Test
    fun theInkLandsOnTheRowItCameFrom() {
        // Band row 0 is the upper page's row 200 - 16 = 184, so ink at band row 4 is page row 188.
        val work = work(ink(IntRect(50, 4, 90, 6)))
        assertTrue(
            SeamAmbiguity.isCut(work, listOf(balloon(40, 185, 110, 195)), emptyList(), sfxTranslated = false),
            "band rows above the seam are the upper page's last rows",
        )
        assertFalse(
            SeamAmbiguity.isCut(work, listOf(box(40, 4, 110, 6)), emptyList(), sfxTranslated = false),
            "the page's own row 4 is not where the ink is",
        )
    }

    @Test
    fun aCrossingWithNoInkFallsBackToItsMiddle() {
        // A work built by hand or restored from a store carries no ink; the middle of the box is the weaker question it
        // can still answer.
        val work = work(SeamCrossingInk(IntRect(50, 8, 90, 14)))
        assertTrue(
            SeamAmbiguity.isCut(work, listOf(balloon(40, 186, 110, 200)), emptyList(), sfxTranslated = false),
            "the middle of the crossing is inside the box",
        )
    }

    /**
     * The count is letters and digits, and nothing else: the one rule every site counts by.
     *
     * "CAPTAIN..." is seven - the dots are not letters - and "P!" is one, which is the whole reason a misread question
     * mark is not a line. A count of nothing is a line of punctuation, and a region nothing could read counts nothing.
     */
    @Test
    fun theLetterCountIsLettersAndDigits() {
        assertEquals(7, SeamAmbiguity.lettersIn("CAPTAIN..."))
        assertEquals(1, SeamAmbiguity.lettersIn("P!"))
        assertEquals(0, SeamAmbiguity.lettersIn("……！！……"))
        assertEquals(4, SeamAmbiguity.lettersIn("12 34"))
        // The full-width exclamation mark is punctuation like its narrow form: two letters, not three.
        assertEquals(2, SeamAmbiguity.lettersIn("はい！"))
        assertEquals(3, SeamAmbiguity.lettersIn("はいか"))
    }

    /**
     * A region the reader could not read builds nothing: a failure is not evidence of a line.
     *
     * This replaces the rule it was written against, at Marwan's decision (31 December, 6:53 PM): "لو صفر حرف ميعملش
     * وحدة" - zero letters builds nothing, and a failed read is zero letters. Reading a failure as "unknown, so build"
     * spent a call on every unread box and drew a translation over art nothing had ever read.
     */
    @Test
    fun anUnreadableRegionBuildsNothing() {
        val unread = SeamAmbiguity.Detected(
            RegionKind.CAPTION, IntRect(40, 186, 110, 200), null, letters = 0,
        )
        val decision = SeamAmbiguity.decide(work(ink(IntRect(50, 8, 90, 14))), listOf(unread), emptyList(), false)
        assertFalse(decision.cut, "a region nothing could read has no letters")
        assertEquals(SeamAmbiguity.Why.LENGTH_SKIP, decision.why)
    }
}
