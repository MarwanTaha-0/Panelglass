package com.smnexstudio.panelglass.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The order a batch moves through his models in when one of them keeps failing: one step forward from where it starts,
 * then a step back to the model it has already worked with, and two forward past the ones that failed - until there is
 * nowhere left to go.
 */
class ModelLadderTest {

    private val order = listOf("a", "b", "c", "d", "e")

    @Test fun theWalkGoesForwardFromTheFirstModelAndNeverRepeatsAFailedOne() {
        // a is the model the batch is on: its failure is the first move, one step forward. Every model after it has just
        // failed, so the step back is blocked and the walk goes on forward.
        var ladder = ModelLadder(order, current = "a")
        val walked = mutableListOf(ladder.current)
        while (true) {
            ladder = ladder.step() ?: break
            walked += ladder.current
        }
        assertEquals(listOf("a", "b", "c", "d", "e"), walked, "the walk is not the one his rule gives")
    }

    @Test fun aStepBackLandsOnTheModelTheBatchAlreadyWorkedWith() {
        // A page translated at c, so c is the model the batch is on and nothing before it failed. The failure steps back
        // to b - the model the batch has just worked through.
        val ladder = ModelLadder(order, current = "a").step()!!.step()!!.step()!!.succeeded("c")
        assertEquals("c", ladder.current)
        assertEquals("b", ladder.step()!!.current, "the step back did not land on the model behind it")
    }

    @Test fun aModelThatFailedSinceTheLastSuccessIsNotTriedAgain() {
        var ladder = ModelLadder(order, current = "a").step()!!
        assertEquals("b", ladder.current)
        // Back from b is a, which failed: the walk goes two forward from it, which is c.
        ladder = ladder.step()!!
        assertEquals("c", ladder.current, "a model that already failed was asked again")
        assertTrue("a" in ladder.tried && "b" in ladder.tried)
    }

    @Test fun aPageThatTranslatesPutsTheLadderBackAtTheTop() {
        var ladder = ModelLadder(order, current = "a").step()!!.step()!!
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
        assertEquals(listOf("a", "b"), seen, "a, then b, and there is nothing behind it that may be tried")
        assertNull(ladder, "and then it stops")
    }

    @Test fun aModelThatIsNotInTheOrderIsStillWhereTheBatchIs() {
        // A pick that was deleted under the batch: the ladder answers from the order it holds, and the batch stops
        // rather than guessing a model he does not have.
        val ladder = ModelLadder(order, current = "gone")
        assertNull(ladder.step(), "a current model the order does not hold has nowhere to go")
    }
}
