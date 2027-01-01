package com.smnexstudio.panelglass.core.render

import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TextRegion
import com.smnexstudio.panelglass.core.ocr.raster.Raster
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

class TextEraserTest {
    private val eraser = TextEraser()

    private fun fill(r: Raster, rect: IntRect, color: Int) {
        for (y in rect.top until rect.bottom) for (x in rect.left until rect.right) r.set(x, y, color)
    }

    private fun glyphs(r: Raster, rect: IntRect, ink: Int) {
        var x = rect.left + 4
        while (x < rect.right - 4) { fill(r, IntRect(x, rect.top + 4, x + 3, rect.bottom - 4), ink); x += 8 }
    }

    private fun noisy(w: Int, h: Int, seed: Int = 7): Raster {
        val rnd = Random(seed)
        return Raster(w, h, IntArray(w * h) { Raster.rgb(rnd.nextInt(256), rnd.nextInt(256), rnd.nextInt(256)) })
    }

    /**
     * Seen on a phone (webtoon narration): light lettering in a thick black outline over dark art. Only the fill was
     * masked, and the outline stayed as black smudges under the translation. The mask now reaches the outline.
     */
    @Test
    fun outlinedLightLetteringLosesItsOutlineToo() {
        val navy = Raster.rgb(20, 25, 45)
        val crop = Raster.solid(320, 160, navy)
        val bbox = IntRect(40, 40, 280, 120)
        var x = bbox.left + 8
        while (x < bbox.right - 20) {
            fill(crop, IntRect(x - 6, bbox.top + 4, x + 12, bbox.bottom - 4), Raster.rgb(0, 0, 0))   // outline
            fill(crop, IntRect(x, bbox.top + 10, x + 6, bbox.bottom - 10), Raster.rgb(235, 235, 240)) // fill
            x += 30
        }
        val region = TextRegion(bbox = bbox, kind = RegionKind.FREE, text = "x", bgColor = navy, fgColor = Raster.rgb(235, 235, 240))
        val result = eraser.erase(crop, IntRect(0, 0, 320, 160), region)
        assertTrue(result.erased)
        var black = 0; var light = 0
        for (yy in 0 until 160) for (xx in 0 until 320) {
            val l = Raster.lum(result.raster[xx, yy])
            if (l < 12) black++
            if (l > 200) light++
        }
        assertEquals(0, light, "fill left")
        assertEquals(0, black, "outline left")
    }

    @Test
    fun theReachGrowsWithTheGlyph() {
        assertEquals(3, eraser.outlineReach(20f))
        assertEquals(7, eraser.outlineReach(93f))
        assertEquals(TextEraser.MAX_OUTLINE_PX, eraser.outlineReach(400f))
    }

    @Test
    fun enclosedBubbleGlyphsAreFilledWithBackground() {
        val white = Raster.rgb(255, 255, 255)
        val crop = Raster.solid(200, 100, white)
        val bbox = IntRect(30, 30, 170, 70)
        glyphs(crop, bbox, Raster.rgb(0, 0, 0))
        val region = TextRegion(bbox = bbox, kind = RegionKind.ENCLOSED, text = "x", bgColor = white, fgColor = Raster.rgb(0, 0, 0))
        val result = eraser.erase(crop, IntRect(0, 0, 200, 100), region)
        assertTrue(result.erased)
        assertEquals(EraseResult.Method.CONTAINER_FILL, result.method)
        var dark = 0
        for (y in bbox.top until bbox.bottom) for (x in bbox.left until bbox.right) if (Raster.lum(result.raster[x, y]) < 128) dark++
        assertEquals(0, dark)
    }

    /**
     * The failure seen on a real page: the text box fills the balloon, so a seed ring outside it lands on the
     * outline and the screentone beyond, the flood fills the outside, and the glyphs are never holes. The erase
     * must either remove the ink or say it did not — never report success over intact lettering.
     */
    @Test
    fun textBoxAsLargeAsTheBalloonStillErasesTheInk() {
        val white = Raster.rgb(255, 255, 255)
        val ink = Raster.rgb(0, 0, 0)
        val crop = noisy(220, 140, seed = 3) // busy art outside the balloon
        val balloon = IntRect(20, 14, 200, 126)
        fill(crop, balloon, ink)              // 4 px outline …
        fill(crop, balloon.inflate(-4), white) // … around a white interior
        val bbox = balloon.inflate(-6)         // the text box reaches to within 2 px of the outline
        glyphs(crop, bbox, ink)
        val region = TextRegion(bbox = bbox, kind = RegionKind.ENCLOSED, text = "x", bgColor = Raster.rgb(224, 224, 224), fgColor = ink)
        val result = eraser.erase(crop, IntRect(0, 0, 220, 140), region)
        var dark = 0
        for (y in bbox.top + 4 until bbox.bottom - 4) for (x in bbox.left + 4 until bbox.right - 4) if (Raster.lum(result.raster[x, y]) < 128) dark++
        assertTrue(result.erased, "interior seeds should let the container fill succeed here (${result.method})")
        assertEquals(0, dark, "erased=true must mean the lettering is gone (${result.method})")
    }

