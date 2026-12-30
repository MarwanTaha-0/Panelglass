package com.smnexstudio.panelglass.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The walk over his keys, move by move: one step forward from where he started, then a step back when the key behind is
 * usable and two steps forward when it is not, both directions wrapping.
 *
 * The first test is his own worked example (Dec 30), line by line: order 1,2,3,4 with the run on 3 gives 3 → 4 → 1 → 2,
 * and then every key is blocked and the walk stops. The rest pin the edges the example does not reach: the branch where
 * the key behind is usable again, a limit that expires, and a key that refused staying out for the run.
 */
class KeyWalkTest {
    private var clock = 0L
    private val blocks = KeyBlocks(now = { clock })
    private val order = listOf("c1", "c2", "c3", "c4")
    private val blocked: (Int) -> Boolean = { i -> blocks.isBlocked(order[i]) }

    @Test
    fun theWalkFollowsHisOwnExampleLineByLine() {
        val walked = mutableListOf<String>()
        // 1. Start at the key he selected, which is the third in his order.
        var at = 2
        walked += order[at]
        // 2. It is done: the first move is one step forward, to 4.
        blocks.refusedForRun("c3")
        at = KeyWalk.first(order.size, at, blocked)!!
        walked += order[at]
        assertEquals("c4", order[at], "the first move was not one step forward")
        // 3 and 4. It is done: back one is 3, still blocked, so two forward from 3 - which wraps to 1.
        blocks.refusedForRun("c4")
        at = KeyWalk.after(order.size, at, blocked)!!
        walked += order[at]
        assertEquals("c1", order[at], "the walk did not go two forward past the blocked key it stepped back to")
        // 5 and 6. It is done: back one is 4, blocked, so two forward - which is 2.
        blocks.refusedForRun("c1")
        at = KeyWalk.after(order.size, at, blocked)!!
        walked += order[at]
        assertEquals("c2", order[at], "the walk did not come back round to the second key")
        // 7 and 8. It is done too: back one is 1, blocked, and two forward is blocked as well, so there is nowhere left.
        blocks.refusedForRun("c2")
        assertNull(KeyWalk.after(order.size, at, blocked), "the walk found a key that is blocked")
        assertEquals(listOf("c3", "c4", "c1", "c2"), walked, "the walk is not the sequence he approved")
    }

    /** The branch his example names: the key behind is usable again, so the run continues on it. */
    @Test
    fun aKeyBehindThatIsUsableAgainIsWhereTheRunStays() {
        blocks.refusedForRun("c3")
        blocks.limitedFor("c4", 60_000)
        // At 4: back one is 3, which is blocked, so the walk goes forward to 1.
        assertEquals(0, KeyWalk.after(order.size, 3, blocked))
        // Once 4's window passes it is usable, so a failure at 1 steps back onto it.
        clock += 60_000
        assertEquals(3, KeyWalk.after(order.size, 0, blocked), "the walk did not step back onto the key that came back")
    }

    /** The first move is a step forward, and it skips a key that may not be tried. */
    @Test
    fun theFirstMoveStepsForwardPastABlockedKey() {
        blocks.refusedForRun("c4")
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

    /** A key at its request limit is available again once the provider's own window has passed. */
    @Test
    fun aLimitWindowExpiresAndTheKeyComesBack() {
        blocks.limitedFor("c1", 30_000)
        assertTrue(blocks.isBlocked("c1"))
        clock += 29_999
        assertTrue(blocks.isBlocked("c1"), "the key came back before its window passed")
        clock += 1
        assertFalse(blocks.isBlocked("c1"), "the key never came back")
    }

    /** A key that refused stays out for the run, and a new run gives it its chance again. */
    @Test
    fun aRefusalLastsTheRunAndANewRunClearsIt() {
        blocks.refusedForRun("c2")
        clock += 24L * 60 * 60 * 1000
        assertTrue(blocks.isBlocked("c2"), "a refused key came back on its own")
        blocks.clear()
        assertFalse(blocks.isBlocked("c2"))
    }

    /** A key that answered is available again, whatever an earlier call said about it. */
    @Test
    fun aKeyThatAnsweredIsAvailableAgain() {
        blocks.limitedFor("c3", 60_000)
        blocks.answered("c3")
        assertFalse(blocks.isBlocked("c3"))
    }
}
