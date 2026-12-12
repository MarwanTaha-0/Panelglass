package com.smnexstudio.panelglass.feature.studio

import com.smnexstudio.panelglass.core.model.Manga
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChapterMoveOptionsTest {
    @Test fun aMoveChoiceRequiresAnotherMangaInTheLibrary() {
        assertFalse(canMoveChapter(null))
        assertFalse(canMoveChapter(emptyList()))
        assertTrue(canMoveChapter(listOf(Manga(id = 7, title = "Destination"))))
    }
}
