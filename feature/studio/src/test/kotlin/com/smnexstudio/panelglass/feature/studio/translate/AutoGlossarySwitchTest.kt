package com.smnexstudio.panelglass.feature.studio.translate

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The switch that stops the automatic glossary: what a finished chapter is allowed to start.
 *
 * Off, no build runs by itself however much there is to read. On, it runs when the build has something new. The Studio's
 * own press is not this decision and is never gated by it.
 */
class AutoGlossarySwitchTest {
    @Test
    fun withTheSwitchOffAFinishedChapterStartsNoBuild() {
        assertFalse(buildsGlossaryAutomatically(autoGlossary = false, worthBuilding = true))
    }

    @Test
    fun withTheSwitchOnAFinishedChapterBuildsWhenThereIsSomethingNew() {
        assertTrue(buildsGlossaryAutomatically(autoGlossary = true, worthBuilding = true))
        assertFalse(
            buildsGlossaryAutomatically(autoGlossary = true, worthBuilding = false),
            "a quiet library was read again",
        )
    }
}
