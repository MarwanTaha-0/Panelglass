package com.smnexstudio.panelglass.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The font per text type: which kind of lettering gets which of the three choices.
 *
 * A balloon and a sound effect are different kinds of text, so a page drawn with one font for everything is a page
 * where at least two of them are wrong; the mapping is what keeps a caption from being lettered in a comic shout.
 */
class RoleFontsTest {

    private val chosen = RoleFonts(dialogue = "cat:tajawal", caption = "cat:almarai", sfx = "cat:rakkas")

    @Test
    fun `a caption box is drawn with the caption font`() {
        assertEquals("cat:almarai", chosen.forKind(RegionKind.CAPTION))
    }

    @Test
    fun `a sound effect is drawn with the sound effect font`() {
        assertEquals("cat:rakkas", chosen.forKind(RegionKind.SFX))
    }

    @Test
    fun `speech and free text are drawn with the dialogue font`() {
        assertEquals("cat:tajawal", chosen.forKind(RegionKind.ENCLOSED))
        assertEquals("cat:tajawal", chosen.forKind(RegionKind.FREE))
        assertEquals("cat:tajawal", chosen.forKind(RegionKind.IN_SCENE))
    }

    @Test
    fun `one font chosen for every type is used by every kind`() {
        val one = RoleFonts.single("cat:amiri")
        RegionKind.entries.forEach { assertEquals("cat:amiri", one.forKind(it)) }
    }

    @Test
    fun `no choice at all is auto, so the page is lettered as it was`() {
        val none = RoleFonts()
        assertTrue(none.isAuto)
        RegionKind.entries.forEach { assertNull(none.forKind(it)) }
    }
}
