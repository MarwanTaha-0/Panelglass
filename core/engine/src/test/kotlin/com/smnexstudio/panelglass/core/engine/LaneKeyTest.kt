package com.smnexstudio.panelglass.core.engine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

/**
 * The glossary part of a lane key. A lane is one engine call, and the call carries one series' terms: two series that
 * differ only in their glossary must not share one, or each page is translated with the other's terms.
 */
class LaneKeyTest {
    @Test fun noGlossaryIsTheEmptyKey() {
        assertEquals("", BatchingTranslator.glossaryKey(emptyMap()))
    }

    @Test fun theSameTermsInAnotherOrderAreTheSameKey() {
        assertEquals(
            BatchingTranslator.glossaryKey(linkedMapOf("ルフィ" to "Luffy", "先輩" to "senpai")),
            BatchingTranslator.glossaryKey(linkedMapOf("先輩" to "senpai", "ルフィ" to "Luffy")),
        )
    }

    @Test fun anotherRenderingIsAnotherKey() {
        assertNotEquals(
            BatchingTranslator.glossaryKey(mapOf("ルフィ" to "Luffy")),
            BatchingTranslator.glossaryKey(mapOf("ルフィ" to "Ruffy")),
        )
    }

    @Test fun anotherTermIsAnotherKey() {
        assertNotEquals(
            BatchingTranslator.glossaryKey(mapOf("ルフィ" to "Luffy")),
            BatchingTranslator.glossaryKey(mapOf("ゾロ" to "Luffy")),
        )
    }
}
