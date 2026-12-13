package com.smnexstudio.panelglass.feature.browser

import android.content.Context
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PrivateReaderHistoryTest {
    @Test fun aPrivatePageFinishDoesNotReplaceAnOlderOrdinaryVisitToTheSameAddress() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val main = UnconfinedTestDispatcher()
        Dispatchers.setMain(main)
        val rig = ReaderRig(context)
        try {
            val address = "https://google.com/"
            val normal = rig.vm()
            normal.attach(WebView(context), address)
            normal.onPageFinished(address, "Earlier ordinary visit")
            val before = runBlocking { rig.history.recent.first { it.isNotEmpty() } }
            assertEquals("Earlier ordinary visit", before.single().title)

            val private = rig.vm()
            private.attach(WebView(context), address, privateWindow = true)
            private.onPageFinished(address, "Private result")
            private.onPageFinished("https://google.com/search?q=private", "Another private result")
            main.scheduler.advanceUntilIdle()
            assertEquals(before, runBlocking { rig.history.recent.first() })
        } finally {
            rig.close()
            main.scheduler.advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }
}
