package com.smnexstudio.panelglass.feature.studio.source

import android.net.Uri
import com.smnexstudio.panelglass.feature.studio.export.DirTargets
import com.smnexstudio.panelglass.feature.studio.export.ExportNames
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
/** A finished chapter written into Mihon's local library: where it lands, what it must not touch, and what a failure leaves. */
class LocalSaveTest {

    @get:Rule val tmp = TemporaryFolder()

    private fun rig(): Pair<LocalSave, File> {
        val root = tmp.newFolder("Mihon")
        val targets = DirTargets().apply { dirs[null] = root }
        return LocalSave(targets.open(null)!!) to root
    }

    private fun chapter(number: Float?, name: String) =
        SourceChapter(name, Uri.EMPTY, ChapterFormat.FOLDER, number, name, 2, 10L, null)

    private fun body(index: Int, out: java.io.OutputStream) = out.write("page$index".toByteArray())

    @Test
    fun aCoverIsWrittenOnlyIntoAFolderThisSaveMakes() = runBlocking<Unit> {
        val (save, root) = rig()
        // A series folder that was already there, made by hand: its first chapter's first page is the cover Mihon
        // borrows. Nothing here is this save's work, so nothing here is this save's to add to.
        val series = File(root, "local/Solo Leveling").apply { mkdirs() }
        File(series, "Chapter 1").mkdirs()
        File(series, "Chapter 1/001.jpg").writeText("first")
        File(series, "cover.jpg").writeText("first")
        assertEquals(BatchPreflight.CoverState.BORROWED_FIRST_PAGE, save.destination("Solo Leveling")?.cover)
        val written = save.cover("Solo Leveling", "cover.jpg", "chosen".toByteArray())
        assertFalse("a folder that was already there is left as it is", written)
        assertEquals("first", File(series, "cover.jpg").readText())
        assertFalse("and no marker is added to it either", File(series, ".nomedia").exists())
        assertFalse("and no second cover file appears", File(series, "cover.png").exists())
    }

    /**
     * A chapter written again over its own folder leaves the old pages whole when it fails part-way.
     *
     * The folder's pages used to be written over the ones already there, one by one: a full card or a cancel on the
     * third page left the folder holding a new first page, a new second page and the old third - a chapter that is
     * neither the old one nor the new one, and nothing in it says which page came from where. The pages now go down
     * under staged names and only take their own names once every one of them is written.
     */
    @Test
    fun aRewrittenChapterThatFailsPartWayLeavesTheOldPagesWhole() = runBlocking<Unit> {
        val (save, root) = rig()
        val ch = chapter(1f, "Chapter 1")
        save.chapter("Solo Leveling", ch, listOf("001.jpg", "002.jpg")) { index, out -> out.write("old$index".toByteArray()) }
        val dir = File(root, "local/Solo Leveling/Chapter 1")
        assertEquals("old0", File(dir, "001.jpg").readText())
        assertEquals("old1", File(dir, "002.jpg").readText())

        val failure = runCatching {
            save.chapter("Solo Leveling", ch, listOf("001.jpg", "002.jpg", "003.jpg")) { index, out ->
                if (index == 2) throw java.io.IOException("the card is full")
                out.write("new$index".toByteArray())
            }
        }
        assertTrue("the save reports the failure", failure.isFailure)
        assertEquals("the old first page is untouched", "old0", File(dir, "001.jpg").readText())
        assertEquals("the old second page is untouched", "old1", File(dir, "002.jpg").readText())
        assertFalse("and nothing half-written is left beside them", File(dir, "003.jpg").exists())
        val staged = dir.listFiles()?.map { it.name }.orEmpty().filter { it.endsWith(ExportNames.PART) || it.contains("staged") }
        assertEquals("no staged file is left behind", emptyList<String>(), staged)
    }

    @Test
    fun aNewSeriesFolderCarriesTheComicInfoItWasGiven() = runBlocking<Unit> {
        val (save, root) = rig()
        val info = "<ComicInfo><Series>Solo Leveling</Series><Publisher>D&amp;C Media</Publisher></ComicInfo>"
        save.chapter("Solo Leveling", chapter(1f, "Chapter 1"), listOf("001.jpg"), info.toByteArray()) { _, out -> out.write("p".toByteArray()) }
        assertEquals(info, File(root, "local/Solo Leveling/ComicInfo.xml").readText())
    }

