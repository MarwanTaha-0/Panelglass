package com.smnexstudio.panelglass.core.ocr.seam

import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TextRegion
import com.smnexstudio.panelglass.core.ocr.RegionClassifier
import com.smnexstudio.panelglass.core.ocr.raster.Raster
import com.smnexstudio.panelglass.core.ocr.raster.RasterPixelSource
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * What a "do not build the unit when sound effects are off and the crossing element is a sound effect" rule would do on
 * a generated corpus.
 *
 * This is a simulation: nothing here is wired into a run. It draws page pairs, asks the real classifier what kind each
 * element is, asks the real detector whether a unit exists, and counts what the rule would take away - and, more to the
 * point, what it would take away that is not a sound effect.
 *
 * The detector's own kind is the [RegionClassifier]'s: SFX needs the region's text to read like onomatopoeia and its
 * glyph size to be at least 3% of the page's shorter side, so a crossing element the reader could not read is never SFX.
 */
class SeamSfxCorpusTest {

    private val config = SeamConfig.PROVISIONAL
    private val classifier = RegionClassifier()

    private enum class Category(val label: String) {
        LIGHT_BUBBLE("light bubble"),
        DARK_BUBBLE("dark bubble"),
        LIGHT_SFX("light sfx"),
        DARK_SFX("dark sfx"),
        PANEL("panel"),
        GRADIENT("gradient"),
        SCREENTONE("screentone"),
    }

    private enum class Ink(val label: String) { ON_THE_ROW("on the row"), BETWEEN_LINES("between lines"), AWAY("away") }

    private class Case(val category: Category, val ink: Ink, val width: Int, val left: Int, val size: Int, val shift: Int)

    private class Tally {
        var cases = 0
        var units = 0
        var sfxClassified = 0
        var removed = 0
        var removedNotSfx = 0
        var sfxNotRemoved = 0
        var noRegion = 0
    }

    private fun cases(): List<Case> {
        val out = ArrayList<Case>()
        val inks = Ink.values()
        for (category in Category.values()) {
            for (ink in inks) {
                for ((width, left, size, shift) in listOf(
                    listOf(240, 40, 90, 0), listOf(240, 90, 60, 6), listOf(300, 60, 120, 0),
                    listOf(300, 150, 70, 9), listOf(360, 100, 150, 3), listOf(420, 200, 90, 12),
                    listOf(480, 60, 180, 5), listOf(480, 260, 100, 0), listOf(360, 20, 60, 8),
                    listOf(300, 20, 200, 2),
                )) {
                    out += Case(category, ink, width, left, size, shift)
                }
            }
        }
        return out
    }

    private fun argb(gray: Int): Int = (0xFF shl 24) or (gray shl 16) or (gray shl 8) or gray

    private fun page(width: Int, height: Int, fill: Int) = Raster(width, height, IntArray(width * height) { argb(fill) })

    private fun Raster.fill(x0: Int, y0: Int, x1: Int, y1: Int, gray: Int) {
        for (y in y0.coerceAtLeast(0) until y1.coerceAtMost(height)) {
            for (x in x0.coerceAtLeast(0) until x1.coerceAtMost(width)) set(x, y, argb(gray))
        }
    }

    /** Draws one page: the element, and the ink where the case says it goes. */
    private fun draw(category: Category, ink: Ink, width: Int, left: Int, size: Int, bottom: Boolean, shift: Int): Raster {
        val height = 200
        val raster = page(width, height, 250)
        val top = if (bottom) height - 90 else 10
        val elementTop = top
        val elementBottom = top + 80
        when (category) {
            Category.LIGHT_BUBBLE, Category.DARK_BUBBLE -> {
                val dark = category == Category.DARK_BUBBLE
                raster.fill(left - 3, elementTop - 3, left + size + 3, elementBottom + 3, 0)
                raster.fill(left, elementTop, left + size, elementBottom, if (dark) 40 else 255)
                val inkRows = when (ink) {
                    Ink.ON_THE_ROW -> if (bottom) 0..1 else height - 2..height - 1
                    Ink.BETWEEN_LINES -> if (bottom) 12..14 else height - 16..height - 14
                    Ink.AWAY -> if (bottom) 30..34 else height - 40..height - 36
                }
                raster.fill(left + 8 + shift, inkRows.first, left + size - 8 + shift, inkRows.last + 1, if (dark) 235 else 20)
            }
            Category.LIGHT_SFX, Category.DARK_SFX -> {
                val dark = category == Category.DARK_SFX
                raster.fill(left, elementTop, left + size, elementBottom, if (dark) 30 else 245)
                val inkRows = when (ink) {
                    Ink.ON_THE_ROW -> if (bottom) 0..3 else height - 4..height - 1
                    Ink.BETWEEN_LINES -> if (bottom) 12..18 else height - 20..height - 12
                    Ink.AWAY -> if (bottom) 40..50 else height - 60..height - 50
                }
                // A burst: thick strokes rather than one bar.
                var x = left + 6 + shift
                while (x < left + size - 6) {
                    raster.fill(x, inkRows.first, (x + 9).coerceAtMost(left + size), inkRows.last + 1, if (dark) 240 else 15)
                    x += 16
                }
            }
            Category.PANEL -> raster.fill(0, top, width, elementBottom, 30)
            Category.GRADIENT -> for (y in 0 until height) raster.fill(0, y, width, y + 1, (y * 255) / height)
            Category.SCREENTONE -> for (y in 0 until height) for (x in 0 until width) {
                if (((x / 4) + (y / 4)) % 2 == 0) raster.set(x, y, argb(40)) else raster.set(x, y, argb(240))
            }
        }
        return raster
    }

