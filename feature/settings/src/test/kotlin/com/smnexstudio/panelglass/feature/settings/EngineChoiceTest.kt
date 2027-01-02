package com.smnexstudio.panelglass.feature.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.EngineId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * The engine rows before the settings have been read.
 *
 * On the 0.10.4 device test the engine after an install was wrong twice over: a batch ran on GOOGLE because no batch
 * engine had ever been chosen, and every screen named GOOGLE for a frame first because [Settings]'s own default is
 * GOOGLE and the screens drew that default as if it were his pick. The batch itself is settled at startup (see
 * StartupTasksTest); this is the other half - the screen shows no choice at all until there is one to show.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class EngineChoiceTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val main = UnconfinedTestDispatcher()
    private val store = GatedDataStore()
    private lateinit var rig: SettingsRig

    @Before fun setUp() {
        Dispatchers.setMain(main)
        rig = SettingsRig(context, store)
    }

    @After fun tearDown() {
        rig.close()
        main.scheduler.runCurrent()
        main.scheduler.advanceUntilIdle()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        // As in SettingsViewModelTest: a scope the rig started can still come back to Main, and swapping Main back
        // before it does throws. Wait for every scope to finish first.
        runBlocking {
            var waited = 0L
            while (rig.anyRunning() && waited < 5_000L) {
                main.scheduler.runCurrent()
                shadowOf(android.os.Looper.getMainLooper()).idle()
                delay(2)
                waited += 2
            }
        }
        Dispatchers.resetMain()
    }

    @Test fun theRowHasNoChoiceUntilTheStoreAnswers() {
        val vm = rig.vm()
        // The default is there in the settings, and it is GOOGLE: a value, and not a choice.
        assertEquals(EngineId.GOOGLE, vm.settings.value.batchEngineId)
        assertNull("the batch row marks nothing before the read", vm.batchEngine.value)
        assertNull("and the browsing row neither", vm.browsingEngine.value)

        store.open(mapOf("readerEngineId" to EngineId.GEMINI.name))
        runBlocking {
            // One value per row, null until there is a real one: there is no second flow that could say "read" while the
            // value is still the default.
            val browsing = withTimeout(5_000) { vm.browsingEngine.first { it != null } }
            assertEquals("his own browsing engine, once the store answers", EngineId.GEMINI, browsing)
            // And an untouched choice answers with the stored default - now a value that was actually read.
            val batch = withTimeout(5_000) { vm.batchEngine.first { it != null } }
            assertEquals(EngineId.GOOGLE, batch)
        }
    }
}
