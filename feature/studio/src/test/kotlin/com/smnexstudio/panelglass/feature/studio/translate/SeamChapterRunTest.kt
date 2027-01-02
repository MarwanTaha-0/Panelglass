package com.smnexstudio.panelglass.feature.studio.translate

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.ImportTarget
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.data.studio.SeamLayers
import com.smnexstudio.panelglass.core.data.studio.StudioFiles
import com.smnexstudio.panelglass.core.engine.EngineResolution
import com.smnexstudio.panelglass.core.engine.EngineResolver
import com.smnexstudio.panelglass.core.engine.Reading
import com.smnexstudio.panelglass.core.engine.SeamJob
import com.smnexstudio.panelglass.core.engine.TranslationEngine
import com.smnexstudio.panelglass.core.model.BrushStroke
import com.smnexstudio.panelglass.core.model.Bubble
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.ContextPair
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.RunLog
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.core.model.TextRegion
import com.smnexstudio.panelglass.core.model.TranslateConfig
import com.smnexstudio.panelglass.core.model.TranslateRequest
import com.smnexstudio.panelglass.core.model.TranslatedItem
import com.smnexstudio.panelglass.core.ocr.seam.EdgeImage
import com.smnexstudio.panelglass.core.ocr.seam.SeamTextLine
import com.smnexstudio.panelglass.core.ocr.seam.SeamTextSource
import com.smnexstudio.panelglass.feature.studio.export.RenderedPageComposer
import com.smnexstudio.panelglass.feature.studio.export.PageQuality
import com.smnexstudio.panelglass.feature.studio.export.ExportContent
import com.smnexstudio.panelglass.core.render.StudioRenderer
import java.io.ByteArrayOutputStream
import com.smnexstudio.panelglass.core.pipeline.TranslationPipeline
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The chapter pass end to end, on a page pair that really carries a line across the join.
 *
 * The other seam tests give the pass a plan it built itself; this one gives it two pages cut from a real chapter - the
 * bottom strip of page 035 and the top of 036, where a bubble's line is cut in two - and lets the scan find the boundary
 * on its own. What is pinned is the case that cost a morning: a chapter that was read before the switch was turned on has
 * no pages needing a reading, so the scan's boundaries were none of the run's and the chapter built nothing. With the
 * pages a unit joins read again, the same chapter builds its unit.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class SeamChapterRunTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb
    private lateinit var repo: StudioRepository
    private lateinit var settings: SettingsRepository
    private lateinit var root: File

    @Before fun setUp() {
        root = File(context.filesDir, "seam-run").apply { deleteRecursively(); mkdirs() }
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        repo = StudioRepository(db, StudioFiles(File(root, "studio")))
        settings = SettingsRepository(PreferenceDataStoreFactory.create { File(root, "settings.preferences_pb") })
    }

    @After fun tearDown() {
        db.close()
        root.deleteRecursively()
    }

    /**
     * A chapter of two whole pages at the size of the pair the run on his phone cut, with that run's own balloon on it.
     *
     * The dimensions and the box are chapter 377's, from the log of the run that failed there - 940x1943 pages and a
     * balloon 534 columns wide and 414 rows end to end, 0.21 of the page - so the geometry the test measures is the
     * geometry that went wrong. The pages themselves are drawn here rather than copied: the artwork is not what this
     * test measures, and a licensed chapter is not something to publish in a fork. Whole pages and not strips, because
     * the pass measures the element against the page it was cut from, and a 64-row strip makes a balloon that reaches
     * the join most of the page, which is the one case that does not get a canvas.
     */
    private suspend fun cutChapter(): List<StudioPage> {
        val pages = listOf("join-above", "join-below").mapIndexed { i, name ->
            val (rel, dir) = repo.files.newPageDir()
            val bytes = requireNotNull(javaClass.getResourceAsStream("/seam/$name.jpg")) { "missing fixture /seam/$name.jpg" }
            val file = File(dir, "original.jpg")
            bytes.use { input -> file.outputStream().use { input.copyTo(it) } }
            StudioPage(chapterId = 0, index = i, file = "$rel/original.jpg", width = 940, height = 1943)
        }
        val id = repo.import(
            ImportTarget.NewManga(Manga(title = "M", srcLang = Lang.JA, tgtLang = Lang.EN), Chapter(mangaId = 0)),
            pages,
        )
        return repo.pageList(id)
    }

    /**
     * A chapter read before the switch was turned on still builds its unit when it is run again with the switch on.
     *
     * The first run is the old app: no seams, so both pages are detected, read and translated and neither gives a box up.
     * The second run is the one Marwan made this morning, and the pages it needs are read again for it - otherwise the
     * scan would find the boundary and refuse it, because a unit exists only where both of its pages give their box up.
     */
    @Test fun anAlreadyReadChapterBuildsItsUnitWhenTheSwitchIsOn() = runBlocking<Unit> {
        val pages = cutChapter()
        val host = pages[0]
        val below = pages[1]
        val stages = CutStages()
        val translator = StudioTranslator(repo, stages, Loader, WorkingResolver, settings)

        // The chapter as it was before the switch: translated, with no unit anywhere.
        translator.run(host.chapterId)
        assertTrue("the first run translated the chapter", repo.pageList(host.chapterId).all { it.stages.isNotEmpty() })
        assertTrue("and built no unit", repo.seamRows(host.id).isEmpty())

        // The same chapter again, with the batch sheet's answer on: the scan finds the boundary and the unit is built.
        RunLog.clear()
        translator.run(host.chapterId, sheetSeams = true)

        val log = RunLog.snapshot()
        assertTrue(
            "the scan ran and found the boundary: $log",
            log.any { it.contains("seam: scan on=this batch pages=2 boundaries=1 carried=1") },
        )
        assertTrue(
            "and the pages it needs were read again: $log",
            stages.detects >= 4,
        )
        assertTrue(
            "the unit is the run's: $log",
            log.any { it.contains("seam: 1 unit(s) on 2 page(s)") },
        )
        assertTrue("its row is on the page that hosts it", repo.seamRows(host.id).isNotEmpty())
        assertTrue("and its half is on the page below", repo.seamRows(below.id).isNotEmpty())
    }

    /**
     * A balloon that does not sit in the middle of a wide page is still one unit, cut at its own columns.
     *
     * The pages here are the size of the pair the run on his phone cut - 940 wide, 1943 tall - and the balloon the join
     * cut is 534 of those columns, the shape of the chapter whose unit came out as a strip. What is pinned: the canvas is cut at all, its width is the balloon's
     * columns plus the cleaner's margin either side, and each half written for the export is the crop's width and not
     * the page's 940.
     */
    @Test fun anOffCentreBalloonOnAWidePageIsCutAtItsOwnColumns() = runBlocking<Unit> {
        val pages = cutChapter()
        val host = pages[0]
        val below = pages[1]
        // A unit with a line of its own: a unit with none is not cleaned and has no half written for the export, and the
        // crop this test measures is made by the pass that cleans it.
        val stages = CutStages(unitAnswer = Reading(text = "EN:これはテストの", source = "これはテストの"))
        val translator = StudioTranslator(repo, stages, Loader, WorkingResolver, settings)

        // The chapter as the app reads it without the switch - the pages and their boxes stored - and then the run this
        // test is about: the boundary's verdict is asked of pages the reader has already answered for, and a fresh read
        // is a band it calls ambiguous.
        translator.run(host.chapterId)
        RunLog.clear()
        translator.run(host.chapterId, sheetSeams = true)

        val log = RunLog.snapshot()
        assertTrue(
            "the unit's crop was cut from a canvas of its own columns: $log",
            log.any { it.contains("crop from canvas") },
        )
        val layer = SeamLayers(repo.files).read(host.file).single { it.target.isNotBlank() }
        assertNotNull("the unit's half is written", layer.cleanFile)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(repo.files.file(layer.cleanFile!!).path, bounds)
        // 534 columns of balloon and 3% of that either side, 16 each way: the canvas is 567 wide, not the page's 940.
        assertEquals("the half is the crop's width: the balloon's 534 and a margin either side", 567, bounds.outWidth)
    }

    /**
     * The pass leaves a unit it could not answer its own geometry, and the press on its row adds only the line.
     *
     * The columns the canvas was cut at, the balloon the line is lettered inside and the cleaned half the export draws
     * over the source lettering all come from the element's own rows on both pages, which are known only after both
     * pages are read - so the pass is the only place that can ever measure them, and it leaves them on disk. The press
     * on the unit's row has no plan, no reader's regions and no canvas of its own: it reads the line and stores it on
     * that same layer, and what the page is drawn with is what the pass measured.
     */
    /**
     * A merged unit keeps its geometry and its line, and the run says which side gave way.
     *
     * Two joins of chapter 377 were dropped because the page's detector folded the unit's box into a neighbouring
     * region. The unit then had no layer at all, so every press on its row refused - there was nothing to store a line
     * on - and the row was written as an engine that was unavailable, for a unit that never reached an engine. The merge
     * is now a line in the run's log with the region, the unit's box and how far the region reaches past it on each
     * side, the row keeps the line that was read, and the geometry a press needs is on disk.
     */
    @Test fun aMergedUnitKeepsItsGeometryAndItsLineAndSaysWhichSideGaveWay() = runBlocking<Unit> {
        val pages = cutChapter()
        val host = pages[0]
        val stages = CutStages(merges = true)
        val translator = StudioTranslator(repo, stages, Loader, WorkingResolver, settings)
        RunLog.clear()

        translator.run(host.chapterId)
        translator.run(host.chapterId, sheetSeams = true)

        val row = repo.seamRows(host.id).firstOrNull() ?: error("the merged unit left no row")
        assertTrue(
            "the merge is in the log with its numbers: ${RunLog.snapshot().takeLast(6)}",
            RunLog.snapshot().any { it.contains("merged the unit's box") && it.contains("past left=") },
        )
        assertTrue("the row keeps the line that was read", !row.sourceText.isNullOrBlank())
        val layer = SeamLayers(repo.files).read(host.file).firstOrNull { it.id == row.unitId }
        assertNotNull("and the geometry a press needs is on disk", layer?.crop)
        assertNotNull("with the balloon its line is lettered inside", layer?.balloon)
    }

    /**
     * A unit's canvas is answered with nothing, and the box the unit falls back to is said out loud.
     *
     * The canvas is a balloon's crop - neither the chapter's page nor a halved one - so a page's box scaled onto it is a
     * sliver of a box nobody planned. That sliver covers the unit's own box, is taken as the region the detector found,
     * and the unit is lettered at numbers that belong to no page, silently. Answered with nothing, the pass takes the
     * box the unit was planned with and says that it did.
     */
    @Test fun aUnitsCanvasIsAnsweredWithNothingAndTheFallbackIsSaid() = runBlocking<Unit> {
        val pages = cutChapter()
        val stages = CutStages(unitAnswer = Reading(text = "EN:これはテストの", source = "これはテストの"))
        val translator = StudioTranslator(repo, stages, Loader, WorkingResolver, settings)
        RunLog.clear()

        translator.run(pages[0].chapterId)
        translator.run(pages[0].chapterId, sheetSeams = true)

        assertTrue(
            "the box a unit falls back to is said: ${RunLog.snapshot().takeLast(8)}",
            RunLog.snapshot().any { it.contains("the detector found nothing on its canvas") },
        )
        assertFalse(
            "and no region is taken off a canvas that was answered with nothing: ${RunLog.snapshot().takeLast(8)}",
            RunLog.snapshot().any { it.contains("unit detected on its canvas") },
        )
    }

    /**
     * A merge on a page read at half size is still named in the page's own pixels.
     *
     * The detector answers on the bitmap it was given, and on a long page that bitmap is a reduced one. Named as it
     * came, the region was in half-size pixels beside a unit box in the band's own, and the difference between them was a
     * difference of two scales: a number nobody could check against the row it was about. The page's own pixels are what
     * the row is written in, and that is what the line names now.
     */
    @Test fun aMergeOnAPageReadAtHalfSizeIsNamedInThePagesOwnPixels() = runBlocking<Unit> {
        val pages = cutChapter()
        val host = pages[0]
        // The detector answers in the pixels of the bitmap it was handed, so on this page read at half size its box is the
        // halved one and the pass is what reads it back into the page's own: 534 columns by 300 rows at the bottom of the
        // page above, and the same columns on the page below. Halving an odd row cannot round-trip exactly, so the page's
        // numbers come back within a pixel - the shape is exact, and that is what the row is written in.
        val stages = CutStages(merges = true)
        val translator = StudioTranslator(repo, stages, HalfLoader, WorkingResolver, settings)
        RunLog.clear()

        translator.run(host.chapterId)
        translator.run(host.chapterId, sheetSeams = true)

        val line = RunLog.snapshot().firstOrNull { it.contains("merged the unit's box") }
            ?: error("no merge line: ${RunLog.snapshot().takeLast(8)}")
        val region = Regex("region=(-?\\d+),(-?\\d+),(\\d+)x(\\d+)").find(line)?.groupValues
            ?: error("no region in the merge line: $line")
        assertEquals("the region's width is the page's own", 534, region[3].toInt())
        assertEquals("and its height too", 300, region[4].toInt())
        assertTrue("its left is the page's own, within the pixel halving costs: $line", kotlin.math.abs(region[1].toInt() - 325) <= 1)
        assertTrue("and its top too: $line", kotlin.math.abs(region[2].toInt() - 1643) <= 1)
        val halved = stages.answeredAbove ?: error("the detector answered no box for the page above")
        assertFalse(
            "the reduced bitmap's own numbers are not what the line names: $line",
            line.contains("region=${halved.left},${halved.top},"),
        )
    }

    /**
     * A join he has answered does not bring its pages back to be read.
     *
     * A page a unit joins is read again on every run so the unit can exist at all - but a unit that already carries a
     * line, or one he accepted, has nothing left to be read for, and reading a page clears its translated and cleaned
     * stages. Pressing ignore on the last two units of a chapter re-translated and re-cleaned thirteen pages of it, LaMa
     * included, for joins nothing was owed on. An answered unit leaves the run the way an ignored one always did, and the
     * run says what it was about in one line.
     */
    @Test fun anAnsweredUnitDoesNotBringItsPagesBackToBeRead() = runBlocking<Unit> {
        val pages = cutChapter()
        val host = pages[0]
        val stages = CutStages(unitAnswer = Reading(text = "EN:これはテストの", source = "これはテストの"))
        val translator = StudioTranslator(repo, stages, Loader, WorkingResolver, settings)
        translator.run(host.chapterId)
        translator.run(host.chapterId, sheetSeams = true)
        val row = repo.seamRows(host.id).firstOrNull() ?: error("the pass built no unit")
        assertTrue("the unit carries a line", SeamLayers(repo.files).read(host.file).single().target.isNotBlank())

        val readsAfterTheFirstRun = stages.detects
        RunLog.clear()
        translator.run(host.chapterId)

        assertEquals("no page is read again for a join that already has a line", readsAfterTheFirstRun, stages.detects)
        assertTrue(
            "and the run says what it was about: ${RunLog.snapshot().takeLast(4)}",
            RunLog.snapshot().any { it.contains("run: chapter") && it.contains("to-read=0") },
        )

        // His answer about the join is the same rule: accepted, the unit is not read for either.
        repo.acceptSeam(row.id)
        RunLog.clear()
        translator.run(host.chapterId)
        assertEquals("an accepted join reads nothing either", readsAfterTheFirstRun, stages.detects)
    }

    @Test fun aUnitThePassCouldNotAnswerKeepsItsGeometryForThePressThatWill() = runBlocking<Unit> {
        val pages = cutChapter()
        val host = pages[0]
        val stages = CutStages()
        val translator = StudioTranslator(repo, stages, Loader, WorkingResolver, settings)
        // The pass that leaves the unit without a line: the state his press on the unit's row answers.
        translator.run(host.chapterId)
        translator.run(host.chapterId, sheetSeams = true)
        val row = repo.seamRows(host.id).firstOrNull() ?: error("the pass left no unit on the page that hosts it")

        // What the pass left behind: the geometry, the half, and no line - so the page goes out as it is.
        val left = SeamLayers(repo.files).read(host.file).single { it.id == row.unitId }
        assertTrue("the unit has no line yet", left.target.isBlank())
        val crop = left.crop
        assertNotNull("the pass left the columns its canvas was cut at", crop)
        assertNotNull("and the balloon its line is lettered inside", left.balloon)
        assertNotNull("and the cleaned half the export draws over the source lettering", left.cleanFile)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(repo.files.file(left.cleanFile!!).path, bounds)
        // 534 columns of balloon and the cleaner's margin either side: the half is the crop's width, not the page's 940.
        assertEquals("the half is the crop's own width", crop!![2] - crop[0], bounds.outWidth)

        RunLog.clear()
        // The engine the pass used left the unit unanswered; his press asks it on its own, and this time it answers.
        stages.answersItsUnit()
        // Asked first, so the message carries what the press itself wrote: a message built from the log before the call
        // prints an empty log whatever the press said.
        val answered = translator.retryUnit(host.id, row.unitId)
        assertTrue("his press answered the unit: ${RunLog.snapshot()}", answered)

        val after = SeamLayers(repo.files).read(host.file).filter { it.id == row.unitId }
        assertEquals("one record for the unit, not two", 1, after.size)
        val kept = after.single()
        assertTrue("with the line his press read", kept.target.isNotBlank())
        assertEquals("and the crop the pass measured, not a recomputed one", crop, kept.crop)
        assertEquals("and the balloon", left.balloon, kept.balloon)
        assertEquals("and the half the pass cleaned", left.cleanFile, kept.cleanFile)
        assertNull("and the row is not unfinished any more", repo.seamRow(host.id, row.unitId)?.failed)
    }

    /**
     * A layer with no line draws nothing: writing the geometry before the line is not drawing a line.
     *
     * The pass writes a unit's crop, balloon and cleaned half the moment it knows it cannot answer it, and the page has
     * to go out exactly as it was read until his press gives it a line. The half is painted flat red first, so anything
     * the export took from it would show on the page.
     */
    @Test fun aLayerWithNoLineDrawsNothingOnThePage() = runBlocking<Unit> {
        val pages = cutChapter()
        val host = pages[0]
        val translator = StudioTranslator(repo, CutStages(), Loader, WorkingResolver, settings)
        translator.run(host.chapterId)
        translator.run(host.chapterId, sheetSeams = true)
        val row = repo.seamRows(host.id).firstOrNull() ?: error("the pass left no unit on the page that hosts it")
        val half = SeamLayers(repo.files).read(host.file).single { it.id == row.unitId }.cleanFile
        assertNotNull("the pass left a half for the unit", half)
        // Painted over the half the pass wrote: the pixels are the test's, so a page drawn from them is red.
        Bitmap.createBitmap(40, 20, Bitmap.Config.ARGB_8888).apply {
            eraseColor(0xFFFF0000.toInt())
            repo.files.file(half!!).outputStream().use { out -> compress(Bitmap.CompressFormat.PNG, 100, out) }
            recycle()
        }

        val withGeometry = render(host, translator)
        SeamLayers(repo.files).remove(host.file, row.unitId)
        val withoutIt = render(host, translator)

        assertArrayEquals(
            "a layer with no line draws nothing: the page is the page it was read as",
            withoutIt, withGeometry,
        )
    }

    /** The page as the export writes it, as pixels, so two renders can be compared without a file. */
    private suspend fun render(page: StudioPage, translator: StudioTranslator): IntArray {
        val out = ByteArrayOutputStream()
        RenderedPageComposer(repo, translator, Loader, StudioRenderer())
            .write(repo.getPage(page.id)!!, Lang.EN, out, PageQuality.PNG, ExportContent.TRANSLATED)
        val bitmap = BitmapFactory.decodeByteArray(out.toByteArray(), 0, out.size())
            ?: error("the export wrote no page")
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        bitmap.recycle()
        return pixels
    }

    /**
     * One chapter, one order: the pages are read, the units are planned, their lettering is read, they are translated,
     * cleaned, and only then is the page exported.
     *
     * Every stage of a unit is a different pass with a different failure to lose, and the order is what keeps each one
     * from paying for the next: a unit cleaned before its line came back is a clean on a unit nobody asked for, and a
     * line lettered before the clean is lettered over pixels the cleaner then erases. The run's own log is the record,
     * and this is the one test that reads all six stages out of it in order.
     */
    @Test fun aChapterRunsItsUnitStagesInOneOrder() = runBlocking<Unit> {
        val pages = cutChapter()
        val host = pages[0]
        // A unit the engine answered: a unit with no line is not cleaned and not drawn, and this test is about the order
        // of the stages that run for one that has one.
        val translator = StudioTranslator(
            repo, CutStages(unitAnswer = Reading(text = "EN:これはテストの", source = "これはテストの")),
            Loader, WorkingResolver, settings,
        )
        // Read as the app reads without the switch first: a fresh read leaves the boundary ambiguous and builds no unit,
        // and this test is about the order of the stages a unit that exists goes through.
        translator.run(host.chapterId)
        RunLog.clear()

        translator.run(host.chapterId, sheetSeams = true)
        val out = ByteArrayOutputStream()
        RenderedPageComposer(repo, translator, Loader, StudioRenderer())
            .write(repo.getPage(host.id)!!, Lang.EN, out, PageQuality.PNG, ExportContent.TRANSLATED)

        val log = RunLog.snapshot()
        fun at(what: String) = log.indexOfFirst { it.contains(what) }
        val read = at("seam: scan")
        val planned = at("unit(s) on")
        val lettering = at("read before translating")
        val translated = at("unit sent as")
        val cleaned = at("canvas cleaned inside")
        // The export's own line for the unit, whichever of the two paths drew it: the stage is what this test is about,
        // and the path is written by the line beside it.
        val exported = log.indexOfFirst {
            it.contains("drawn from the shape and style") || it.contains("legacy layer, ")
        }
        val stages = listOf("read" to read, "planned" to planned, "lettering" to lettering,
            "translated" to translated, "cleaned" to cleaned, "exported" to exported)
        val missing = stages.filter { it.second < 0 }.map { it.first }
        assertTrue("every stage ran, missing $missing: $log", missing.isEmpty())
        assertTrue("the order is read, planned, lettering, translated, cleaned, exported: $stages", stages.map { it.second }.zipWithNext().all { it.first < it.second })
    }

    /** The engine, the detector and the reader, all answering as the app's own do around a real page pair. */
    private class CutStages(
        /**
         * The box the detector reported for the balloon on the page above the join, in that page's own rows.
         *
         * The numbers are the phone's own for this join, out of the run that failed on chapter 377: the element was 534
         * columns wide and 414 rows end to end, 0.21 of a 1943-row page. The two halves are placed so they sum to those rows -
         * 300 on the page above, 114 on the one below - and the columns are centred on the balloon the join cut. What is
         * pinned is what the pass makes of that element, not where a box was invented to sit.
         */
        private val aboveBox: IntRect = IntRect(325, 1643, 859, 1943),
        /** The box on the page below the join, in that page's own rows: the join is row 0 of it. */
        private val belowBox: IntRect = IntRect(325, 0, 859, 114),
        /** The columns the line detector finds the cut line in, on both pages. */
        private val columns: IntRange = 200..700,
        /** What the engine answers for the unit: null leaves it without a line, which is a unit with nothing to draw. */
        private val unitAnswer: Reading? = null,
        /** The detector folded the unit's box into a neighbouring region, as it did on two joins of chapter 377. */
        private val merges: Boolean = false,
    ) : StudioStages {
        /** Whether a call of its own for the unit answers it: false is the pass, which leaves it unanswered. */
        private var answersUnits: Boolean = unitAnswer != null

        /** The engine answers the unit when it is asked on its own, as his press on its row asks it. */
        fun answersItsUnit() {
            answersUnits = true
        }

        /** How many pages were detected: two runs of two pages is four, and a run that skipped the re-read is fewer. */
        var detects = 0

        /** The chapter page's own rows: what a page is read at, whole or halved by the reader's budget. */
        private val pageRows = 1943

        /**
         * The box the detector answered for the page above the join, in the pixels of the bitmap it was handed.
         *
         * The page above and not the last page read: a box read off whichever page came last is a box the assertion is
         * not about, and an assertion that the reduced numbers are absent passes on it whatever the line says.
         */
        var answeredAbove: IntRect? = null
            private set

        /** The bitmap the last detection was on, and how many of the chapter's pages have been read so far. */
        private var lastPage: Bitmap? = null
        private var pageAt = -1

        override suspend fun detect(bitmap: Bitmap, cfg: TranslateConfig): List<TextRegion> {
            // A page is the chapter's own size, read whole or at half: the reader's budget halves a long page, and the
            // detector answers in the pixels of the bitmap it was handed - the halved one. A unit's canvas is a balloon's
            // crop and is neither size, and it is not a page: it must neither count as a page read nor move the
            // alternation below, or a detector that answered by call order would hand the next page the wrong box.
            val isPage = bitmap.height == pageRows || bitmap.height == pageRows / 2
            if (isPage) detects++
            // The chapter is two pages read in order, so the first of every pair is the one above the join: it carries
            // the box that ends on the join, and the page below carries the box that starts on it.
            if (isPage && bitmap !== lastPage) {
                lastPage = bitmap
                pageAt++
            }
            // A unit's canvas is answered with nothing: it is a balloon's crop, and a page's box scaled onto it is a
            // sliver of a box nobody planned - one that covers the unit's own box and is then taken as the region the
            // detector found, at numbers that belong to no page. Nothing is the pass's own explicit fallback, and the run
            // says so.
            if (!isPage) return emptyList()
            // Its box in the bitmap it was given: on a page read at half size that is the halved box, which is what the
            // pass reads back into the page's own. Answered as the page's numbers it would be a box on a bitmap half that
            // size - and the pass would double it, which is a number nobody could check against the page it is about.
            val box = RegionScale.rect(if (pageAt % 2 == 0) aboveBox else belowBox, bitmap.height.toFloat() / pageRows)
            if (pageAt % 2 == 0) answeredAbove = box
            // Four letters: lettering on the art is held to his ladder's four, and this region carries no balloon.
            return listOf(TextRegion(bbox = box, kind = RegionKind.ENCLOSED, text = "ごめんね"))
        }

        override suspend fun detectWithSeam(
            bitmap: Bitmap, cfg: TranslateConfig, ignore: List<IntRect>, seamBailedOut: MutableList<IntRect>?,
            seamAll: MutableList<TextRegion>?,
        ): List<TextRegion> {
            // The page keeps a region that covers the unit's box: the merge the pass reports as a dropped unit.
            if (merges) seamBailedOut?.add(RegionScale.rect(aboveBox, bitmap.height.toFloat() / pageRows))
            return detect(bitmap, cfg)
        }

        override suspend fun translate(
            bitmap: Bitmap, regions: List<TextRegion>, cfg: TranslateConfig, prior: List<ContextPair>, chapterId: Long?,
        ): TranslationPipeline.StudioTranslation {
            // The unit travels two ways: its own item in the page's call when the engine reads text, and the seam job's
            // deferred when it reads pictures. A unit this double leaves unanswered answers nothing either way, so a
            // test that needs one without a line gets one - the unit is the only region marked as the seam's. A press on
            // the unit's row is a call of its own made after the pass, and a test that presses it says so first with
            // [answersItsUnit]: the same unit, asked again, answers.
            val answers = regions.map { if (it.seam && !answersUnits) "" else "EN:" + it.text }
            return TranslationPipeline.StudioTranslation(regions, answers, prior)
        }

        override suspend fun translateWithSeam(
            bitmap: Bitmap, regions: List<TextRegion>, cfg: TranslateConfig, prior: List<ContextPair>,
            chapterId: Long?, seam: SeamJob?,
        ): TranslationPipeline.StudioTranslation {
            seam?.result?.complete(unitAnswer)
            return translate(bitmap, regions, cfg, prior, chapterId)
        }

        override suspend fun read(bitmap: Bitmap, rect: IntRect, cfg: TranslateConfig, kind: RegionKind): TextRegion =
            TextRegion(bbox = rect, kind = kind, text = "ごめんね")

        override fun clean(bitmap: Bitmap, bubbles: List<Bubble>, strokes: List<BrushStroke>) = bitmap

        /**
         * The app's own line detector, answering as it does on this pair: one line whose halves are on the two pages.
         *
         * Two boxes, one ending on the join and one starting on it, in the same columns - which is what a line cut in two
         * looks like to the reader, and what the ownership pass turns into one unit.
         */
        override fun seamTextSource(lang: Lang): SeamTextSource? = object : SeamTextSource {
            override fun lines(above: EdgeImage, below: EdgeImage): List<SeamTextLine> = listOf(
                SeamTextLine(IntRect(columns.first, 0, columns.last, above.height), "これはテストの"),
                SeamTextLine(
                    IntRect(columns.first, above.height, columns.last, above.height + below.height), "行です",
                ),
            )

            override fun missedLettering(above: EdgeImage, below: EdgeImage): List<SeamTextLine> = emptyList()
        }
    }

    /**
     * The same pages at half size, which is what a page over the pixel budget is decoded at.
     *
     * The reader hands back the scale it used, and everything it answers is in the reduced bitmap's pixels: this is the
     * loader that makes a log line in the wrong space visible.
     */
    private object HalfLoader : PageLoader {
        override fun load(file: File, budgetPixels: Int): LoadedPage? {
            val full = BitmapFactory.decodeFile(file.absolutePath) ?: return null
            val half = Bitmap.createScaledBitmap(full, full.width / 2, full.height / 2, true)
            full.recycle()
            return LoadedPage(half, 0.5f)
        }
    }

    /** A page decoded from its own file: the scan reads the same strips the pass does. */
    private object Loader : PageLoader {
        override fun load(file: File, budgetPixels: Int): LoadedPage? {
            val bitmap = BitmapFactory.decodeFile(file.absolutePath) ?: return null
            return LoadedPage(bitmap, 1f)
        }
    }

    /** A resolver that answers with an engine: what a chapter with a usable engine looks like to the translator. */
    private object WorkingResolver : EngineResolver {
        override suspend fun resolveSelected(): EngineResolution = error("the Studio resolves the engine it was given")
        override suspend fun resolve(id: EngineId): EngineResolution = EngineResolution.Ready(object : TranslationEngine {
            override val id = id
            override val acceptsImages = false
            override suspend fun translate(req: TranslateRequest): List<TranslatedItem> = error("not called")
        })
    }
}
