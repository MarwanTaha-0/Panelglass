package com.smnexstudio.panelglass.feature.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.EngineTarget
import com.smnexstudio.panelglass.core.model.Settings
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
import org.junit.Assert.assertFalse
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

    @Test fun nothingIsChosenWhileTheStoreHasNotAnswered() {
        assertNull("the batch row marks nothing before the read", chosenEngine(Settings(), EngineTarget.BATCHES, read = false))
        assertNull("the browsing row marks nothing before the read", chosenEngine(Settings(), EngineTarget.BROWSING, read = false))
        // Not even the engine he really picked: before the read the screen cannot know it, so it must not name one.
        assertNull(
            "a stored choice is not drawn before it has been read",
            chosenEngine(Settings().copy(batchEngineId = EngineId.CUSTOM), EngineTarget.BATCHES, read = false),
        )
    }

    @Test fun theStoredChoiceIsMarkedOnceItIsKnown() {
        assertEquals(
            EngineId.CUSTOM,
            chosenEngine(Settings().copy(batchEngineId = EngineId.CUSTOM), EngineTarget.BATCHES, read = true),
        )
        assertEquals(
            EngineId.GEMINI,
            chosenEngine(Settings().copy(readerEngineId = EngineId.GEMINI), EngineTarget.BROWSING, read = true),
        )
        // Read and untouched: the default is the answer then, and it is shown.
        assertEquals(EngineId.GOOGLE, chosenEngine(Settings(), EngineTarget.BATCHES, read = true))
    }

    @Test fun theScreenMarksNothingUntilTheReadLands() {
        val vm = rig.vm()
        // The value the rows used to draw from is already there, and it is GOOGLE: the default, not a choice.
        assertEquals(EngineId.GOOGLE, vm.settings.value.batchEngineId)
        assertFalse("the store has not answered yet", vm.settingsRead.value)
        assertNull(chosenEngine(vm.settings.value, EngineTarget.BATCHES, vm.settingsRead.value))

        store.open()
        runBlocking {
            withTimeout(5_000) { vm.settingsRead.first { it } }
            // A choice made after the read reaches the row as it is: this is the value the flash used to arrive at.
            rig.settings.setEngine(EngineTarget.BATCHES, EngineId.CUSTOM)
            val chosen = withTimeout(5_000) { vm.settings.first { it.batchEngineId == EngineId.CUSTOM } }
            assertEquals(EngineId.CUSTOM, chosenEngine(chosen, EngineTarget.BATCHES, vm.settingsRead.value))
        }
    }
}
