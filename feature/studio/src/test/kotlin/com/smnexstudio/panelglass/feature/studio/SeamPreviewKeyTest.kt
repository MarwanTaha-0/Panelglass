package com.smnexstudio.panelglass.feature.studio

import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.SeamRow
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What makes the review screen's "after" picture a new picture.
 *
 * The two pages do not change when a unit gains its line: the layer file beside the host page does, and the row is what
 * says it happened. A key that only watched the pages kept serving the picture taken before the line, so a successful
 * retry showed him the join he had just fixed as it was before.
 */
class SeamPreviewKeyTest {
    private fun unit(at: Long) = SeamRow(
        id = 1, unitId = "seam:1:10,15,50,25", hostPageId = 1, belowPageId = 2,
        boxLeft = 10, boxTop = 15, boxRight = 50, boxBottom = 25,
        bandWidth = 60, bandRows = 40, seamRow = 20, abovePageHeight = 100,
        failed = null, attempts = 0, accepted = false, sourceText = null, at = at,
    )

    @Test
    fun aUnitThatChangedIsANewPicture() {
        val before = SeamPreviews.keyOf(unit(at = 1_000), "p1@1", "p2@2", Lang.AR)
        val after = SeamPreviews.keyOf(unit(at = 2_000), "p1@1", "p2@2", Lang.AR)

        assertNotEquals("the row moved, so the picture is not the same picture", before, after)
    }

    @Test
    fun theSameUnitAndPagesAndLanguageIsTheSamePicture() {
        val one = SeamPreviews.keyOf(unit(at = 1_000), "p1@1", "p2@2", Lang.AR)
        val two = SeamPreviews.keyOf(unit(at = 1_000), "p1@1", "p2@2", Lang.AR)

        assert(one == two) { "the same key for the same inputs" }
    }
}
