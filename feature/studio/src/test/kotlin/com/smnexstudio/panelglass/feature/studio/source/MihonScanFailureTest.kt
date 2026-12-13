package com.smnexstudio.panelglass.feature.studio.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.FileNotFoundException
import java.io.IOException

/**
 * What the screen says when a scan throws.
 *
 * Every failure used to land on one message, "this folder can no longer be read, pick it again", which asks for the
 * picker when a provider refused one folder inside a readable tree, or a card was taken out mid-walk. A folder that is
 * still there says the read failed, and says what the failure said; only a read that itself reported the folder gone
 * asks for the picker.
 */
class MihonScanFailureTest {

    @Test
    fun aFolderThatIsGoneAsksForThePickerAgain() {
        assertEquals(MihonUi.NeedsFolder(lost = true), uiForScanFailure(SourceGone("no such folder")))
    }

    @Test
    fun aFailedReadKeepsTheFolderAndSaysWhy() {
        assertEquals(MihonUi.ScanFailed("the provider refused this folder"), uiForScanFailure(IOException("the provider refused this folder")))
    }

    @Test
    fun aFailureWithNoMessageStillNamesItself() {
        val ui = uiForScanFailure(FileNotFoundException())
        assertTrue(ui is MihonUi.ScanFailed)
        assertEquals("FileNotFoundException", (ui as MihonUi.ScanFailed).reason)
    }

    @Test
    fun aBlankMessageIsTreatedAsNoMessage() {
        assertEquals(MihonUi.ScanFailed("IOException"), uiForScanFailure(IOException("  ")))
    }
}
