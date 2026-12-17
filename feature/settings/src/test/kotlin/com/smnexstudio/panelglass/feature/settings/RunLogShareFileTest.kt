package com.smnexstudio.panelglass.feature.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * One file, one name, overwritten: nothing accumulates in the app. The rule is his, and the folder is where a mistake
 * would show as a file per share, growing with every run.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RunLogShareFileTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun inFolder() = File(context.filesDir, "logs").listFiles()?.map { it.name }?.sorted() ?: emptyList()

    @Test fun everyShareWritesTheSameFileOverItself() {
        val first = RunLogShare.write(context, "first")
        val second = RunLogShare.write(context, "second")
        assertEquals("the same file, not a new one", first.absolutePath, second.absolutePath)
        assertEquals("second", second.readText())
        assertEquals(listOf(RunLogShare.FILE_NAME), inFolder())
    }

    @Test fun aFileFromAnOlderNameIsClearedAwayRatherThanLeftBesideIt() {
        File(context.filesDir, "logs").mkdirs()
        File(context.filesDir, "logs/panelglass-run-2026-12-16-0645.txt").writeText("old")
        File(context.filesDir, "logs/something-else.txt").writeText("not ours")
        RunLogShare.write(context, "new")
        assertEquals(
            "the run log is one file, and a file that is not one is left alone",
            listOf(RunLogShare.FILE_NAME, "something-else.txt"),
            inFolder(),
        )
    }
}
