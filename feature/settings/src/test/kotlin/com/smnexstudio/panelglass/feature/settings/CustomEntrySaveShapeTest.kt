package com.smnexstudio.panelglass.feature.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.CustomAuth
import com.smnexstudio.panelglass.core.model.CustomEndpoint
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Saving a Custom AI entry stores the id in the form its route actually takes.
 *
 * The route's shape is learned from its own list, once, and kept. A route that has not taught one yet is asked at the
 * save, and the save goes ahead whatever the answer: the id is kept exactly as typed and the field says the shape is not
 * known yet. Nothing here blocks a save, and nothing guesses a shape.
 */
@RunWith(RobolectricTestRunner::class)
class CustomEntrySaveShapeTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var rig: SettingsRig

    private val route = "https://one.example/v1"

    @Before fun setUp() { rig = SettingsRig(context) }
    @After fun tearDown() { rig.db.close() }

    private fun await(what: String, until: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            if (until()) return
            Thread.sleep(10)
        }
        throw AssertionError("timed out waiting for $what")
    }

    @Test
    fun aCompatibleRouteKeepsTheIdEvenWhenTheShapeIsKnown() {
        val vm = rig.vm()
        runBlockingSet { rig.settings.setCustomRoutePrefix(CustomEndpoint.normalize(route)!!, "models/") }
        vm.saveCustomEntry(null, "k", "models/alpha", route)
        await("the entry to be saved") { now().customKeys.isNotEmpty() }

        // Nothing on a compatible route puts the segment back, so stripping it would change which model is called.
        assertEquals("models/alpha", now().customKeys.single().model)
        assertFalse("the field complained although the shape is known", vm.modelShapeUnknown.value)
    }

    @Test
    fun aRouteThatCannotBeAskedKeepsTheIdAsTypedAndSaysSo() {
        val vm = rig.vm()
        // The rig's HTTP layer is offline: the list cannot be read, which is the same answer as no key at all.
        vm.saveCustomEntry(null, "k", "models/alpha", route)
        await("the entry to be saved") { now().customKeys.isNotEmpty() }

        assertEquals("the id was changed without knowing the route's shape", "models/alpha", now().customKeys.single().model)
        assertTrue("the field does not say the shape is unknown", vm.modelShapeUnknown.value)
        assertTrue("a shape was stored from a list that was never read", now().customRoutePrefixes.isEmpty())
    }

    @Test
    fun aBareIdIsStoredExactlyAsTypedEvenWhenTheShapeIsUnknown() {
        val vm = rig.vm()
        vm.saveCustomEntry(null, "k", "alpha", route)
        await("the entry to be saved") { now().customKeys.isNotEmpty() }

        assertEquals("alpha", now().customKeys.single().model)
    }

    /**
     * A save keeps what the sheet had already settled on the entry.
     *
     * Both padlocks are written the moment they are pressed, so a save that rebuilt the entry from scratch wrote them
     * and lost them in the same breath: closing the sheet and opening it again showed them open. Everything the sheet
     * had settled - the two locks and what they pin, the shape, the thinking mechanism and its verdict, the marker
     * between a page's lines - survives a save now, and only what the save is about changes.
     */
    @Test
    fun aSaveKeepsWhatTheSheetHadAlreadySettled() {
        val vm = rig.vm()
        val base = CustomEndpoint.normalize(route)!!
        runBlockingSet {
            rig.settings.setCustomKeys(listOf(CustomAiEntry("c1", base, "alpha", 1)))
            rig.settings.setCustomAuthLocked("c1", true, CustomAuth.X_API_KEY)
            rig.settings.setCustomContractLocked("c1", true, "JSON_ONLY")
            rig.settings.setCustomThinkingMode("c1", "DISABLE|reasoning_effort=none", CustomAiEntry.THINKING_CONFIRMED)
            rig.settings.setCustomPairSeparator("c1", "||")
        }

        vm.saveCustomEntry("c1", null, "alpha", route)
        await("the save to finish") { now().customKeys.singleOrNull()?.model == "alpha" && now().customKeys.single().authLocked }

        val saved = now().customKeys.single()
        assertTrue("the header lock did not survive a save", saved.authLocked)
        assertEquals(CustomAuth.X_API_KEY, saved.auth)
        assertTrue("the shape lock did not survive a save", saved.contractLocked)
        assertEquals("JSON_ONLY", saved.contract)
        assertEquals("||", saved.pairSeparator)
        // What the app found about think-off is not his answer, and a save starts it over: see the test below.
        assertNull("a save kept what the app had learned about think-off", saved.thinkingMode)
        assertNull(saved.thinkingEvidence)
        assertFalse(saved.thinkingRefused)
    }

    /**
     * A new key opens the header lock and puts the header back to the default.
     *
     * Marwan's answer: the lock was his answer about that key, not about the entry. Everything else the sheet settled -
     * the shape lock, the shape, the thinking mechanism - is untouched by a key change.
     */
    @Test
    fun aNewKeyOpensTheHeaderLockAndGoesBackToBearer() {
        val vm = rig.vm()
        val base = CustomEndpoint.normalize(route)!!
        runBlockingSet {
            rig.settings.setCustomKeys(listOf(CustomAiEntry("c1", base, "alpha", 1)))
            rig.settings.setCustomAuthLocked("c1", true, CustomAuth.X_API_KEY)
            rig.settings.setCustomContractLocked("c1", true, "JSON_ONLY")
            rig.settings.setCustomThinkingMode("c1", "DISABLE|reasoning_effort=none", CustomAiEntry.THINKING_CONFIRMED)
        }

        vm.saveCustomEntry("c1", "new-key", "alpha", route)
        await("the key change to settle") { now().customKeys.singleOrNull()?.authLocked == false }

        val saved = now().customKeys.single()
        assertFalse("the header lock outlived the key it was made for", saved.authLocked)
        assertEquals(CustomAuth.BEARER, saved.auth)
        assertFalse("a header the app picked outlived the key it was picked for", saved.authManual)
        assertTrue("a key change cleared the shape lock", saved.contractLocked)
        assertEquals("JSON_ONLY", saved.contract)
        // A save starts think-off over, so what the app had learned is gone with it.
        assertNull("a save kept what the app had learned about think-off", saved.thinkingMode)
    }

    /**
     * A save starts think-off over: what the app had learned is cleared, and the entry is back in the state that probes.
     *
     * Marwan's call - the extra first page is fine. The state it must never be left in is the one that sends no field,
     * which is what a refused mark does: cleared, the entry has no result yet, and a call with no result walks the
     * ladder (CustomThinkingOffTest.anUnknownModelIsAskedSomethingAndLearns is the request half of this).
     */
    @Test
    fun aSaveStartsThinkOffOverAndLeavesNothingThatSendsNoField() {
        val vm = rig.vm()
        val base = CustomEndpoint.normalize(route)!!
        runBlockingSet {
            rig.settings.setCustomKeys(
                listOf(
                    CustomAiEntry(
                        "c1", base, "alpha", 1,
                        thinkingMode = CustomAiEntry.THINKING_REFUSED,
                        thinkingEvidence = CustomAiEntry.THINKING_CONFIRMED,
                        thinkingRefused = true,
                    ),
                ),
            )
            rig.settings.setCustomThinkingProfile("c1", "alpha", "DISABLE|reasoning_effort=none")
            rig.settings.setCustomThinkingProfile("c1", "beta", "still|DISABLE|reasoning_effort=none")
        }
        assertTrue("the refused mark was not stored", now().customKeys.single().thinkingRefused)

        vm.saveCustomEntry("c1", null, "alpha", route)
        await("the save to finish") { !now().customKeys.single().thinkingRefused }

        val saved = now().customKeys.single()
        assertNull("a refused mark outlived the save that was meant to clear it", saved.thinkingMode)
        assertNull(saved.thinkingEvidence)
        assertFalse("the entry is left in the state that sends no field", saved.thinkingRefused)
        assertNull("a learned degree outlived the save", profileOf("c1", "alpha"))
        assertNull("a learned degree outlived the save", profileOf("c1", "beta"))
    }

    /** What the app learned about one entry's model's think-off field, as the request path reads it. */
    private fun profileOf(entryId: String, model: String) =
        kotlinx.coroutines.runBlocking { rig.settings.customThinkingProfile(entryId, model) }

    /** The settings the repository holds right now. */
    private fun now() = kotlinx.coroutines.runBlocking { rig.settings.current() }

    /** The view model saves on its own scope; the rig has no dispatcher to drive, so the call runs on a real one. */
    private fun runBlockingSet(block: suspend () -> Unit) = kotlinx.coroutines.runBlocking { block() }
}
