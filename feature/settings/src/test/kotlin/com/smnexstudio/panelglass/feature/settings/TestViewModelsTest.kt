package com.smnexstudio.panelglass.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The rig's wait has to be a fact, not a timeout.
 *
 * A cleared view model's scope is cancelled, but a coroutine suspended on a background dispatcher is not finished: it
 * still comes back to Main. Waiting on "is anything active" ended the wait while one was on its way, and the swap to the
 * real Main then threw the very error that wait was written to avoid.
 */
class TestViewModelsTest {
    private val main = UnconfinedTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(main)
    @After fun tearDown() {
        // A continuation already queued on the test dispatcher has to run before Main is swapped back:
        // otherwise it dispatches into a dispatcher being replaced and fails with "Dispatchers.Main is used
        // concurrently with setting it" (run 651). Repeated with a pause between, and without advancing
        // virtual time: advancing here would run work this test deliberately left pending.
        repeat(3) {
            main.scheduler.runCurrent()
            Thread.sleep(20)
        }
        Dispatchers.resetMain()
    }

    @Test
    fun aCancelledScopeThatHasNotFinishedStillCountsAsRunning() = runTest {
        val models = TestViewModels()
        val gate = CompletableDeferred<Unit>()
        val vm = object : ViewModel() {
            init {
                // The wait is not cancellable on purpose. A plain await() ends the moment clear() cancels the scope,
                // and on a loaded runner that happened before the assertion below could read the job: run 345 failed
                // here with "cancelled is not finished". The coroutine now stays suspended until the gate opens, which
                // is the state this test is about: cancelled, still on its way back to Main.
                viewModelScope.launch(Dispatchers.Default) { withContext(NonCancellable) { gate.await() } }
            }
        }
        models.keep(vm)
        models.clear()
        assertTrue("cancelled is not finished: it still has to come back to Main", models.anyRunning())
        gate.complete(Unit)
        // Stops the moment the coroutine has come back. `return@repeat` only ended the round it was in, so this loop
        // always ran all two hundred rounds - a second of sleeps - whether the state it waited for arrived or not.
        var rounds = 0
        while (rounds++ < 200) {
            main.scheduler.runCurrent()
            main.scheduler.advanceUntilIdle()
            if (!models.anyRunning()) break
            Thread.sleep(5)
        }
        assertFalse("finished is finished", models.anyRunning())
    }
}
