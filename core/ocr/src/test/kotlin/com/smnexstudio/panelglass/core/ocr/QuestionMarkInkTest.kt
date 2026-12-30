package com.smnexstudio.panelglass.core.ocr

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The ink rule behind reading a trailing P as the question mark it is.
 *
 * The glyphs are drawn here rather than taken from a font, so the shapes the rule is judged on are the ones it names: a
 * shape with a separate dot, and a letter whose stem reaches the bottom of its box.
 */
class QuestionMarkInkTest {
    private val black = 0xFF000000.toInt()
    private val white = 0xFFFFFFFF.toInt()

    private fun looksLikeQuestionMark(rows: List<String>): Boolean {
        val height = rows.size
        val width = rows.first().length
        val argb = IntArray(width * height) { i -> if (rows[i / width][i % width] == '#') black else white }
        return QuestionMarkInk.looksLikeQuestionMark(argb, width, height)
    }

    /** A question mark: a bowl above, a gap, and a dot under the bowl. */
    private fun questionMark(width: Int = 21, height: Int = 28): MutableList<String> {
        val rows = MutableList(height) { CharArray(width) { '.' } }
        for (y in 0 until height / 2) for (x in 4 until width - 4) rows[y][x] = '#'
        for (y in height / 2 until height / 2 + 2) for (x in 4 until 8) rows[y][x] = '#'
        for (y in height - 5 until height) for (x in width / 2 - 2 until width / 2 + 2) rows[y][x] = '#'
        return rows.map { String(it) }.toMutableList()
    }

    /** The glyph with [pad] blank rows and columns around it, the way the recogniser's own box pads it. */
    private fun padded(rows: List<String>, pad: Int = 4): List<String> {
        val width = rows.first().length + 2 * pad
        val blank = ".".repeat(width)
        val side = ".".repeat(pad)
        return List(pad) { blank } + rows.map { side + it + side } + List(pad) { blank }
    }

    /** A P: a stem down the left edge, unbroken to the bottom, and a bowl at the top. */
    private fun letterP(width: Int = 21, height: Int = 28): List<String> {
        val rows = MutableList(height) { CharArray(width) { '.' } }
        for (y in 0 until height) for (x in 3 until 7) rows[y][x] = '#'
        for (y in 0 until height / 2) for (x in 7 until width - 6) rows[y][x] = '#'
        return rows.map { String(it) }
    }

    @Test fun aQuestionMarkIsReadAsOne() {
        assertTrue(looksLikeQuestionMark(questionMark()), "a shape with a separate dot under it was not a question mark")
    }

    @Test fun aRealPIsLeftAlone() {
        assertFalse(looksLikeQuestionMark(letterP()), "a letter whose stem reaches the bottom was read as a question mark")
    }

    @Test fun aDotThatTouchesTheShapeIsNotAQuestionMark() {
        val joined = questionMark()
        for (y in 19 until 28) joined[y] = "............####.....".padEnd(21, '.')
        assertFalse(looksLikeQuestionMark(joined), "a glyph whose dot runs on from the shape was read as a question mark")
    }

    @Test fun aMarkAtTheEdgeOfTheBoxIsNotADot() {
        val rows = questionMark()
        for (y in 23 until 28) rows[y] = "#".padEnd(21, '.')
        assertFalse(looksLikeQuestionMark(rows), "a mark at the left edge of the box was read as a question mark's dot")
    }

    /** ML Kit's box is padded around the ink, so the rule has to judge the glyph and not the padding. */
    @Test fun aGlyphInsideAPaddedBoxIsJudgedOnTheGlyph() {
        assertTrue(
            looksLikeQuestionMark(padded(questionMark())),
            "a question mark in a box with blank rows above and below it was not recognised",
        )
        assertFalse(
            looksLikeQuestionMark(padded(letterP())),
            "a P in a box with blank rows above and below it was read as a question mark",
        )
    }

    @Test fun aBoxWithNoInkIsNotAQuestionMark() {
        assertFalse(looksLikeQuestionMark(List(28) { ".".repeat(21) }), "an empty box was read as a question mark")
    }

    @Test fun aBoxTooSmallToJudgeIsNotAQuestionMark() {
        assertFalse(looksLikeQuestionMark(List(4) { "##" }), "a box too small to hold a glyph was judged")
    }

    /**
     * The balloon that was read as "LARGEP": the question mark at the end of "LARGE?" as it is drawn on the page, its ink
     * trimmed to the box ML Kit reported for the symbol. This is the case the rule exists for.
     */
    @Test fun theBalloonThatWasReadAsLargepIsAQuestionMark() {
        val glyph = listOf(
            ".......########......",
            "....##############...",
            "..#################..",
            ".######.....########.",
            "#####.........#######",
            "###............######",
            "#...............#####",
            ".................####",
            ".................####",
            "................#####",
            "................#####",
            "...............#####.",
            ".............######..",
            "...###############...",
            "..##############.....",
            "..##########.........",
            "..####...............",
            "..###................",
            "..###................",
            ".....................",
            ".....................",
            ".....................",
            ".....................",
            ".###.................",
            ".####................",
            ".###.................",
            ".###.................",
            "..#..................",
        )
        assertTrue(looksLikeQuestionMark(glyph), "the question mark the recogniser read as a P was not recognised as one")
    }
}
