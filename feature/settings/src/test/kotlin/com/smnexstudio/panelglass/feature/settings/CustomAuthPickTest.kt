package com.smnexstudio.panelglass.feature.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.CustomAuth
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
 * The header a Custom AI entry's key travels in, as the sheet shows it and as he changes it.
 *
 * What the server's own answer taught is what the entry uses; a header he picks in the sheet is his answer about his own
 * gateway, so the test call sends it as it stands and asks the server nothing. A new key or a new address is a different
 * gateway, and there the question goes back to the server. Every request in this rig fails at once, so the probe and the
 * test call are counted rather than answered.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CustomAuthPickTest {
    private lateinit var rig: SettingsRig

    private val route = "https://api.openai.com/v1"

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

    private fun entry(auth: CustomAuth = CustomAuth.BEARER, manual: Boolean = false) =
        CustomAiEntry("c1", route, "my-model", 1, auth = auth, authManual = manual)

    private fun start(e: CustomAiEntry) = runBlocking { rig.settings.setCustomKeys(listOf(e)) }

    private suspend fun now() = rig.settings.current().customKeys.single()

    /** The view model writes on its own scope; the test waits on the store rather than on a job it does not hold. */
    private suspend fun await(what: String, until: suspend () -> Boolean) {
        val reached = withTimeoutOrNull(5_000) {
            while (!until()) delay(10)
            true
        }
        if (reached != true) throw AssertionError("timed out waiting for $what")
    }

    private suspend fun awaitResult(vm: SettingsViewModel, entryId: String) = withTimeout(5_000) {
        while (vm.customTest.value[entryId]?.running != false) delay(10)
        vm.customTest.value.getValue(entryId)
    }

    /** His pick is stored as his, and the test call sends it without asking the server which header it takes. */
    @Test
    fun aPickedHeaderIsSavedAndUsedAsItStands() = runBlocking {
        start(entry())
        val vm = rig.vm()
        vm.setCustomAuth("c1", CustomAuth.API_KEY)
        await("his pick to be saved") { now().auth == CustomAuth.API_KEY }
        assertTrue("his pick was not recorded as one", now().authManual)

        vm.testCustomEntry("c1", "sk-1", "my-model")
        awaitResult(vm, "c1")

        assertEquals("the test call changed the header he picked", CustomAuth.API_KEY, now().auth)
        assertEquals(
            "the server was asked which header it takes although he had already said: one request, not two",
            1, rig.attempted.size,
        )
    }

    /** With nothing picked, the entry's model list is asked first, and only then the test call itself goes out. */
    @Test
    fun anEntryNobodyPickedForIsAskedFirst() = runBlocking {
        start(entry())
        val vm = rig.vm()

        vm.testCustomEntry("c1", "sk-1", "my-model")
        awaitResult(vm, "c1")

        assertEquals("the probe did not go out before the test call", 2, rig.attempted.size)
        assertEquals("the entry's header changed although nothing was learned", CustomAuth.BEARER, now().auth)
    }

    /** Saving the same address again keeps the header he picked: a model edit is not a different gateway. */
    @Test
    fun savingTheSameAddressKeepsHisPick() = runBlocking {
        start(entry(auth = CustomAuth.API_KEY, manual = true))
        val vm = rig.vm()

        vm.saveCustomEntry("c1", null, "another-model", route)
        await("the entry to be saved again") { now().model == "another-model" }

        assertEquals("a save dropped the header he picked", CustomAuth.API_KEY, now().auth)
        assertTrue("a save forgot that the header was his pick", now().authManual)
    }

    /** A new key is a new account or a new gateway: the pick goes, and the next test call learns the header again. */
    @Test
    fun aNewKeyHandsTheQuestionBackToTheServer() = runBlocking {
        start(entry(auth = CustomAuth.API_KEY, manual = true))
        val vm = rig.vm()

        vm.saveCustomEntry("c1", "sk-new", "my-model", route)
        await("the new key to be saved") { now().auth == CustomAuth.BEARER }

        assertFalse("his pick survived a new key", now().authManual)
    }

    /**
     * A key that was sent and refused is not a missing key.
     *
     * The line said "needs an API key" for a 401 on a saved key, which is what a person reads as "the app lost my
     * key": the sheet shows the key as saved, and it is saved. Here the server refuses every header, so the line names
     * the header the key was refused in.
     */
    @Test
    fun aRefusedKeyIsNotCalledAMissingOne() = runBlocking {
        start(entry(auth = CustomAuth.BEARER, manual = true))
        val vm = rig.vm()
        rig.registry.setCustomKey("c1", "sk-1")
        val refused = 401 to """{"error":{"message":"bad key"}}"""
        // The test call, then the probe's three headers: all four refused.
        rig.replies += listOf(refused, 401 to "", 401 to "", 401 to "")

        vm.testCustomEntry("c1", null, "my-model")
        val state = awaitResult(vm, "c1")

        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals(context.getString(UiR.string.key_test_refused, "Bearer"), state.error)
        // And the server's own answer is there, so the reason is read from the server rather than guessed at.
        assertTrue("the status the server gave is missing: ${state.detail}", state.detail?.contains("HTTP 401") == true)
        assertTrue("the server's own message is missing: ${state.detail}", state.detail?.contains("bad key") == true)
    }

    /**
     * A header he picked that the server refuses is the one case that says the pick is wrong for this gateway: the
     * probe runs then, the header that answers is kept, and the test asks again with it.
     */
    @Test
    fun aRefusedPickHandsTheQuestionBackToTheServer() = runBlocking {
        start(entry(auth = CustomAuth.BEARER, manual = true))
        val vm = rig.vm()
        rig.registry.setCustomKey("c1", "sk-1")
        rig.replies += listOf(
            401 to """{"error":{"message":"bad header"}}""",
            401 to "",
            200 to """{"data":[{"id":"my-model"}]}""",
            200 to """{"choices":[{"message":{"content":"OK"}}]}""",
        )

        vm.testCustomEntry("c1", null, "my-model")
        val state = awaitResult(vm, "c1")

        assertNull("the test still failed after the server took another header", state.error)
        assertEquals(CustomAuth.X_API_KEY, now().auth)
        assertFalse("the header the server took was recorded as his own pick", now().authManual)
    }
}
