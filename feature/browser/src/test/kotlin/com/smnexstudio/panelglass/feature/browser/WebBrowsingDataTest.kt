package com.smnexstudio.panelglass.feature.browser

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * The number Settings › Storage shows beside its browsing row: the WebView's own files on the phone, and nothing else.
 *
 * A row that undercounts is the same defect as a row that is not there, so the walk is measured rather than trusted.
 * The profile directory and the cache directory are counted, and the translated pages cache - a directory of the app's
 * own, cleared by a different row - is not: counting it would make this row claim space it never frees.
 */
@RunWith(RobolectricTestRunner::class)
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class WebBrowsingDataTest {
    private val main = UnconfinedTestDispatcher()
    private val context: Context = ApplicationProvider.getApplicationContext()

    /**
     * The private window's profile is browsing data, and it is the one part of it the app-wide clears cannot reach.
     *
     * Its cookies, storage and cache live inside the profile, so a wipe that skipped the profile kept a private
     * session's cookies on the phone and left the number beside this row where it was. The delete is safe here in a way
     * the app-wide clears are not: the profile holds nothing of the user's own browsing.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun clearingBrowsingDataAlsoRemovesThePrivateWindowsProfile() = runBlocking<Unit> {
        // The store reaches the cache on the main thread, and Robolectric's paused looper would wait for a thread this
        // test is blocking.
        Dispatchers.setMain(main)
        try {
            var deleted = false
            val data = WebBrowsingData(context).apply { deletePrivateProfile = { deleted = true; true } }
            assertEquals("a wipe that removed everything reported a surface it did not clear", 0, data.erase())
            assertTrue("the private window's profile outlived a browsing-data wipe", deleted)
        } finally {
            // A continuation already queued on the test dispatcher has to run before Main is swapped back: otherwise it
            // dispatches into a dispatcher that is being replaced and fails with "Dispatchers.Main is used concurrently with
            // setting it", which is how run 651 failed two tests in the export view-model class. Repeated, with a pause
            // between, because a query still running on its own thread hands its result to Main after the first drain.
            // A mitigation with a stated limit, not a proof.
            repeat(3) {
                main.scheduler.runCurrent()
                main.scheduler.advanceUntilIdle()
                Thread.sleep(20)
            }
            Dispatchers.resetMain()
        }
    }

    @Test
    fun theWebViewFilesAreCountedAndTheAppSOwnCacheIsNot() = runBlocking<Unit> {
        val data = WebBrowsingData(context)
        // Whatever the rig's own app directory already holds is not this test's business; the difference is.
        val before = data.bytes()

        val app = requireNotNull(context.filesDir.parentFile)
        // The cookie database and one site's localStorage, both under the profile as the WebView writes them.
        val profile = File(app, "app_webview/Default").apply { mkdirs() }
        File(profile, "Cookies").writeBytes(ByteArray(1_500))
        File(profile, "Local Storage").mkdirs()
        File(profile, "Local Storage/000003.log").writeBytes(ByteArray(900))
        // The HTTP cache, in the app's cache directory.
        File(context.cacheDir, "WebView").mkdirs()
        File(context.cacheDir, "WebView/index").writeBytes(ByteArray(600))
        // Not browsing data: the translated pages, which have their own row and their own Clear.
        File(context.cacheDir, "patches").mkdirs()
        File(context.cacheDir, "patches/page.bin").writeBytes(ByteArray(4_096))

        assertEquals(3_000L, data.bytes() - before)
    }
}
