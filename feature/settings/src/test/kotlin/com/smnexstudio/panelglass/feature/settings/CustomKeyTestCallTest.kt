package com.smnexstudio.panelglass.feature.settings

import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The test call on a key typed and not saved: it uses that key, it goes only to the address of the row it was typed in,
 * it saves nothing, it changes no selection, and its result lands on its own row and no other. Every request fails at
 * once in this rig, so nothing here reaches a provider and no real key is used.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CustomKeyTestCallTest {
    private lateinit var rig: SettingsRig

    @get:Rule val rules: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun before() {
            Dispatchers.setMain(UnconfinedTestDispatcher())
            rig = SettingsRig(ApplicationProvider.getApplicationContext())
            runBlocking {
                rig.settings.setCustomKeys(
                    listOf(
                        CustomAiEntry("c1", "https://api.openai.com/v1", "gpt-4.1-mini"),
                        CustomAiEntry("c2", "https://api.groq.com/openai/v1", "llama-3.3-70b"),
                    ),
                )
                rig.settings.setAutoSwitchCustomKeys(false)
                rig.settings.setCustomSelectedKey("c2")
            }
        }

        override fun after() {
            rig.close()
            Dispatchers.resetMain()
        }
    })

    private val typedKey = "sk-typed-not-saved-123"

    /** The call went to the row's own address, and the key it carried was the one typed, not a saved one. */
    @Test
    fun theTestCallGoesOnlyToTheRowsOwnAddress() = runBlocking {
        val vm = rig.vm()
        vm.testCustomEntry("c1", typedKey, "gpt-4.1-mini")
        awaitResult(vm, "c1")
        assertTrue("no request was made at all", rig.attempted.isNotEmpty())
        assertEquals(
            "the test call did not go to the row's own address, and only there",
            listOf("api.openai.com"), rig.attempted.distinct(),
        )
        // The typed key is what the request carried: the entry has no saved key at all.
        assertNull("the test call saved the typed key", rig.registry.customKey("c1"))
    }

    /** Testing writes nothing: no key saved, and the key in use is the one he had picked. */
    @Test
    fun testingSavesNothingAndChangesNoSelection() = runBlocking {
        val vm = rig.vm()
        val before = rig.settings.settings.first().customSelectedId
        vm.testCustomEntry("c1", typedKey, "gpt-4.1-mini")
        awaitResult(vm, "c1")
        assertNull("the typed key was written to the key store", rig.registry.customKey("c1"))
        assertEquals("the key in use changed", before, rig.settings.settings.first().customSelectedId)
    }

    /** Whatever the call produces is about its own row, and the key is not in it. */
    @Test
    fun theResultLandsOnItsOwnRowAndCarriesNoKey() = runBlocking {
        val vm = rig.vm()
        vm.testCustomEntry("c1", typedKey, "gpt-4.1-mini")
        val state = awaitResult(vm, "c1")
        assertNull("the result landed on another row too", vm.customTest.value["c2"])
        assertFalse("the row is still shown as running", state.running)
        val said = state.error ?: ""
        assertFalse("the failure line carries the key", said.contains(typedKey))
        assertFalse("the failure line carries part of the key", said.contains("sk-typed"))
    }

    /** Two rows cannot share one call: while c1 is running, a call for c2 starts on its own row. */
    @Test
    fun aCallInFlightDoesNotLandOnAnotherRow() = runBlocking {
        val vm = rig.vm()
        vm.testCustomEntry("c1", typedKey, "gpt-4.1-mini")
        vm.testCustomEntry("c2", "sk-other-456", "llama-3.3-70b")
        awaitResult(vm, "c1")
        awaitResult(vm, "c2")
        val hosts = rig.attempted.distinct().sorted()
        assertEquals("a call went to an address that was not its own", listOf("api.groq.com", "api.openai.com"), hosts)
    }

    /** A prefixed id from the server is shown bare, and a bare id is never made double-prefixed by the rule. */
    @Test
    fun aPrefixedModelIdIsShownBareOnlyOnceTheRouteHasTaughtItsShape() {
        // The label no longer strips a segment by name: a segment is hidden only when the route's own list taught it,
        // because the id itself is never edited without evidence (see RoutePrefix).
        assertEquals("models/gemini-3.6-flash", com.smnexstudio.panelglass.core.ui.modelLabel("models/gemini-3.6-flash"))
        assertEquals("gemini-3.6-flash", com.smnexstudio.panelglass.core.ui.modelLabel("models/gemini-3.6-flash", "models/"))
        assertEquals("gemini-3.6-flash", com.smnexstudio.panelglass.core.ui.modelLabel("  models/gemini-3.6-flash ", "models/"))
        assertEquals("gemini-3.6-flash", com.smnexstudio.panelglass.core.ui.modelLabel("gemini-3.6-flash", "models/"))
    }

    private suspend fun awaitResult(vm: SettingsViewModel, entryId: String) = withTimeout(5_000) {
        while (vm.customTest.value[entryId]?.running != false) delay(10)
        vm.customTest.value.getValue(entryId)
    }
}