    /** The region a detector would hand on for the element this case drew, or null when nothing would be text. */
    private fun regionOf(case: Case, raster: Raster): TextRegion? {
        val height = raster.height
        if (case.category == Category.PANEL || case.category == Category.GRADIENT ||
            case.category == Category.SCREENTONE
        ) {
            return null
        }
        val top = 10
        val text = when (case.category) {
            Category.LIGHT_SFX, Category.DARK_SFX -> "ドドン"
            else -> "こんにちは世界です"
        }
        val box = IntRect(case.left, top, case.left + case.size, (top + 80).coerceAtMost(height))
        return TextRegion(bbox = box, kind = RegionKind.FREE, text = text)
    }

    private fun strip(raster: Raster, fromBottom: Boolean): EdgeImage {
        val rows = 64.coerceAtMost(raster.height)
        val top = if (fromBottom) raster.height - rows else 0
        val lum = IntArray(raster.width * rows) { i -> Raster.lum(raster[i % raster.width, top + i / raster.width]) }
        return EdgeImage(raster.width, rows, lum)
    }

    @Test
    fun whatTheRuleWouldRemoveOnAGeneratedCorpus() {
        val tallies = Category.values().associateWith { Tally() }
        var total = 0
        for (case in cases()) {
            total++
            val abovePage = draw(case.category, case.ink, case.width, case.left, case.size, bottom = false, shift = 0)
            val belowPage = draw(case.category, case.ink, case.width, case.left, case.size, bottom = true, shift = case.shift)
            val above = strip(abovePage, fromBottom = true)
            val below = strip(belowPage, fromBottom = false)
            val verdict = SeamDetector.compare(above, below, config, lines = oneLine)
            val unit = verdict.isCut
            val aboveRegion = regionOf(case, abovePage)
            val belowRegion = regionOf(case, belowPage)
            val kindAbove = aboveRegion?.let { classifier.classify(RasterPixelSource(abovePage), it).kind }
            val kindBelow = belowRegion?.let { classifier.classify(RasterPixelSource(belowPage), it).kind }
            val tally = tallies.getValue(case.category)
            tally.cases++
            if (aboveRegion == null && belowRegion == null) tally.noRegion++
            if (unit) tally.units++
            val sfx = kindAbove == RegionKind.SFX || kindBelow == RegionKind.SFX
            if (sfx) tally.sfxClassified++
            // The rule: sound effects off, and the element crossing the boundary is registered as one on either page.
            val removed = unit && sfx
            if (removed) {
                tally.removed++
                val isSfxCase = case.category == Category.LIGHT_SFX || case.category == Category.DARK_SFX
                if (!isSfxCase) tally.removedNotSfx++
            }
            val isSfxCase = case.category == Category.LIGHT_SFX || case.category == Category.DARK_SFX
            if (isSfxCase && !removed) tally.sfxNotRemoved++
        }
        println("category           cases  units  sfxKind  removed  removed-not-sfx  sfx-not-removed  no-region")
        for (category in Category.values()) {
            val t = tallies.getValue(category)
            println(
                "%-18s %5d %6d %8d %8d %16d %16d %10d".format(
                    category.label, t.cases, t.units, t.sfxClassified, t.removed, t.removedNotSfx, t.sfxNotRemoved, t.noRegion,
                ),
            )
        }
        val all = tallies.values
        println(
            "TOTAL cases=${all.sumOf { it.cases }} units=${all.sumOf { it.units }} sfxKind=${all.sumOf { it.sfxClassified }} " +
                "removed=${all.sumOf { it.removed }} removedNotSfx=${all.sumOf { it.removedNotSfx }} " +
                "sfxNotRemoved=${all.sumOf { it.sfxNotRemoved }}",
        )
        assertTrue(total >= 200, "the corpus is $total cases")
    }
}
