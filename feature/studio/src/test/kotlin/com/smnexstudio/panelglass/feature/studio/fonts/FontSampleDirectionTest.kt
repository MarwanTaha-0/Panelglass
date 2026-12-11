package com.smnexstudio.panelglass.feature.studio.fonts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The sample sentence on a font card keeps its own direction, wherever the card sits.
 *
 * Pinned at the glyph level, not by the string's contents: what went wrong is a position, so the test asks where the
 * "?" is drawn. Laid out as one right-to-left paragraph - which is what an Arabic page gives it - the question mark
 * ends up at the visual start without the isolation, and at the end with it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FontSampleDirectionTest {
    private val sample = "Hey! What's this?"
    private val questionMark = sample.indexOf('?')

        /**
     * The direction the question mark resolves to in a paragraph whose base direction is Arabic: 0 means left-to-right, 1 right-to-left.
     * Asked of the bidi algorithm itself rather than of drawn positions, because the level is what decides where the
     * glyph lands, and it is the same answer on a phone as on the runner.
     */
    private fun levelOfQuestionMark(text: String): Int =
        android.icu.text.Bidi(text, android.icu.text.Bidi.DIRECTION_RIGHT_TO_LEFT).getLevelAt(questionMark).toInt()

    @Test
    fun theSampleKeepsItsQuestionMarkAtTheEndOnARightToLeftPage() {
        // An even level is left-to-right, an odd one right-to-left. The isolate puts the run at level 2 inside the
        // Arabic paragraph: still even, which is what keeps the "?" at the end of the sentence it belongs to.
        assertEquals(
            "isolated, the question mark is laid out left to right even in an Arabic page",
            0, levelOfQuestionMark(sampleRun(sample)) % 2,
        )
        assertEquals(
            "and without the isolation the page's direction takes it, which is the defect this pins",
            1, levelOfQuestionMark(sample) % 2,
        )
    }

    @Test
    fun theIsolationIsInvisibleSoTheSampleReadsTheSame() {
        // Nothing about the characters the user sees changes: only their order is pinned.
        assertTrue(sampleRun(sample).contains(sample))
        assertTrue("it opens the run", sampleRun(sample).startsWith("\u2066"))
        assertTrue("and closes it", sampleRun(sample).endsWith("\u2069"))
        // Only the two marks are added: the words the user reads are the same characters in the same order.
        assertEquals(sample, sampleRun(sample).replace("\u2066", "").replace("\u2069", ""))
    }
}
