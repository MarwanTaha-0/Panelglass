package com.smnexstudio.panelglass.feature.studio.translate

import com.smnexstudio.panelglass.feature.studio.source.ChapterSave
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which of a save's answers settles a chapter in the batches waiting their turn.
 *
 * A press stands the running batch aside and runs the chapter that batch was holding. What the press's save answered is
 * filed in the waiting batches so the drive does not run that chapter again - but only a chapter really written into the
 * library is one of them done. A chapter with no save folder picked is translated and kept in the Studio alone, and
 * filing it done there skipped a chapter the library never got.
 */
class WaitingSettleTest {

    @Test fun aChapterWrittenIntoTheLibrarySettlesTheBatchesWaitingOnIt() {
        assertTrue(aSaveSettlesTheWaitingBatches(ChapterSave.Saved(folder = "Manga/Series", pages = 18)))
        assertTrue(aSaveSettlesTheWaitingBatches(ChapterSave.Saved("Manga/Series", 18, wrote = "Series/Ch 3")))
    }

    @Test fun aChapterThatWasNotWrittenSettlesNothing() {
        assertFalse(
            "a chapter with no save folder settled a batch that has not got it",
            aSaveSettlesTheWaitingBatches(ChapterSave.NotChosen),
        )
        assertFalse(aSaveSettlesTheWaitingBatches(ChapterSave.FolderGone))
        assertFalse(aSaveSettlesTheWaitingBatches(ChapterSave.Failed(reason = "the card was removed")))
    }
}