    @Test
    fun aSeriesThatWasAlreadyThereKeepsTheComicInfoItHad() = runBlocking<Unit> {
        // The file in an existing folder is not ours to rewrite, however stale it is: the folder, its cover and its
        // ComicInfo all belong to whoever put them there.
        val (save, root) = rig()
        save.chapter("Solo Leveling", chapter(1f, "Chapter 1"), listOf("001.jpg")) { _, out -> out.write("p".toByteArray()) }
        val series = File(root, "local/Solo Leveling")
        File(series, "ComicInfo.xml").writeText("<ComicInfo><Series>Theirs</Series></ComicInfo>")
        save.chapter("Solo Leveling", chapter(2f, "Chapter 2"), listOf("001.jpg"), "<ComicInfo><Series>Ours</Series></ComicInfo>".toByteArray()) { _, out -> out.write("p".toByteArray()) }
        assertEquals("<ComicInfo><Series>Theirs</Series></ComicInfo>", File(series, "ComicInfo.xml").readText())
    }

    @Test
    fun aBatchSentToTheTransFolderWritesBesideTheSeriesAndLeavesItAlone() = runBlocking<Unit> {
        val (save, root) = rig()
        save.chapter("Solo Leveling", chapter(1f, "Chapter 1"), listOf("001.jpg")) { _, out -> out.write("first".toByteArray()) }
        val series = File(root, "local/Solo Leveling")
        val before = series.walkTopDown().map { it.relativeTo(series).path }.sorted().toList()
        save.chapter("Solo Leveling trans", chapter(1f, "Chapter 1"), listOf("001.jpg")) { _, out -> out.write("second".toByteArray()) }
        assertTrue("the batch writes into the folder the gate sent it to", File(root, "local/Solo Leveling trans/Chapter 1").isDirectory)
        assertEquals(
            "the series folder it copied is untouched, marker and .nomedia included",
            before,
            series.walkTopDown().map { it.relativeTo(series).path }.sorted().toList(),
        )
    }

    /**
     * A folder that was already there - the " trans" one a second batch writes into - receives the chapters and nothing
     * else: no marker, no ComicInfo, no cover. The two markers belong to the making of a folder.
     */
    @Test
    fun anExistingFolderGetsTheChapterAndNothingElse() = runBlocking<Unit> {
        val (save, root) = rig()
        val series = File(root, "local/Solo Leveling trans").apply { mkdirs() }

        save.chapter("Solo Leveling trans", chapter(1f, "Chapter 1"), listOf("001.jpg")) { _, out -> out.write("p".toByteArray()) }

        assertTrue("the chapter is written", File(series, "Chapter 1/001.jpg").isFile)
        assertFalse("no marker into a folder this save did not make", File(series, ".nomedia").exists())
        assertFalse("and no ComicInfo either", File(series, "ComicInfo.xml").exists())
    }

    /** A folder this save makes carries its marker from the start, and the cover goes in with it. */
    @Test
    fun theFolderThisSaveMakesCarriesTheMarkerAndTheCover() = runBlocking<Unit> {
        val (save, root) = rig()
        val fresh = File(root, "local/Solo Leveling trans")
        assertTrue(save.cover("Solo Leveling trans", "cover.jpg", "picture".toByteArray()))
        assertTrue(File(fresh, "cover.jpg").isFile)
        assertTrue("the folder the cover made is hidden", File(fresh, ".nomedia").isFile)

        // A folder that was already there, with nothing in it, gets neither.
        val older = File(root, "local/Old Series").apply { mkdirs() }
        assertFalse("a folder that was already there gets no cover", save.cover("Old Series", "cover.jpg", "picture".toByteArray()))
        assertFalse(File(older, ".nomedia").exists())
        assertFalse(File(older, "cover.jpg").exists())
    }

