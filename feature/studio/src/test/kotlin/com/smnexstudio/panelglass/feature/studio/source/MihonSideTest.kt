package com.smnexstudio.panelglass.feature.studio.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Which folder the list is read from, for each half of the bar.
 *
 * The two settings are both tree URIs and both end up in the same scanner, so a branch the wrong way round would show
 * the library under the words "save folder" and read as an answer to "did the batch write anything?" that is not one.
 */
class MihonSideTest {

    @Test
    fun theSaveSideReadsTheSaveFolderAndTheSourceSideReadsTheLibrary() {
        val library = "content://mihon/tree/library"
        val save = "content://mihon/tree/save"
        assertEquals("the save side reads where a batch writes", save, rootFor(MihonSide.SAVE, library, save))
        assertEquals("the source side reads the library a batch copies out of", library, rootFor(MihonSide.SOURCE, library, save))
    }

    @Test
    fun aFolderThatWasNeverPickedReadsAsNoFolderOnItsOwnSideOnly() {
        val library = "content://mihon/tree/library"
        assertNull("no save folder picked means nothing to read on that side", rootFor(MihonSide.SAVE, library, null))
        assertEquals("the library is unaffected by the save folder being unset", library, rootFor(MihonSide.SOURCE, library, null))
    }
}
