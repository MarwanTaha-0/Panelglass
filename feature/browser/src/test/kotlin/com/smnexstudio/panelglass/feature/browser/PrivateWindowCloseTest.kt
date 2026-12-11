package com.smnexstudio.panelglass.feature.browser

import android.webkit.WebView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The order of a private close, which is the only thing that makes the erase work.
 *
 * A store reaches the cache and the history through the window's own WebView, and the close takes that WebView away. If
 * the reference is still there when the store runs, the store asks a destroyed instance: nothing clears, and the store
 * reports the surface as done. So the release has to come first, and this is what holds it first.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PrivateWindowCloseTest {

    /** A store that records the close it was part of; [fails] is what its erase leaves behind. */
    private class RecordingStore(
        private val order: MutableList<String>,
        private val fails: Set<WipeSurface> = emptySet(),
    ) : PrivateBrowserStore {
        override val isolated: Boolean = true
        override fun adopt(webView: WebView) = Unit
        override fun cookiesFor(url: String): String? = null
        override suspend fun recover(): Set<WipeSurface> = emptySet()
        override suspend fun open(): Set<WipeSurface> = emptySet()
        override suspend fun erase(): Set<WipeSurface> {
            order += "erase"
            return fails
        }
    }

    private val scope = CoroutineScope(UnconfinedTestDispatcher())

    @Test
    fun theWindowsWebViewIsLetGoBeforeTheStoreErases() {
        val order = mutableListOf<String>()
        closePrivateWindow(
            store = RecordingStore(order),
            releaseWebView = { order += "release" },
            scope = scope,
            forgetMarker = { order += "forget" },
        )
        assertEquals(listOf("release", "erase", "forget"), order)
    }

    /**
     * A surface the store could not clear means the wipe is still owed, so the marker stays and the next start finishes
     * it. Clearing the marker over a failed surface is how a cache outlives the window that made it.
     */
    @Test
    fun aCloseThatLeftASurfaceKeepsTheMarkerForTheNextStart() {
        val order = mutableListOf<String>()
        closePrivateWindow(
            store = RecordingStore(order, fails = setOf(WipeSurface.CACHE)),
            releaseWebView = { order += "release" },
            scope = scope,
            forgetMarker = { order += "forget" },
        )
        assertEquals(listOf("release", "erase"), order)
    }
}