    @Test
    fun aCoverThatDiffersFromTheFirstPageIsReportedAsOneWeDidNotWrite() = runBlocking<Unit> {
        val (save, root) = rig()
        save.chapter("Solo Leveling", chapter(1f, "Chapter 1"), listOf("001.jpg")) { _, out -> out.write("first".toByteArray()) }
        File(File(root, "local/Solo Leveling"), "cover.jpg").writeText("a real cover")
        assertEquals(BatchPreflight.CoverState.NOT_OURS, save.destination("Solo Leveling")?.cover)
    }


    @Test
    fun aChosenCoverIsWrittenBesideTheChapters() = runBlocking<Unit> {
        val (save, root) = rig()
        val written = save.cover("Solo Leveling", "cover.jpg", "picture".toByteArray())
        assertTrue(written)
        assertEquals("picture", File(root, "local/Solo Leveling/cover.jpg").readText())
    }

    @Test
    fun aCoverThisToolDidNotWriteIsNeverTouched() = runBlocking<Unit> {
        val (save, root) = rig()
        val series = File(root, "local/Solo Leveling").apply { mkdirs() }
        File(series, "cover.png").writeText("someone else's")
        val written = save.cover("Solo Leveling", "cover.jpg", "picture".toByteArray())
        assertFalse("a cover we did not write is left alone", written)
        assertEquals("someone else's", File(series, "cover.png").readText())
        assertFalse("and nothing is written beside it", File(series, "cover.jpg").exists())
    }


    @Test
    fun aNewSeriesGetsItsFolderUnderLocalWithAMarker() = runBlocking<Unit> {
        val (save, root) = rig()
        val written = save.chapter("Solo Leveling", chapter(1f, "Chapter 1"), listOf("001.jpg", "002.jpg")) { i, out -> body(i, out) }
        assertFalse(written.reusedSeriesFolder)
        assertEquals(2, written.pages)
        assertTrue(File(root, "local/Solo Leveling/.nomedia").exists())
        assertTrue(File(root, "local/Solo Leveling/Chapter 1/001.jpg").exists())
    }

    @Test
    fun anExistingSeriesFolderIsReusedByNameEvenWhenItIsWrittenDifferently() = runBlocking<Unit> {
        val (save, root) = rig()
        File(root, "local/solo-leveling").mkdirs()
        val written = save.chapter("Solo Leveling", chapter(1f, "Chapter 1"), listOf("001.jpg")) { i, out -> body(i, out) }
        assertTrue(written.reusedSeriesFolder)
        assertTrue(File(root, "local/solo-leveling/Chapter 1/001.jpg").exists())
        assertFalse(File(root, "local/Solo Leveling").exists())
    }

    @Test
    fun anExistingNomediaIsLeftExactlyAsItWas() = runBlocking<Unit> {
        val (save, root) = rig()
        val series = File(root, "local/Solo Leveling").apply { mkdirs() }
        val marker = File(series, ".nomedia").apply { writeText("mine") }
        save.chapter("Solo Leveling", chapter(1f, "Chapter 1"), listOf("001.jpg")) { i, out -> body(i, out) }
        assertEquals("mine", marker.readText())
    }

    @Test
    fun aChapterFolderThisToolWroteIsReusedByItsNumber() = runBlocking<Unit> {
        // A folder this tool made is its own to write into again: the number is enough, because the marker beside the
        // pages says who made it.
        val (save, root) = rig()
        save.chapter("Solo Leveling", chapter(7f, "Chapter 7"), listOf("001.jpg")) { i, out -> body(i, out) }
        val written = save.chapter("Solo Leveling", chapter(7f, "Chapter 7 again"), listOf("001.jpg")) { i, out -> body(i, out) }
        assertTrue(written.reusedChapterFolder)
        assertEquals("Chapter 7", File(written.chapterFolder).name)
        assertEquals(1, File(root, "local/Solo Leveling").listFiles()!!.count { it.isDirectory })
    }

