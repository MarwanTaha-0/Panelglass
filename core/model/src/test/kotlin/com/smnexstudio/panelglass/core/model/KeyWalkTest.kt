package com.smnexstudio.panelglass.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * The walk over his keys, move by move: one step forward from where he started, then a step back when the key behind is
 * usable and two steps forward when it is not, both directions wrapping.
 *
 * The first test is his own worked example (Dec 30), line by line: order 1,2,3,4 with the run on 3 gives 3 → 4 → 1 → 2,
 * and then every key is blocked and the walk stops. The rest pin the edges the example does not reach: the branch where
 * the key behind is usable again, the wrap, and a first move that has to skip a key that may not be tried.
 */
class KeyWalkTest {
    private val order = listOf("c1", "c2", "c3", "c4")

    /** Which of his keys may not be tried. What makes one blocked is [com.smnexstudio.panelglass.core.engine.KeyBlocks]. */
    private val blockedIds = mutableSetOf<String>()
    private val blocked: (Int) -> Boolean = { i -> order[i] in blockedIds }

    @Test
    fun theWalkFollowsHisOwnExampleLineByLine() {
        val walked = mutableListOf<String>()
        // 1. Start at the key he selected, which is the third in his order.
        var at = 2
        walked += order[at]
        // 2. It is done: the first move is one step forward, to 4.
        blockedIds += "c3"
        at = KeyWalk.first(order.size, at, blocked)!!
        walked += order[at]
        assertEquals("c4", order[at], "the first move was not one step forward")
        // 3 and 4. It is done: back one is 3, still blocked, so two forward from 3 - which wraps to 1.
        blockedIds += "c4"
        at = KeyWalk.after(order.size, at, blocked)!!
        walked += order[at]
        assertEquals("c1", order[at], "the walk did not go two forward past the blocked key it stepped back to")
        // 5 and 6. It is done: back one is 4, blocked, so two forward - which is 2.
        blockedIds += "c1"
        at = KeyWalk.after(order.size, at, blocked)!!
        walked += order[at]
        assertEquals("c2", order[at], "the walk did not come back round to the second key")
        // 7 and 8. It is done too: back one is 1, blocked, and two forward is blocked as well, so there is nowhere left.
        blockedIds += "c2"
        assertNull(KeyWalk.after(order.size, at, blocked), "the walk found a key that is blocked")
        assertEquals(listOf("c3", "c4", "c1", "c2"), walked, "the walk is not the sequence he approved")
    }

    /** The branch his example names: the key behind is usable again, so the run continues on it. */
    @Test
    fun aKeyBehindThatIsUsableAgainIsWhereTheRunStays() {
        blockedIds += setOf("c3", "c4")
        // At 4: back one is 3, which is blocked, so the walk goes forward to 1.
        assertEquals(0, KeyWalk.after(order.size, 3, blocked))
        // Once 4 may be tried again, a failure at 1 steps back onto it.
        blockedIds -= "c4"
        assertEquals(3, KeyWalk.after(order.size, 0, blocked), "the walk did not step back onto the key that came back")
    }

    /** The first move is a step forward, and it skips a key that may not be tried. */
    @Test
    fun theFirstMoveStepsForwardPastABlockedKey() {
        blockedIds += "c4"
        assertEquals(0, KeyWalk.first(order.size, 2, blocked), "the first move did not skip the blocked key")
        assertEquals(1, KeyWalk.first(order.size, 0, blocked))
    }

    /** Both directions wrap: the last key's step forward is the first, and the first key's step back is the last. */
    @Test
    fun theWalkWrapsBothWays() {
        assertEquals(0, KeyWalk.first(order.size, 3, blocked), "the first move did not wrap")
        assertEquals(3, KeyWalk.after(order.size, 0, blocked), "the step back did not wrap")
    }

    /** One key has nothing to walk to, and every other key blocked is where the run stops. */
    @Test
    fun nowhereToGoIsNull() {
        assertNull(KeyWalk.first(1, 0) { false })
        assertNull(KeyWalk.after(1, 0) { false })
        assertNull(KeyWalk.after(2, 0) { true })
    }
}
