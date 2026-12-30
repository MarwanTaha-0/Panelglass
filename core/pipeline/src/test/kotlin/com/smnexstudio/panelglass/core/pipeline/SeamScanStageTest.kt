package com.smnexstudio.panelglass.core.pipeline

import com.smnexstudio.panelglass.core.ocr.seam.SeamConfig
import com.smnexstudio.panelglass.core.ocr.seam.SeamOwnershipConfig
import com.smnexstudio.panelglass.core.ocr.seam.SeamPage
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/** The seam pass is inert until its config is set: the chapter translates exactly as it did before. */
class SeamScanStageTest {

    private fun page(name: String) = SeamPage(File("/tmp/$name.png"), 200, 1000, name)

    @Test
    fun anUnsetConfigScansNothing() {
        val stage = SeamScanStage(SeamConfig.UNSET, SeamOwnershipConfig.UNSET)
        val hits = stage.scan(listOf(page("a"), page("b"), page("c")))
        assertTrue(hits.isEmpty(), "unset config: nothing is scanned, nothing is read")
    }

    @Test
    fun anUnsetOwnershipScansNothing() {
        val stage = SeamScanStage(SeamConfig.PROVISIONAL, SeamOwnershipConfig.UNSET)
        assertTrue(stage.scan(listOf(page("a"), page("b"))).isEmpty(), "ownership unset: no units")
    }

    @Test
    fun onePageHasNoBoundary() {
        val stage = SeamScanStage(SeamConfig.PROVISIONAL, SeamOwnershipConfig.PROVISIONAL)
        assertTrue(stage.scan(listOf(page("a"))).isEmpty())
    }
}