    @Test
    fun aChapterFolderWeDidNotWriteIsNeverWrittenInto() = runBlocking<Unit> {
        // His own chapter 12 in the save folder, named the way his tool names it while ours is named "Chapter 12". The
        // two are one chapter by number, and the old save took that as permission to write over his pages.
        val (save, root) = rig()
        val series = File(root, "local/Solo Leveling").apply { mkdirs() }
        val his = File(series, "Ch 012 - Title").apply { mkdirs() }
        File(his, "001.png").writeText("his page")

        val written = save.chapter("Solo Leveling", chapter(12f, "Chapter 12"), listOf("001.png")) { _, out ->
            out.write("ours".toByteArray())
        }

        assertFalse("his folder is not reused", written.reusedChapterFolder)
        assertEquals("Chapter 12", File(written.chapterFolder).name)
        assertEquals("his page is exactly as it was", "his page", File(his, "001.png").readText())
        assertEquals("and ours is beside it", "ours", File(series, "Chapter 12/001.png").readText())
    }

    @Test
    fun theSecondChapterOfTheSameNameGoesBesideTheFirstRatherThanOverIt() = runBlocking<Unit> {
        // Nothing to reuse and nothing to replace: the folder's own name is taken, so the new one takes the word the
        // series folder uses when it is written beside another, and no page of the first is touched.
        val (save, root) = rig()
        val series = File(root, "local/Solo Leveling").apply { mkdirs() }
        val first = File(series, "Chapter 12").apply { mkdirs() }
        File(first, "001.png").writeText("first")

        val written = save.chapter("Solo Leveling", chapter(null, "Chapter 12"), listOf("001.png")) { _, out ->
            out.write("second".toByteArray())
        }

        assertEquals("Chapter 12 trans", File(written.chapterFolder).name)
        assertEquals("first", File(first, "001.png").readText())
    }

    @Test
    fun runAnywayIsTheOneAnswerThatLetsTheSaveReplaceHisFolder() = runBlocking<Unit> {
        val (save, root) = rig()
        val series = File(root, "local/Solo Leveling").apply { mkdirs() }
        val his = File(series, "Ch 012 - Title").apply { mkdirs() }
        File(his, "001.png").writeText("his page")

        val written = save.chapter("Solo Leveling", chapter(12f, "Chapter 12"), listOf("001.png"), replace = true) { _, out ->
            out.write("ours".toByteArray())
        }

        assertTrue("the answer he gave is the one that replaces it", written.reusedChapterFolder)
        assertEquals("ours", File(his, "001.png").readText())
    }

    @Test
    fun aChapterThisToolWroteIsMarkedAndAnOlderOneIsNot() = runBlocking<Unit> {
        val (save, root) = rig()
        File(root, "local/Solo Leveling/Chapter 1").mkdirs()
        save.chapter("Solo Leveling", chapter(2f, "Chapter 2"), listOf("001.jpg")) { i, out -> body(i, out) }
        val destination = save.destination("Solo Leveling")!!
        // A directory listing has no promised order, so the pair is compared as a map rather than a list.
        assertEquals(mapOf("Chapter 1" to false, "Chapter 2" to true), destination.chapters.associate { it.name to it.ours })
        // The series folder was already there (Chapter 1 was made by hand), so this save adds no marker to it.
        assertFalse("a folder that was already there gets no marker", destination.hasNomedia)
    }

    @Test
    fun aSeriesWithNoFolderYetHasNoDestinationToAskAbout() = runBlocking<Unit> {
        val (save, _) = rig()
        assertEquals(null, save.destination("Solo Leveling"))
    }

    @Test
    fun aNewChapterFolderGetsTheComicInfoMihonReads() = runBlocking<Unit> {
        val (save, root) = rig()
        val written = save.chapter("Solo Leveling", chapter(7f, "Chapter 7"), listOf("001.jpg")) { i, out -> body(i, out) }
        val xml = File(written.chapterFolder, "ComicInfo.xml").readText()
        assertTrue(xml.contains("<Number>7</Number>"))
        assertTrue(xml.contains("<Series>Solo Leveling</Series>"))
    }

    @Test
    fun anArchiveHoldsThePagesTheComicInfoAndTheMarker() = runBlocking<Unit> {
        val (save, root) = rig()
        val written = save.archive("Solo Leveling", chapter(3f, "Chapter 3"), listOf("001.jpg", "002.jpg")) { i, out -> body(i, out) }
        val file = File(written.chapterFolder)
        assertTrue(file.isFile)
        assertEquals("Chapter 3.cbz", file.name)
        java.util.zip.ZipFile(file).use { zip ->
            val names = zip.entries().toList().map { it.name }
            assertTrue(names.containsAll(listOf("001.jpg", "002.jpg", "ComicInfo.xml", ".panelglass")))
        }
    }

