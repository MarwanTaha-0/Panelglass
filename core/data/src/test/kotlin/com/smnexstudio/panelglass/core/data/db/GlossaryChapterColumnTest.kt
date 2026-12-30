package com.smnexstudio.panelglass.core.data.db

import com.smnexstudio.panelglass.core.model.AutoGlossary
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The chapter list a glossary row keeps, as the column really holds it.
 *
 * A damaged value has to come back as "unreadable" and not as an empty list: empty means no chapter has been counted yet,
 * and a damaged column read that way would count every chapter of the series over again.
 */
class GlossaryChapterColumnTest {
    private val column = StudioConverters()

    @Test fun theChaptersSurviveTheColumn() {
        assertEquals(listOf("12", "13"), column.textToChapters(column.chaptersToText(listOf("12", "13"))))
        assertEquals(listOf("12"), column.textToChapters(column.chaptersToText(listOf("12"))))
    }

    @Test fun nothingCountedYetIsAnEmptyList() {
        assertEquals(emptyList<String>(), column.textToChapters(column.chaptersToText(emptyList())))
        assertEquals(emptyList<String>(), column.textToChapters(""))
    }

    @Test fun theUpgradeMarkIsReadAsTheMark() {
        assertEquals(listOf(AutoGlossary.NEVER_RECORDED), column.textToChapters(column.chaptersToText(listOf(AutoGlossary.NEVER_RECORDED))))
        assertEquals(listOf(AutoGlossary.NEVER_RECORDED), column.textToChapters("-1"))
    }

    @Test fun aDamagedValueIsUnreadableRatherThanEmpty() {
        assertEquals(listOf(AutoGlossary.UNKNOWN), column.textToChapters("12,not-a-chapter"))
        assertEquals(listOf(AutoGlossary.UNKNOWN), column.textToChapters("oops"))
    }
}
