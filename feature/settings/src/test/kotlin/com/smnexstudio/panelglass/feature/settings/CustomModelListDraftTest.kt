package com.smnexstudio.panelglass.feature.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.ui.R as UiR
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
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
 * The model list of a Custom AI entry that has not been saved yet.
 *
 * The list exists so he can pick a model from it: asking him to type a model id before the list appears is the wrong way
 * round, and a sheet with a key and an address and no model is exactly the state it is opened in the first time. The
 * sheet hands the typed key and the typed address to the same call a saved entry uses, which asks the server with the
 * header it takes - learned first, since an entry that does not exist yet has taught nothing.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CustomModelListDraftTest {
    private lateinit var rig: SettingsRig

    @get:Rule val rules: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun before() {
            Dispatchers.setMain(UnconfinedTestDispatcher())
            rig = SettingsRig(ApplicationProvider.getApplicationContext())
        }

        override fun after() {
            rig.close()
            Dispatchers.resetMain()
        }
    })

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private val list = """{"data":[{"id":"grok-4-fast"},{"id":"grok-4"}]}"""

    private suspend fun awaitModels(vm: SettingsViewModel): ModelChoices = withTimeout(5_000) {
        var state: ModelChoices? = null
        while (state == null || state.loading || (state.models.isEmpty() && state.error == null)) {
            delay(10)
            state = vm.customModels.value[DRAFT_ENTRY]
        }
        state
    }

    /** A key, an address and no model: the list is asked for, with the header the server takes, and comes back. */
    @Test
    fun aNewEntryAsksItsServerForTheListBeforeItIsSaved() = runBlocking {
        val vm = rig.vm()
        // The header is learned first (the entry has taught nothing yet), then the list is read with it.
        rig.replies += listOf(200 to list, 200 to list)

        vm.loadCustomModels(null, "sk-1", "https://api.x.ai/v1")
        val state = awaitModels(vm)

        assertNull("the list came back with an error: ${state.error}", state.error)
        // Sorted by id as every custom list is (CustomOpenAiEngine.listModels), not in the server's own order.
        assertEquals(listOf("grok-4", "grok-4-fast"), state.models.map { it.id })
        assertEquals("the list was read twice for one entry", 2, rig.attempted.size)
        // Nothing was saved: a draft has no entry to write a cache for.
        assertTrue(rig.settings.current().customKeys.isEmpty())
    }

    /** With no key there is nothing to ask with, and the line says which key is missing. */
    @Test
    fun aNewEntryWithNoKeySaysWhichKey() = runBlocking {
        val vm = rig.vm()

        vm.loadCustomModels(null, null, "https://api.x.ai/v1")
        val state = awaitModels(vm)

        assertEquals(context.getString(UiR.string.key_models_error_key), state.error)
        assertEquals("a request went out with no key", 0, rig.attempted.size)
    }

    /** With no address there is no server to ask, and nothing is invented. */
    @Test
    fun aNewEntryWithNoAddressAsksNothing() = runBlocking {
        val vm = rig.vm()

        vm.loadCustomModels(null, "sk-1", "")
        val state = withTimeoutOrNull(300) {
            while (vm.customModels.value[DRAFT_ENTRY] == null) delay(10)
            vm.customModels.value[DRAFT_ENTRY]
        }

        assertNull("a state was written for a sheet with no address", state)
        assertEquals(0, rig.attempted.size)
    }
}
