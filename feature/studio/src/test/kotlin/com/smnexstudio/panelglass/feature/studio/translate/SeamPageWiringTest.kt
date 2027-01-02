package com.smnexstudio.panelglass.feature.studio.translate

import android.content.Context
import android.graphics.Bitmap
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.ImportTarget
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.data.studio.SeamLayer
import com.smnexstudio.panelglass.core.data.studio.SeamLayerRole
import com.smnexstudio.panelglass.core.data.studio.SeamLayers
import com.smnexstudio.panelglass.core.data.studio.StudioFiles
import com.smnexstudio.panelglass.core.engine.EngineResolution
import com.smnexstudio.panelglass.core.engine.EngineResolver
import com.smnexstudio.panelglass.core.engine.Reading
import com.smnexstudio.panelglass.core.engine.SeamJob
import com.smnexstudio.panelglass.core.engine.TranslationEngine
import com.smnexstudio.panelglass.core.model.BrushStroke
import com.smnexstudio.panelglass.core.model.Bubble
import com.smnexstudio.panelglass.core.model.BubbleStyle
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.ContextPair
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.GlyphMask
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.Pt
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.RunLog
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.core.model.StudioStage
import com.smnexstudio.panelglass.core.model.TextLine
import com.smnexstudio.panelglass.core.model.TextRegion
import com.smnexstudio.panelglass.core.model.TranslateConfig
import com.smnexstudio.panelglass.core.model.TranslateRequest
import com.smnexstudio.panelglass.core.model.TranslatedItem
import com.smnexstudio.panelglass.core.ocr.seam.SeamAmbiguity
import com.smnexstudio.panelglass.core.ocr.seam.SeamBandGeometry
import com.smnexstudio.panelglass.core.ocr.seam.SeamCrossingInk
import com.smnexstudio.panelglass.core.ocr.seam.SeamChapterPlan
import com.smnexstudio.panelglass.core.ocr.seam.SeamPage
import com.smnexstudio.panelglass.core.ocr.seam.SeamPageWork
import com.smnexstudio.panelglass.core.ocr.seam.SeamUnit
import com.smnexstudio.panelglass.core.ocr.seam.SeamUnitSource
import com.smnexstudio.panelglass.core.pipeline.TranslationPipeline
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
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
 * What a page carrying a seam unit asks the engine for, and what it does when the answer never comes.
 *
 * The unit rides inside the page's own call, so a page costs no call for carrying one. What is pinned here: a unit
 * already stored beside the page is not asked for again; a page the cache answered spends none of its unit's chances and
 * nothing is asked alone; a unit no reply brought back leaves the page unfinished; and a unit that rides a later page is
 * stored on the page that hosts it, by the index the request gave it, with two of them on one carrier landing in their
 * own places. A call of a unit's own is his to start, from its row - the run never makes one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SeamPageWiringTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb
    private lateinit var repo: StudioRepository
    private lateinit var settings: SettingsRepository
    private lateinit var root: File

    @Before fun setUp() {
        root = File(context.filesDir, "seam-wiring").apply { deleteRecursively(); mkdirs() }
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        repo = StudioRepository(db, StudioFiles(File(root, "studio")))
        settings = SettingsRepository(PreferenceDataStoreFactory.create { File(root, "settings.preferences_pb") })
    }

    @After fun tearDown() {
        db.close()
        root.deleteRecursively()
    }

    private suspend fun chapter(count: Int = 2, pictures: Boolean = true): List<StudioPage> {
        val pages = (1..count).map { n ->
            val (rel, dir) = repo.files.newPageDir()
            val file = File(dir, "original.png")
            // A real picture, not text: a unit's canvas and its band are cut out of these files by the code under test,
            // and a page that is text is a page whose canvas cannot be cut - every unit would take the fallback and the
            // tests would be pinning the fallback. The loader below still fakes the page decode, so nothing else reads
            // these bytes.
            if (pictures) {
                val bitmap = Bitmap.createBitmap(200, 300, Bitmap.Config.ARGB_8888)
                file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
            } else {
                file.writeText("p$n")
            }
            StudioPage(chapterId = 0, index = n - 1, file = "$rel/original.png", width = 200, height = 300)
        }
        val id = repo.import(ImportTarget.NewManga(Manga(title = "M", srcLang = Lang.JA, tgtLang = Lang.EN), Chapter(mangaId = 0)), pages)
        return repo.pageList(id)
    }

    private fun config() = TranslateConfig(src = Lang.JA, tgt = Lang.EN, engineId = EngineId.GEMINI, imageInput = true)

    /** The same engine without pictures: the unit has to reach it as text, read by the app's own OCR. */
    private fun textConfig() = TranslateConfig(src = Lang.JA, tgt = Lang.EN, engineId = EngineId.GEMINI, imageInput = false)

    /** The unit's id as the translator builds it: the page it is hosted on, and the box of the crop it sends. */
    private fun unitId(page: StudioPage, tight: IntRect) = "seam:${page.id}:${tight.left},${tight.top},${tight.width}x${tight.height}"

    /**
     * One boundary's seams. [ambiguous] is a boundary with more than one crossing, whose verdict is asked after the read
     * pass; [cut] is that answer, and null is a boundary nothing answered.
     */
    /**
     * A chapter with one boundary, answered as the test says it was.
     *
     * [why] is the reason the plan recorded, and it is not optional in production: the pass reads the answer as a
     * reason, so a boundary judged with no reason is a balloon's - the safe direction - and a test that means art has to
     * say which reason it is modelling. [cut] alone is not enough to say it, because a cut and a balloon's lettering are
     * both `true`.
     */
    private fun seams(
        page: StudioPage, below: StudioPage, tight: IntRect, ambiguous: Boolean = false, cut: Boolean? = null,
        why: SeamAmbiguity.Why? = null,
        /**
         * What the run plans, as a real pass builds it from its scan: the pages whose unit it asks, and the joins by the
         * two pages and the box. A re-read keeps the units it plans and forgets the ones it does not, so a test about
         * that has to give the pass the same two answers a scan does.
         */
        plannedHosts: Set<Long> = emptySet(),
        plannedJoins: List<StudioTranslator.ChapterSeams.PlannedJoin> = emptyList(),
    ): StudioTranslator.ChapterSeams {
        val band = SeamBandGeometry(width = 200, rows = 40, seamRowInBand = 20, abovePageHeight = 300)
        val unit = SeamUnit(
            above = SeamPage(repo.files.file(page.file), 200, 300, page.file),
            below = SeamPage(repo.files.file(below.file), 200, 300, below.file),
            line = tight,
            source = SeamUnitSource.LINE_BOX,
        )
        val plan = SeamChapterPlan(
            work = mapOf(
                0 to listOf(
                    SeamPageWork(
                        band = band, tight = tight, unit = unit, crossings = listOf(SeamCrossingInk(tight)),
                        ambiguous = ambiguous,
                        // The element the reader found, as the pass records it: its rows on both pages and the two
                        // regions it gave them. Without it there is no canvas, and a unit with no canvas is a unit the
                        // detector never sees - a plan no scan builds, and one that tests the fallback by accident.
                        extent = SeamAmbiguity.Extent(
                            above = IntRect(0, 280, 200, 300),
                            below = IntRect(0, 0, 200, 20),
                            // The reader's own halves of a line the seam cuts through: eight rows on each page, in the
                            // same columns. A real scan reports the two halves, and they are not two lines.
                            aboveRegion = SeamAmbiguity.Detected(
                                RegionKind.ENCLOSED, IntRect(0, 280, 200, 300), container = IntRect(0, 270, 200, 300),
                                lines = listOf(TextLine(IntRect(10, 292, 90, 300), "ごめん", fontSizePx = 8f)),
                            ),
                            belowRegion = SeamAmbiguity.Detected(
                                RegionKind.ENCLOSED, IntRect(0, 0, 200, 20), container = IntRect(0, 0, 200, 20),
                                lines = listOf(TextLine(IntRect(10, 0, 90, 8), "ね", fontSizePx = 8f)),
                            ),
                        ),
                    ),
                ),
            ),
            ignores = mapOf(0 to listOf(tight), 1 to listOf(tight)),
        )
        cut?.let { plan.judge(0, it, why = why) }
        return StudioTranslator.ChapterSeams(
            plan, mapOf(0 to IntArray(200 * 40)), mapOf(0 to setOf(0), 1 to setOf(0)),
            plannedHosts, plannedJoins = plannedJoins,
        )
    }

    private fun layer(page: StudioPage, tight: IntRect, source: String, target: String, tgt: Lang) = SeamLayer(
        id = unitId(page, tight), box = listOf(tight.left, tight.top, tight.right, tight.bottom), bandWidth = 200,
        bandRows = 40, seamRow = 20, abovePageHeight = 300, source = source, target = target,
        role = SeamLayerRole.ABOVE, tgt = tgt.code,
    )

    private fun translator(stages: StudioStages) =
        StudioTranslator(repo, stages, Loader, NoResolver, settings)

    /**
     * The layer a pass leaves for a unit it could not answer: where its canvas is, and the cleaned half, with no line.
     *
     * A press on the unit's row adds only the line to this layer - it has no plan, no reader's regions and no canvas of
     * its own, and the pass is the only place that ever holds any of them. So a test that presses the row starts from
     * the layer the phone would have left, not from a plan it would have to rebuild.
     */
    private fun geometryLeftByThePass(host: StudioPage, tight: IntRect) {
        val id = unitId(host, tight)
        SeamLayers(repo.files).write(host.file, layer(host, tight, "ごめんね", "", Lang.EN).copy(
            crop = listOf(0, 0, 200, 40),
            balloon = listOf(10, 90),
            cleanFile = SeamLayers.cleanPathOf(host.file, id, SeamLayerRole.ABOVE),
        ))
    }

    /**
     * The box a seam unit takes is still in the page's snapshot, so a boundary can be asked about its own balloon.
     *
     * The page gives the unit's box up, and the store no longer holds it: the snapshot the read pass keeps is the only
     * place a verdict can find the balloon that crosses the join.
     */
    /**
     * A unit's canvas is the balloon the join cut, not a band of the page.
     *
     * The columns come from the two halves' balloons - the space the line was drawn in - with the margin the cleaner's
     * own grow needs. A page-wide canvas is what made the unit a strip of the page it was read, cleaned and drawn as.
     */
    @Test fun aUnitsCanvasIsItsBalloonAndNotTheWholeBand() {
        val unit = SeamUnit(
            above = SeamPage(File("above.png"), 200, 300, "above"),
            below = SeamPage(File("below.png"), 200, 300, "below"),
            line = IntRect(20, 10, 60, 40),
            source = SeamUnitSource.LINE_BOX,
        )
        val work = SeamPageWork(
            band = SeamBandGeometry(width = 200, rows = 40, seamRowInBand = 20, abovePageHeight = 300),
            tight = IntRect(20, 10, 60, 40),
            unit = unit,
            extent = SeamAmbiguity.Extent(
                above = IntRect(0, 10, 200, 300),
                below = IntRect(0, 0, 200, 40),
                aboveRegion = SeamAmbiguity.Detected(
                    RegionKind.ENCLOSED, IntRect(10, 20, 70, 60), container = IntRect(60, 10, 180, 300),
                ),
                belowRegion = SeamAmbiguity.Detected(
                    RegionKind.ENCLOSED, IntRect(10, 0, 70, 30), container = IntRect(60, 0, 180, 40),
                ),
            ),
        )

        assertEquals(
            "the canvas is the balloon's columns with a margin either side",
            56..184,
            translator(SeamStages()).cropColumns(work),
        )
    }

    /**
     * Inside its crop the unit is cleaned as one balloon, and the cleaner is given the balloon's own outline.
     *
     * The canvas is the balloon's box with a margin around it, so its corners are the art that margin kept: a clean over
     * the whole rectangle erased a neighbour sitting in the margin. The polygon the cleaner is handed is the paper
     * flood-filled from the balloon's middle and traced round ([com.smnexstudio.panelglass.core.render.BalloonFit.outline]),
     * which is the shape a page's own balloons get, and it stops short of the canvas's edges.
     */
    // The canvas is cut from the pages' own files, so the trace has to read real pixels: under the legacy shadows a
    // decoded page is all zeroes, and a canvas of art is a canvas with no balloon in it.
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun aUnitsCanvasIsCleanedInsideItsBalloonsOutline() = runBlocking<Unit> {
        // Two pages of art with one white balloon across the join - the upper half of it on the page above, the lower on
        // the page below - because the canvas is cut from these files, and the trace reads what a chapter would read.
        val (first, second) = paintedChapter(
            listOf(
                ovalOnArt(200, 300, cx = 120, cy = 300, rx = 60, ry = 60),
                ovalOnArt(200, 300, cx = 120, cy = 0, rx = 60, ry = 60),
            ),
        )
        val tight = IntRect(60, 2, 180, 38)
        val stages = SeamStages()
        val seams = seamsWithExtent(first, second, tight)
        val run = translator(stages)
        // A style of his own on the page's own bubble, over the unit's balloon: the style a unit is lettered with is the
        // page's, and the default the cleaner is handed is not it.
        val hisStyle = BubbleStyle(bold = true, sizePx = 21f, minPx = 23f)
        repo.addBubble(
            Bubble(
                pageId = first.id, order = 0, kind = RegionKind.ENCLOSED,
                polygon = listOf(Pt(60f, 250f), Pt(180f, 250f), Pt(180f, 300f), Pt(60f, 300f)),
                region = TextRegion(bbox = IntRect(60, 250, 180, 300), kind = RegionKind.ENCLOSED, text = "ごめん"),
                style = hisStyle,
            ),
        )
        repo.saveSeam(first, second, layer(first, tight, "ごめん", "EN:ごめん", Lang.EN))

        run.cleanSeamUnit(first, second, 0, seams)

        // The shape itself is BalloonFit's own claim, measured on its own pixels in BalloonFitTest: what this test is for
        // is that the clean ran at all and was given a bubble of the unit's own.
        assertEquals("the canvas was cleaned once, as one balloon", 1, stages.cleanedBubbles.single().size)
        assertTrue(
            "the unit's upper half is written from that clean",
            repo.files.file(SeamLayers.cleanPathOf(first.file, unitId(first, tight), SeamLayerRole.ABOVE)).isFile,
        )

        // The shape and the style the line was lettered with are the pass's own answer, and they are kept on the layer:
        // the export rebuilt the shape as the box's four corners, so a line fitted into this oval was fitted into a
        // rectangle. The outline is the cleaner's own, moved into the band's columns and rows - this canvas starts at the
        // band's column 56 and at the page row 270, which is band row -10 - and the style is the one it was handed.
        val cleaned = stages.cleanedBubbles.single().single()
        val stored = SeamLayers(repo.files).read(first.file).single { it.id == unitId(first, tight) }
        // What the cleaner was given, in the band's columns and rows - and nothing at all when what it was given is the
        // canvas's own box, which is the crop's margin rather than the balloon. This canvas traces to its box, so the
        // layer keeps no shape here, and the run says which of the two happened.
        assertEquals(
            "the layer keeps the outline the cleaner was given, and no shape when that is only the canvas's box",
            cleaned.polygon.takeIf { !isBox(it) }?.map { Pt(it.x + 56f, it.y - 10f) },
            stored.polygon,
        )
        assertEquals("and the style of the page's own bubble that covers it", hisStyle, stored.style)
        assertNotEquals("which is not the default the cleaner was handed", cleaned.style, stored.style)
    }

    /**
     * A unit's style is its own balloon's, not a sound effect drawn above it in the same columns.
     *
     * The style was the first bubble of the page whose columns overlapped the balloon's, with no test on its rows and no
     * exclusion for a sound effect - so an SFX above the balloon gave the unit its style, and the line came out white on
     * white paper. The bubble has to be in the balloon's own rows, and a sound effect is never the unit's style.
     */
    @Test fun aUnitsStyleIsItsBalloonsOwnAndNotAnEffectsAboveIt() = runBlocking<Unit> {
        val (first, second) = chapter()
        val tight = IntRect(10, 10, 60, 40)
        val seams = seamsWithExtent(first, second, tight)
        val effectStyle = BubbleStyle(bold = true, textColor = 0xFFFFFFFF.toInt(), sizePx = 44f)
        val balloonStyle = BubbleStyle(italic = true, textColor = 0xFF101010.toInt(), sizePx = 18f, minPx = 12f)
        // The same columns as the balloon, above it: the effect.
        repo.addBubble(
            Bubble(
                pageId = first.id, order = 0, kind = RegionKind.SFX,
                polygon = listOf(Pt(60f, 200f), Pt(180f, 200f), Pt(180f, 240f), Pt(60f, 240f)),
                region = TextRegion(bbox = IntRect(60, 200, 180, 240), kind = RegionKind.SFX, text = "ドン"),
                style = effectStyle,
            ),
        )
        repo.addBubble(
            Bubble(
                pageId = first.id, order = 1, kind = RegionKind.ENCLOSED,
                polygon = listOf(Pt(60f, 270f), Pt(180f, 270f), Pt(180f, 300f), Pt(60f, 300f)),
                region = TextRegion(bbox = IntRect(60, 270, 180, 300), kind = RegionKind.ENCLOSED, text = "ごめん"),
                style = balloonStyle,
            ),
        )
        repo.saveSeam(first, second, layer(first, tight, "ごめん", "EN:ごめん", Lang.EN))

        translator(SeamStages()).cleanSeamUnit(first, second, 0, seams)

        val stored = SeamLayers(repo.files).read(first.file).single { it.id == unitId(first, tight) }
        assertEquals("the unit is lettered with its own balloon's style", balloonStyle, stored.style)
    }

    /**
     * A box in the band's rows and columns is a box on the page above it, by the band's own offset in that page.
     *
     * The merge line in the run's log names the region the detector found and the unit's box beside it. The detector
     * answers on the bitmap it was given - a reduced one on a long page - and the unit's box is in the band's rows and
     * columns, so the two numbers were in two spaces and the difference between them, "past left", was a difference of
     * two scales. Both are the page's own pixels now, which is the space the row itself is written in.
     */
    @Test fun aBandBoxIsAPageBoxByTheBandsOwnOffset() {
        val t = translator(SeamStages())
        // A band 800 columns wide centred in a 940-column page starts at column 70, and its first row is the page's row
        // 1843 of a 1943-row page whose seam sits at band row 100.
        val box = t.bandToAbovePage(
            IntRect(300, 0, 500, 100), bandWidth = 800, pageWidth = 940, seamRow = 100, abovePageHeight = 1943,
        )
        assertEquals("the band's column offset is the page's", 370, box.left)
        assertEquals("and the band's first row is the page's own", 1843, box.top)
        assertEquals("the width is unchanged: a band column is a page column", 570, box.right)
        assertEquals("and the height too: a band row is a page row", 1943, box.bottom)
    }

    /**
     * A stored layer answers on what is on the disk, not on what its own fields say.
     *
     * 0.10.4 named neither half and both files are usually still beside their pages, and the export reads them by path -
     * so that unit is answered, and its two join pages are left alone. Judged on the fields it was called a one-half
     * layer and its pages were read, translated and cleaned again on every run: that is the thirteen-page re-run he
     * reported. One half really on disk is the case that is not an answer, and no half at all is fine - the export draws
     * the layer's fill under the line.
     */
    @Test fun aLayerAnswersOnWhatIsOnDiskAndNotOnItsFields() {
        val t = translator(SeamStages())
        val white = 0xFFFFFFFF.toInt()
        val host = "pages/p1/original.png"
        val below = "pages/p2/original.png"
        val id = "u1"
        val abovePath = SeamLayers.cleanPathOf(host, id, SeamLayerRole.ABOVE)
        val belowPath = SeamLayers.cleanPathOf(below, id, SeamLayerRole.BELOW)
        val legacy = SeamLayer(
            id = id, box = listOf(0, 0, 10, 10), bandWidth = 20, bandRows = 20, seamRow = 10,
            abovePageHeight = 40, source = "s", target = "t", fillColor = white, cleanFile = abovePath,
            style = BubbleStyle(textColor = 0xFF000000.toInt()),
        )
        fun write(path: String) = repo.files.file(path).apply { parentFile?.mkdirs() }.writeBytes(byteArrayOf(1))
        write(abovePath)
        write(belowPath)
        assertNull("both halves are on disk, so the export reads them by path", t.layerProblem(legacy, host, below))

        repo.files.file(belowPath).delete()
        assertEquals("one half of its cleaned balloon on disk", t.layerProblem(legacy, host, below))
        write(belowPath)

        assertEquals(
            "a style that does not read on its fill",
            t.layerProblem(legacy.copy(style = BubbleStyle(textColor = white)), host, below),
        )
        assertNull(
            "a fill it did not measure is judged where it is drawn, not here",
            t.layerProblem(legacy.copy(fillColor = 0, style = BubbleStyle(textColor = white)), host, below),
        )
        // A layer that carries no style at all is fine: the export looks the page's own bubble up for it.
        assertNull("no style is not a problem", t.layerProblem(legacy.copy(style = null), host, below))

        // A name pointing at a file that is gone, with that half still beside its page: the export draws the file that is
        // there, so the unit is answered instead of read again for a name it no longer uses. Counted per field it was one
        // half - a unit read and cleaned again for a name the export never needed.
        assertNull(
            "a name for a file that is gone is not a missing half",
            t.layerProblem(legacy.copy(aboveHalf = "pages/p1/gone-above.png"), host, below),
        )

        // No half at all is an answer too: the export draws the layer's fill under the line. That is what a merged unit
        // his press answered looks like, and re-reading it would be the same loop in another place.
        repo.files.file(abovePath).delete()
        repo.files.file(belowPath).delete()
        assertNull("no half at all is an answer", t.layerProblem(legacy, host, below))

        // No half and no fill is not: the export draws nothing under the line, the page's own source lettering stays
        // there, and the style check reads it against nothing. Answered, a white line sits on the white paper it was
        // picked for and no run ever looks at the unit again.
        assertEquals(
            "no half and no fill leaves the page's own lettering showing",
            "no cleaned half and nothing to cover the page's own lettering",
            t.layerProblem(legacy.copy(fillColor = 0), host, below),
        )
    }

    /** A style whose ink cannot read on the balloon is not the unit's style: white lettering on white paper is no line. */
    @Test fun aStyleWhoseInkCannotReadOnTheBalloonIsNotTheUnits() {
        val white = 0xFFFFFFFF.toInt()
        assertTrue("no ink of its own is fine", styleReadsOn(BubbleStyle(), white))
        assertTrue("black on white reads", styleReadsOn(BubbleStyle(textColor = 0xFF000000.toInt()), white))
        assertFalse("white on white does not", styleReadsOn(BubbleStyle(textColor = white), white))
    }

    /**
     * A dark balloon is cleaned inside its own shape, and the colour the line sits on is the balloon's, not the art's.
     *
     * The chapter's dark bubbles are filled with (56, 60, 107) on art that is dark too, so the paper's own test finds
     * nothing in the canvas at all: the shape has to come from the balloon's own colour, and the fill from the balloon
     * rather than from the page it sits on. A rectangle here is the clean over the crop's margin that erased a neighbour.
     */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun aDarkBalloonsCanvasIsCleanedInsideItsOwnShape() = runBlocking<Unit> {
        val darkBalloon = 0xFF383C6B.toInt()
        val darkArt = 0xFF1A1A1A.toInt()
        val (first, second) = paintedChapter(
            listOf(
                ovalOnArt(200, 300, cx = 120, cy = 300, rx = 60, ry = 60, balloon = darkBalloon, art = darkArt),
                ovalOnArt(200, 300, cx = 120, cy = 0, rx = 60, ry = 60, balloon = darkBalloon, art = darkArt),
            ),
        )
        val tight = IntRect(70, 6, 170, 34)
        val stages = SeamStages()
        // The reader's own glyphs for the upper half, at the page's pixels: the cleaner masks what it is given, so the
        // unit's region has to carry them, not a box.
        val glyphs = GlyphMask.empty(60, 285, 40, 15).apply { set(0, 0, true) }
        val seams = seamsWithExtent(
            first, second, tight, bgColor = darkBalloon, lettering = true, glyphMask = glyphs,
            // A kind, a text and an angle of the reader's own: the unit's region is the bubble's, not a default one.
            kind = RegionKind.CAPTION, text = "ごめん", angle = 0.25f,
        )
        val run = translator(stages)
        val id = unitId(first, tight)
        repo.saveSeam(first, second, layer(first, tight, "ごめん", "EN:ごめん", Lang.EN))

        run.cleanSeamUnit(first, second, 0, seams)

        val bubble = stages.cleanedBubbles.single().single()
        val region = bubble.region!!
        assertEquals("the unit's region carries the balloon's own colour", darkBalloon, region.bgColor)
        assertEquals("and the kind the reader gave the bubble", RegionKind.CAPTION, region.kind)
        assertEquals("and its text", "ごめん", region.text)
        assertTrue("and its angle", region.angle == 0.25f)
        assertEquals("and the lettering the reader found on both halves", 2, region.lines.size)
        assertEquals(
            "each line moved into the canvas's own rows",
            listOf(15, 30), region.lines.map { it.bbox.top },
        )
        assertNotNull("and the glyphs the reader kept", region.mask)
        assertTrue(
            "with its bits moved into the canvas's own columns and rows: ${region.mask!!.bounds}",
            region.mask!![4, 15],
        )
        assertTrue("the canvas was cleaned as one balloon: ${bubble.polygon.size} points", bubble.polygon.size >= 4)
    }

    /**
     * The canvas records where it was cut, and the translation's region is the page's own box moved by exactly that.
     *
     * The translating pass builds the unit's region from the page's bubble, so it has to move that bubble's container into
     * the canvas: a container left as it was is a box on the page, and one moved by a guess is a box somewhere else. The
     * origin is recorded where the crop is cut - the canvas's first column on the page and the page row its first row is -
     * and this is what says the ordinary seam path always has it.
     */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun aUnitCanvasRecordsWhereItWasCut() = runBlocking<Unit> {
        val darkBalloon = 0xFF383C6B.toInt()
        val (first, second) = paintedChapter(
            listOf(
                ovalOnArt(200, 300, cx = 120, cy = 300, rx = 60, ry = 60, balloon = darkBalloon, art = 0xFF1A1A1A.toInt()),
                ovalOnArt(200, 300, cx = 120, cy = 0, rx = 60, ry = 60, balloon = darkBalloon, art = 0xFF1A1A1A.toInt()),
            ),
        )
        val tight = IntRect(70, 6, 170, 34)
        val stages = SeamStages(answer = Reading(text = "ごめん", source = "ごめん"))
        val seams = seamsWithExtent(first, second, tight)

        // A text engine: the unit rides the page's own request as an item marked as a join's, carrying its region.
        translator(stages).translatePage(first, textConfig(), emptyList(), seams, 0, second)

        assertEquals("the canvas's origin was recorded", 56 to 270, seams.canvasOrigins[0])
        val region = stages.seamRegion
        assertNotNull("the unit's job carried its region", region)
        // The region is the detector's own answer on the canvas, moved into the band the layer is drawn in: the columns
        // by the crop's left column (56), and the rows split at the seam. The canvas starts at the page above's row 270,
        // so its row 0 is band row -10; the seam is the canvas's row 30, which is band row 20. The detector double
        // answers with 10,10,90,60 on the canvas - a box wholly above the seam - so the band draws it at 66,0,146,50.
        assertEquals("the detector's box, moved into the band's own columns and rows", IntRect(66, 0, 146, 50), region!!.bbox)
    }

    /**
     * The canvas records where it was cut, and the translation's region is the page's own box moved by exactly that.
     *
     * The translating pass builds the unit's region from the page's bubble, so it has to move that bubble's container into
     * the canvas: a container left as it was is a box on the page, and one moved by a guess is a box somewhere else. The
     * origin is recorded where the crop is cut - the canvas's first column on the page and the page row its first row is -
     * and this is what says the ordinary seam path always has it.
     */
    /** A chapter whose pages are real pictures in their files: the canvas is cut from these pixels. */
    private suspend fun paintedChapter(pages: List<IntArray>, width: Int = 200, height: Int = 300): List<StudioPage> {
        val rows = pages.mapIndexed { n, pixels ->
            val (rel, dir) = repo.files.newPageDir()
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
            File(dir, "original.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            StudioPage(chapterId = 0, index = n, file = "$rel/original.png", width = width, height = height)
        }
        val id = repo.import(
            ImportTarget.NewManga(Manga(title = "M", srcLang = Lang.JA, tgtLang = Lang.EN), Chapter(mangaId = 0)),
            rows,
        )
        return repo.pageList(id)
    }

    /** Art with one balloon in it: the shape the trace finds, and the corners the clean must not touch. */
    private fun ovalOnArt(
        width: Int, height: Int, cx: Int, cy: Int, rx: Int, ry: Int,
        balloon: Int = 0xFFFFFFFF.toInt(), art: Int = 0xFF202020.toInt(),
    ): IntArray = IntArray(width * height) { i ->
        val dx = (i % width - cx).toFloat() / rx
        val dy = (i / width - cy).toFloat() / ry
        if (dx * dx + dy * dy <= 1f) balloon else art
    }

    /**
     * One boundary's seams with the balloon the join cut, as a real pass plans it.
     *
     * [tight] is the unit's line, and the two halves' balloons - the space the line was drawn in - are what the canvas is
     * cut from: the columns from both of them, the rows from the balloon's top to its bottom on the page below.
     */
    private fun seamsWithExtent(
        first: StudioPage, second: StudioPage, tight: IntRect,
        /** The colour the reader measured the lettering on, as a dark balloon's own fill is. */
        bgColor: Int = 0xFFFFFFFF.toInt(),
        /** One line of lettering on each half, in the page's own pixels, as the reader reports it. */
        lettering: Boolean = false,
        /** The glyphs the reader kept for the upper half, in the page's own pixels. */
        glyphMask: GlyphMask? = null,
        /** What the reader said the upper half was, so a test can tell the unit's region from a default one. */
        kind: RegionKind = RegionKind.ENCLOSED,
        text: String = "",
        angle: Float = 0f,
    ): StudioTranslator.ChapterSeams {
        val unit = SeamUnit(
            above = SeamPage(repo.files.file(first.file), 200, 300, first.file),
            below = SeamPage(repo.files.file(second.file), 200, 300, second.file),
            line = tight,
            source = SeamUnitSource.LINE_BOX,
        )
        val work = SeamPageWork(
            band = SeamBandGeometry(width = 200, rows = 40, seamRowInBand = 20, abovePageHeight = 300),
            tight = tight,
            unit = unit,
            extent = SeamAmbiguity.Extent(
                above = IntRect(0, 280, 200, 300),
                below = IntRect(0, 0, 200, 20),
                aboveRegion = SeamAmbiguity.Detected(
                    kind, IntRect(60, 285, 180, 300), container = IntRect(60, 270, 180, 300),
                    lines = if (lettering) listOf(TextLine(IntRect(60, 285, 180, 300), "ごめん")) else emptyList(),
                    mask = glyphMask, bgColor = bgColor, text = text, angle = angle,
                ),
                belowRegion = SeamAmbiguity.Detected(
                    RegionKind.ENCLOSED, IntRect(60, 0, 180, 20), container = IntRect(60, 0, 180, 20),
                    lines = if (lettering) listOf(TextLine(IntRect(60, 0, 180, 20), "ね")) else emptyList(),
                    bgColor = bgColor,
                ),
            ),
        )
        val plan = SeamChapterPlan(
            work = mapOf(0 to listOf(work)),
            ignores = mapOf(0 to listOf(tight), 1 to listOf(tight)),
        )
        plan.judge(0, true, why = SeamAmbiguity.Why.CONTAINER_BOTH_SIDES)
        return StudioTranslator.ChapterSeams(plan, mapOf(0 to IntArray(200 * 40)), mapOf(0 to setOf(0), 1 to setOf(0)))
    }

    @Test fun aBoxTheUnitTookIsStillInThePagesSnapshot() = runBlocking<Unit> {
        val (first, second) = chapter()
        val tight = IntRect(10, 10, 60, 40)
        val balloon = IntRect(0, 0, 200, 120)
        val stages = SeamStages().apply { taken = TextRegion(bbox = balloon, kind = RegionKind.ENCLOSED, text = "…") }

        val boxes = translator(stages).readPage(first, config(), read = true, seams = seams(first, second, tight), place = 0)

        assertNotNull("the read pass answers with what the reader found", boxes)
        assertTrue(
            "the box the unit took is in it, with the kind the reader gave it",
            boxes!!.all.any { it.bbox == balloon && it.kind == RegionKind.ENCLOSED },
        )
    }

    /**
     * An ambiguous boundary a balloon was found on carries its unit; one nothing answered keeps the behaviour it has
     * today and carries none.
     *
     * The verdict is asked after the read pass, so the page request reads it rather than asking again: a boundary with a
     * balloon in it is the case the whole pass exists for, and a boundary nothing answered is not silently called art.
     */
    /** An ambiguous boundary a balloon was found on carries its unit. */
    @Test fun anAnsweredAmbiguousBoundaryCarriesItsUnit() = runBlocking<Unit> {
        val (first, second) = chapter()
        val tight = IntRect(10, 10, 60, 40)
        val stages = SeamStages(answer = Reading(text = "ごめん", source = "ごめん"))

        val answer = translator(stages).translatePage(
            first, config(), emptyList(),
            seams(first, second, tight, ambiguous = true, cut = true, why = SeamAmbiguity.Why.CONTAINER_BOTH_SIDES), 0, second,
        )

        assertEquals("the unit rode the page's own call", 1, stages.seamCalls)
        assertFalse("and the page is finished", answer.unitMissing)
    }

    /**
     * A boundary nothing judged says so in its own row, not only in the run's log.
     *
     * The unit is built anyway, and when it comes back without a line the row is what a person reads: it has to say
     * whether the engine gave nothing or whether nothing ever decided the boundary was one.
     */
    @Test fun anUnjudgedBoundarySaysSoInItsRow() = runBlocking<Unit> {
        val (first, second) = chapter()
        val tight = IntRect(10, 10, 60, 40)

        translator(SeamStages(answer = null)).translatePage(
            first, config(), emptyList(), seams(first, second, tight, ambiguous = true, cut = null), 0, second,
        )

        val row = repo.seamRow(first.id, unitId(first, tight))
        assertNotNull("the unit is in the rows", row)
        val failure = StudioTranslator.decode(row!!.failed)
        assertEquals(
            "the row says the boundary was never judged",
            StudioTranslator.SEAM_NOT_JUDGED,
            (failure as? EngineFailure.Unavailable)?.reason,
        )
    }

    /**
     * A boundary nothing answered builds the unit: an extra unit costs one item, a wrong CLEAN loses the element.
     *
     * The verdict needs both pages' balloons, and a page this run did not read has none to give. Today's behaviour is
     * the safe direction, and the run says so in its log rather than reporting a boundary nobody looked at as art.
     */
    @Test fun anUnjudgedAmbiguousBoundaryStillCarriesItsUnit() = runBlocking<Unit> {
        val (first, second) = chapter()
        val tight = IntRect(10, 10, 60, 40)
        val stages = SeamStages(answer = Reading(text = "ごめん", source = "ごめん"))

        val answer = translator(stages).translatePage(
            first, config(), emptyList(), seams(first, second, tight, ambiguous = true, cut = null), 0, second,
        )

        assertEquals("nothing answered the boundary, and the unit is built", 1, stages.seamCalls)
        assertFalse("the page is finished", answer.unitMissing)
    }

    /**
     * A run that reads one page says so about the boundary it could not judge.
     *
     * The verdict needs both pages' balloons, and a page this run did not read has none to give: the boundary keeps the
     * behaviour it has today, and the run writes the reason instead of reporting a boundary nobody looked at as art.
     */
    @Test fun aBoundaryNothingCouldJudgeIsSaidInTheRunLog() = runBlocking<Unit> {
        val pages = chapter(count = 3)
        val plan = SeamChapterPlan(
            work = mapOf(0 to listOf(seams(pages[0], pages[1], IntRect(10, 10, 60, 40), ambiguous = true).plan.workFor(0).single())),
            ignores = emptyMap(),
        )

        val lines = translator(SeamStages()).unjudgedSeamLines(plan, pages)

        assertEquals("one unanswered boundary, one line", 1, lines.size)
        assertTrue(
            "the line names both pages and says what the run does",
            lines.single().contains("boundary 0/1") && lines.single().contains("not judged") &&
                lines.single().contains("built as it is today"),
        )
    }

    /**
     * A verdict that contradicts a stored unit takes it out, on both pages and in the rows.
     *
     * The verdict is asked again on every read, so a boundary an earlier run built a unit for can come back "not a cut".
     * Left behind, the row and both halves of the layer outlive the rule that made them: the page draws a line nothing
     * carries and the chapter reports a unit nothing asked for.
     */
    @Test fun aUnitTheVerdictContradictsIsForgotten() = runBlocking<Unit> {
        val (first, second) = chapter()
        val tight = IntRect(10, 10, 60, 40)
        val id = unitId(first, tight)
        repo.saveSeam(first, second, layer(first, tight, "ごめん", "sorry", Lang.EN))
        assertTrue("the unit starts stored on both pages", SeamLayers(repo.files).read(first.file).isNotEmpty() &&
            SeamLayers(repo.files).read(second.file).isNotEmpty())

        repo.forgetSeamUnit(first.id, second.id, id)

        assertTrue("its half is gone from the page that hosts it", SeamLayers(repo.files).read(first.file).isEmpty())
        assertTrue("and from the page below it", SeamLayers(repo.files).read(second.file).isEmpty())
        assertNull("and its row is gone with them", repo.seamRow(first.id, id))
    }

    /** A page whose unit is already stored in this language is not asked for it again. */
    @Test fun aStoredUnitIsNotAskedAgain() = runBlocking<Unit> {
        val (first, second) = chapter()
        val tight = IntRect(10, 10, 60, 40)
        SeamLayers(repo.files).write(first.file, layer(first, tight, "ごめん", "sorry", Lang.EN))
        val stages = SeamStages()

        val answer = translator(stages).translatePage(first, config(), emptyList(), seams(first, second, tight), 0, second)

        assertEquals("no call carried the unit", 0, stages.seamCalls)
        assertEquals("the stored line is the page's last line", "sorry", answer.context.last().translation)
        assertFalse("and the page is not left unfinished over it", answer.unitMissing)
    }

    /**
     * A page the cache answered is a page that made no request, so the unit spent no chance and nothing was asked alone.
     *
     * The unit stays owed: the run carries it on a later page's request, and only a reply that came back parsed spends
     * one of its chances. A call of the unit's own is his to start, from its row.
     */
    @Test fun aPageTheCacheAnsweredSpendsNoChanceAndAsksNothingAlone() = runBlocking<Unit> {
        val (first, second) = chapter()
        val tight = IntRect(10, 10, 60, 40)
        val stages = SeamStages(cached = true, answer = Reading(text = "sorry", source = "ごめん"))

        val answer = translator(stages).translatePage(first, config(), emptyList(), seams(first, second, tight), 0, second)

        assertEquals("one call for the page, and none of the unit's own", 1, stages.seamCalls)
        assertTrue("the unit is still owed", answer.unitMissing)
        // The pass leaves the unit's geometry for the press that will answer it, and no line: a layer with no line draws
        // nothing on the page, which is what the export test pins on the pixels.
        assertTrue(
            "and nothing carries a line for it",
            SeamLayers(repo.files).read(first.file).all { it.target.isBlank() },
        )
    }

    /**
     * A unit that never comes back is one item of the page that did not complete.
     *
     * The page's own call dropped it and the call that carried it alone did not bring it back either, so the line is not
     * translated. Nothing is read a second time and nothing is asked a third: the page keeps the lines it has, stops
     * claiming to be finished, and goes into the run's unfinished pages - where retrying it asks for the unit again and
     * accepting it leaves the page as it is.
     */
    @Test fun aUnitThatNeverCameBackLeavesThePageUnfinished() = runBlocking<Unit> {
        val (first, second) = chapter()
        val tight = IntRect(10, 10, 60, 40)
        val stages = SeamStages(answer = null)

        val answer = translator(stages).translatePage(first, config(), emptyList(), seams(first, second, tight), 0, second)

        assertTrue("the page says the unit did not complete", answer.unitMissing)
        assertEquals("the page's own call, and none of the unit's own", 1, stages.seamCalls)
        assertEquals("and nothing was read again", 0, stages.detects)
        val row = repo.getPage(first.id)!!
        assertTrue("the page is in the unfinished pages", row.failed != null)
        assertFalse("and it does not claim to be finished", StudioStage.TRANSLATED in row.stages)
        // The geometry the pass measured is left for the press, and no line: a line is what a page draws, so a unit with
        // none leaves the page exactly as it was read.
        assertTrue("no line is left behind", SeamLayers(repo.files).read(first.file).all { it.target.isBlank() })
    }

    /**
     * An engine that does not read pictures is sent the unit's line as text.
     *
     * The crop the scan cut across the join is read by the app's own OCR - the reader every bubble goes through - and
     * the line rides the page's own call as one more region, so a text engine costs the chapter no extra call and the
     * unit is still drawn across the join. What the OCR read is the line's source.
     */
    @Test fun aTextEngineIsSentTheUnitAsText() = runBlocking<Unit> {
        val (first, second) = chapter()
        val tight = IntRect(10, 10, 60, 40)
        val stages = SeamStages()

        val answer = translator(stages).translatePage(first, textConfig(), emptyList(), seams(first, second, tight), 0, second)

        assertEquals("one call for the page, nothing of its own", 0, stages.seamCalls)
        assertTrue("the OCR read the crop", stages.reads > 0)
        val layer = SeamLayers(repo.files).read(first.file).single()
        assertEquals("the source is what the OCR read", "ごめん", layer.source)
        assertEquals("and the translation is the engine's", "EN:ごめん", layer.target)
        assertFalse("the unit is not an unfinished item", answer.unitMissing)
    }

    /**
     * A picture engine answers with the translation and no source, and the unit still knows the line it was written for.
     *
     * The engine is sent the crop and returns a translation; what it read is not part of its answer. The app read the
     * same crop itself for the floor, so that reading is what the layer keeps - a unit stored with an empty source is a
     * unit the review screen shows with a translation and nothing it came from.
     */
    @Test fun aPictureEnginesUnitKeepsTheLineTheAppRead() = runBlocking<Unit> {
        val (first, second) = chapter()
        val tight = IntRect(10, 10, 60, 40)
        val stages = SeamStages(answer = Reading(text = "sorry", source = null))

        val answer = translator(stages).translatePage(first, config(), emptyList(), seams(first, second, tight), 0, second)

        assertEquals("the unit went as a picture", 1, stages.seamJobs)
        val layer = SeamLayers(repo.files).read(first.file).single()
        assertEquals("the source is the line the app read off the crop", "ごめん", layer.source)
        assertEquals("and the translation is the engine's", "sorry", layer.target)
        assertFalse("the unit is not an unfinished item", answer.unitMissing)
    }

    /**
     * A balloon carries its lettering from one letter: two characters inside one are still the unit's line.
     *
     * The floor that keeps a stray mark from being a unit is about a line no balloon holds, and it is applied where the
     * balloons are known - here, in the read pass - not at the join. The step below this one is zero letters, and that
     * carries nothing in a balloon either.
     */
    @Test fun aBalloonCarriesTwoLetters() = runBlocking<Unit> {
        val (first, second) = chapter()
        val tight = IntRect(10, 10, 60, 40)
        repo.addBubble(
            Bubble(
                pageId = first.id, order = 0, kind = RegionKind.ENCLOSED,
                polygon = listOf(
                    Pt(5f, 5f), Pt(65f, 5f), Pt(65f, 45f), Pt(5f, 45f),
                ),
                region = TextRegion(bbox = IntRect(5, 5, 65, 45), kind = RegionKind.ENCLOSED, text = ""),
            ),
        )
        val stages = SeamStages(ocrText = "はい")

        val answer = translator(stages).translatePage(first, textConfig(), emptyList(), seams(first, second, tight), 0, second)

        val layer = SeamLayers(repo.files).read(first.file).single()
        assertEquals("the balloon's two characters are the unit's line", "はい", layer.source)
        assertFalse("the unit is not an unfinished item", answer.unitMissing)
    }

    /**
     * A balloon with no letters in it carries nothing, and the page it was left on is finished.
     *
     * The ladder's bottom step, at Marwan's decision (31 December, 6:53 PM): "لو صفر حرف ميعملش وحدة" - a line of
     * punctuation is not a line even when the reader put it in a balloon, and a unit whose line is nothing is a unit the
     * run would pay for and could not letter. The page has a bubble of its own, so the refusal is exercised on the
     * ordinary path: a refused unit does not hold the chapter open and is not one that came back empty.
     */
    @Test fun aBalloonWithNoLettersCarriesNothing() = runBlocking<Unit> {
        val (first, second) = chapter()
        val tight = IntRect(10, 10, 60, 40)
        repo.addBubble(
            Bubble(
                pageId = first.id, order = 0, kind = RegionKind.ENCLOSED,
                polygon = listOf(Pt(5f, 5f), Pt(65f, 5f), Pt(65f, 45f), Pt(5f, 45f)),
                region = TextRegion(bbox = IntRect(5, 5, 65, 45), kind = RegionKind.ENCLOSED, text = "ごめん"),
            ),
        )
        val stages = SeamStages(ocrText = "……！！")

        val answer = translator(stages).translatePage(first, textConfig(), emptyList(), seams(first, second, tight), 0, second)

        assertTrue("nothing was stored for it", SeamLayers(repo.files).read(first.file).isEmpty())
        assertFalse("and the crop's line was never sent", stages.translatedTexts.any { it == "……！！" })
        assertFalse("a refused unit does not hold the chapter open", answer.unitMissing)
        assertFalse("and it is not a unit that came back empty", answer.unitEmpty)
        assertNull("the page is not a failed one", repo.getPage(first.id)!!.failed)
    }

    /**
     * A boundary the pass answered as no cut carries nothing, and the page keeps its own line.
     *
     * The answer is a verdict now, not only the short-line floor: a join that separated nothing - ink with no text on it,
     * a balloon whose line is whole on one page - is art, and art belongs to its page. Nothing is stored for it and the
     * page is not unfinished for a unit that does not exist.
     */
    @Test fun aBoundaryJudgedAsNoCutCarriesNothing() = runBlocking<Unit> {
        val (first, second) = chapter()
        val tight = IntRect(10, 10, 60, 40)
        val stages = SeamStages(ocrText = "ごめんなさい")

        val answer = translator(stages)
            .translatePage(
                first, textConfig(), emptyList(),
                seams(first, second, tight, ambiguous = false, cut = false, why = SeamAmbiguity.Why.INK_ONLY),
                0, second,
            )

        assertTrue("nothing is stored for it", SeamLayers(repo.files).read(first.file).isEmpty())
        assertFalse("and the page is not unfinished for it", answer.unitMissing)
    }

    /**
     * The same boundary with a line under the floor owns nothing: a line no balloon holds has to be worth reading.
     *
     * The unit is left on its page - nothing is sent, nothing is drawn, and it is not recorded as a unit that came back
     * empty - which is the floor doing its work now that a boundary with one crossing is answered too.
     */
    @Test fun aCutBoundaryJudgedAsArtLosesAShortLine() = runBlocking<Unit> {
        val (first, second) = chapter()
        val tight = IntRect(10, 10, 60, 40)
        // A bubble of the page's own, so the refusal is exercised on the ordinary path: a page with something to
        // translate is where a missing unit used to hold the chapter open.
        repo.addBubble(
            Bubble(
                pageId = first.id, order = 0, kind = RegionKind.ENCLOSED,
                polygon = listOf(Pt(5f, 50f), Pt(65f, 50f), Pt(65f, 90f), Pt(5f, 90f)),
                region = TextRegion(bbox = IntRect(5, 50, 65, 90), kind = RegionKind.ENCLOSED, text = "ごめん"),
            ),
        )
        val stages = SeamStages(ocrText = "はい！")

        val answer = translator(stages)
            .translatePage(
                first, textConfig(), emptyList(),
                seams(first, second, tight, ambiguous = false, cut = false, why = SeamAmbiguity.Why.INK_ONLY),
                0, second,
            )

        assertTrue("nothing was stored for the unit", SeamLayers(repo.files).read(first.file).isEmpty())
        assertFalse("a refused unit does not hold the chapter open", answer.unitMissing)
        assertFalse("and it is not a unit that came back empty", answer.unitEmpty)
        assertNull("the page is not a failed one", repo.getPage(first.id)!!.failed)
    }

    /**
     * A boundary the plan judged as art outside a balloon owns nothing, whatever its line would have been.
     *
     * The floor on a short line and the balloon judgement are one rule, and the judgement is the stronger one: a unit no
     * balloon holds is refused whole, so nothing is left for a length test to refuse. What the pass does not do is read
     * a boundary the plan never judged as art - that would refuse the balloon's own lettering.
     */
    @Test fun aBoundaryJudgedAsArtOutsideABalloonOwnsNothing() = runBlocking<Unit> {
        val (first, second) = chapter()
        val tight = IntRect(10, 10, 60, 40)
        val stages = SeamStages(ocrText = "はい！")

        val answer = translator(stages)
            .translatePage(
                first, textConfig(), emptyList(),
                seams(first, second, tight, ambiguous = true, cut = false, why = SeamAmbiguity.Why.INK_ONLY), 0, second,
            )

        assertTrue("nothing was stored for it", SeamLayers(repo.files).read(first.file).isEmpty())
        assertFalse("it is not an unfinished page", answer.unitMissing)
        assertFalse("and not a unit that came back empty", answer.unitEmpty)
    }

    /**
     * A crop the OCR finds nothing in is a unit with no line: nothing is asked for it and the page is finished.
     *
     * It used to be read as a unit that came back with nothing. At Marwan's decision (31 December, 6:53 PM) a crop of no
     * letters is the bottom of the ladder, which is a refusal like any other line under the floor - so it is not a unit
     * that came back empty either, because nothing was ever asked for it.
     */
    @Test fun aCropWithNoLegibleTextLeavesThePageFinished() = runBlocking<Unit> {
        val (first, second) = chapter()
        val tight = IntRect(10, 10, 60, 40)
        val stages = SeamStages(ocrText = "")

        val answer = translator(stages).translatePage(first, textConfig(), emptyList(), seams(first, second, tight), 0, second)

        assertFalse("the unit is not an unfinished item", answer.unitMissing)
        assertFalse("and it is not a unit that came back with nothing: nothing was asked", answer.unitEmpty)
        assertTrue("nothing was stored for it", SeamLayers(repo.files).read(first.file).isEmpty())
        assertNull("the page is not a failed one", repo.getPage(first.id)!!.failed)
    }

    /**
     * The same empty crop on a page that has a bubble: the page finishes, and nothing is recorded against it.
     *
     * This is the case the floor used to miss. A page with something to translate takes the ordinary path, and there the
     * refusal was written as "the unit never came back" - which held the whole chapter open for a join nothing was owed
     * on. The page has a bubble of its own so the ordinary path is the one being read.
     */
    @Test fun aPageWithABubbleAndAnUnreadableCropIsFinished() = runBlocking<Unit> {
        val (first, second) = chapter()
        val tight = IntRect(10, 10, 60, 40)
        repo.addBubble(
            Bubble(
                pageId = first.id, order = 0, kind = RegionKind.ENCLOSED,
                polygon = listOf(Pt(5f, 5f), Pt(65f, 5f), Pt(65f, 45f), Pt(5f, 45f)),
                region = TextRegion(bbox = IntRect(5, 5, 65, 45), kind = RegionKind.ENCLOSED, text = "ごめん"),
            ),
        )
        val stages = SeamStages(ocrText = "")

        val answer = translator(stages).translatePage(first, textConfig(), emptyList(), seams(first, second, tight), 0, second)

        assertFalse("the page is not unfinished for a unit nothing was asked about", answer.unitMissing)
        assertFalse("and it is not a unit that came back empty", answer.unitEmpty)
        assertNull("the page is not a failed one", repo.getPage(first.id)!!.failed)
        assertTrue("nothing was stored for it", SeamLayers(repo.files).read(first.file).isEmpty())
    }

    /**
     * A picture engine is not sent an empty crop: the refusal comes before the branch that picks how the unit travels.
     *
     * The crop is read once for every engine, so the ladder is the same policy whichever engine the chapter uses. Sent as
     * a picture, a crop of no letters would have been a call the run paid for and a unit built on nothing.
     */
    @Test fun anUnreadableCropIsNotSentAsAPicture() = runBlocking<Unit> {
        val (first, second) = chapter()
        val tight = IntRect(10, 10, 60, 40)
        repo.addBubble(
            Bubble(
                pageId = first.id, order = 0, kind = RegionKind.ENCLOSED,
                polygon = listOf(Pt(5f, 5f), Pt(65f, 5f), Pt(65f, 45f), Pt(5f, 45f)),
                region = TextRegion(bbox = IntRect(5, 5, 65, 45), kind = RegionKind.ENCLOSED, text = "ごめん"),
            ),
        )
        val stages = SeamStages(ocrText = "")

        val answer = translator(stages).translatePage(first, config(), emptyList(), seams(first, second, tight), 0, second)

        assertEquals("no call carried the unit as a picture", 0, stages.seamJobs)
        assertFalse("the page is finished", answer.unitMissing)
        assertTrue("nothing was stored for it", SeamLayers(repo.files).read(first.file).isEmpty())
    }


    /**
     * An engine that answers for the unit with nothing finishes the page, where a call that failed does not.
     *
     * The two used to arrive as the same null: a crop the engine had no line for was reported as a page failure with a
     * row in the unfinished list, and the chapter stayed open over a join that had nothing to translate.
     */
    @Test fun anEmptyAnswerLeavesThePageFinished() = runBlocking<Unit> {
        val (first, second) = chapter()
        val tight = IntRect(10, 10, 60, 40)
        val stages = SeamStages(answer = SeamJob.EMPTY)

        val answer = translator(stages).translatePage(first, config(), emptyList(), seams(first, second, tight), 0, second)

        assertFalse("an answer of nothing is not an unfinished page", answer.unitMissing)
        assertTrue("but the unit carried nothing", answer.unitEmpty)
        assertNull("the page is not a failed one", repo.getPage(first.id)!!.failed)
        assertTrue("and no half of a line is left behind", SeamLayers(repo.files).read(first.file).isEmpty())
    }

    /**
     * A unit that missed its host page rides a later page's request, and its line is stored on the page that hosts it.
     *
     * The carrying page's own work is untouched - the unit is one more item at the end of its request - and what comes
     * back for it is written beside the host page and its own boundary, never beside the page that carried it.
     */
    @Test fun aCarriedUnitIsStoredOnItsHostPage() = runBlocking<Unit> {
        val (first, second) = chapter()
        val tight = IntRect(10, 10, 60, 40)
        val stages = SeamStages()
        val plan = seams(first, second, tight)
        val carry = StudioTranslator.SeamCarry(
            hostPlace = 0, hostPage = first, belowPage = second, unitId = unitId(first, tight),
            work = plan.plan.workFor(0).single(), crop = IntArray(200 * 40),
        )

        val answer = translator(stages).translatePage(second, textConfig(), emptyList(), null, 1, null, listOf(carry))

        assertTrue("the host's unit was answered", 0 in answer.carriedAnswered)
        assertFalse("and spent no chance", 0 in answer.carriedMissed)
        val above = SeamLayers(repo.files).read(first.file).single()
        assertEquals("the line is beside the page that hosts it", "EN:ごめん", above.target)
        assertEquals("and beside the page below, for its half", 1, SeamLayers(repo.files).read(second.file).size)
        assertEquals(
            "the carrier draws the lower half and nothing of the upper",
            SeamLayerRole.BELOW, SeamLayers(repo.files).read(second.file).single().role,
        )
    }

    /**
     * A refused carry does not finish a page that failed for its own reason.
     *
     * A host can fail on its own bubbles and still lend its unit: the run records the page's failure and builds the carry
     * in the next statement, and the run carries on. The unit's row leaves when the carrying page refuses it, but the
     * page's own failure is not the unit's to answer - left cleared, the page would come back as translated with a line
     * nobody ever got, and the next run would skip it as done.
     */
    @Test fun aRefusedCarryDoesNotFinishAPageThatFailedOnItsOwn() = runBlocking<Unit> {
        val (first, second) = chapter()
        val tight = IntRect(10, 10, 60, 40)
        val plan = seams(first, second, tight)
        val engineSaidNo = StudioTranslator.encode(
            EngineFailure.Unavailable(EngineId.GEMINI, "the engine said no to this page"),
        )
        repo.recordPageFailure(first.id, engineSaidNo)
        repo.updatePage(repo.getPage(first.id)!!.copy(stages = repo.getPage(first.id)!!.stages - StudioStage.TRANSLATED))
        repo.recordSeamFailure(
            first, second, unitId(first, tight), "seam: the unit has no line", "ごめん", tight, 200, 40, 20, 300,
        )

        val carry = StudioTranslator.SeamCarry(
            hostPlace = 0, hostPage = first, belowPage = second, unitId = unitId(first, tight),
            work = plan.plan.workFor(0).single(), crop = IntArray(200 * 40),
        )
        val answer = translator(SeamStages(ocrText = ""))
            .translatePage(second, textConfig(), emptyList(), null, 1, null, listOf(carry))

        assertTrue("the carrier refuses it", 0 in answer.carriedRefused)
        assertNull("its row leaves the book", repo.seamRow(first.id, unitId(first, tight)))
        assertEquals(
            "and the page keeps the failure that was its own",
            engineSaidNo, repo.getPage(first.id)!!.failed,
        )
        assertFalse(
            "and it is not translated for a line nobody got",
            StudioStage.TRANSLATED in repo.getPage(first.id)!!.stages,
        )
    }

    /**
     * The exposure counts each kind of unit separately and says the total, on a known input.
     *
     * One page run twice: the first pass builds the unit and sends it, the second finds it already stored. The summary is
     * the chapter's denominator in one line, so the total can be read against its parts instead of standing alone.
     */
    @Test fun theExposureCountsAUnitOnceAndSaysTheTotal() = runBlocking<Unit> {
        val (first, second) = chapter()
        val tight = IntRect(10, 10, 60, 40)
        val counting = translator(SeamStages())
        val plan = seams(first, second, tight)

        // The same unit twice: built and sent on the first pass, found already stored on the second. It is one unit.
        counting.translatePage(first, textConfig(), emptyList(), plan, 0, second)
        counting.translatePage(first, textConfig(), emptyList(), plan, 0, second)

        assertEquals("the unit was met and built", 1, counting.exposure.count(SeamExposure.Kind.NOT_STORED))
        assertEquals("and met again is not a second unit", 0, counting.exposure.count(SeamExposure.Kind.STORED))
        assertEquals("nothing was removed", 0, counting.exposure.count(SeamExposure.Kind.ART_REMOVED))
        assertEquals("nothing was carried", 0, counting.exposure.count(SeamExposure.Kind.CARRIED))
        assertEquals("nothing was merged", 0, counting.exposure.count(SeamExposure.Kind.MERGED))
        assertEquals("one unit", 1, counting.exposure.total)
        assertEquals(
            "and the line names every part of it, in the scope it counts",
            "seam: exposure units this pass met not-stored=1 art-removed=0 merged=0 stored=0 carried=0 total=1",
            counting.exposure.summary(),
        )
    }

    /**
     * A unit that rides several pages is one unit, counted where it was first met.
     *
     * The host's pass counts it as a unit it built and sent; every page that carries it sees the same id, and a denominator
     * that counted encounters would report one line as three. This is the case that made the total say units while it
     * counted pages.
     */
    @Test fun aUnitRidingSeveralPagesIsCountedOnce() = runBlocking<Unit> {
        val pages = chapter(3)
        val first = pages[0]
        val second = pages[1]
        val third = pages[2]
        val tight = IntRect(10, 10, 60, 40)
        val plan = seams(first, second, tight)
        val counting = translator(SeamStages())

        // The host's own pass: the unit is built and sent there, which is where it is first met.
        counting.translatePage(first, textConfig(), emptyList(), plan, 0, second)
        // And it rides the two pages after it, under the same id.
        val carry = StudioTranslator.SeamCarry(
            hostPlace = 0, hostPage = first, belowPage = second, unitId = unitId(first, tight),
            work = plan.plan.workFor(0).single(), crop = IntArray(200 * 40),
        )
        counting.translatePage(second, textConfig(), emptyList(), null, 1, third, listOf(carry))
        counting.translatePage(third, textConfig(), emptyList(), null, 2, null, listOf(carry))

        assertEquals("the unit was met once", 1, counting.exposure.count(SeamExposure.Kind.NOT_STORED))
        assertEquals("and riding two pages did not add any", 0, counting.exposure.count(SeamExposure.Kind.CARRIED))
        assertEquals("one unit in the chapter's denominator", 1, counting.exposure.total)
    }

    /**
     * A retry is his press outside any pass, so it is written where it happens and it is not in the pass' count.
     *
     * In the count it was two problems in one: a unit retried and then met again by the next pass counted twice, and
     * nothing tied a retry to its chapter, so one chapter's press could appear in another chapter's summary. The line
     * names the unit and the page that hosts it, and the summary goes on saying what the pass met.
     */
    @Test fun aRetryIsWrittenWhenItHappensAndIsNotInTheChapterTotal() = runBlocking<Unit> {
        val pages = chapter(2, pictures = true)
        val first = pages[0]
        val second = pages[1]
        val tight = IntRect(10, 10, 60, 40)
        repo.recordSeamFailure(
            first, second, unitId(first, tight), "seam: no line", null, tight, 200, 40, 20, 300, held = true,
        )
        geometryLeftByThePass(first, tight)
        val retrying = StudioTranslator(repo, SeamStages(), Loader, WorkingResolver, settings)

        RunLog.clear()
        assertTrue("the retry answered", retrying.retryUnit(first.id, unitId(first, tight)))
        assertTrue(
            "the retry is a line of its own, with its unit and its host page: ${RunLog.snapshot()}",
            RunLog.snapshot().any {
                it.contains("seam: exposure retry") &&
                    it.contains(unitId(first, tight)) &&
                    it.contains("host page ${first.index}")
            },
        )
        assertEquals("and it is not a unit this pass met", 0, retrying.exposure.total)
        assertEquals(
            "so the chapter's line counts the pass only",
            "seam: exposure units this pass met not-stored=0 art-removed=0 merged=0 stored=0 carried=0 total=0",
            retrying.exposure.summary(),
        )
    }

    /**
     * A merge and a verdict are two different answers about a unit, and the count keeps them apart.
     *
     * The detector merges a unit's text into a neighbouring region and the page gives the box up; the reader judges a
     * crossing art and the page keeps it. Both leave nothing built for the unit, and both are recorded - but a merge
     * called art would say the reader threw the line away when it was the detector that took it.
     */
    @Test fun aMergedUnitIsCountedApartFromArt() = runBlocking<Unit> {
        val (first, second) = chapter()
        val tight = IntRect(10, 10, 60, 40)
        val merging = seams(first, second, tight)
        merging.dropped.add(0)
        val counting = translator(SeamStages())
        counting.translatePage(first, textConfig(), emptyList(), merging, 0, second)
        assertEquals("a merge is a merge", 1, counting.exposure.count(SeamExposure.Kind.MERGED))
        assertEquals("and not art", 0, counting.exposure.count(SeamExposure.Kind.ART_REMOVED))

        val (third, fourth) = chapter()
        val judging = seams(third, fourth, tight, ambiguous = true, cut = false, why = SeamAmbiguity.Why.NO_CROSSING)
        val art = translator(SeamStages())
        art.translatePage(third, textConfig(), emptyList(), judging, 0, fourth)
        assertEquals("a verdict is art", 1, art.exposure.count(SeamExposure.Kind.ART_REMOVED))
        assertEquals("and not a merge", 0, art.exposure.count(SeamExposure.Kind.MERGED))
    }

    /**
     * The counter cannot change what the pass does: the same page with it on and with it off comes out the same.
     *
     * It is measurement only - nothing that decides a refusal, a carry, a retry or a stored line reads it - and this is
     * what says so. Two chapters built the same way, one translator counting and one not: the same page result, and the
     * same layers down to every field but the one the unit's own id carries the page in.
     */
    @Test fun theCounterChangesNothingAboutThePage() = runBlocking<Unit> {
        val (countingFirst, countingSecond) = chapter()
        val (quietFirst, quietSecond) = chapter()
        val tight = IntRect(10, 10, 60, 40)

        val counted = translator(SeamStages())
            .translatePage(
                countingFirst, textConfig(), emptyList(),
                seams(countingFirst, countingSecond, tight), 0, countingSecond,
            )
        val quiet = translator(SeamStages()).also { it.exposure.off() }
            .translatePage(quietFirst, textConfig(), emptyList(), seams(quietFirst, quietSecond, tight), 0, quietSecond)

        assertEquals("the same page is unfinished for the same reason", counted.unitMissing, quiet.unitMissing)
        assertEquals("and empty for the same reason", counted.unitEmpty, quiet.unitEmpty)
        assertEquals("and the same carried answers", counted.carriedAnswered, quiet.carriedAnswered)
        assertEquals("and the same refusals", counted.carriedRefused, quiet.carriedRefused)
        assertEquals("and the same misses", counted.carriedMissed, quiet.carriedMissed)
        assertEquals("and the same continuity", counted.context, quiet.context)
        assertEquals(
            "and the same layers, down to every other field",
            SeamLayers(repo.files).read(countingFirst.file).map { it.copy(id = "") },
            SeamLayers(repo.files).read(quietFirst.file).map { it.copy(id = "") },
        )
    }

    /**
     * A carried unit the page refuses leaves the book, and the page it came from stops being unfinished for it.
     *
     * The host recorded a unit with no line and the chapter was held open for it. The crop gives nothing legible on the
     * page that carries it either, and it will not on the next page: the unit is one the chapter is owed nothing for, so
     * its row goes and the failure the host recorded goes with it. Left behind, the row would be read again on every page
     * of the chapter and the host would stay unfinished for a join nothing is owed on.
     */
    @Test fun aRefusedCarriedUnitLeavesItsHostFinished() = runBlocking<Unit> {
        val (first, second) = chapter()
        val tight = IntRect(10, 10, 60, 40)
        val plan = seams(first, second, tight)
        // The state a host is left in when its unit never came back: the row the carrier finds, and the page failure
        // that keeps the chapter unfinished. Written here rather than reached through a translation, because what this
        // test is about is what the carrier does to them - and written with the reason the pass writes, because that is
        // what the carrier reads to know the failure is the unit's and not the page's own.
        repo.recordPageFailure(
            first.id,
            StudioTranslator.encode(EngineFailure.Unavailable(EngineId.GEMINI, StudioTranslator.SEAM_NOT_READ)),
        )
        repo.recordSeamFailure(
            first, second, unitId(first, tight), "seam: the unit has no line", "ごめん", tight, 200, 40, 20, 300,
        )
        assertNotNull("the host has the unit's row", repo.seamRow(first.id, unitId(first, tight)))
        assertNotNull("and the page carries a failure", repo.getPage(first.id)!!.failed)

        val carry = StudioTranslator.SeamCarry(
            hostPlace = 0, hostPage = first, belowPage = second, unitId = unitId(first, tight),
            work = plan.plan.workFor(0).single(), crop = IntArray(200 * 40),
        )
        val answer = translator(SeamStages(ocrText = ""))
            .translatePage(second, textConfig(), emptyList(), null, 1, null, listOf(carry))

        assertTrue("the carrier refuses it", 0 in answer.carriedRefused)
        assertNull("its row leaves the book", repo.seamRow(first.id, unitId(first, tight)))
        assertNull("and the host is not left unfinished for it", repo.getPage(first.id)!!.failed)
        assertTrue("nothing was stored for it", SeamLayers(repo.files).read(first.file).isEmpty())
    }

    /**
     * The exposure line counts the characters it read and quotes none of them.
     *
     * A log that copies a page's own text is the page leaving the app's keeping, and the denominator does not need the
     * words: how many characters a crop gave back is what says whether a line was there to carry. Nothing in the line is
     * taken from the page, so no character of the read text can be found in it.
     */
    @Test fun theExposureLineCountsTheTextAndDoesNotQuoteIt() = runBlocking<Unit> {
        val (first, second) = chapter()
        val tight = IntRect(10, 10, 60, 40)
        val plan = seams(first, second, tight)
        val said = "ごめんね"
        RunLog.clear()
        translator(SeamStages(ocrText = said)).translatePage(first, textConfig(), emptyList(), plan, 0, second)

        val line = RunLog.snapshot().firstOrNull { it.contains("seam: exposure page") }
        assertNotNull("the page is recorded in the exposure", line)
        assertTrue("the count is there: $line", line!!.contains("text-chars=${said.length}"))
        assertTrue(
            "and not one character of the page's own text: $line",
            said.none { it in line },
        )
        assertFalse("and no quoted text at all: $line", line.contains("\""))
    }

    /** A crop the reader found nothing in is no characters, not an empty quote. */
    @Test fun aCropWithNothingInItIsCountedAsNoCharacters() = runBlocking<Unit> {
        val (first, second) = chapter()
        val tight = IntRect(10, 10, 60, 40)
        val plan = seams(first, second, tight)
        RunLog.clear()
        translator(SeamStages(ocrText = "")).translatePage(first, textConfig(), emptyList(), plan, 0, second)

        val line = RunLog.snapshot().firstOrNull { it.contains("seam: exposure page") }
        assertNotNull("the page is recorded in the exposure", line)
        assertTrue("the count is zero: $line", line!!.contains("text-chars=0"))
    }

    /**
     * A unit this run never asked is recorded on the verdict the pass read, not on the row's default.
     *
     * The row's default is a balloon, and a row written that way on a unit whose line no balloon held hands a retry a
     * one-letter line on art the chapter should not carry. The pass answers the boundary at the end of its read, where
     * both pages' text is in hand, and this is that answer reaching the row: a line across the join on the art keeps the
     * art's floor, and a boundary a balloon held keeps the ladder a balloon has.
     */
    @Test fun aUnitTheRunNeverAskedIsRecordedOnItsArtAndNotOnABalloon() = runBlocking<Unit> {
        val (first, second) = chapter()
        val tight = IntRect(10, 10, 60, 40)

        // The box was merged into a neighbouring region on the page, so the unit has no crop and no line: it is a unit
        // this run planned and never asked, which is what the pass records. Its join was carried by a line across it and
        // no balloon, so the row a retry reads holds the line to the art's floor.
        val art = seams(first, second, tight, ambiguous = true, cut = true, why = SeamAmbiguity.Why.TEXT_ACROSS)
        art.dropped.add(0)
        translator(SeamStages()).recordUnitNotAsked(listOf(first, second), 0, first, textConfig(), art)

        val row = repo.seamRow(first.id, unitId(first, tight))
        assertNotNull("the unit is on its page as a line the chapter is missing", row)
        assertFalse("no balloon held its line, and its row says so", row!!.held)

        // The same merge on a boundary whose crossing sits inside a balloon: the row is a balloon's.
        val balloon = seams(first, second, tight, ambiguous = true, cut = true, why = SeamAmbiguity.Why.CONTAINER_BOTH_SIDES)
        balloon.dropped.add(0)
        val other = chapter()
        val otherFirst = other[0]
        translator(SeamStages()).recordUnitNotAsked(listOf(otherFirst, other[1]), 0, otherFirst, textConfig(), balloon)
        val held = repo.seamRow(otherFirst.id, unitId(otherFirst, tight))
        assertNotNull("the balloon's unit has its row too", held)
        assertTrue("and a balloon keeps the ladder a balloon has", held!!.held)
    }

    /**
     * A retry holds the unit's line to the same ladder the pass does, answered from the row.
     *
     * The pass decides whether a crossing sits in a balloon when both pages' balloons are in hand, and the row carries
     * that answer because a retry has neither the plan nor the read pass to ask again. So the four cases are the ladder's:
     * a blank read and a line of no letters build nothing anywhere, one to three letters build only inside a balloon, and
     * four build anywhere. The three-letter line here is "はいか".
     */
    @Test fun aRetryHoldsTheLineToTheSameLadder() = runBlocking<Unit> {
        val pages = chapter(8, pictures = true)
        val tight = IntRect(10, 10, 60, 40)
        suspend fun rowOf(n: Int, held: Boolean): StudioPage {
            val host = pages[n]
            val below = pages[n + 1]
            repo.recordSeamFailure(
                host, below, unitId(host, tight), "seam: no line", null, tight, 200, 40, 20, 300, held = held,
            )
            geometryLeftByThePass(host, tight)
            return host
        }
        suspend fun retry(host: StudioPage, ocr: String): Boolean {
            val stages = SeamStages(ocrText = ocr)
            return StudioTranslator(repo, stages, Loader, WorkingResolver, settings).retryUnit(host.id, unitId(host, tight))
        }

        val blank = rowOf(0, held = true)
        assertFalse("a crop the reader finds nothing in is not a unit", retry(blank, ""))

        val lettersNone = rowOf(2, held = true)
        assertFalse("a line of no letters is not a unit, in a balloon either", retry(lettersNone, "……！！"))

        val art = rowOf(4, held = false)
        assertFalse("three letters on the art are not a word", retry(art, "はいか"))

        val balloon = rowOf(6, held = true)
        assertTrue("and the same three letters in a balloon are the unit's line", retry(balloon, "はいか"))
        assertEquals(
            "the line is stored beside the page that hosts it",
            "はいか", SeamLayers(repo.files).read(balloon.file).single().source,
        )
    }

    /**
     * Two units riding one page, with that page's own line: three items in one request, each answer in its own place.
     *
     * The reply comes back in the request's order, so what maps an answer to its unit is the index the request gave it,
     * never "the last one": the page's line stays the page's, and each unit's line goes beside the page that hosts it and
     * its own boundary.
     */
    @Test fun twoCarriedUnitsAndThePagesOwnLineEachLandInTheirPlace() = runBlocking<Unit> {
        val pages = chapter(3)
        val first = pages[0]
        val second = pages[1]
        val third = pages[2]
        val tightA = IntRect(10, 10, 60, 40)
        val tightB = IntRect(20, 50, 80, 90)
        // The carrier's own line: an ordinary bubble, which is what the request has to keep in its own place.
        val box = IntRect(5, 100, 100, 140)
        repo.addBubble(
            Bubble(
                pageId = third.id, order = 0, kind = RegionKind.ENCLOSED,
                polygon = listOf(
                    Pt(box.left.toFloat(), box.top.toFloat()), Pt(box.right.toFloat(), box.top.toFloat()),
                    Pt(box.right.toFloat(), box.bottom.toFloat()), Pt(box.left.toFloat(), box.bottom.toFloat()),
                ),
                region = TextRegion(bbox = box, kind = RegionKind.ENCLOSED, text = "ごめん"),
            ),
        )
        val stages = SeamStages()
        val workA = seams(first, second, tightA).plan.workFor(0).single()
        val workB = seams(second, third, tightB).plan.workFor(0).single()
        val carryA = StudioTranslator.SeamCarry(0, first, second, unitId(first, tightA), workA, IntArray(200 * 40))
        val carryB = StudioTranslator.SeamCarry(1, second, third, unitId(second, tightB), workB, IntArray(200 * 40))

        val answer = translator(stages).translatePage(
            third, textConfig(), emptyList(), null, 2, null, listOf(carryA, carryB),
        )

        assertEquals("one request carried the page's line and both units", 3, stages.translatedTexts.size)
        assertEquals("both units were answered", setOf(0, 1), answer.carriedAnswered)
        assertEquals("the first unit is beside the page that hosts it", unitId(first, tightA), SeamLayers(repo.files).read(first.file).single().id)
        assertEquals("the second is beside its own host", unitId(second, tightB), SeamLayers(repo.files).read(second.file).single { it.role == SeamLayerRole.ABOVE }.id)
        assertEquals("and its lower half beside the page below it", unitId(second, tightB), SeamLayers(repo.files).read(third.file).single().id)
    }

    /**
     * His press on a unit that has no line: one call of its own, and the line lands beside the page that hosts it.
     *
     * This is the only path that makes a call for a unit alone. The band is rebuilt from the row, so the chapter is not
     * scanned again, and the row stops being unfinished.
     */
    /**
     * Re-reading one page of a join takes the whole unit out, on both pages, and leaves it unfinished.
     *
     * This run reads page 6 alone, so it plans no unit for 5-6 and the line stored for that join is not this reading's.
     * Left alone, the page that was not read would keep drawing its half of a line whose other half is gone - half a
     * line reads as a finished one - so both halves go and the row stays unfinished, where it can be asked again.
     */
    @Test fun reReadingOnePageOfAJoinTakesTheWholeUnitOut() = runBlocking<Unit> {
        settings.setSeamsEnabled(true)
        val pages = chapter(count = 6)
        val above = pages[4]
        val below = pages[5]
        val tight = IntRect(10, 10, 60, 40)
        val id = unitId(above, tight)
        repo.saveSeam(above, below, layer(above, tight, "ごめん", "sorry", Lang.EN))
        assertTrue(
            "the unit starts stored on both of its pages",
            SeamLayers(repo.files).read(above.file).isNotEmpty() && SeamLayers(repo.files).read(below.file).isNotEmpty(),
        )

        translator(SeamStages()).readPage(below, config(), read = true, seams = null, place = 5)

        assertTrue("the page that was not read lost its half too", SeamLayers(repo.files).read(above.file).isEmpty())
        assertTrue("and so did the page that was read", SeamLayers(repo.files).read(below.file).isEmpty())
        assertNotNull("the unit is unfinished, not forgotten", repo.seamRow(above.id, id)?.failed)
        assertEquals("and it is the chapter's one unfinished unit", 1, repo.unfinishedSeams(above.chapterId))
    }

    /**
     * The unit's region is the detector's own, with the lines it found - not a box assembled from the two halves.
     *
     * The unit is a bubble of its page, so the region it is asked with is the one the detector gives on the unit's
     * canvas, and the size the export letters it at is the average of the lines that region carries - the same number a
     * page bubble of the same balloon gets. A region assembled here carried no lines at all, so the size fell back to
     * the height of the box the join cut, which on a balloon of several lines is several lines tall.
     *
     * The detector is a double: the app's own detector is not in this harness. What is pinned is the plumbing - that the
     * unit's region comes from that call, that its lines and their sizes survive the move into the band, and that a page
     * bubble built from the same answer carries the same size.
     */
    @Test fun aUnitsRegionIsTheDetectorsOwnWithItsLines() = runBlocking<Unit> {
        val (first, second) = chapter()
        val tight = IntRect(10, 10, 60, 40)
        // Two lines of 12 px inside a box 50 rows tall: the box is the block, the lines are one line each.
        val lines = listOf(
            TextLine(IntRect(12, 12, 88, 24), "ごめん", fontSizePx = 12f),
            TextLine(IntRect(12, 30, 88, 42), "ね", fontSizePx = 12f),
        )
        val stages = SeamStages(detectedLines = lines)

        // A text engine: the unit's region is what carries its line, and a picture engine is sent the crop instead.
        translator(stages).translatePage(first, textConfig(), emptyList(), seams(first, second, tight), 0, second)

        val unit = stages.seamRegion
        assertNotNull("the unit was asked with its own region", unit)
        // What a page bubble built from the same detector answer carries: the same lines, and the size they measure.
        val pageRegion = StudioTranslator.bubblesOf(
            first.id,
            listOf(TextRegion(bbox = IntRect(10, 10, 90, 60), kind = RegionKind.ENCLOSED, text = "ごめん", lines = lines)),
        ).single().region!!
        assertEquals("the unit carries the detector's lines", lines.size, unit!!.lines.size)
        assertEquals("and the size they measure", pageRegion.fontSizePx, unit.fontSizePx, 0.01f)

        // The layer keeps the same reading, not a second one: the pass used to assemble the stored lines from the two
        // halves' regions, so a line the seam cuts through entered as two shorter halves and dragged the average down.
        val stored = SeamLayers(repo.files).read(first.file).single()
        // The detector's own lines, in the band's own rows: this canvas begins ten rows above the band's first row,
        // because the balloon's container reaches above the element's box, so a canvas row is the band's row less ten.
        assertEquals(
            "the layer keeps the detector's own lines, moved into the band",
            lines.map { it.copy(bbox = IntRect(it.bbox.left, it.bbox.top - 10, it.bbox.right, it.bbox.bottom - 10)) },
            stored.lines,
        )
        assertEquals("and the size they measure", pageRegion.fontSizePx, stored.glyphPx!!, 0.01f)
        // And the drift is the one that was there: the scan kept the cut line as two halves, and the layer keeps the
        // detector's one line over them.
        val extent = seams(first, second, tight).plan.workFor(0).single().extent!!
        val halves = listOfNotNull(extent.aboveRegion?.lines, extent.belowRegion?.lines).flatten()
        assertEquals("the scan kept the cut line as two halves", 2, halves.size)
        assertEquals("each of them eight pixels tall", listOf(8f, 8f), halves.map { it.fontSizePx })
        assertEquals("and the layer keeps the detector's line at twelve", 12f, stored.glyphPx!!, 0.01f)
    }

    @Test fun aUnitRetriedOnItsOwnGetsItsLine() = runBlocking<Unit> {
        val pages = chapter(2, pictures = true)
        val first = pages[0]
        val second = pages[1]
        val tight = IntRect(10, 10, 60, 40)
        val stages = SeamStages()
        repo.recordSeamFailure(
            first, second, unitId(first, tight), "seam: no line in 5 replies", null, tight, 200, 40, 20, 300,
        )
        geometryLeftByThePass(first, tight)

        val ok = StudioTranslator(repo, stages, Loader, WorkingResolver, settings).retryUnit(first.id, unitId(first, tight))

        assertTrue("the unit was asked on its own and answered", ok)
        assertEquals("the line is stored beside the page that hosts it", "EN:ごめん", SeamLayers(repo.files).read(first.file).single().target)
        assertNull("and the row is not unfinished any more", repo.seamRow(first.id, unitId(first, tight))!!.failed)
    }

    /**
     * A unit he answered on its own keeps its line on the run that follows - the run its own retry started.
     *
     * A merge is the case that cost him a chapter. The detector folds the unit's box into a neighbouring region, so no
     * pass can ask the unit and its row stays unfinished until he presses it. His press stores the line, the chapter
     * reads as clear and is queued to be written - and that run read the pages again and forgot the row and both halves
     * of the layer, because the unit was planned, and then recorded the same merge as a fresh failure, because the row
     * that would have said "this one is answered" was gone. The chapter came back unfinished with its unit untranslated,
     * and the same two steps repeated for as long as he was willing to press.
     */
    @Test fun aUnitHeAnsweredOnItsOwnKeepsItsLineOnTheRunThatFollows() = runBlocking<Unit> {
        settings.setSeamsEnabled(true)
        val pages = chapter(2, pictures = true)
        val host = pages[0]
        val below = pages[1]
        val tight = IntRect(10, 10, 60, 40)
        val id = unitId(host, tight)
        val stages = SeamStages().apply { merges = tight }
        val translator = StudioTranslator(repo, stages, Loader, WorkingResolver, settings)
        // The same plan a scan builds: one boundary, judged a cut, its unit planned at this box.
        fun plan(box: IntRect = tight) = seams(
            host, below, box, cut = true, why = SeamAmbiguity.Why.CONTAINER_BOTH_SIDES,
            plannedHosts = setOf(host.id),
            plannedJoins = listOf(StudioTranslator.ChapterSeams.PlannedJoin(host.id, below.id, box)),
        )

        // The pass that meets the merge: the unit is planned and cannot be asked, so it is the chapter's unfinished item.
        val first = plan()
        translator.readPage(host, config(), read = true, seams = first, place = 0)
        translator.recordUnitNotAsked(pages, 0, host, config(), first)
        assertEquals("the merge left the unit unfinished", 1, repo.unfinishedSeams(host.chapterId))
        // No geometry is handed to it here: what the pass itself left is all the press gets, which is the chain that
        // failed - the pass writes a layer with no cleaned half, and the press refused it for the half it did not have.

        // His press on its row: one call of its own, and the line lands beside the page that hosts it.
        assertTrue("the unit was asked on its own and answered", translator.retryUnit(host.id, id))
        assertEquals("and the chapter has nothing left to answer", 0, repo.unfinishedSeams(host.chapterId))
        assertTrue("so it is clear to be written", repo.chapterIsClear(host.chapterId))

        // The run his retry started reads the same pages again and meets the same merge.
        val second = plan()
        translator.readPage(host, config(), read = true, seams = second, place = 0)
        assertNotNull("the unit he answered is not forgotten by the re-read", repo.seamRow(host.id, id))
        assertNull("and it is still answered, not a fresh failure", repo.seamRow(host.id, id)!!.failed)
        assertEquals(
            "its line is still the one his press stored",
            "EN:ごめん", SeamLayers(repo.files).read(host.file).single { it.id == id }.target,
        )
        translator.recordUnitNotAsked(pages, 0, host, config(), second)
        assertEquals("and the chapter stays clear: it is written, not run again", 0, repo.unfinishedSeams(host.chapterId))
        assertTrue("with nothing left for a run to come back for", repo.chapterIsClear(host.chapterId))
    }

    /**
     * A unit he accepted keeps his answer on the run that follows, and the run does not pay for a line he does not want.
     *
     * Accepting a unit is his answer about that join, and it was the second thing a re-read took back: the row went with
     * every other unit beside the page, and the pass that came after it asked the unit again and stored a line over the
     * answer - so a join he had settled came back as a line, on a page he had said to leave as it was. A line arriving
     * does not change an answer he gave, and the page's own call does not carry the unit either.
     */
    @Test fun aUnitHeAcceptedKeepsHisAnswerOnTheRunThatFollows() = runBlocking<Unit> {
        settings.setSeamsEnabled(true)
        val pages = chapter(2, pictures = true)
        val host = pages[0]
        val below = pages[1]
        val tight = IntRect(10, 10, 60, 40)
        val id = unitId(host, tight)
        val stages = SeamStages()
        val translator = StudioTranslator(repo, stages, Loader, WorkingResolver, settings)
        fun plan(box: IntRect = tight) = seams(
            host, below, box, cut = true, why = SeamAmbiguity.Why.CONTAINER_BOTH_SIDES,
            plannedHosts = setOf(host.id),
            plannedJoins = listOf(StudioTranslator.ChapterSeams.PlannedJoin(host.id, below.id, box)),
        )

        // The unit with no line, and his answer to it: the join is left as it is.
        repo.recordSeamFailure(host, below, id, "seam: no line in 5 replies", null, tight, 200, 40, 20, 300)
        repo.acceptSeam(repo.seamRow(host.id, id)!!.id)
        assertEquals("the chapter is not waiting for it", 0, repo.unfinishedSeams(host.chapterId))

        // The run that follows reads the page again and asks for the page's own line.
        val second = plan()
        translator.readPage(host, config(), read = true, seams = second, place = 0)
        assertTrue("his answer survives the re-read", repo.seamRow(host.id, id)!!.accepted)

        translator.translatePage(host, config(), emptyList(), seams = second, place = 0, nextPage = below)

        assertTrue("and the page's own call does not take it back", repo.seamRow(host.id, id)!!.accepted)
        assertTrue(
            "nothing is stored for a unit he answered: ${SeamLayers(repo.files).read(host.file).map { it.id }}",
            SeamLayers(repo.files).read(host.file).none { it.id == id },
        )
        assertEquals("and the chapter is not held open for it", 0, repo.unfinishedSeams(host.chapterId))
    }

    /**
     * The same unit keeps its line when the reading puts its box two pixels over.
     *
     * A unit's id carries its box written into it, so a run that plans the same join at a box a pixel or two away plans a
     * unit with a different id. Matched by the id, his answered unit came back as a unit nothing planned - forgotten, its
     * two halves gone - and the same join returned to the unfinished list under a new name. The join is what is matched:
     * the same two pages and mostly the same box.
     */
    @Test fun aUnitHeAnsweredKeepsItsLineWhenTheReadingMovesItsBox() = runBlocking<Unit> {
        settings.setSeamsEnabled(true)
        val pages = chapter(2, pictures = true)
        val host = pages[0]
        val below = pages[1]
        val tight = IntRect(10, 10, 60, 40)
        val id = unitId(host, tight)
        val stages = SeamStages().apply { merges = tight }
        val translator = StudioTranslator(repo, stages, Loader, WorkingResolver, settings)
        fun plan(box: IntRect) = seams(
            host, below, box, cut = true, why = SeamAmbiguity.Why.CONTAINER_BOTH_SIDES,
            plannedHosts = setOf(host.id),
            plannedJoins = listOf(StudioTranslator.ChapterSeams.PlannedJoin(host.id, below.id, box)),
        )

        val first = plan(tight)
        translator.readPage(host, config(), read = true, seams = first, place = 0)
        translator.recordUnitNotAsked(pages, 0, host, config(), first)
        assertEquals("the merge left the unit unfinished", 1, repo.unfinishedSeams(host.chapterId))
        geometryLeftByThePass(host, tight)
        assertTrue("his press answered it", translator.retryUnit(host.id, id))
        assertEquals("and the chapter has nothing left to answer", 0, repo.unfinishedSeams(host.chapterId))

        // The run that follows reads the same page again, and its reader puts the same box two pixels over.
        val second = plan(IntRect(12, 12, 62, 42))
        translator.readPage(host, config(), read = true, seams = second, place = 0)
        assertNotNull("the unit he answered is not forgotten because its box moved", repo.seamRow(host.id, id))
        assertEquals(
            "and its line is still the one his press stored",
            "EN:ごめん", SeamLayers(repo.files).read(host.file).single { it.id == id }.target,
        )
        translator.recordUnitNotAsked(pages, 0, host, config(), second)
        assertEquals("the moved box does not put the same join back in the unfinished list", 0, repo.unfinishedSeams(host.chapterId))
        assertTrue("so the chapter is still clear to be written", repo.chapterIsClear(host.chapterId))
    }

    /**
     * A unit he accepted is still his answer when the reading moves its box.
     *
     * The row is filed under an id that carries the box, so asking for it by id asks about a box rather than about the
     * join: two pixels of movement and the run read his answer as no answer, cut the unit, asked for it and lettered a
     * line over the page he said to leave alone. The acceptance is looked up the way the stored line is - by the join.
     */
    @Test fun aUnitHeAcceptedIsStillHisAnswerWhenTheReadingMovesItsBox() = runBlocking<Unit> {
        settings.setSeamsEnabled(true)
        val pages = chapter(2, pictures = true)
        val host = pages[0]
        val below = pages[1]
        val tight = IntRect(10, 10, 60, 40)
        val id = unitId(host, tight)
        val stages = SeamStages().apply { merges = tight }
        val translator = StudioTranslator(repo, stages, Loader, WorkingResolver, settings)
        fun plan(box: IntRect) = seams(
            host, below, box, cut = true, why = SeamAmbiguity.Why.CONTAINER_BOTH_SIDES,
            plannedHosts = setOf(host.id),
            plannedJoins = listOf(StudioTranslator.ChapterSeams.PlannedJoin(host.id, below.id, box)),
        )

        val first = plan(tight)
        translator.readPage(host, config(), read = true, seams = first, place = 0)
        translator.recordUnitNotAsked(pages, 0, host, config(), first)
        assertEquals("the merge left the unit unfinished", 1, repo.unfinishedSeams(host.chapterId))
        // His answer: leave that join alone.
        repo.acceptSeam(repo.seamRow(host.id, id)!!.id)
        assertEquals("and the chapter has nothing left to answer", 0, repo.unfinishedSeams(host.chapterId))
        val lettered = SeamLayers(repo.files).read(host.file).size

        // The run that follows reads the same join with its box two pixels over.
        val second = plan(IntRect(12, 12, 62, 42))
        translator.readPage(host, config(), read = true, seams = second, place = 0)
        assertEquals(
            "nothing is lettered across a join he accepted, whatever box the reading gives it",
            lettered, SeamLayers(repo.files).read(host.file).size,
        )
        translator.recordUnitNotAsked(pages, 0, host, config(), second)
        assertEquals("the moved box does not put an answered join back in the list", 0, repo.unfinishedSeams(host.chapterId))
        assertTrue("so the chapter is still clear to be written", repo.chapterIsClear(host.chapterId))
    }

    /**
     * The unit's line is read from the page's own pixels, never from the canvas after it was cleaned.
     *
     * The crop the reader is handed and the crop a picture engine is sent are the same one, and it used to be cut from
     * the cleaned canvas - where the balloon's lettering has already been erased and inpainted. On a real chapter that
     * read zero letters on every unit with an extent, so every one of them was refused as "a line no balloon holds" and
     * the chapter never carried a single join.
     */
    @Test fun theUnitsLineIsReadFromThePagesOwnPixels() = runBlocking<Unit> {
        val pages = chapter(2, pictures = true)
        val host = pages[0]
        val below = pages[1]
        val tight = IntRect(10, 10, 60, 40)
        // A cleaner that paints the whole canvas one flat colour: the page's own pixels are black, so the pixel the
        // reader is handed says which of the two crops it came from.
        val paint = 0xFFFFFFFF.toInt()
        // The engine's own answer for the unit, so the page is not left unfinished for a call nothing answered: what is
        // being pinned here is where the reader's picture came from, not the reply.
        val stages = SeamStages(answer = Reading(text = "EN:ごめん", source = "ごめん")).apply {
            cleanPaints = paint
            blindToPaint = paint
        }
        val plan = seams(host, below, tight, cut = true, why = SeamAmbiguity.Why.CONTAINER_BOTH_SIDES)
        // The extent is the pass' own answer about the element, recorded on the plan: the unit's band and box become it.
        plan.plan.recordExtent(0, SeamAmbiguity.Extent(IntRect(0, 260, 200, 300), IntRect(0, 0, 200, 40)))

        val result = translator(stages).translatePage(host, config(), emptyList(), seams = plan, place = 0, nextPage = below)

        assertNotEquals("the reader was handed a picture, not the cleaner's flat colour", paint, stages.readPixel)
        assertFalse("the unit is not refused for reading no letters", result.unitMissing)
        val layer = SeamLayers(repo.files).read(host.file).singleOrNull()
        assertNotNull("the unit's line was stored, so its text was read", layer)
        assertEquals("and the line is the one the page carries", "EN:ごめん", layer!!.target)
        assertEquals("with the text the page's own pixels gave the reader", "ごめん", layer.source)
    }

    /** The page's own call, with a seam riding on it when it carries one. */
    private class SeamStages(
        private val cached: Boolean = false,
        private val answer: Reading? = null,
        /** What the local OCR answers for the unit's crop; empty is a crop it can read nothing in. */
        private val ocrText: String = "ごめん",
        /** The lines the detector reports for a region it finds: empty is a box with no lines, which is what it gave before. */
        private val detectedLines: List<TextLine> = emptyList(),
    ) : StudioStages {
        /** A region the page gives up to the unit, reported where the detector reports the ones it took. */
        var taken: TextRegion? = null
        /** The box the detector folded into a neighbouring region: the page keeps it and the unit is not asked. */
        var merges: IntRect? = null
        var seamCalls = 0
        /** How many calls carried a unit as a picture: the only thing a picture engine is asked for a unit with. */
        var seamJobs = 0
        /** The region the unit's own job carried: the one the translation was asked with, not only the cleaner's. */
        var seamRegion: TextRegion? = null
        var reads = 0
        val seamRegions = mutableListOf<Int>()
        var detects = 0
        /** What the cleaner paints the canvas it is given, when a test needs cleaning to change the pixels. */
        var cleanPaints: Int? = null
        /**
         * The bubbles the cleaner was handed, one list per call.
         *
         * The unit's canvas is cleaned as one balloon, so what the cleaner is given is the shape the clean is confined
         * to - the traced outline when the crop has a balloon's paper in it, the canvas's four corners when it does not.
         */
        val cleanedBubbles = mutableListOf<List<Bubble>>()
        /** The pixel the reader was handed, at the corner of the box it was asked about. */
        var readPixel: Int? = null
        /**
         * A colour the reader cannot read: a picture painted flat with it answers no letters at all.
         *
         * The reader a real page goes through answers what is on the picture, so a crop cut from a canvas the cleaner
         * painted flat reads as nothing - which is exactly what happened to every unit on a real chapter.
         */
        var blindToPaint: Int? = null
        val translatedTexts = mutableListOf<String>()

        override suspend fun detect(bitmap: Bitmap, cfg: TranslateConfig): List<TextRegion> {
            // A unit's canvas is detected by this same call, and it is not one of the chapter's pages: only a page
            // counts as a page read, which is what the counts in these tests are about.
            if (bitmap.height == 300) detects++
            val box = IntRect(10, 10, 90, 60)
            return listOf(TextRegion(bbox = box, kind = RegionKind.ENCLOSED, text = "ごめん", lines = detectedLines))
        }

        override suspend fun detectWithSeam(
            bitmap: Bitmap, cfg: TranslateConfig, ignore: List<IntRect>, seamBailedOut: MutableList<IntRect>?,
            seamAll: MutableList<TextRegion>?,
        ): List<TextRegion> {
            taken?.let { seamAll?.add(it) }
            // The detector folding the unit's box into a neighbouring region: the page keeps that region and the unit is
            // not sent, which is the answer the pass records as a merge.
            merges?.let { seamBailedOut?.add(it) }
            return detect(bitmap, cfg)
        }

        override suspend fun translate(
            bitmap: Bitmap, regions: List<TextRegion>, cfg: TranslateConfig, prior: List<ContextPair>, chapterId: Long?,
        ): TranslationPipeline.StudioTranslation {
            seamRegion = regions.firstOrNull { it.seam } ?: seamRegion
            regions.forEach { translatedTexts += it.text }
            return TranslationPipeline.StudioTranslation(regions, regions.map { "EN:" + it.text }, prior, fromCache = cached)
        }

        override suspend fun translateWithSeam(
            bitmap: Bitmap, regions: List<TextRegion>, cfg: TranslateConfig, prior: List<ContextPair>,
            chapterId: Long?, seam: SeamJob?,
        ): TranslationPipeline.StudioTranslation {
            seamCalls++
            if (seam != null) seamJobs++
            // The unit's region, whichever way the request carries it: an item of its own for a text engine, the job's for
            // a picture engine.
            seamRegion = regions.firstOrNull { it.seam } ?: seam?.region
            seamRegions += regions.size
            if (seam != null) {
                // The pipeline answers the unit's own deferred when the call returns. A page the cache answered sends no
                // item at all - that is the first call - and the call that carries the unit alone is a call like any
                // other: it answers what the engine answered.
                seam.result.complete(if (cached && seamCalls == 1) null else answer)
            }
            seamRegion = regions.firstOrNull { it.seam } ?: seamRegion
            regions.forEach { translatedTexts += it.text }
            return TranslationPipeline.StudioTranslation(regions, regions.map { "EN:" + it.text }, prior, fromCache = cached)
        }

        override suspend fun read(bitmap: Bitmap, rect: IntRect, cfg: TranslateConfig, kind: RegionKind): TextRegion {
            reads++
            val pixel = bitmap.getPixel(rect.left.coerceIn(0, bitmap.width - 1), rect.top.coerceIn(0, bitmap.height - 1))
            readPixel = pixel
            val text = if (blindToPaint != null && pixel == blindToPaint) "" else ocrText
            return TextRegion(bbox = rect, kind = kind, text = text)
        }

        override fun clean(bitmap: Bitmap, bubbles: List<Bubble>, strokes: List<BrushStroke>): Bitmap {
            cleanedBubbles += bubbles
            val paint = cleanPaints ?: return bitmap
            return Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888).apply { eraseColor(paint) }
        }
    }

    /** A page decoded from its file's text, at the size the row says. */
    private object Loader : PageLoader {
        override fun load(file: File, budgetPixels: Int) =
            LoadedPage(Bitmap.createBitmap(200, 300, Bitmap.Config.ARGB_8888), 1f)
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

    private object NoResolver : EngineResolver {
        override suspend fun resolveSelected(): EngineResolution = error("no engine in this test")
        override suspend fun resolve(id: EngineId): EngineResolution = error("no engine in this test")
    }
}
