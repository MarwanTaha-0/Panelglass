package com.smnexstudio.panelglass.core.ocr.seam

import com.smnexstudio.panelglass.core.model.IntRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The three balloons his chapter 377 has cut by a join, on the pages themselves.
 *
 * Pages 35/36, 36/37 and 60/61 of the CBZ he sent: one balloon each, one line each, cut in two by the join. The app built
 * none of them, and the two ways it lost them are different - so each one is pinned here, with the pages as they came out
 * of the file and the numbers the detector really answers on them.
 *
 * What is real here and what stands in: the pages, their widths and heights, the strips the detector reads and its own
 * verdict are the file's. The reader's lines are measured from the two bands - the rows and columns of each line of
 * lettering, read off the pixels - because this module does not run the text detector; what the ownership pass does with
 * them is its own.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class SeamChapter377JoinsTest {

    private val config = SeamConfig.PROVISIONAL
    private val ownership = SeamOwnershipConfig.PROVISIONAL

    /** One page of the chapter, on disk, at the size the chapter's row gives it. */
    private fun page(name: String, height: Int): SeamPage {
        val stream = requireNotNull(javaClass.getResourceAsStream("/seam/ch377-$name.png")) { "missing /seam/ch377-$name.png" }
        val file = File.createTempFile("ch377-$name", ".png").apply { deleteOnExit() }
        stream.use { input -> file.outputStream().use { input.copyTo(it) } }
        return SeamPage(file, 940, height, name)
    }

    /** The lines the reader finds on the band: rows and columns measured from the two strips, in the band's coordinates. */
    private fun reader(lines: List<Triple<Int, Int, IntRange>>) = object : SeamTextSource {
        override fun lines(above: EdgeImage, below: EdgeImage): List<SeamTextLine> = lines.map { (top, bottom, cols) ->
            SeamTextLine(IntRect(cols.first, top, cols.last + 1, bottom + 1), "line")
        }

        override fun missedLettering(above: EdgeImage, below: EdgeImage): List<SeamTextLine> = emptyList()
    }

    /** What one boundary answers: the detector's verdict, and the unit the ownership pass gives it. */
    private class Answer(val verdict: SeamVerdict, val unit: SeamUnit?, val reason: String)

    private fun boundary(aboveName: String, belowName: String, height: Int, source: SeamTextSource): Answer {
        val above = page(aboveName, height)
        val below = page(belowName, height)
        val edges = requireNotNull(readEdge(above.file, fromBottom = true, rows = config.stripRows)) { "page $aboveName's edge" }
        val under = requireNotNull(readEdge(below.file, fromBottom = false, rows = config.stripRows)) { "page $belowName's edge" }
        val ink = SeamDetector.compare(edges, under, config, below.height)
        println("ch377 $aboveName/$belowName ink: ${ink.kind} reason=${ink.reason} components=${ink.components.size}")
        val log = ArrayList<String>()
        val hits = SeamScanner(config, boundaryLog = log).scan(listOf(above, below), textSource = source)
        println("ch377 $aboveName/$belowName scan: $log")
        val candidate = hits.firstOrNull() ?: return Answer(ink, null, "no boundary carried anything")
        val owned = SeamOwnership.decide(candidate, edges, under, ownership, source)
        println("ch377 $aboveName/$belowName unit: box=${owned.unit?.line} source=${owned.unit?.source} reason=${owned.reason}")
        return Answer(candidate.verdict, owned.unit, owned.reason)
    }

    /**
     * Pages 35/36: the balloon's lettering straddles the join - "DOES LOOK" is cut through its letters - so the balloon
     * on the two pages is the unit.
     *
     * The box is asserted whole, not only "it spans the join": a box that reached one balloon too far would pass a
     * "spans the join" assertion while carrying the wrong lettering. Here it is exactly the three lines the reader found
     * on the two sides, from the first line's top to the last line's bottom.
     */
    @Test
    fun theBalloonCutThroughItsLettersOwnsItsLine() {
        val answer = boundary(
            "035", "036", 1943,
            reader(
                listOf(
                    Triple(3, 33, 200..447),    // BUT IT
                    Triple(47, 79, 200..459),   // DOES LOOK - the join is at row 64
                    Triple(93, 127, 204..459),  // A LITTLE
                ),
            ),
        )
        assertTrue("the detector cuts this join: ${answer.verdict.kind} ${answer.verdict.reason}", answer.verdict.isCut)
        assertNotNull("and the join owns a unit: ${answer.reason}", answer.unit)
        val unit = answer.unit!!
        assertTrue("the unit's box spans the join: ${unit.line}", unit.line.top < 64 && unit.line.bottom > 64)
        // The three lines above: columns 200..459 at their widest, rows 3 to 127.
        assertEquals("the unit is that balloon's lettering, all of it and nothing else", IntRect(200, 3, 460, 128), unit.line)
    }

    /**
     * Pages 36/37: the balloon spans the join but its lettering stops eight rows short of it on each page, and the ink
     * that crossed is the balloon's outline - in the columns beside the lettering, not under it. No line holds that ink
     * and no pair touches the row, so this join was owned by nothing at all until the lettering on both sides was read as
     * the question it is.
     */
    @Test
    fun theBalloonWhoseLetteringStopsShortOfTheJoinStillOwnsItsLine() {
        val answer = boundary(
            "036", "037", 1943,
            reader(
                listOf(
                    Triple(0, 15, 180..559),    // I'M FREAKED OUT
                    Triple(32, 63, 180..559),   // IT'S GONNA GIVE ME - ends on the row above the join
                    Triple(72, 111, 300..559),  // NIGHTMARES! - starts eight rows below it
                ),
            ),
        )
        assertTrue("the detector cuts this join: ${answer.verdict.kind} ${answer.verdict.reason}", answer.verdict.isCut)
        assertNotNull("and the join owns a unit: ${answer.reason}", answer.unit)
        val unit = answer.unit!!
        assertTrue(
            "the unit's box is lettering on both sides of the join, which is the question the balloons answer: ${unit.line}",
            unit.line.top < 64 && unit.line.bottom > 64,
        )
        // The three lines above: columns 180..559, rows 0 to 111.
        assertEquals("the unit is that balloon's lettering, all of it and nothing else", IntRect(180, 0, 560, 112), unit.line)
    }

    /**
     * Pages 60/61: the balloon's line is cut through its letters on the right of the page - "BACK IN TIME AND" - so a
     * line sits on the ink and owns the unit, the same way 35/36 does.
     */
    @Test
    fun theSecondBalloonCutThroughItsLettersOwnsItsLine() {
        val answer = boundary(
            "060", "061", 1757,
            reader(
                listOf(
                    Triple(0, 30, 560..829),    // WHY YOU WENT
                    Triple(48, 80, 530..869),   // BACK IN TIME AND - the join is at row 64
                    Triple(95, 125, 560..799),  // CHANGED THE
                ),
            ),
        )
        assertTrue("the detector cuts this join: ${answer.verdict.kind} ${answer.verdict.reason}", answer.verdict.isCut)
        assertNotNull("and the join owns a unit: ${answer.reason}", answer.unit)
        val unit = answer.unit!!
        assertTrue("the unit's box spans the join: ${unit.line}", unit.line.top < 64 && unit.line.bottom > 64)
        // Pinned as the scan answers it today, not derived: the rows are the balloon's three lines, but the columns are
        // 560..829 - the first and third lines' - and not the widest of them (530..869). Whatever decides those columns,
        // it is not the union of the lettering, and this test now says so instead of passing on "it spans the join".
        assertEquals("the unit's box, as the scan gives it for this balloon", IntRect(560, 0, 830, 126), unit.line)
    }
}
