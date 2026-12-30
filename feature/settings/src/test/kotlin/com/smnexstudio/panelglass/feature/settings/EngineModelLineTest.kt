package com.smnexstudio.panelglass.feature.settings

import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.Settings
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The engine rows and the picker's Custom AI line name the key the app translates with.
 *
 * They read the engine-level mirror, and that mirror is written from the selected entry alone - so a sheet opened while
 * the list ticked Custom AI 13 answered with another key's model. He read it as "the key I picked is not the one
 * working"; the field the line read was simply not the one the choice belonged to.
 */
class EngineModelLineTest {
    private val two = Settings(
        customKeys = listOf(
            CustomAiEntry("c1", "https://one.example/v1", "gemini-3.1-flash-lite", 1),
            CustomAiEntry("c2", "https://two.example/v1", "nvidia/nemotron-3.5-super-vl-120b-a12b", 2),
        ),
        customSelectedId = "c2",
        // The mirror an older write left behind: what the line must not read.
        models = mapOf(EngineId.CUSTOM to "gemini-3.1-flash-lite"),
    )

    /** The bug he saw: the selected key is the second entry, and the line has to say so. */
    @Test
    fun theCustomLineNamesTheSelectedEntryAndNotTheMirror() {
        assertEquals("nvidia/nemotron-3.5-super-vl-120b-a12b", engineModelFor(two, EngineId.CUSTOM))
    }

    /** An entry with no model typed in is still named by something he can recognise. */
    @Test
    fun anEntryWithNoModelIsNamedByItsAddress() {
        val s = two.copy(
            customKeys = listOf(CustomAiEntry("c1", "https://one.example/v1", "", 1)),
            customSelectedId = "c1",
        )
        assertEquals("https://one.example/v1", engineModelFor(s, EngineId.CUSTOM))
    }

    /** Every other engine keeps its own stored model. */
    @Test
    fun anEngineThatIsNotCustomAiKeepsItsOwnModel() {
        assertEquals(two.modelFor(EngineId.GEMINI), engineModelFor(two, EngineId.GEMINI))
    }

    /** A selection whose entry has gone reads as the head of his order, which is what the app would use. */
    @Test
    fun aSelectionThatHasGoneFallsBackToTheHeadOfTheOrder() {
        assertEquals("gemini-3.1-flash-lite", engineModelFor(two.copy(customSelectedId = "gone"), EngineId.CUSTOM))
    }
}
