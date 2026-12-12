package com.smnexstudio.panelglass.feature.studio

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * What the system back does on the import screen, state by state.
 *
 * Leaving the screen clears its view model, and the view model's cleanup cancels the save and deletes every staged page
 * whose rows are not in the database yet: an import he asked for, half written, with nothing left to retry from. The
 * rule therefore holds the press for the whole of a save, and the patience window is not an input to it - the window
 * only decides when the line offering the top bar's own way out appears.
 *
 * The composable's wiring is not exercised here: a back press through the activity's dispatcher did not reach the
 * Compose `BackHandler` in this harness, so what is tested is the rule the handler is built from, and the handler
 * itself is the one `when` above it.
 */
class ImportBackTest {
    @Test
    fun aSaveHoldsThePressForItsWholeLength() {
        assertEquals(ImportBack.HOLD, importBackFor(ImportUi.Saving))
    }

    @Test
    fun aReadIsCancelledAndLeft() {
        assertEquals(ImportBack.CANCEL_READ_AND_LEAVE, importBackFor(ImportUi.Reading(1, 3)))
    }

    @Test
    fun nothingBeingWrittenLeaves() {
        assertEquals(ImportBack.LEAVE, importBackFor(ImportUi.Picking))
        assertEquals(ImportBack.LEAVE, importBackFor(ImportUi.Review))
        assertEquals(ImportBack.LEAVE, importBackFor(ImportUi.Done(9)))
        assertEquals(ImportBack.LEAVE, importBackFor(ImportUi.Failed(com.smnexstudio.panelglass.feature.studio.importer.ImportRefused.Reason.UNREADABLE)))
    }
}