    @Test
    fun anArchiveAlreadyThereIsReportedAsAChapterWeDoNotOwn() = runBlocking<Unit> {
        val (save, root) = rig()
        File(root, "local/Solo Leveling").mkdirs()
        java.util.zip.ZipOutputStream(File(root, "local/Solo Leveling/Chapter 4.cbz").outputStream()).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("001.jpg")); zip.write(byteArrayOf(1)); zip.closeEntry()
        }
        val destination = save.destination("Solo Leveling")!!
        assertEquals(mapOf("Chapter 4" to false), destination.chapters.associate { it.name to it.ours })
    }

    @Test
    fun aFailureLeavesNothingBehind() = runBlocking<Unit> {
        val (save, root) = rig()
        val thrown = runCatching {
            save.chapter("Solo Leveling", chapter(1f, "Chapter 1"), listOf("001.jpg", "002.jpg")) { i, out ->
                if (i == 1) throw java.io.IOException("disk full") else body(i, out)
            }
        }.exceptionOrNull()
        assertTrue(thrown is LocalSave.SaveFailed)
        assertFalse(File(root, "local/Solo Leveling/Chapter 1").exists())
    }

    @Test
    fun aChapterDeletedForGoodIsGoneFromTheFolder() = runBlocking<Unit> {
        val (save, root) = rig()
        save.chapter("Solo Leveling", chapter(1f, "Chapter 1"), listOf("001.jpg")) { _, out -> out.write("p".toByteArray()) }
        val folder = File(root, "local/Solo Leveling/Chapter 1")
        assertTrue(folder.exists())

        assertTrue(save.deleteForever("Solo Leveling", "Chapter 1"))
        assertFalse("the folder and its pages are gone, not moved", folder.exists())
    }

    @Test
    fun aDeleteTheFolderRefusesIsReportedAsNotGone() = runBlocking<Unit> {
        // The whole point of the answer: a removal that did not happen must not be reported as one, because the batch
        // that asked for it goes on to write where the folder still is.
        val (save, root) = rig()
        save.chapter("Solo Leveling", chapter(1f, "Chapter 1"), listOf("001.jpg")) { _, out -> out.write("p".toByteArray()) }
        val series = File(root, "local/Solo Leveling")
        assertTrue(series.setWritable(false))
        try {
            assertFalse(save.deleteForever("Solo Leveling", "Chapter 1"))
            assertTrue("the chapter is still there", File(series, "Chapter 1").exists())
        } finally {
            series.setWritable(true)
        }
    }

    @Test
    fun aSeriesNameWithASeparatorBecomesOneFolderAndIsFoundAgain() = runBlocking<Unit> {
        // A ComicInfo Series can carry a slash. Written as it stands, the name is a path below the series folder that no
        // listing shows again, so the next run makes a second one and every chapter piles up in a folder of its own.
        val (save, root) = rig()
        val first = save.chapter("Fate/stay night", chapter(1f, "Chapter 1"), listOf("001.jpg")) { i, out -> body(i, out) }
        assertTrue(File(root, "local/Fate stay night/Chapter 1/001.jpg").exists())
        assertFalse("nothing is created below the series folder", File(root, "local/Fate/stay night").exists())

        val second = save.chapter("Fate/stay night", chapter(2f, "Chapter 2"), listOf("001.jpg")) { i, out -> body(i, out) }
        assertEquals("the run after it finds the folder it made", first.seriesFolder, second.seriesFolder)
        assertTrue(second.reusedSeriesFolder)
        val folders = File(root, "local/Fate stay night").listFiles().orEmpty().filter { it.isDirectory }.map { it.name }
        assertEquals(listOf("Chapter 1", "Chapter 2"), folders.sorted())
    }

    @Test
    fun aChapterNameWithASeparatorStaysOneFolder() = runBlocking<Unit> {
        val (save, root) = rig()
        val written = save.chapter("Solo Leveling", chapter(1f, "Ch 1/2"), listOf("001.jpg")) { i, out -> body(i, out) }
        assertTrue(File(root, "local/Solo Leveling/Ch 1 2/001.jpg").exists())
        assertEquals("Ch 1 2", File(written.chapterFolder).name)
    }

    @Test
    fun aCancelPartWayLeavesTheArchiveThatWasThereWhole() = runBlocking<Unit> {
        // The archive was written under its own name, so a cancel cut the file he already had down to the pages written
        // by then. It is built beside it now and only takes the name once it is whole.
        val (save, root) = rig()
        val series = File(root, "local/Solo Leveling").apply { mkdirs() }
        val his = File(series, "Chapter 3.cbz").apply { writeBytes(byteArrayOf(9, 9, 9)) }

        val thrown = runCatching {
            save.archive("Solo Leveling", chapter(3f, "Chapter 3"), listOf("001.jpg", "002.jpg"), replace = true) { i, out ->
                if (i == 1) throw kotlinx.coroutines.CancellationException("stopped") else body(i, out)
            }
        }.exceptionOrNull()

        assertTrue(thrown is kotlinx.coroutines.CancellationException)
        assertEquals("his archive is exactly as it was", listOf<Byte>(9, 9, 9), his.readBytes().toList())
        assertEquals("and nothing half-written is left beside it", listOf("Chapter 3.cbz"), series.list()!!.toList())
    }

    @Test
    fun anArchiveHeAlreadyHasIsNotReplacedWithoutTheGatesAnswer() = runBlocking<Unit> {
        val (save, root) = rig()
        val series = File(root, "local/Solo Leveling").apply { mkdirs() }
        val his = File(series, "Chapter 3.cbz").apply { writeBytes(byteArrayOf(9, 9, 9)) }

        val written = save.archive("Solo Leveling", chapter(3f, "Chapter 3"), listOf("001.jpg")) { i, out -> body(i, out) }

        assertEquals("his file is not ours to write over", listOf<Byte>(9, 9, 9), his.readBytes().toList())
        assertEquals("ours goes beside it, under the word a folder written beside his carries", "Chapter 3 trans.cbz", File(written.chapterFolder).name)
        assertTrue(File(series, "Chapter 3 trans.cbz").isFile)
        assertTrue("and a cancel may take it back again", written.ours)
    }

    @Test
    fun theGatesAnswerReplacesHisArchiveWithAWholeOne() = runBlocking<Unit> {
        val (save, root) = rig()
        val series = File(root, "local/Solo Leveling").apply { mkdirs() }
        File(series, "Chapter 3.cbz").writeBytes(byteArrayOf(9, 9, 9))

        val written = save.archive("Solo Leveling", chapter(3f, "Chapter 3"), listOf("001.jpg"), replace = true) { i, out -> body(i, out) }

        assertEquals("Chapter 3.cbz", File(written.chapterFolder).name)
        // One archive, and nothing else: the series folder was already there, so no marker is added to it.
        assertEquals("one archive, and no marker", listOf("Chapter 3.cbz"), series.list()!!.sorted())
        java.util.zip.ZipFile(File(series, "Chapter 3.cbz")).use { zip ->
            assertTrue(zip.entries().toList().map { it.name }.contains("001.jpg"))
        }
        assertFalse("a file he had is not one a cancel may take back", written.ours)
    }

    @Test
    fun anArchiveNamedWithASeparatorIsOneFile() = runBlocking<Unit> {
        val (save, root) = rig()
        val written = save.archive("Solo Leveling", chapter(3f, "Ch 3/4"), listOf("001.jpg")) { i, out -> body(i, out) }
        assertTrue(File(root, "local/Solo Leveling/Ch 3 4.cbz").isFile)
        assertEquals("Ch 3 4.cbz", File(written.chapterFolder).name)
    }

    @Test
    fun aDeleteNamesAChapterThatIsNotThereAsNotGone() = runBlocking<Unit> {
        val (save, root) = rig()
        save.chapter("Solo Leveling", chapter(1f, "Chapter 1"), listOf("001.jpg")) { _, out -> out.write("p".toByteArray()) }

        assertFalse(save.deleteForever("Solo Leveling", "Chapter 9"))
        assertFalse(save.deleteForever("No Such Series", "Chapter 1"))
        assertTrue(File(root, "local/Solo Leveling/Chapter 1").exists())
    }
}
