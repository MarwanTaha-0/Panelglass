package com.smnexstudio.panelglass.feature.studio.source

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The Mihon folder when it is not the folder it was: a series deleted by another app while the scan walks it, a chapter
 * folder removed after the scan listed it, a `ComicInfo.xml` that is not XML, two chapters with one number, and a series
 * long enough to be a whole shelf.
 *
 * The rule every one of these checks is the same: a folder that cannot be read is an error the caller can act on, never
 * a shorter library that reads as complete, and a file that cannot be parsed costs its own fields and nothing else.
 */
@RunWith(RobolectricTestRunner::class)
class SourceSurvivalTest {
    private val tree = FakeSourceTree()
    private val scanner = MihonScan(tree)

    private fun scan() = runBlocking { scanner.library(tree.uri("")) }

    /** A folder deleted while the walk is reading it is a scan that failed, not a library that is one series shorter. */
    @Test(expected = SourceGone::class)
    fun aSeriesFolderDeletedMidWalkFailsTheScanInsteadOfShorteningIt() {
        tree.folder("local/Blue Box/Chapter 1").image("local/Blue Box/Chapter 1/001.jpg")
        tree.folder("local/Paper Moons/Chapter 1").image("local/Paper Moons/Chapter 1/001.jpg")
        // The other app deletes the second series between the listing and the walk into it.
        tree.onChildren = { path -> if (path == "local/Paper Moons") throw SourceGone("the folder is gone") }
        scan()
    }

    /** A chapter folder removed after the scan is gone, not a chapter that quietly holds no pages. */
    @Test(expected = SourceGone::class)
    fun aChapterFolderDeletedAfterTheScanIsGoneRatherThanEmpty() {
        tree.folder("local/Blue Box/Chapter 1").image("local/Blue Box/Chapter 1/001.jpg")
        val chapter = scan().single().chapters.single()
        assertEquals("the scan counted its page", 1, chapter.pages)
        tree.onChildren = { path -> if (path == "local/Blue Box/Chapter 1") throw SourceGone("the folder is gone") }
        runBlocking { scanner.pages(chapter) }
    }

    /** A ComicInfo that is not XML costs its own fields: the series is still its folder's, the chapter still its number. */
    @Test
    fun aMalformedComicInfoLeavesTheSeriesUnderItsFolderName() {
        tree.folder("local/Blue Box/Chapter 1").image("local/Blue Box/Chapter 1/001.jpg")
        tree.text("local/Blue Box/ComicInfo.xml", "this is not xml at all")
        tree.text("local/Blue Box/Chapter 1/ComicInfo.xml", "<ComicInfo><Series>Blue Box</Series><Number>12")
        val series = scan().single()
        assertEquals("the series' own file said nothing usable", "Blue Box", series.title)
        assertEquals("and the chapter's number comes from its folder", 1f, series.chapters.single().number)
        assertEquals("its pages are still counted", 1, series.chapters.single().pages)
    }

    /** A ComicInfo that is empty or half-closed is the same: the folder's own name answers, and nothing throws. */
    @Test
    fun aComicInfoThatHoldsNothingLeavesTheChapterListed() {
        tree.folder("local/Blue Box/Chapter 7").image("local/Blue Box/Chapter 7/001.jpg")
        tree.text("local/Blue Box/Chapter 7/ComicInfo.xml", "<ComicInfo></ComicInfo>")
        val chapter = scan().single().chapters.single()
        assertEquals(7f, chapter.number)
        assertEquals("", chapter.title)
        assertNull(chapter.info?.series?.ifEmpty { null })
    }

    /** Two chapters with one number are both listed: which one runs is the gate's question, never the scan's silent pick. */
    @Test
    fun twoChaptersWithOneNumberAreBothListed() {
        tree.folder("local/Blue Box/Chapter 7").image("local/Blue Box/Chapter 7/001.jpg")
        tree.folder("local/Blue Box/Chapter 7 (2)").image("local/Blue Box/Chapter 7 (2)/001.jpg")
        val chapters = scan().single().chapters
        assertEquals(2, chapters.size)
        assertEquals(listOf(7f, 7f), chapters.map { it.number })
    }

    /** A series long enough to be a shelf: 600 chapters of 18 pages is about 10,800 pages, all listed and all counted. */
    @Test
    fun aSeriesOfTenThousandPagesIsListedWhole() {
        val chapters = 600
        val pages = 18
        for (n in 1..chapters) {
            val folder = "local/Long Runner/Chapter $n"
            tree.folder(folder)
            for (p in 1..pages) tree.image("$folder/%03d.jpg".format(p))
        }
        val series = scan().single()
        assertEquals(chapters, series.chapters.size)
        assertEquals(chapters * pages, series.pages)
        assertEquals(1f, series.chapters.first().number)
        assertEquals(chapters.toFloat(), series.chapters.last().number)
    }

    /** A 200-page chapter is listed and counted; the page cap only starts asking above 400. */
    @Test
    fun aTwoHundredPageChapterIsCountedWhole() {
        tree.folder("local/Blue Box/Chapter 12")
        for (p in 1..200) tree.image("local/Blue Box/Chapter 12/%03d.jpg".format(p))
        val series = scan().single()
        assertEquals(200, series.chapters.single().pages)
        assertEquals(emptyList<BatchPreflight.Question>(), BatchPreflight.run(series.chapters, destination = null).questions)
    }

    /** A folder renamed while the app remembers it: the tree's own id still lists it, so the series keeps its chapters. */
    @Test
    fun aRenamedSeriesFolderIsStillTheSameSeries() {
        tree.folder("local/Blue Box/Chapter 1").image("local/Blue Box/Chapter 1/001.jpg")
        val before = scan().single()
        // Renaming inside the picked tree keeps the document, which is what the tree URI addresses: only its name changes.
        tree.folder("local/Blue Box (1)/Chapter 1").image("local/Blue Box (1)/Chapter 1/001.jpg")
        tree.remove("local/Blue Box/Chapter 1")
        tree.remove("local/Blue Box")
        val after = scan().single()
        assertEquals("the series is found under its new name", "Blue Box (1)", after.name)
        assertEquals(before.chapters.size, after.chapters.size)
    }

    /** A chapter archive the importer refuses is one row with no page count; the rest of the series still lists. */
    @Test
    fun anUnreadableArchiveIsOneRowAndTheRestStillLists() {
        tree.folder("local/Blue Box/Chapter 1").image("local/Blue Box/Chapter 1/001.jpg")
        tree.image("local/Blue Box/Chapter 2.cbz", size = 900) // an archive the tree cannot open: no SourceArchive
        tree.folder("local/Blue Box/Chapter 3").image("local/Blue Box/Chapter 3/001.jpg")
        val series = scan().single()
        assertEquals(listOf(1f, 2f, 3f), series.chapters.map { it.number })
        // The list does not open archives, so the archive's count is not read yet; the folder chapters' are.
        assertEquals(listOf(1, -1, 1), series.chapters.map { it.pages })
        // Read in full, the refused archive is one row with no page count and the rest still lists.
        assertEquals(listOf(1, 0, 1), runBlocking { MihonScan(tree).detail(series) }.chapters.map { it.pages })
    }
}
