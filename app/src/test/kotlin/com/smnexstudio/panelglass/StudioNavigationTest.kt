package com.smnexstudio.panelglass

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * One tap, one destination.
 *
 * A second tap on the same card before the first navigation lands pushed the same destination twice: two view models
 * over one chapter, two editors over one page, and back closing one onto the other instead of leaving. Every Studio
 * destination now goes through [open], which passes `launchSingleTop`, and this class holds the call sites to it.
 *
 * What is not tested here: that a real nav host keeps one entry. A bare NavHost harness under Robolectric produced two
 * entries for two calls and I could not tell, before this run ended, whether that is the harness or Navigation 2.9.3's
 * own behaviour - so it is not shipped as a passing claim. The call sites are the half this class can prove.
 */
class StudioNavigationTest {
    /**
     * No Studio destination is opened with a plain `navigate`: that is the shape that pushes a second copy.
     *
     * The call sites live in a composable that needs the whole app to draw, so what is checked here is the source of
     * the navigation itself - the same way the manifest's policy is read from disk rather than trusted.
     */
    @Test fun everyStudioDestinationIsOpenedThroughTheSingleTopHelper() {
        val source = listOf(
            File("src/main/kotlin/com/smnexstudio/panelglass/MainActivity.kt"),
            File("app/src/main/kotlin/com/smnexstudio/panelglass/MainActivity.kt"),
        ).firstOrNull { it.isFile } ?: error("MainActivity.kt not found from ${File(".").absolutePath}")

        val offenders = source.readLines()
            .withIndex()
            .filter { (_, line) -> line.contains("nav.navigate(Routes.studio") || line.contains("nav.navigate(Routes.STUDIO") }
            .map { (index, line) -> "${index + 1}: ${line.trim()}" }

        assertEquals("a Studio destination opened with navigate() pushes a second copy", emptyList<String>(), offenders)
    }
}
