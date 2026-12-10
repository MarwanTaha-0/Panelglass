package com.smnexstudio.panelglass.feature.studio.source

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Reading a series' details from its own `ComicInfo.xml`, at the moment a screen shows them.
 *
 * The file wins over the database copy because the folder can be edited outside the app; a folder without one, or one
 * that cannot be read, leaves the caller with what it already had rather than with an empty sheet.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SeriesInfoFileTest {

    private val root = Uri.parse("content://mihon/")

    private fun xml(summary: String) = """
        <?xml version="1.0" encoding="utf-8"?>
        <ComicInfo>
          <Title>Solo Leveling</Title>
          <Summary>$summary</Summary>
          <Writer>Chugong</Writer>
        </ComicInfo>
    """.trimIndent()

    @Test
    fun theSeriesFolderUnderLocalIsFoundAndItsFileRead() {
        val tree = FakeSourceTree()
            .folder("local/Solo Leveling/Ch 001").image("local/Solo Leveling/Ch 001/001.jpg")
            .text("local/Solo Leveling/ComicInfo.xml", xml("The weakest hunter of all mankind."))
        val info = kotlinx.coroutines.runBlocking { SeriesInfoFile(tree).read(root, "Solo Leveling") }
        assertEquals("the folder's own summary is what the screen gets", "The weakest hunter of all mankind.", info?.summary)
        assertEquals("and the rest of the file with it", "Chugong", info?.writer)
    }

    @Test
    fun aSeriesUnderADownloadSourceIsFoundTooAndMatchedByItsNameKey() {
        val tree = FakeSourceTree()
            .folder("downloads/MangaDex/solo-leveling!/Ch 001").image("downloads/MangaDex/solo-leveling!/Ch 001/001.jpg")
            .text("downloads/MangaDex/solo-leveling!/ComicInfo.xml", xml("Found under a source."))
        val info = kotlinx.coroutines.runBlocking { SeriesInfoFile(tree).read(root, "Solo Leveling") }
        assertEquals("punctuation and case do not make it a different series", "Found under a source.", info?.summary)
    }

    @Test
    fun aFolderWithNoFileReadsAsNothingRatherThanAnEmptySheet() {
        val tree = FakeSourceTree().folder("local/Solo Leveling/Ch 001").image("local/Solo Leveling/Ch 001/001.jpg")
        assertNull("no file, so the caller keeps what it had", kotlinx.coroutines.runBlocking { SeriesInfoFile(tree).read(root, "Solo Leveling") })
    }

    @Test
    fun aFolderThatIsGoneReadsAsNothingRatherThanThrowing() {
        val tree = FakeSourceTree()
            .text("local/Solo Leveling/ComicInfo.xml", xml("Unreadable."))
            .apply { gone = true }
        assertNull("a revoked grant is not a crash", kotlinx.coroutines.runBlocking { SeriesInfoFile(tree).read(root, "Solo Leveling") })
    }
}