    /**
     * A bubble whose box reaches the page's bottom edge loses its last line too.
     *
     * Seen on a real page: the bubble sits at the very bottom, its last line of English lettering touches the last row,
     * and the crop's bottom border is therefore the page's own edge. Read as an ordinary crop border, the letter touching
     * it was classified as the balloon's outline, kept out of the holes, and never filled - a sliver of the source text
     * left on the page under the translation. The eraser is told the page's size, so the border it was padded to and the
     * edge of the page are two different things.
     */
    @Test
    fun aBubbleAtThePagesBottomEdgeLosesItsLastLine() {
        val white = Raster.rgb(255, 255, 255)
        val ink = Raster.rgb(0, 0, 0)
        val w = 200
        val h = 120
        val crop = Raster.solid(w, h, white)
        // The balloon's outline runs off the bottom of the page: its interior is the last rows of the image.
        fill(crop, IntRect(20, 20, 180, h), ink)
        fill(crop, IntRect(24, 24, 176, h), white)
        // One line of lettering whose glyphs touch the very last row.
        fill(crop, IntRect(40, h - 12, 160, h), ink)
        val bbox = IntRect(40, h - 12, 160, h)
        val region = TextRegion(bbox = bbox, kind = RegionKind.ENCLOSED, text = "x", bgColor = white, fgColor = ink)
        val page = IntRect(0, 0, w, h)

        val told = eraser.erase(crop, page, region, pageWidth = w, pageHeight = h)
        assertTrue(told.erased, "the fill ran (${told.method})")
        var darkAtEdge = 0
        for (x in 40 until 160) if (Raster.lum(told.raster[x, h - 1]) < 128) darkAtEdge++
        assertEquals(0, darkAtEdge, "the last row is paper, not the line's last sliver")

        // The same crop without the page's size is the old reading: the border is a border, and the line stays. This is
        // the behaviour the page size exists to end, kept here so a change to it is visible.
        val untold = eraser.erase(crop, page, region)
        var darkWithout = 0
        for (x in 40 until 160) if (Raster.lum(untold.raster[x, h - 1]) < 128) darkWithout++
        assertTrue(darkWithout > 0, "without the page's size the sliver stays: $darkWithout")
    }

    @Test
    fun freeTextWithBrightHaloUsesHaloFill() {
        val crop = noisy(200, 100)
        val white = Raster.rgb(250, 250, 250)
        fill(crop, IntRect(20, 20, 180, 80), white)          // the artist's flat halo
        val bbox = IntRect(40, 35, 160, 65)
        glyphs(crop, bbox, Raster.rgb(10, 10, 10))
        val region = TextRegion(bbox = bbox, kind = RegionKind.FREE, text = "x", bgColor = white, fgColor = Raster.rgb(10, 10, 10))
        val result = eraser.erase(crop, IntRect(0, 0, 200, 100), region)
        assertTrue(result.erased)
        assertEquals(EraseResult.Method.HALO_FILL, result.method)
        var dark = 0
        for (y in bbox.top until bbox.bottom) for (x in bbox.left until bbox.right) if (Raster.lum(result.raster[x, y]) < 128) dark++
        assertEquals(0, dark)
    }

    /** The gate is mandatory: on high-frequency art the ray inpainter smears, and the erase must be rejected. */
    @Test
    fun smearedInpaintingOverBusyArtIsRejected() {
        val crop = noisy(200, 100)
        val bbox = IntRect(40, 35, 160, 65)
        glyphs(crop, bbox, Raster.rgb(0, 0, 0))
        val region = TextRegion(bbox = bbox, kind = RegionKind.FREE, text = "x", bgColor = Raster.rgb(128, 128, 128), fgColor = Raster.rgb(0, 0, 0))
        val result = eraser.erase(crop, IntRect(0, 0, 200, 100), region)
        assertFalse(result.erased)
        assertEquals(EraseResult.Method.REJECTED_SMEAR, result.method)
        // Untouched pixels come back so the renderer can overlay with an outline instead.
        assertTrue(result.raster.argb.contentEquals(crop.argb))
    }

    @Test
    fun inpaintingOnSmoothGradientIsAccepted() {
        val crop = Raster(200, 100, IntArray(200 * 100) { i -> val x = i % 200; Raster.rgb(60 + x / 2, 80 + x / 3, 120 + x / 4) })
        val bbox = IntRect(40, 35, 160, 65)
        glyphs(crop, bbox, Raster.rgb(0, 0, 0))
        val region = TextRegion(bbox = bbox, kind = RegionKind.FREE, text = "x", bgColor = Raster.rgb(110, 110, 140), fgColor = Raster.rgb(0, 0, 0))
        val result = eraser.erase(crop, IntRect(0, 0, 200, 100), region)
        assertTrue(result.erased)
        assertEquals(EraseResult.Method.INPAINT, result.method)
        var dark = 0
        for (y in bbox.top until bbox.bottom) for (x in bbox.left until bbox.right) if (Raster.lum(result.raster[x, y]) < 40) dark++
        assertEquals(0, dark)
    }

    @Test
    fun maskGeometryRecoversRotation() {
        val m = com.smnexstudio.panelglass.core.model.GlyphMask.empty(0, 0, 200, 200)
        // A thick diagonal bar at 45°.
        for (t in 20 until 180) for (d in -6..6) { val x = t; val y = t + d; if (y in 0 until 200) m.set(x, y, true) }
        val g = MaskGeometry.of(m)!!
        assertTrue(kotlin.math.abs(g.angleDeg - 45f) < 3f, "angle was ${g.angleDeg}")
        assertTrue(g.length > g.thickness * 5)
        assertFalse(g.isCurved)
    }
}
