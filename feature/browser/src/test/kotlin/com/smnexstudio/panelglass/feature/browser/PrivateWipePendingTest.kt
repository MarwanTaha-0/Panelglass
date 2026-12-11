package com.smnexstudio.panelglass.feature.browser

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The durable half of closing a parked private session: a close that finishes leaves nothing behind, and a close cut
 * short by a kill leaves a marker that the next start acts on. Without the marker the surfaces a dead window cannot
 * reach would only be wiped when the close happened to go well, which is the case nobody needs the wipe for.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PrivateWipePendingTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val wiped = mutableListOf<String>()

    @Before fun setUp() {
        java.io.File(context.filesDir, "private-wipe-pending").delete()
        wiped.clear()
    }

    @Test fun aCloseThatFinishesLeavesNoMarkerAndWipesThePatches() {
        PrivateWipePending.closeParked(context) { wiped += "patches" }
        assertEquals(listOf("patches"), wiped)
        assertFalse("a finished close must not leave a wipe owed", PrivateWipePending.isPending(context))
    }

    @Test fun aMarkerLeftByAnInterruptedCloseIsWipedAgainAtTheNextStart() {
        PrivateWipePending.mark(context)
        assertTrue(PrivateWipePending.isPending(context))
        PrivateWipePending.settle(context) { wiped += "patches" }
        assertEquals("a start that finds a marker must wipe again", listOf("patches"), wiped)
        assertFalse(PrivateWipePending.isPending(context))
    }

    @Test fun aStartWithNothingOwedWipesNothing() {
        PrivateWipePending.settle(context) { wiped += "patches" }
        assertTrue("nothing was interrupted, so nothing is wiped", wiped.isEmpty())
    }
}
