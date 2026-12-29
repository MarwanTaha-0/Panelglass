package com.smnexstudio.panelglass.feature.settings

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.CustomEndpoint
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import kotlinx.coroutines.CompletableDeferred
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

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

    /**
     * Waits for [until], running the main looper as it waits.
     *
     * The save is a coroutine on the view model's scope, which resumes on the main looper: a Robolectric test owns that
     * looper, so without this the save stops at its first suspension - the entry is written by the IO dispatcher and the
     * probe after it is never reached. The probe itself runs on the app's scope and needs no looper, only time.
     */
    private fun await(what: String, until: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (until()) return
            Thread.sleep(10)
        }
        throw AssertionError("timed out waiting for $what (requests=${rig.attempted}, entry=${now().customKeys.singleOrNull()})")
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
     * The probe belongs to the app, not to the sheet.
     *
     * Save closes the sheet, and the walk it starts is a handful of requests that outlive it. Tied to the view model's
     * scope the probe was cancelled with the screen and wrote nothing, so the next page paid for the ladder again. Here
     * the view model is cleared while the probe's own request is still in flight, and the answer still lands.
     */
    @Test
    fun theProbeFinishesAndWritesAfterTheScreenIsGone() {
        val vm = rig.vm()
        val hold = CompletableDeferred<Unit>()
        rig.replies += 200 to zeroThought
        rig.holdRequests = hold

        vm.saveCustomEntry(null, "k", "alpha", route)
        await("the entry to be saved") { now().customKeys.isNotEmpty() }
        await("the probe's request to be in flight") {
            synchronized(rig.attempted) { rig.attempted.isNotEmpty() }
        }

        // The sheet is gone: the store clears every view model it handed out, which cancels their scopes.
        rig.cancelViewModels()
        hold.complete(Unit)

        await("the probe to write what it found after the screen was gone") {
            now().customKeys.singleOrNull()?.thinkingMode != null
        }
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
        // A first save is a new entry: an id the store does not hold yet is not an entry to edit, so the sheet passes
        // none and the entry's own id comes back from the save.
        vm.saveCustomEntry(null, "k", "alpha", route)
        await("the first probe to write what it found") { now().customKeys.any { it.thinkingMode != null } }
        val id = now().customKeys.single().id

        // A new model on the same entry: the save drops what the old model learned, and its probe has no answer to make
        // here (the rig is offline again), so nothing is written and the entry carries no result. Nothing is left to
        // answer with: the first save was a new entry, so it asked nothing for its shape, and a second queued answer
        // would be the new model's probe - the one this test needs to find no reply at all.
        synchronized(rig.replies) { rig.replies.clear() }
        vm.saveCustomEntry(id, null, "beta", route)

        await("the entry to carry the new model") { now().customKeys.single().model == "beta" }
        assertNull(
            "the old model's degree was left on the entry the new model is saved on",
            now().customKeys.single().thinkingMode,
        )
    }
}
