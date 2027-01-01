package com.smnexstudio.panelglass.feature.studio

import android.content.Context
import android.graphics.Bitmap
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.ImportTarget
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.data.studio.SeamLayer
import com.smnexstudio.panelglass.core.data.studio.StudioFiles
import com.smnexstudio.panelglass.core.engine.EngineResolution
import com.smnexstudio.panelglass.core.engine.EngineResolver
import com.smnexstudio.panelglass.core.model.BatchQueue
import com.smnexstudio.panelglass.core.model.Bubble
import com.smnexstudio.panelglass.core.model.BrushStroke
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.ContextPair
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.RunLog
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.core.model.StudioStage
import com.smnexstudio.panelglass.core.model.TextRegion
import com.smnexstudio.panelglass.core.model.TranslateConfig
import com.smnexstudio.panelglass.core.pipeline.TranslationPipeline
import com.smnexstudio.panelglass.core.render.CleanTiming
import com.smnexstudio.panelglass.feature.studio.source.ChapterCopier
import com.smnexstudio.panelglass.feature.studio.source.ChapterSave
import com.smnexstudio.panelglass.feature.studio.source.ChapterWriter
import com.smnexstudio.panelglass.feature.studio.translate.PageLoader
import com.smnexstudio.panelglass.feature.studio.translate.StudioBatchRunner
import com.smnexstudio.panelglass.feature.studio.translate.StudioStages
import com.smnexstudio.panelglass.feature.studio.translate.StudioTranslator
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The series' failed pages and the two answers the series screen gives them.
 *
 * What a press has to get right: only the pages that failed are tried again - never a page that worked, never a whole
 * chapter that had nothing wrong - and a page he accepted is not a failed page, so it is neither counted nor retried.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SeriesFailuresTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb
    private lateinit var repo: StudioRepository
    private lateinit var root: File
    private val settings = SettingsRepository(MemoryDataStore())
    private lateinit var runner: StudioBatchRunner
    private lateinit var translator: StudioTranslator
    private lateinit var actions: SeriesFailureActions

    /**
     * The save a press makes when the chapter it finished has nothing left to run.
     *
     * A unit's retry answers the only thing its chapter was waiting for, so the chapter is written instead of queued.
     * This is where those writes land, so a test can say that a press wrote and did not queue.
     */
    private val written = mutableListOf<Long>()

    private val writer = object : ChapterWriter {
        override suspend fun save(
            chapterId: Long, folder: String?, sourceSeries: String?, beside: Boolean, replace: Boolean, sourceChapter: String?,
        ): ChapterSave {
            written += chapterId
            return ChapterSave.Saved(folder ?: "M", 1)
        }
    }

    /** What a press asked the batch for: the chapters in order, and the pages per chapter when it was a selection. */
    private val asked = mutableListOf<Pair<List<Long>, Map<Long, Set<Long>>>>()

    @Before fun setUp() {
        RunLog.clear()
        written.clear()
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        root = File(context.filesDir, "series-failures-test").apply { deleteRecursively(); mkdirs() }
        // The settings go in: what he accepted as it is decides whether a chapter is still waiting for a page.
        repo = StudioRepository(db, StudioFiles(File(root, "studio")), settings)
        translator = StudioTranslator(repo, NoStages, NoLoader, NoResolver, settings)
        runner = StudioBatchRunner(translator, repo, settings, writer, ChapterCopier.None)
        // The actions take the translator too: a unit's retry is its own solo call, and this is where it would go.
        actions = SeriesFailureActions(repo, settings, runner, translator)
            .apply { startBatch = { chapters, pages -> asked += chapters to pages } }
    }

    @After fun tearDown() {
        runBlocking { runner.shutdown() }
        db.close()
        root.deleteRecursively()
        RunLog.clear()
    }

    /** A series of [chapters] chapters, each with [pages] pages, every page failed except the ones in [ok]. */
    private suspend fun series(chapters: Int = 3, pages: Int = 2, ok: Set<Pair<Int, Int>> = emptySet()): Pair<Long, List<Long>> {
        var mangaId = 0L
        val ids = (0 until chapters).map { c ->
            val chapterPages = (0 until pages).map { n ->
                val (rel, dir) = repo.files.newPageDir()
                File(dir, "original.png").writeText("c$c-p$n")
                StudioPage(chapterId = 0, index = n, file = "$rel/original.png", width = 100, height = 150)
            }
            val chapter = Chapter(mangaId = 0, number = (c + 1).toFloat())
            val id = if (c == 0) {
                repo.import(ImportTarget.NewManga(Manga(title = "Stardust", srcLang = Lang.JA, tgtLang = Lang.EN), chapter), chapterPages)
                    .also { mangaId = repo.getChapter(it)!!.mangaId }
            } else {
                repo.import(ImportTarget.NewChapter(mangaId, chapter), chapterPages)
            }
            repo.pageList(id).forEachIndexed { n, page ->
                // A page that worked carries a translation and no failure; every other page is a page a run left failed.
                if ((c to n) in ok) repo.updatePage(page.copy(stages = setOf(StudioStage.TRANSLATED)))
                else repo.updatePage(page.copy(failed = "{}"))
            }
            id
        }
        return mangaId to ids
    }

    /**
     * A page that failed again carries how many runs left it failed, and a page that works clears both the reason and the
     * count: the mark the sheet draws is only ever about the failures since the page last worked.
     */
    @Test fun aPageThatFailedAgainCarriesItsCount() = runBlocking {
        val (mangaId, chapters) = series(chapters = 1, pages = 2)
        val page = repo.pageList(chapters[0]).first()
        assertEquals("a page starts with no failures behind it", 0, repo.getPage(page.id)?.attempts ?: -1)

        repo.recordPageFailure(page.id, "{}")
        repo.recordPageFailure(page.id, "{}")

        val failures = actions.failures(mangaId).first()
        assertEquals("the run's count did not reach the sheet's row", 2, failures.pages.first { it.pageId == page.id }.attempts)
        assertEquals(
            "a page that failed once is not a page that failed again",
            0, failures.pages.first { it.pageId != page.id }.attempts,
        )

        repo.saveChapterTranslationStep(page.id, StudioStage.TRANSLATED, emptyList())
        assertEquals("a page that worked kept its failures behind it", 0, repo.getPage(page.id)?.attempts ?: -1)
        assertNull("nor its reason", repo.getPage(page.id)?.failed)
    }

    /**
     * A chapter is clear when nothing in it is left to answer: no failed page and no unit without a line.
     *
     * This is the question a unit's own retry asks before the chapter is written. Answering it with "yes" while a page is
     * still failed would have the batch write a chapter with an unfinished page in it; answering "no" after the last item
     * was answered would leave a finished chapter in the Studio, unwritten.
     */
    @Test fun aChapterIsClearOnlyWhenNothingIsLeftToAnswer() = runBlocking {
        val (_, chapters) = series(chapters = 1, pages = 2, ok = setOf(0 to 0, 0 to 1))
        val chapterId = chapters[0]
        assertTrue("both pages worked", repo.chapterIsClear(chapterId))

        val page = repo.pageList(chapterId).first()
        repo.recordPageFailure(page.id, "{}")
        assertFalse("a failed page is something left to answer", repo.chapterIsClear(chapterId))

        repo.saveChapterTranslationStep(page.id, StudioStage.TRANSLATED, emptyList())
        assertTrue("the page worked again", repo.chapterIsClear(chapterId))

        // A unit with no line is the other half, and it is answered by its own row rather than by a page.
        val host = repo.pageList(chapterId).first()
        val below = repo.pageList(chapterId).last()
        repo.recordSeamFailure(
            host, below, "seam:test", "{}", null, IntRect(0, 0, 10, 10),
            bandWidth = 100, bandRows = 20, seamRow = 10, abovePageHeight = 150,
        )
        assertFalse("a unit without a line is something left to answer", repo.chapterIsClear(chapterId))
        repo.clearSeamFailure(host.id, "seam:test")
        assertTrue("the unit has its line", repo.chapterIsClear(chapterId))
    }

    /**
     * A page he accepted as it is has no answer left to give, so it is not a page the chapter waits for.
     *
     * The row keeps its failure - that is what the page is - and the chapter's own question is about what is left to
     * answer rather than about what failed once. Counting it kept a chapter whose only remaining page was accepted from
     * ever being written, however many of its units came back.
     */
    @Test fun anAcceptedPageIsNotAPageTheChapterWaitsFor() = runBlocking {
        val (_, chapters) = series(chapters = 1, pages = 2, ok = setOf(0 to 0))
        val chapterId = chapters[0]
        val accepted = repo.pageList(chapterId).last()
        assertFalse("a page the run left failed is something left to answer", repo.chapterIsClear(chapterId))

        settings.ignoreStudioPages(chapterId, listOf(accepted.id))

        assertTrue("a page he accepted is not a page the chapter is waiting for", repo.chapterIsClear(chapterId))
    }

    /**
     * Accepting the last unfinished unit writes the chapter: an accepted unit is answered, and an answered chapter is
     * one he can read.
     *
     * The unit is the only thing left in this chapter - both its pages worked - so its own press is what has to send the
     * chapter to be written. Closing the row and stopping left a finished chapter in the Studio, unwritten.
     */
    @Test fun acceptingTheLastUnitWritesTheChapter() = runBlocking {
        val (mangaId, chapters) = series(chapters = 1, pages = 2, ok = setOf(0 to 0, 0 to 1))
        val chapterId = chapters[0]
        val (host, below) = repo.pageList(chapterId)
        repo.recordSeamFailure(
            host, below, "seam:test", "seam:test", null, IntRect(0, 0, 10, 10),
            bandWidth = 100, bandRows = 20, seamRow = 10, abovePageHeight = 150,
        )
        assertFalse("the unit is something left to answer", repo.chapterIsClear(chapterId))

        actions.acceptUnit(actions.failures(mangaId).first().units.single())

        assertEquals("the accepted unit is not unfinished any more", 0, repo.unfinishedSeams(chapterId))
        assertTrue("the chapter was written once its last item was answered", asked.any { it.first == listOf(chapterId) })
    }

    /**
     * Ignoring a unit is an answer, and it is an answer to both lists.
     *
     * The chapter's own gate and the series' list are two queries, and the ignore has to reach both of them: a unit he
     * said he does not want that still names itself as left to do is a list that asks him the same question again.
     */
    @Test fun ignoringAUnitTakesItOutOfBothLists() = runBlocking {
        val (mangaId, chapters) = series(chapters = 1, pages = 2, ok = setOf(0 to 0, 0 to 1))
        val chapterId = chapters[0]
        val (host, below) = repo.pageList(chapterId)
        repo.recordSeamFailure(
            host, below, "seam:test", "seam:test", "ごめん", IntRect(0, 0, 10, 10),
            bandWidth = 100, bandRows = 20, seamRow = 10, abovePageHeight = 150,
        )
        assertEquals("the unit starts unfinished", 1, repo.unfinishedSeams(chapterId))
        val row = repo.seamRow(host.id, "seam:test")!!

        repo.ignoreSeam(row.id)

        assertEquals("the chapter is not waiting for it", 0, repo.unfinishedSeams(chapterId))
        assertTrue("and the series does not name it", repo.unfinishedSeamsOf(mangaId).first().isEmpty())
        assertTrue("the answer is stored on the row, not kept for one export", repo.seamRow(host.id, "seam:test")!!.ignored)
    }

    /**
     * A run that finds a line for an ignored unit does not take the answer back.
     *
     * His answer was about the join, not about whether a line was found on it: a later run reads the pages again and
     * stores the unit's line beside them, and the ignore has to survive that write - the row it writes is the row his
     * answer is on.
     */
    @Test fun aLineThatComesBackKeepsHisIgnore() = runBlocking {
        val (mangaId, chapters) = series(chapters = 1, pages = 2, ok = setOf(0 to 0, 0 to 1))
        val chapterId = chapters[0]
        val (host, below) = repo.pageList(chapterId)
        repo.recordSeamFailure(
            host, below, "seam:test", "seam:test", null, IntRect(0, 0, 10, 10),
            bandWidth = 100, bandRows = 20, seamRow = 10, abovePageHeight = 150,
        )
        repo.ignoreSeam(repo.seamRow(host.id, "seam:test")!!.id)

        repo.saveSeam(
            host, below,
            SeamLayer(
                id = "seam:test", box = listOf(0, 0, 10, 10), bandWidth = 100, bandRows = 20,
                seamRow = 10, abovePageHeight = 150, source = "ごめん", target = "sorry", tgt = Lang.EN.code,
            ),
        )

        val after = repo.seamRow(host.id, "seam:test")!!
        assertTrue("a run that found a line is not his answer changing", after.ignored)
        assertFalse("and it is not an acceptance either", after.accepted)
        assertEquals("the unit has its line, so it is not unfinished", 0, repo.unfinishedSeams(chapterId))
        assertTrue("and the series does not name it either", repo.unfinishedSeamsOf(mangaId).first().isEmpty())
    }

    /** Taking the ignore back makes the unit the chapter's again: it is a unit to answer, and a run builds it. */
    @Test fun takingTheIgnoreBackBringsTheUnitBack() = runBlocking {
        val (_, chapters) = series(chapters = 1, pages = 2, ok = setOf(0 to 0, 0 to 1))
        val chapterId = chapters[0]
        val (host, below) = repo.pageList(chapterId)
        repo.recordSeamFailure(
            host, below, "seam:test", "seam:test", null, IntRect(0, 0, 10, 10),
            bandWidth = 100, bandRows = 20, seamRow = 10, abovePageHeight = 150,
        )
        val id = repo.seamRow(host.id, "seam:test")!!.id
        repo.ignoreSeam(id)

        repo.unignoreSeam(id)

        assertFalse("the ignore is gone", repo.seamRow(host.id, "seam:test")!!.ignored)
        assertEquals("and the unit is one to answer again", 1, repo.unfinishedSeams(chapterId))
    }

    /**
     * Ignoring units from the list answers every unit he ticked, and the chapter stops waiting for them.
     *
     * Two units in one chapter, both ignored in one press: the chapter's gate is clear, the series' list does not name
     * them, and the chapter is written - the same ending one unit's own ignore has, without the presses.
     */
    @Test fun ignoringUnitsFromTheListAnswersThemAll() = runBlocking {
        val (mangaId, chapters) = series(chapters = 1, pages = 4, ok = (0 until 4).map { 0 to it }.toSet())
        val chapterId = chapters[0]
        val pages = repo.pageList(chapterId)
        suspend fun unit(host: StudioPage, below: StudioPage, id: String) = repo.recordSeamFailure(
            host, below, id, "seam:test", null, IntRect(0, 0, 10, 10),
            bandWidth = 100, bandRows = 20, seamRow = 10, abovePageHeight = 150,
        )
        unit(pages[0], pages[1], "seam:1-2")
        unit(pages[1], pages[2], "seam:2-3")
        val units = actions.failures(mangaId).first().units
        assertEquals("both units are in the list", 2, units.size)

        val answered = actions.ignoreAll(actions.failures(mangaId).first(), units, emptySet())

        assertEquals("both were answered", 2, answered)
        assertEquals("the chapter is not waiting for them", 0, repo.unfinishedSeams(chapterId))
        assertTrue("and the series does not name them", repo.unfinishedSeamsOf(mangaId).first().isEmpty())
        assertTrue("each answer is stored on its own row", units.all { repo.seamRow(it.hostPageId, it.unitId)?.ignored == true })
    }

    /**
     * Ticking two of three units answers those two and leaves the third where it is.
     *
     * A selection is a selection: the unit he did not tick keeps its place in the list, the chapter stays unfinished
     * because of it, and the chapter is not written while it waits.
     */
    @Test fun ignoringTwoOfThreeUnitsLeavesTheThird() = runBlocking {
        val (mangaId, chapters) = series(chapters = 1, pages = 4, ok = (0 until 4).map { 0 to it }.toSet())
        val chapterId = chapters[0]
        val pages = repo.pageList(chapterId)
        suspend fun unit(host: StudioPage, below: StudioPage, id: String) = repo.recordSeamFailure(
            host, below, id, "seam:test", null, IntRect(0, 0, 10, 10),
            bandWidth = 100, bandRows = 20, seamRow = 10, abovePageHeight = 150,
        )
        unit(pages[0], pages[1], "seam:1-2")
        unit(pages[1], pages[2], "seam:2-3")
        unit(pages[2], pages[3], "seam:3-4")
        val units = actions.failures(mangaId).first().units
        assertEquals("three units are in the list", 3, units.size)
        asked.clear()

        val answered = actions.ignoreAll(
            actions.failures(mangaId).first(), units.filter { it.unitId != "seam:3-4" }, emptySet(),
        )

        assertEquals("two were answered", 2, answered)
        assertEquals("the third is still the chapter's to answer", 1, repo.unfinishedSeams(chapterId))
        assertEquals(
            "and the series names it and not the other two",
            listOf("seam:3-4"), repo.unfinishedSeamsOf(mangaId).first().map { it.unitId },
        )
        assertTrue("the chapter is not written while a unit is unanswered", asked.none { it.first == listOf(chapterId) })
    }

    /**
     * A page and a unit ticked in one press are both answered, and the chapter is written once the last of them is.
     *
     * This is the press the sheet makes: one call, the ticked pages accepted and the ticked units answered, then one run
     * for their chapters. The unit is not on the accepted page, so both answers really land.
     */
    @Test fun aPageAndAUnitAnsweredInOnePressBothCount() = runBlocking {
        // The failed page is not the unit's host: accepting a page answers the units it hosts, and that is its own test.
        val (mangaId, chapters) = series(chapters = 1, pages = 4, ok = setOf(0 to 0, 0 to 2, 0 to 3))
        val chapterId = chapters[0]
        val pages = repo.pageList(chapterId)
        repo.recordSeamFailure(
            pages[2], pages[3], "seam:3-4", "seam:test", null, IntRect(0, 0, 10, 10),
            bandWidth = 100, bandRows = 20, seamRow = 10, abovePageHeight = 150,
        )
        val failures = actions.failures(mangaId).first()
        assertEquals("one page and one unit are what the list holds", 1, failures.pages.size)
        assertEquals(1, failures.units.size)
        asked.clear()

        // One press: the page and the unit are one call, so both answers land before the chapter is queued.
        val answered = actions.ignoreAll(failures, failures.units, setOf(pages[1].id))

        assertEquals("the page and the unit were both answered", 2, answered)
        assertTrue("the page is answered", repo.chapterIsClear(chapterId))
        assertEquals("the unit is answered too", 0, repo.unfinishedSeams(chapterId))
        assertEquals(
            "and the chapter is queued once, after both answers",
            1, asked.count { it.first == listOf(chapterId) },
        )
    }

    /**
     * The sheet's retry is one sequential path: every ticked unit is asked first, and only then is the pages' run started.
     *
     * Starting the batch first left it running beside the unit calls, and a batch runs pages - the parallel work his rule
     * for the device forbids.
     */
    @Test fun retryingUnitsAndPagesAsksTheUnitsBeforeTheRunStarts() = runBlocking {
        val (mangaId, chapters) = series(chapters = 1, pages = 4, ok = setOf(0 to 0, 0 to 2, 0 to 3))
        val chapterId = chapters[0]
        val pages = repo.pageList(chapterId)
        repo.recordSeamFailure(
            pages[2], pages[3], "seam:3-4", "seam:test", null, IntRect(0, 0, 10, 10),
            bandWidth = 100, bandRows = 20, seamRow = 10, abovePageHeight = 150,
        )
        val failures = actions.failures(mangaId).first()
        asked.clear()

        actions.retryAll(failures, failures.units, setOf(pages[1].id))

        val log = RunLog.snapshot()
        val unitAt = log.indexOfFirst { it.contains("series retry unit:") }
        val pagesAt = log.indexOfFirst { it.contains("series retry: ") }
        assertTrue("the unit was asked", unitAt >= 0)
        assertTrue("the pages' run was started", pagesAt >= 0)
        assertTrue("the unit's ask comes before the run is started", unitAt < pagesAt)
        assertEquals("and the chapter is queued once", 1, asked.count { it.first == listOf(chapterId) })
    }

    /**
     * One press over two chapters is one run.
     *
     * A page ticked in one chapter and a unit in another used to be two launches: the second either found the room taken
     * and was dropped, or stopped the batch the first had just started. The queue is what the press is, so a press that
     * answers both kinds names both in one entry - and a chapter with no ticked page is named without one, which means it
     * runs whole because it is there to be written.
     */
    @Test fun onePressOverTwoChaptersIsOneRun() = runBlocking {
        val (mangaId, chapters) = series(chapters = 2, pages = 2, ok = setOf(0 to 0, 0 to 1, 1 to 0, 1 to 1))
        val (pageOfFirst, _) = repo.pageList(chapters[0])
        repo.recordPageFailure(pageOfFirst.id, "{}")
        val second = repo.pageList(chapters[1])
        repo.recordSeamFailure(
            second[0], second[1], "seam:test", "seam:test", null, IntRect(0, 0, 10, 10),
            bandWidth = 100, bandRows = 20, seamRow = 10, abovePageHeight = 150,
        )
        val failures = actions.failures(mangaId).first()
        assertEquals("a page in one chapter and a unit in the other", 1, failures.pages.size)
        assertEquals(1, failures.units.size)
        asked.clear()

        actions.ignoreAll(failures, failures.units, setOf(pageOfFirst.id))

        assertEquals("one press, one run", 1, asked.size)
        assertEquals("carrying both chapters", listOf(chapters[0], chapters[1]), asked.single().first)
    }

    /**
     * Retrying a page in one chapter and a unit in another is one launch, and the unit's chapter rides whole.
     *
     * The unit's ask comes back with a line here, so its chapter is clear and has to be written: the press carries the
     * page's chapter with that page named, and the unit's chapter with no pages named - one run, one queue entry. Two
     * launches here was the bug: the second found the room taken and was dropped, or stopped the batch the first had just
     * started, and a chapter was lost either way.
     */
    @Test fun retryingAPageAndAUnitInTwoChaptersIsOneLaunch() = runBlocking {
        val (mangaId, chapters) = series(chapters = 2, pages = 2, ok = setOf(0 to 0, 0 to 1, 1 to 0, 1 to 1))
        val (pageOfFirst, _) = repo.pageList(chapters[0])
        repo.recordPageFailure(pageOfFirst.id, "{}")
        val second = repo.pageList(chapters[1])
        repo.recordSeamFailure(
            second[0], second[1], "seam:test", "seam:test", null, IntRect(0, 0, 10, 10),
            bandWidth = 100, bandRows = 20, seamRow = 10, abovePageHeight = 150,
        )
        val failures = actions.failures(mangaId).first()
        assertFalse("the unit's chapter is not clear before the ask", repo.chapterIsClear(chapters[1]))
        // What a successful ask leaves behind: the unit's layer, and a row with no failure on it. That is what makes the
        // chapter clear, and a clear chapter is one the press has to write.
        actions.askUnit = { _, _ ->
            repo.saveSeam(
                second[0], second[1],
                SeamLayer(
                    id = "seam:test", box = listOf(0, 0, 10, 10), bandWidth = 100, bandRows = 20, seamRow = 10,
                    abovePageHeight = 150, source = "ごめん", target = "sorry", tgt = Lang.EN.code,
                ),
            )
            true
        }
        asked.clear()

        actions.retryAll(failures, failures.units, setOf(pageOfFirst.id))

        assertEquals("one press, one launch", 1, asked.size)
        assertEquals(
            "carrying the page's chapter and the unit's", listOf(chapters[0], chapters[1]), asked.single().first,
        )
        assertEquals("with the ticked page named", setOf(pageOfFirst.id), asked.single().second[chapters[0]])
        assertFalse("and the unit's chapter whole", chapters[1] in asked.single().second)
    }

    /**
     * A press whose units all came back writes the chapter and queues nothing.
     *
     * A unit is not a page: its retry read the line, stored it and cleaned the unit's canvas in the press itself, so the
     * chapter it belongs to has nothing left to run. Queuing it paid for every page again to ask about one line, and a
     * re-read clears the pages' later stages - the thirteen pages of chapter 377 read and cleaned on every retry. The
     * chapter is written through the batch's own writer, which is the same save a finished run makes.
     */
    @Test fun aPressWhoseUnitsAllCameBackWritesTheChapterAndQueuesNothing() = runBlocking<Unit> {
        val (mangaId, chapters) = series(chapters = 1, pages = 2, ok = setOf(0 to 0, 0 to 1))
        val chapterId = chapters[0]
        val (host, below) = repo.pageList(chapterId)
        repo.recordSeamFailure(
            host, below, "seam:test", "seam:test", null, IntRect(0, 0, 10, 10),
            bandWidth = 100, bandRows = 20, seamRow = 10, abovePageHeight = 150,
        )
        // The batch that owns the chapter: what a write without a run takes its folder and its answers from.
        settings.setStudioBatch(BatchQueue.of(listOf(chapterId), 1L).copy(folder = "M trans"))
        val failures = actions.failures(mangaId).first()
        // What an ask that came back with a line leaves behind: the unit's layer, and a row with no failure on it.
        actions.askUnit = { _, _ ->
            repo.saveSeam(
                host, below,
                SeamLayer(
                    id = "seam:test", box = listOf(0, 0, 10, 10), bandWidth = 100, bandRows = 20, seamRow = 10,
                    abovePageHeight = 150, source = "ごめん", target = "sorry", tgt = Lang.EN.code,
                ),
            )
            true
        }
        asked.clear()

        val answered = actions.retryAll(failures, failures.units)

        assertEquals("the unit was asked", 1, answered)
        assertTrue("nothing is queued to run it: ${RunLog.snapshot()}", asked.isEmpty())
        assertEquals("the chapter is written by the batch's own writer", listOf(chapterId), written)
        assertTrue(
            "and the log says it was written without a run: ${RunLog.snapshot()}",
            RunLog.snapshot().any { it.contains("series retry: 1 chapter(s) written without a run") },
        )
    }

    /**
     * A unit that came back with nothing leaves its chapter alone: nothing is written and nothing is queued.
     *
     * A chapter with an unanswered unit is not clear, so it is not written - a chapter written with a line missing is a
     * chapter he cannot read. It is not queued either: the unit is still in the series' list, where his next press asks
     * that one unit again, and a run would pay for every page of the chapter to ask about one line.
     */
    @Test fun aUnitThatCameBackWithNothingLeavesItsChapterAlone() = runBlocking<Unit> {
        val (mangaId, chapters) = series(chapters = 1, pages = 2, ok = setOf(0 to 0, 0 to 1))
        val chapterId = chapters[0]
        val (host, below) = repo.pageList(chapterId)
        repo.recordSeamFailure(
            host, below, "seam:test", "seam:test", null, IntRect(0, 0, 10, 10),
            bandWidth = 100, bandRows = 20, seamRow = 10, abovePageHeight = 150,
        )
        settings.setStudioBatch(BatchQueue.of(listOf(chapterId), 1L))
        val failures = actions.failures(mangaId).first()
        actions.askUnit = { _, _ -> false }
        asked.clear()

        actions.retryAll(failures, failures.units)

        assertTrue("nothing is written for a chapter with a unit still unfinished", written.isEmpty())
        assertTrue("and nothing is queued for it either: ${RunLog.snapshot()}", asked.isEmpty())
        assertEquals("the unit is still his to answer", 1, repo.unfinishedSeams(chapterId))
    }

    /**
     * A unit that the page press already answered is not answered a second time.
     *
     * Accepting a page answers the units it hosts, so the same press that ticks a page and a unit can answer both with
     * the page alone. The unit's own answer then has nothing left to do - and a second answer would queue the chapter to
     * be written again.
     */
    @Test fun aUnitAnsweredWithItsPageIsNotAnsweredTwice() = runBlocking {
        val (mangaId, chapters) = series(chapters = 1, pages = 2, ok = setOf(0 to 0, 0 to 1))
        val chapterId = chapters[0]
        val (host, below) = repo.pageList(chapterId)
        repo.recordSeamFailure(
            host, below, "seam:test", "seam:test", null, IntRect(0, 0, 10, 10),
            bandWidth = 100, bandRows = 20, seamRow = 10, abovePageHeight = 150,
        )
        // The page that hosts the unit fails, and he accepts it: the unit is answered with it.
        repo.recordPageFailure(host.id, "{}")
        val failures = actions.failures(mangaId).first()
        asked.clear()

        val answered = actions.ignoreAll(failures, failures.units, setOf(host.id))

        assertEquals("the page is the one answer: its unit came with it", 1, answered)
        assertEquals("and the chapter is queued once", 1, asked.count { it.first == listOf(chapterId) })
        assertEquals("nothing is left for the chapter to answer", 0, repo.unfinishedSeams(chapterId))
    }

    /** A chapter whose last unfinished thing was a unit he ignored is written, and the ignore translates nothing. */
    @Test fun ignoringTheLastUnitWritesTheChapter() = runBlocking {
        val (mangaId, chapters) = series(chapters = 1, pages = 2, ok = setOf(0 to 0, 0 to 1))
        val chapterId = chapters[0]
        val (host, below) = repo.pageList(chapterId)
        repo.recordSeamFailure(
            host, below, "seam:test", "seam:test", null, IntRect(0, 0, 10, 10),
            bandWidth = 100, bandRows = 20, seamRow = 10, abovePageHeight = 150,
        )
        asked.clear()

        val failures = actions.failures(mangaId).first()
        actions.ignoreAll(failures, failures.units, emptySet())

        assertTrue("the chapter was written once its last item was answered", asked.any { it.first == listOf(chapterId) })
        assertEquals("and the ignore asked for no translation", 0, RunLog.snapshot().count { it.contains("series retry") })
    }

    /**
     * A unit that lost its join is forgotten alone: the unit beside it, which kept both its pages, keeps its line.
     *
     * A page belongs to two units at most, so a stale unit and a healthy one share a page - and forgetting by page took
     * the healthy one with the stale one, leaving a translation the user had already paid for gone with a page he only
     * moved. Pages 1-2-3-4 with units on 1-2, 2-3 and 3-4, and page 2 moved away: 1-2 and 2-3 lost their join, 3-4 did
     * not.
     */
    @Test fun aUnitThatKeptItsJoinSurvivesTheOneBesideIt() = runBlocking {
        val (_, chapters) = series(chapters = 2, pages = 4, ok = (0 until 4).map { 0 to it }.toSet())
        val chapterId = chapters[0]
        val pages = repo.pageList(chapterId)
        suspend fun unit(host: StudioPage, below: StudioPage, id: String) = repo.recordSeamFailure(
            host, below, id, "seam:test", null, IntRect(0, 0, 10, 10),
            bandWidth = 100, bandRows = 20, seamRow = 10, abovePageHeight = 150,
        )
        unit(pages[0], pages[1], "seam:1-2")
        unit(pages[1], pages[2], "seam:2-3")
        unit(pages[2], pages[3], "seam:3-4")

        // Page 2 leaves the chapter: 1-3 and 3-4 are the joins that are left.
        repo.movePages(listOf(pages[1].id), chapters[1])

        assertNull("the unit on the join that no longer exists is gone", repo.seamRow(pages[0].id, "seam:1-2"))
        assertNull("and so is the one on the moved page", repo.seamRow(pages[1].id, "seam:2-3"))
        assertEquals(
            "the unit whose two pages are still neighbours kept its line",
            "seam:3-4", repo.seamRow(pages[2].id, "seam:3-4")?.unitId,
        )
        assertEquals("only that one unit is left unfinished", 1, repo.unfinishedSeams(chapterId))
    }

    /** Every failed page of the series is counted, chapter by chapter, in the series' order. */
    @Test fun theSeriesCountsItsFailedPagesChapterByChapter() = runBlocking {
        val (mangaId, chapters) = series(chapters = 3, pages = 2, ok = setOf(0 to 0))

        val failures = actions.failures(mangaId).first()

        assertEquals("one page of the first chapter worked and is not an unfinished page", 5, failures.count)
        assertEquals(chapters, failures.chapters)
        assertEquals(1, failures.byChapter.first { it.first == chapters[0] }.second.size)
        val row = failures.pages.first()
        assertEquals("the row names the chapter it is in", 1f, row.chapterNumber)
        assertEquals("and the page's place in it", 1, row.index)
        assertTrue("and the page's image, for the thumbnail", row.file.isNotEmpty())
    }

    /** A page that finished, or that he accepted, leaves the selection with the list: no action is about a page gone. */
    @Test fun aSelectionDropsThePagesThatAreNoLongerUnfinished() {
        val pages = listOf(
            UnfinishedPage(11L, 101L, 12f, "", 0, "pages/a/original.png"),
            UnfinishedPage(11L, 102L, 12f, "", 1, "pages/b/original.png"),
        )
        assertEquals(setOf(101L, 102L), pickedStillUnfinished(setOf(101L, 102L, 999L), pages))
        assertEquals(emptySet<Long>(), pickedStillUnfinished(setOf(999L), pages))
        assertEquals(setOf(101L, 102L), pickedStillUnfinished(setOf(101L, 102L), pages))
        assertTrue("an empty selection stays empty", pickedStillUnfinished(emptySet(), pages).isEmpty())
    }

    /** A page he accepted is not a failed page: it is neither counted nor tried again. */
    @Test fun anAcceptedPageIsNotAFailedPage() = runBlocking {
        val (mangaId, chapters) = series(chapters = 2, pages = 2)
        val firstPage = repo.pageList(chapters[0]).first().id
        settings.ignoreStudioPages(chapters[0], listOf(firstPage))

        val failures = actions.failures(mangaId).first()

        assertEquals(3, failures.count)
        assertFalse("the accepted page is still in the list", failures.pages.any { it.pageId == firstPage })
    }

    /**
     * Retry asks the batch for the chapters that hold a failed page and nothing else: a chapter whose pages all worked
     * is not queued, so the run cannot touch a page that was already paid for.
     */
    @Test fun retryAsksForTheChaptersThatHoldAFailedPageOnly() = runBlocking {
        val (mangaId, chapters) = series(chapters = 3, pages = 2, ok = setOf(0 to 0, 0 to 1))
        val failures = actions.failures(mangaId).first()

        val pages = actions.retry(failures)

        assertEquals(4, pages)
        assertEquals("the chapter with nothing wrong is not queued", listOf(chapters[1], chapters[2]), asked.single().first)
        assertEquals("a retry of everything names no pages: the run's own rule takes every page that has none", emptyMap<Long, Set<Long>>(), asked.single().second)
        assertTrue("the press is in the run log with its counts", RunLog.snapshot().any { it.contains("series retry: 4") })
    }

    /** A series with nothing failed asks for nothing at all, so a press that cannot happen costs nothing. */
    @Test fun aSeriesWithNothingFailedAsksForNoBatch() = runBlocking {
        val (mangaId, _) = series(chapters = 1, pages = 2, ok = setOf(0 to 0, 0 to 1))

        val failures = actions.failures(mangaId).first()
        val pages = actions.retry(failures)

        assertTrue(failures.isEmpty)
        assertEquals(0, pages)
        assertEquals(emptyList<Pair<List<Long>, Map<Long, Set<Long>>>>(), asked)
    }

    /**
     * Ignore accepts exactly the failed pages of every chapter, and then runs those chapters so they finish and are
     * written with those pages left alone - the same pair of steps the chapter screen's own ignore makes.
     */
    @Test fun ignoreAcceptsEveryFailedPageAndRunsItsChapters() = runBlocking {
        val (mangaId, chapters) = series(chapters = 2, pages = 2, ok = setOf(1 to 0))
        val failures = actions.failures(mangaId).first()

        val pages = actions.ignore(failures)

        assertEquals(3, pages)
        val ignored = settings.studioIgnoredPages()
        assertEquals(2, ignored.of(chapters[0]).size)
        assertEquals(1, ignored.of(chapters[1]).size)
        assertEquals("both chapters are run so they can be written", chapters, asked.single().first)
        assertTrue(RunLog.snapshot().any { it.contains("series ignore: 3") })
        assertTrue("and the bar is empty afterwards", actions.failures(mangaId).first().isEmpty)
    }

    /**
     * A selection narrows the retry to the pages he ticked: the batch is given their chapter with those pages named, so
     * the pages he left unticked - and every page that worked - are not attempted.
     */
    @Test fun aSelectionRetriesOnlyThePagesHeTicked() = runBlocking {
        val (mangaId, chapters) = series(chapters = 2, pages = 3)
        val failures = actions.failures(mangaId).first()
        val ticked = failures.pages.filter { it.chapterId == chapters[0] }.take(2).mapTo(linkedSetOf()) { it.pageId }

        val pages = actions.retry(failures, selected = ticked)

        assertEquals(2, pages)
        val (askedChapters, askedPages) = asked.single()
        assertEquals("only the chapter of the ticked pages is queued", listOf(chapters[0]), askedChapters)
        assertEquals("and only those pages in it", mapOf(chapters[0] to ticked), askedPages)
        assertTrue(RunLog.snapshot().any { it.contains("series retry: 2") })

    /**
     * The third answer: the ticked pages are tried again and the rest of their chapters accepted, so those chapters
     * finish and are written - while a chapter he did not point at keeps its failed pages as the work still waiting.
     */
    @Test fun aSelectionCanRetryTheTickedPagesAndAcceptTheRestOfTheirChapters() = runBlocking {
        val (mangaId, chapters) = series(chapters = 2, pages = 3)
        val failures = actions.failures(mangaId).first()
        val mine = failures.pages.filter { it.chapterId == chapters[0] }
        val ticked = setOf(mine.first().pageId)
        val rest = mine.map { it.pageId }.toSet() - ticked

        val pages = actions.retryAndIgnoreRest(failures, ticked)

        assertEquals(1, pages)
        assertEquals(
            "the pages of that chapter he did not tick are the ones accepted",
            rest, settings.studioIgnoredPages().of(chapters[0]),
        )
        assertTrue(
            "a chapter he did not point at was accepted behind his back",
            settings.studioIgnoredPages().of(chapters[1]).isEmpty(),
        )
        val (askedChapters, askedPages) = asked.single()
        assertEquals("only the chapter he pointed at is run", listOf(chapters[0]), askedChapters)
        assertEquals("and only the page he ticked is attempted in it", mapOf(chapters[0] to ticked), askedPages)
        assertTrue(RunLog.snapshot().any { it.contains("series retry+ignore: 1 retried, ${rest.size} accepted") })
    }
    }

    /** The same for ignore: only the ticked pages are accepted, and only their chapter is run afterwards. */
    @Test fun aSelectionAcceptsOnlyThePagesHeTicked() = runBlocking {
        val (mangaId, chapters) = series(chapters = 2, pages = 3)
        val failures = actions.failures(mangaId).first()
        val ticked = setOf(failures.pages.first { it.chapterId == chapters[1] }.pageId)

        val pages = actions.ignore(failures, selected = ticked)

        assertEquals(1, pages)
        val ignored = settings.studioIgnoredPages()
        assertEquals(ticked, ignored.of(chapters[1]))
        assertTrue("nothing in the other chapter was accepted", ignored.of(chapters[0]).isEmpty())
        assertEquals("the chapter whose page was accepted is run so it can be written", listOf(chapters[1]), asked.single().first)
    }

    private companion object {
        /** The batch is never run in this class: what a press asks for is what is under test. */
        object NoStages : StudioStages {
            override suspend fun detect(bitmap: Bitmap, cfg: TranslateConfig): List<TextRegion> = error("not run")
            override suspend fun translate(
                bitmap: Bitmap, regions: List<TextRegion>, cfg: TranslateConfig, prior: List<ContextPair>, chapterId: Long?,
            ): TranslationPipeline.StudioTranslation = error("not run")
            override suspend fun read(bitmap: Bitmap, rect: IntRect, cfg: TranslateConfig, kind: RegionKind): TextRegion = error("not run")
            override fun clean(bitmap: Bitmap, bubbles: List<Bubble>, strokes: List<BrushStroke>): Bitmap = error("not run")
            override fun clean(bitmap: Bitmap, bubbles: List<Bubble>, strokes: List<BrushStroke>, timing: CleanTiming): Bitmap = error("not run")
        }

        object NoLoader : PageLoader {
            override fun load(file: File, budgetPixels: Int): com.smnexstudio.panelglass.feature.studio.translate.LoadedPage? = error("not run")
        }

        object NoResolver : EngineResolver {
            override suspend fun resolveSelected(): EngineResolution = error("not run")
            override suspend fun resolve(id: EngineId): EngineResolution = error("not run")
        }
    }

    /**
     * Accepting the pages of a chapter whose run is still going starts no run of its own.
     *
     * That run reads the accepted pages again before it decides how the chapter ended, so the pages stop being failed
     * pages and the chapter finishes and is written by the run that was already going. A run started here stopped the
     * running batch at its next page boundary and ran the whole chapter again - and the batch that stood aside ran it a
     * second time, from page one, after the first had already written it.
     */
    @Test fun anIgnoreWhileTheChapterIsRunningStartsNoRun() = runBlocking {
        val (mangaId, chapters) = series(chapters = 2, pages = 2)
        actions.chapterRunning = { it == chapters[0] }
        val failures = actions.failures(mangaId).first()

        actions.ignore(failures, selected = failures.of(chapters[0]))

        assertTrue("a run was started for a chapter that is already running", asked.isEmpty())
        // The chapter behind it is not running, so it still gets the one run that writes it.
        actions.ignore(failures, selected = failures.of(chapters[1]))
        assertEquals(listOf(listOf(chapters[1])), asked.map { it.first })
    }
}
