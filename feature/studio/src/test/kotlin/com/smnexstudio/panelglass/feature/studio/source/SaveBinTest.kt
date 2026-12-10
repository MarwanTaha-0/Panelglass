package com.smnexstudio.panelglass.feature.studio.source

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The bin's name is reserved, and only the bin carries it. */
class SaveBinTest {
    @Test fun theBinIsTheOnlyNameAScanHasToLeaveAlone() {
        assertTrue(SaveBin.isReserved(SaveBin.NAME))
        assertTrue("the same name in any case is still the bin", SaveBin.isReserved(".PANELGLASS-BIN"))
        assertFalse("a series whose name merely ends like it is a series", SaveBin.isReserved("Solo Leveling trans"))
        assertFalse(SaveBin.isReserved("Solo Leveling"))
    }
}
