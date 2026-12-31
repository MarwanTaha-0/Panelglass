package com.smnexstudio.panelglass.core.data.studio

import com.smnexstudio.panelglass.core.model.IntRect
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * A page keeps its seam units beside its own layers: a unit survives a restart, a re-scan replaces it rather than
 * doubling it, and deleting the page's directory takes it along.
 */
class SeamLayersTest {

    @TempDir
    lateinit var root: File

    private fun layers() = SeamLayers(StudioFiles(root))

    private fun pageFile(): String {
        val rel = "pages/abc123/original.png"
        val file = File(root, rel)
        file.parentFile.mkdirs()
        file.writeText("page")
        return rel
    }

    private fun layer(id: String = "seam:7:10,20,30x40", target: String = "the cut line") = SeamLayer(
        id = id,
        box = listOf(10, 20, 30, 40),
        bandWidth = 800,
        bandRows = 128,
        seamRow = 64,
        abovePageHeight = 2000,
        source = "とぎれた",
        target = target,
    )

    @Test
    fun aUnitSurvivesARestart() {
        val page = pageFile()
        layers().write(page, layer())
        val read = layers().read(page)
        assertEquals(1, read.size)
        assertEquals("the cut line", read[0].target)
        assertEquals("とぎれた", read[0].source)
        assertEquals(listOf(10, 20, 30, 40), read[0].box)
        assertEquals(64, read[0].aboveRows, "the page above draws the band's rows up to the seam")
        assertEquals(64, read[0].belowRows, "and the page below draws the rest")
    }

    @Test
    fun theSameUnitWrittenTwiceIsOneFile() {
        val page = pageFile()
        layers().write(page, layer(target = "first"))
        layers().write(page, layer(target = "second"))
        val read = layers().read(page)
        assertEquals(1, read.size, "a re-scan replaces the unit it found again")
        assertEquals("second", read[0].target)
    }

    @Test
    fun theFileLivesBesideThePagesOwnLayers() {
        val page = pageFile()
        layers().write(page, layer())
        val dir = File(root, page).parentFile
        val names = dir.listFiles().orEmpty().map { it.name }
        assertTrue(names.any { it.startsWith("seam-") && it.endsWith(".json") }, "found: $names")
        assertTrue(names.none { it.endsWith(".tmp") }, "no temporary file is left behind")
    }

    @Test
    fun clearingAPageForgetsItsUnits() {
        val page = pageFile()
        layers().write(page, layer())
        layers().clear(page)
        assertTrue(layers().read(page).isEmpty())
    }

    @Test
    fun aBrokenFileIsNotAPageThatCannotBeExported() {
        val page = pageFile()
        layers().write(page, layer())
        File(root, SeamLayers.pathOf(page, "other")).writeText("{not json")
        assertEquals(1, layers().read(page).size, "the readable unit is still read")
    }

    @Test
    fun eachPageDrawsItsOwnHalfOfTheLine() {
        val straddling = layer().copy(box = listOf(10, 60, 30, 70))
        assertEquals(
            IntRect(10, 60, 30, 64), straddling.stripBox(),
            "the page above draws the rows up to the seam, at its bottom edge",
        )
        assertEquals(
            IntRect(10, 0, 30, 6), straddling.copy(role = SeamLayerRole.BELOW).stripBox(),
            "the page below draws the rows from the seam on, at its top edge",
        )
    }

    @Test
    fun aLineOnOneSideDrawsNothingOnTheOther() {
        val above = layer().copy(box = listOf(10, 20, 30, 40))
        assertEquals(IntRect(10, 20, 30, 40), above.stripBox())
        assertEquals(null, above.copy(role = SeamLayerRole.BELOW).stripBox(), "the lower page has no rows of this line")
    }

    @Test
    fun twoPagesKeepTheirOwnUnits() {
        val a = pageFile()
        val b = "pages/def456/original.png".also { File(root, it).parentFile.mkdirs(); File(root, it).writeText("page") }
        layers().write(a, layer(id = "seam:a"))
        layers().write(b, layer(id = "seam:b", target = "b's line"))
        assertEquals("the cut line", layers().read(a).single().target)
        assertEquals("b's line", layers().read(b).single().target)
    }
}
