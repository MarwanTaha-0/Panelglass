package com.smnexstudio.panelglass.feature.studio.source

import com.smnexstudio.panelglass.core.model.ComicInfo
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * What a Mihon folder holds, read from an in-memory tree shaped like the real one: both layouts, chapters as folders
 * or archives, the numbers from `ComicInfo` first, and the order the chapter list is built in.
 */
@RunWith(RobolectricTestRunner::class)
class SourceTreeTest {
    private val tree = FakeSourceTree()
    private val scanner = MihonScan(tree)

    private fun chaptersOf(series: SourceSeries) = series.chapters.map { it.number }

    private fun scan(root: String = "") = runBlocking { scanner.library(tree.uri(root)) }

    @Test fun bothLayoutsAreReadTheSameWay() {
        tree.folder("local/Blue Box/Chapter 1").image("local/Blue Box/Chapter 1/001.jpg").image("local/Blue Box/Chapter 1/002.jpg")
        tree.folder("downloads/MangaDex/Blue Box").archive("downloads/MangaDex/Blue Box/Chapter 1.cbz", pages = 18)
        val library = scan()
        assertEquals(listOf("local/Blue Box", "downloads/MangaDex/Blue Box"), library.map { it.key })
        assertEquals(listOf("Blue Box", "Blue Box"), library.map { it.name })
        assertEquals(listOf(1f, 1f), library.flatMap { chaptersOf(it) })
    }

    @Test fun theSourceLevelIsSkippedRatherThanListedAsASeries() {
        tree.folder("downloads/MangaDex/Blue Box").archive("downloads/MangaDex/Blue Box/Chapter 1.cbz", pages = 18)
        tree.folder("downloads/Asura Scans/Paper Moons").archive("downloads/Asura Scans/Paper Moons/Chapter 3.cbz", pages = 9)
        val library = scan()
        assertEquals(listOf("Blue Box", "Paper Moons"), library.map { it.name }.sorted())
        assertTrue("a source is not a series", library.none { it.name == "MangaDex" || it.name == "Asura Scans" })
        assertTrue("the layout folder is not a series either", library.none { it.name == "downloads" })
    }

    /**
     * A series whose first chapters are empty is still a series.
     *
     * The scan told a series from a source by looking into the first three child folders and giving up on the fourth.
     * Three empty chapter folders - a failed download, a chapter he cleared out - and the series was not a series at
     * all: it vanished from the library list, and a batch had nothing to write back into.
     */
    @Test fun aSeriesWhoseFirstChaptersAreEmptyIsStillASeries() {
        for (n in 1..3) tree.folder("local/Blue Box/Chapter $n")
        tree.folder("local/Blue Box/Chapter 4").image("local/Blue Box/Chapter 4/001.jpg")
        assertEquals(listOf("Blue Box"), scan().map { it.name })
    }

    @Test fun chaptersComeBackInNumericOrderNotFolderOrder() {
        for (n in listOf("Chapter 2", "Chapter 10", "Chapter 1")) {
            tree.folder("local/Blue Box/$n").image("local/Blue Box/$n/001.jpg")
        }
        assertEquals(listOf(1f, 2f, 10f), chaptersOf(scan().single()))
    }

    @Test fun decimalsSortBetweenTheNumbersAroundThem() {
        for (n in listOf("Chapter 11", "Chapter 10", "Chapter 10.5")) {
            tree.folder("local/Blue Box/$n").image("local/Blue Box/$n/001.jpg")
        }
        assertEquals(listOf(10f, 10.5f, 11f), chaptersOf(scan().single()))
    }

    @Test fun chaptersWithNoNumberComeLast() {
        tree.folder("local/Blue Box/Chapter 12").image("local/Blue Box/Chapter 12/001.jpg")
        tree.folder("local/Blue Box/Extra").image("local/Blue Box/Extra/001.jpg")
        val series = scan().single()
        assertEquals(listOf(12f, null), chaptersOf(series))
        assertEquals("Extra", series.chapters.last().title)
    }

    @Test fun comicInfosNumberBeatsTheFolderName() {
        tree.folder("local/Blue Box/Chapter 9").image("local/Blue Box/Chapter 9/001.jpg")
            .text("local/Blue Box/Chapter 9/ComicInfo.xml", ComicInfo(number = "4", title = "The Letter").toXml())
        val chapter = scan().single().chapters.single()
        assertEquals(4f, chapter.number)
        assertEquals("The Letter", chapter.title)
    }

    @Test fun theFolderNameFillsAMissingNumber() {
        tree.folder("local/Blue Box/Chapter 12.5 - The match").image("local/Blue Box/Chapter 12.5 - The match/001.jpg")
        val chapter = scan().single().chapters.single()
        assertEquals(12.5f, chapter.number)
        assertEquals("The match", chapter.title)
    }

    @Test fun hiddenEntriesAndMihonsLeftoversAreSkipped() {
        tree.folder("local/Blue Box/Chapter 1").image("local/Blue Box/Chapter 1/001.jpg")
        tree.folder("local/Blue Box/Chapter 2_tmp").image("local/Blue Box/Chapter 2_tmp/001.jpg")
        tree.text("local/Blue Box/.noxml", "")
        tree.text("local/Blue Box/Chapter 1/.nomedia", "")
        tree.image("local/Blue Box/Thumbs.db")
        val series = scan().single()
        assertEquals(listOf(1f), chaptersOf(series))
        assertEquals(1, series.pages)
    }

