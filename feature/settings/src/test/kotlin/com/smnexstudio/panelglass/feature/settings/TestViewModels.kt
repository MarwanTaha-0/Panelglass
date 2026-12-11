package com.smnexstudio.panelglass.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore

/**
 * Holds view models built by hand in a store, so a test can clear them (cancelling their scopes) before it closes the
 * database they read: a scope left running would query a closed database and fail a later test.
 */
internal class TestViewModels {
    private val store = ViewModelStore()
    private val kept = mutableListOf<ViewModel>()
    private var n = 0

    fun <T : ViewModel> keep(vm: T): T {
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <V : ViewModel> create(modelClass: Class<V>): V = vm as V
        }
        val vm = ViewModelProvider(store, factory)["vm" + n++, vm.javaClass]
        // The scope is created here, while the view model is alive: after clear() it is cancelled, and asking a cleared
        // view model for it would build a second one that nobody cancels.
        vm.viewModelScope
        kept += vm
        return vm
    }

    fun clear() = store.clear()

    /**
     * Whether a scope this rig handed out is still running.
     *
     * Clearing cancels them, but a cancellation is not an end: a coroutine suspended on a background dispatcher still
     * has to come back to Main to finish, and if Main is swapped back to the real one before it does, the swap throws
     * "Dispatchers.Main is used concurrently with setting it". Waiting on these is what makes the swap safe.
     */
    fun anyRunning(): Boolean = kept.any { vm ->
        // Completion, not cancellation: a cancelled coroutine suspended on a background dispatcher is no longer active,
        // and it still has to come back to Main to finish. Asking isActive let the wait end while one was on its way,
        // and the swap to the real Main then threw "Dispatchers.Main is used concurrently with setting it".
        vm.viewModelScope.coroutineContext[Job]?.isCompleted == false
    }
}
