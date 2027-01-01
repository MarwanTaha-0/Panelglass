package com.smnexstudio.panelglass

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import com.smnexstudio.panelglass.feature.studio.SEAM_UNIT_ARG
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The seam route carries the unit's id, and the screen that reads it reads the same name.
 *
 * It did not: the route declared `unit`, the builder wrote `unit`, and the screen read `unitId`, so the id arrived empty,
 * the row lookup found nothing and every unit opened on "gone". The screenshot tests render the screen directly with a
 * handle they build themselves, which is exactly why they never saw it - this one goes through the route.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SeamRouteTest {

    /** A unit id as the pass writes it: the host page and the box, with the punctuation a query string must survive. */
    private val unitId = "seam:34:10,20,60x40"

    @Test fun theRouteDeclaresTheArgumentTheScreenReads() {
        assertTrue(
            "the pattern names the argument: ${Routes.STUDIO_SEAM}",
            Routes.STUDIO_SEAM.contains("{$SEAM_UNIT_ARG}"),
        )
    }

    @Test fun theBuiltRouteCarriesTheUnitIdBackOut() {
        val route = Routes.studioSeam(chapterId = 12, unitId = unitId)
        val parsed = Uri.parse(route).getQueryParameter(SEAM_UNIT_ARG)
        assertEquals("the id survives the route, encoding and all", unitId, parsed)
        // And the screen's own read of the handle is the same name: the handle a nav host builds from this route holds
        // the argument under the name the pattern declares.
        val handle = SavedStateHandle(mapOf("chapterId" to "12", SEAM_UNIT_ARG to parsed))
        assertEquals(unitId, handle.get<String>(SEAM_UNIT_ARG))
    }
}
