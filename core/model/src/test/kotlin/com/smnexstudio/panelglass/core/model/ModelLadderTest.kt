package com.smnexstudio.panelglass.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The order a batch moves through his models in when one of them keeps failing: back one step, then the first model
 * that was never tried, and back and forth until there is nowhere left to go.
 */
class ModelLadderTest {

    private val order = listOf("a", "b", "c", "d", "e")

    @Test fun theOrderHeWroteOutIsTheOrderItWalks() {
        // His own example: a fails, b fails, a fails, c fails, b fails, d fails, c fails, e.
        var ladder = ModelLadder(order, current = "a")
        val walked = mutableListOf(ladder.current)
        repeat(7) {
            ladder = ladder.step() ?: error("the ladder gave up at ${ladder.current}")
            walked += ladder.current
        }
        assertEquals(listOf("a", "b", "a", "c", "b", "d", "c", "e"), walked)
    }

    @Test fun aStepBackMayLandOnAModelThatWasTriedBefore() {
        // a, then b, then back to a: a is tried, and going back is the point of the step.
        var ladder = ModelLadder(order, current = "a").step()!!
        assertEquals("b", ladder.current)
        assertTrue("a was tried", "a" in ladder.tried)
        ladder = ladder.step()!!
        assertEquals("a", ladder.current, "the step back lands on the model that was tried")
    }

    @Test fun aStepForwardOnlyLandsOnAModelThatWasNeverTried() {
        // From a, then b, then back to a: the step forward from a is c, not b again.
        var ladder = ModelLadder(order, current = "a").step()!!.step()!!
        assertEquals("a", ladder.current)
        ladder = ladder.step()!!
        assertEquals("c", ladder.current)
        assertTrue("c was not tried before", "c" !in setOf("a", "b"))
    }

    @Test fun theFirstModelHasNothingBehindItSoItsFailureStepsForward() {
        val ladder = ModelLadder(order, current = "a").step()!!
        assertEquals("b", ladder.current, "there is no step back from the first model")
        assertTrue("and the next failure is the step back", ladder.steppingBack)
    }

    @Test fun aPageThatTranslatesPutsTheLadderBackAtTheTop() {
        var ladder = ModelLadder(order, current = "a").step()!!.step()!!.step()!!
        assertEquals("c", ladder.current)

        ladder = ladder.succeeded("c")

        assertEquals(setOf("c"), ladder.tried, "what was tried before the working page is forgotten")
        assertEquals("b", ladder.step()!!.current, "and the next failure is the step back from where it is")
    }

    @Test fun aWorkingPageOnAnotherModelMovesTheBatchToIt() {
        val ladder = ModelLadder(order, current = "a").step()!!.succeeded("b")
        assertEquals("b", ladder.current)
        assertEquals(setOf("b"), ladder.tried)
    }

    @Test fun oneModelHasNowhereToGo() {
        assertNull(ModelLadder(listOf("a"), current = "a").step(), "the only model failed: there is nothing else")
        assertFalse(ModelLadder(listOf("a"), current = "a").hasSomewhereToGo)
    }

    @Test fun everyModelTriedAndFailedIsTheEndOfIt() {
        var ladder: ModelLadder? = ModelLadder(listOf("a", "b"), current = "a")
        val seen = mutableListOf<String>()
        while (ladder != null) {
            seen += ladder.current
            ladder = ladder.step()
        }
        assertEquals(listOf("a", "b", "a"), seen, "a, then b, then back to a, and that is all of them")
        assertTrue("and then it stops", ladder == null)
    }

    @Test fun aModelThatIsNotInTheOrderIsStillWhereTheBatchIs() {
        // A pick that was deleted under the batch: the ladder answers from the order it holds, and the batch stops
        // rather than guessing a model he does not have.
        val ladder = ModelLadder(order, current = "gone")
        assertNull(ladder.step(), "a current model the order does not hold has nowhere to go")
    }
}
