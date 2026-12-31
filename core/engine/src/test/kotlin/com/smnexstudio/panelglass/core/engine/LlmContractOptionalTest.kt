package com.smnexstudio.panelglass.core.engine

import com.smnexstudio.panelglass.core.engine.llm.LlmContract
import com.smnexstudio.panelglass.core.model.EngineException
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.RegionItem
import com.smnexstudio.panelglass.core.model.RegionKind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

/**
 * The seam item is optional in the reply: it rides with a page without being part of it, so a model that misses it or
 * answers it twice must not cost the page another call. The page's own ids stay strict - that is the whole point of the
 * strict parse - and this pins the line between the two.
 */
class LlmContractOptionalTest {

    private val page = listOf(
        RegionItem(0, "img1", RegionKind.ENCLOSED, "こんにちは"),
        RegionItem(1, "img1", RegionKind.ENCLOSED, "ドン"),
    )
    private val withSeam = page + RegionItem(2, "seam-key", RegionKind.ENCLOSED, "")

    @Test
    fun theSeamItemRidesLastAndIsAnsweredWithThePage() {
        val raw = """[{"i":0,"text":"Hello"},{"i":1,"text":"BOOM"},{"i":2,"text":"the cut line"}]"""
        val out = LlmContract.parse(EngineId.GEMINI, raw, withSeam, optional = setOf(2))
        assertEquals(listOf("Hello", "BOOM", "the cut line"), out.map { it.text })
        assertEquals(listOf(0, 1, 2), out.map { it.i })
    }

    @Test
    fun aMissingSeamItemDoesNotInvalidateThePage() {
        val raw = """[{"i":0,"text":"Hello"},{"i":1,"text":"BOOM"}]"""
        val out = LlmContract.parse(EngineId.GEMINI, raw, withSeam, optional = setOf(2))
        assertEquals(listOf(0, 1), out.map { it.i }, "the page's own two items are the answer")
    }

    @Test
    fun aDuplicatedSeamItemIsDroppedNotFatal() {
        val raw = """[{"i":0,"text":"Hello"},{"i":1,"text":"BOOM"},{"i":2,"text":"first"},{"i":2,"text":"second"}]"""
        val out = LlmContract.parse(EngineId.GEMINI, raw, withSeam, optional = setOf(2))
        assertEquals(listOf(0, 1, 2), out.map { it.i })
        assertEquals("first", out.last().text, "the first answer is the one kept")
    }

    @Test
    fun aMissingPageItemIsStillMalformed() {
        val raw = """[{"i":0,"text":"Hello"},{"i":2,"text":"the cut line"}]"""
        assertThrows(EngineException::class.java) {
            LlmContract.parse(EngineId.GEMINI, raw, withSeam, optional = setOf(2))
        }
    }

    @Test
    fun aDuplicatedPageItemIsStillMalformed() {
        val raw = """[{"i":0,"text":"Hello"},{"i":0,"text":"again"},{"i":1,"text":"BOOM"}]"""
        assertThrows(EngineException::class.java) {
            LlmContract.parse(EngineId.GEMINI, raw, withSeam, optional = setOf(2))
        }
    }

    @Test
    fun theCompactFormTreatsTheSeamTheSameWay() {
        val raw = """{"0":"Hello","1":"BOOM"}"""
        val out = LlmContract.parse(EngineId.GEMINI, raw, withSeam, optional = setOf(2))
        assertEquals(listOf(0, 1), out.map { it.i })
        val full = LlmContract.parse(EngineId.GEMINI, """{"0":"Hello","1":"BOOM","2":"the cut line"}""", withSeam, optional = setOf(2))
        assertEquals(listOf(0, 1, 2), full.map { it.i })
    }

    @Test
    fun withNoOptionalIdsNothingIsForgiven() {
        val raw = """[{"i":0,"text":"Hello"},{"i":1,"text":"BOOM"}]"""
        assertThrows(EngineException::class.java) {
            LlmContract.parse(EngineId.GEMINI, raw, withSeam)
        }
    }
}
