package com.smnexstudio.panelglass.core.data.repo

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.studio.SeamLayer
import com.smnexstudio.panelglass.core.data.studio.SeamLayerRole
import com.smnexstudio.panelglass.core.data.studio.SeamLayers
import com.smnexstudio.panelglass.core.data.studio.StudioFiles
import com.smnexstudio.panelglass.core.model.Bubble
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.Pt
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.StudioPage
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * The line a page carries across a join, filed with the chapter's own lines.
 *
 * A unit's line is not a bubble: the page gave its box up and the line is stored beside the page as the layer the export
 * draws. The glossary is the series' memory of what the app translated, so the line a join introduced has to reach it,
 * at the place in the chapter the reader met it - and once, though two pages carry it for drawing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SeamLineInTheGlossaryTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val root = File(context.cacheDir, "seam-glossary-test")
    private lateinit var db: PanelglassDb
    private lateinit var repo: StudioRepository

    @Before fun setUp() {
        root.deleteRecursively()
        root.mkdirs()
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        repo = StudioRepository(db, StudioFiles(root))
    }

    @After fun tearDown() = db.close()

    /** A chapter of [pages] pages, each with its own directory, so a unit can be stored beside it. */
    private suspend fun chapter(pages: Int): Pair<Long, Long> {
        val made = (1..pages).map { n ->
            val (rel, dir) = repo.files.newPageDir()
            File(dir, "original.png").writeText("page-$n")
            StudioPage(chapterId = 0, index = n - 1, file = "$rel/original.png", width = 100, height = 150)
        }
        val manga = Manga(title = "Seam", srcLang = Lang.JA, tgtLang = Lang.EN)
        val id = repo.import(ImportTarget.NewManga(manga, Chapter(mangaId = 0, number = 1f)), made)
        return repo.getChapter(id)!!.mangaId to id
    }

    private suspend fun bubble(page: StudioPage, order: Int, source: String, target: String) {
        db.studio().insertBubbles(
            listOf(
                Bubble(
                    pageId = page.id, order = order, kind = RegionKind.ENCLOSED,
                    polygon = listOf(Pt(0f, 0f), Pt(10f, 0f), Pt(10f, 10f), Pt(0f, 10f)),
                    sourceText = source, translatedText = target,
                ),
            ),
        )
    }

    private fun unit(page: StudioPage, role: SeamLayerRole, source: String, target: String) {
        SeamLayers(repo.files).write(
            page.file,
            SeamLayer(
                id = "seam:1:0,0,10x10", box = listOf(0, 0, 10, 10), bandWidth = 100, bandRows = 20, seamRow = 10,
                abovePageHeight = 150, source = source, target = target, role = role, tgt = Lang.EN.code,
            ),
        )
    }

    /** A page's own line, then the line the join carried: the order the reader met them in. */
    @Test fun theUnitsLineIsFiledAtTheEndOfItsPage() = runBlocking<Unit> {
        val (mangaId, chapterId) = chapter(pages = 2)
        val pages = repo.pageList(chapterId)
        bubble(pages[0], 0, "A", "a")
        bubble(pages[1], 0, "C", "c")
        unit(pages[0], SeamLayerRole.ABOVE, "B", "b")
        // The page below carries the same line so it can draw its half: it is one line, not two.
        unit(pages[1], SeamLayerRole.BELOW, "B", "b")

        repo.captureLines(chapterId)

        val filed = repo.glossaryLines(mangaId, limit = 10).map { it.source }
        assertEquals(listOf("A", "B", "C"), filed)
    }

    /** A page whose only line is the unit's still files it: a join that introduced a name is in the glossary. */
    @Test fun aPageWithNothingButItsUnitStillFilesTheLine() = runBlocking<Unit> {
        val (mangaId, chapterId) = chapter(pages = 2)
        val pages = repo.pageList(chapterId)
        bubble(pages[0], 0, "A", "a")
        unit(pages[1], SeamLayerRole.ABOVE, "Z", "z")

        repo.captureLines(chapterId)

        assertEquals(listOf("A", "Z"), repo.glossaryLines(mangaId, limit = 10).map { it.source })
    }
}