    @Test fun theSeriesComicInfoWinsOverAChapters() {
        tree.folder("local/Blue Box/Chapter 1").image("local/Blue Box/Chapter 1/001.jpg")
            .text("local/Blue Box/Chapter 1/ComicInfo.xml", ComicInfo(series = "A Chapter's Idea", number = "1").toXml())
        tree.text("local/Blue Box/ComicInfo.xml", ComicInfo(series = "Invented Stars", writer = "A Writer").toXml())
        val series = scan().single()
        assertEquals("Invented Stars", series.info?.series)
        assertEquals("Invented Stars", series.title)
        assertEquals("A Writer", series.info?.writer)
    }

    @Test fun aChapterComicInfoStandsInForAMissingSeriesFile() {
        tree.folder("local/Blue Box/Chapter 1").image("local/Blue Box/Chapter 1/001.jpg")
            .text("local/Blue Box/Chapter 1/ComicInfo.xml", ComicInfo(series = "Invented Stars", number = "1").toXml())
        assertEquals("Invented Stars", scan().single().info?.series)
    }

    @Test fun pagesAreCountedForFoldersAndArchives() {
        tree.folder("local/Blue Box/Chapter 1")
        for (i in 1..3) tree.image("local/Blue Box/Chapter 1/00$i.jpg")
        tree.text("local/Blue Box/Chapter 1/ComicInfo.xml", ComicInfo(number = "1").toXml())
        tree.archive("local/Blue Box/Chapter 2.cbz", pages = 18)
        val series = scan().single()
        // The list counts what it can see without opening an archive: the folder chapter's pages are known, the
        // archive's are not yet, and the series says so rather than reporting a total that leaves a chapter out.
        assertEquals(listOf(3, -1), series.chapters.map { it.pages })
        assertEquals(3, series.pages)
        assertEquals(false, series.pagesKnown)
        // Read in full, the archive is indexed and the totals are the whole series.
        val full = runBlocking { MihonScan(tree).detail(series) }
        assertEquals(listOf(3, 18), full.chapters.map { it.pages })
        assertEquals(21, full.pages)
        assertEquals(true, full.pagesKnown)
        assertEquals(ChapterFormat.FOLDER, series.chapters.first().format)
        assertEquals(ChapterFormat.CBZ, series.chapters.last().format)
    }

    @Test fun aRarChapterIsListedAndSaysItCannotBeRead() {
        tree.folder("local/Blue Box").archive("local/Blue Box/Chapter 1.cbr", pages = 0)
        val chapter = scan().single().chapters.single()
        assertEquals(ChapterFormat.RAR, chapter.format)
        assertFalse(chapter.readable)
        assertEquals(1f, chapter.number)
    }

    @Test fun aMissingGrantReadsAsGoneRatherThanAsAnEmptyLibrary() {
        tree.gone = true
        val thrown = runCatching { scan() }.exceptionOrNull()
        assertTrue("a revoked grant reads as gone, not as an empty library: $thrown", thrown is SourceGone)
    }

    @Test fun aFolderThatHoldsNoSeriesHoldsNone() {
        tree.folder("local")
        assertEquals(emptyList<SourceSeries>(), scan())
    }

    @Test fun thePickedFolderMayBeTheSeriesItself() {
        tree.rootName = "Blue Box"
        tree.folder("Chapter 1").image("Chapter 1/001.jpg")
        val library = scan("")
        assertEquals("Blue Box", library.single().name)
        assertEquals(listOf(1f), chaptersOf(library.single()))
    }

    @Test fun onlyComicInfoFilesAreEverRead() {
        tree.folder("local/Blue Box/Chapter 1").image("local/Blue Box/Chapter 1/001.jpg")
            .text("local/Blue Box/Chapter 1/ComicInfo.xml", ComicInfo(number = "1").toXml())
        tree.text("local/Blue Box/ComicInfo.xml", ComicInfo(series = "Invented Stars").toXml())
        scan()
        assertTrue("the scan read the metadata it needs", tree.read.isNotEmpty())
        assertTrue("and nothing else: ${tree.read}", tree.read.all { it.endsWith("ComicInfo.xml") })
    }

    @Test fun aCoverIsFoundAndASeriesWithoutOneBorrowsItsFirstPage() {
        tree.folder("local/Blue Box/Chapter 1").image("local/Blue Box/Chapter 1/001.jpg")
        tree.image("local/Blue Box/cover.jpg")
        tree.folder("local/Paper Moons/Chapter 1").image("local/Paper Moons/Chapter 1/001.jpg")
        val library = scan()
        assertEquals(tree.uri("local/Blue Box/cover.jpg"), library.first { it.name == "Blue Box" }.cover)
        assertEquals(tree.uri("local/Paper Moons/Chapter 1/001.jpg"), library.first { it.name == "Paper Moons" }.cover)
    }

    @Test fun aChapterThatWasNeverFinishedListsWithNoPagesAndNoInfo() {
        tree.folder("local/Blue Box/Chapter 1").image("local/Blue Box/Chapter 1/001.jpg")
        tree.folder("local/Blue Box/Chapter 2")
        val chapters = scan().single().chapters
        assertEquals(listOf(1, 0), chapters.map { it.pages })
        assertNull(chapters.last().info)
    }
}
