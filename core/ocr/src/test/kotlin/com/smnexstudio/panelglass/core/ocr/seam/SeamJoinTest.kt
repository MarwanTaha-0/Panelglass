package com.smnexstudio.panelglass.core.ocr.seam

import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.sameJoin
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * A stored answer about a join is matched to the join a re-read builds, not to the pixels it was answered on.
 *
 * This is the rule his Ignore rests on: a box that moved a few pixels is the same join and his answer stands, and the
 * unit beside it is a different join that his answer says nothing about.
 */
class SeamJoinTest {

    private val stored = IntRect(300, 100, 660, 226)

    @Test
    fun theSameBoxIsTheSameJoin() {
        assertTrue(sameJoin(stored, IntRect(300, 100, 660, 226)), "a box against itself is the same join")
    }

    @Test
    fun anOrdinaryReReadMovesTheBoxWithoutLosingTheAnswer() {
        // Four rows down and two columns right: what a detector pass on the same page costs, and far under half the box.
        assertTrue(
            sameJoin(stored, IntRect(302, 104, 662, 230)),
            "a box moved a few pixels is still the join the answer was about",
        )
    }

    @Test
    fun theUnitBelowItIsNotTheSameJoin() {
        // The next element down the same columns: it shares the columns and not the rows.
        assertFalse(
            sameJoin(stored, IntRect(300, 230, 660, 356)),
            "a unit below the answered one is a different join",
        )
    }

    @Test
    fun aBoxThatOnlySharesAnEdgeIsNotTheSameJoin() {
        assertFalse(
            sameJoin(stored, IntRect(300, 226, 660, 352)),
            "two boxes that touch on one row are not the same box",
        )
    }

    @Test
    fun aBoxWiderThanTheStoredOneIsStillMostlyTheSameBox() {
        // The plan grows a box to the ink it carries: the columns may widen, and the join is the same one.
        assertTrue(
            sameJoin(stored, IntRect(300, 100, 700, 226)),
            "a wider box over the same rows is the same join",
        )
    }
}
