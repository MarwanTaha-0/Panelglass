package com.smnexstudio.panelglass.feature.browser

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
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
class WebBrowsingDataTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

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
