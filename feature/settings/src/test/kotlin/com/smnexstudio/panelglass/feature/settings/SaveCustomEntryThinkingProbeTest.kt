package com.smnexstudio.panelglass.feature.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.CustomEndpoint
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Saving a Custom AI key walks the thinking ladder then and there, not on the first page.
 *
 * The ladder is a handful of small requests, and walking it inside the first translation means a page pays for it. It
 * runs after the save has finished and nothing waits for it: a save that is held up by a probe would be a save that
 * fails on a network the key does not need. A probe that cannot be made writes nothing, so the page keeps the ladder as
 * its fallback, and a result written for one model is never read as the answer for another.
 */
@RunWith(RobolectricTestRunner::class)
class SaveCustomEntryThinkingProbeTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var rig: SettingsRig

    private val route = "https://one.example/v1"

    /** A reply that reports no reasoning at all: the degree the probe sent is the one that worked. */
    private val zeroThought =
        """{"choices":[{"message":{"content":"12:23"},"finish_reason":"stop"}],""" +
            """"usage":{"completion_tokens_details":{"reasoning_tokens":0}}}"""

    @Before fun setUp() { rig = SettingsRig(context) }
    @After fun tearDown() { rig.db.close() }

    private fun now() = kotlinx.coroutines.runBlocking { rig.settings.current() }

    private fun await(what: String, until: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            if (until()) return
            Thread.sleep(10)
        }
        throw AssertionError("timed out waiting for $what")
    }

    @Test
    fun savingAnEntryLaunchesTheProbeAfterTheSaveAndDoesNotWaitForIt() {
        val vm = rig.vm()
        kotlinx.coroutines.runBlocking { rig.settings.setCustomRoutePrefix(CustomEndpoint.normalize(route)!!, "models/") }
        // Two answers: the save may still ask the route for its shape - the view model's copy of the settings is not the
        // store the prefix was just written to - and the probe is the request after it.
        rig.replies += 200 to zeroThought
        rig.replies += 200 to zeroThought

        vm.saveCustomEntry(null, "k", "alpha", route)

        // The save is finished as soon as the entry is there, before anything has asked the server.
        await("the entry to be saved") { now().customKeys.isNotEmpty() }
        assertEquals("the entry was not stored as it was typed", "alpha", now().customKeys.single().model)
        await("the probe to write what it found") { now().customKeys.single().thinkingMode != null }
        assertTrue("nothing reached the server at all", rig.attempted.isNotEmpty())
    }

    /**
     * A result written for one model is never read as the answer for another.
     *
     * The save clears what the entry learned, and the probe writes only while the entry still has the model it asked
     * about. A model he typed after the first probe has its own probe, and until that one answers the entry has no
     * result at all, which is the state the page's own ladder is the fallback for.
     */
    @Test
    fun aResultForTheOldModelIsNotUsedByTheNewOne() {
        val vm = rig.vm()
        kotlinx.coroutines.runBlocking { rig.settings.setCustomRoutePrefix(CustomEndpoint.normalize(route)!!, "models/") }
        rig.replies += 200 to zeroThought
        rig.replies += 200 to zeroThought
        vm.saveCustomEntry("c1", "k", "alpha", route)
        await("the first probe to write what it found") { now().customKeys.any { it.thinkingMode != null } }

        // A new model on the same entry: the save drops what the old model learned, and its probe has no answer to make
        // here (the rig is offline again), so nothing is written and the entry carries no result.
        vm.saveCustomEntry("c1", null, "beta", route)

        await("the entry to carry the new model") { now().customKeys.single().model == "beta" }
        assertNull(
            "the old model's degree was left on the entry the new model is saved on",
            now().customKeys.single().thinkingMode,
        )
    }
}
