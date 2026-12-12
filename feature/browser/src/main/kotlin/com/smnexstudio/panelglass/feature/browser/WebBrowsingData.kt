package com.smnexstudio.panelglass.feature.browser

import android.content.Context
import com.smnexstudio.panelglass.core.data.browser.BrowsingData
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

/**
 * Settings' way into the reader's WebView store: the private window's own wipe, over the app's jar instead of a
 * window's.
 *
 * `SharedBrowserStore` is the one place that knows which platform call empties which surface, and Settings must not
 * grow a second copy of that list. So nothing is cleared here: the store is handed the app and no live WebView, which
 * is the shape the parked private close already uses - the cache is reached through a throwaway WebView built for the
 * call, and the back/forward list has nothing to clear because it lives inside an instance that does not exist.
 *
 * No patch store is passed, so the wipe leaves the translated pages cache alone. Those pages are not browsing data: the
 * same screen counts them in their own row, and each one costs an engine call to make again, so a browsing wipe that
 * took them would charge the reader for a tap that never mentioned them.
 *
 * [bytes] measures where that data lives on the phone, which is the profile directory and the HTTP cache. A little of
 * what the profile holds is not per-site data - the GPU cache, the WebView's own preferences - and that stays when the
 * wipe runs, so the figure after a clear is what is left rather than a zero. It is still the only honest answer
 * available: the platform offers no size call for any of these surfaces, and a number that left them out is the defect
 * this row exists to fix.
 */
class WebBrowsingData @Inject constructor(
    @ApplicationContext private val context: Context,
) : BrowsingData {

    /**
     * The private window's own profile delete, overridable so a JVM test can watch it happen.
     *
     * A property rather than a constructor parameter: Dagger builds this class from its `@Inject` constructor, and a
     * Kotlin default value is not a binding, so a parameter carrying one leaves the app graph with nothing to inject.
     * Tests set it and production never does - the same seam the clock in the repositories uses.
     */
    internal var deletePrivateProfile: () -> Boolean = { PrivateBrowserStores.deletePrivateProfile() }

    /**
     * The surfaces that refused, counted: zero is a wipe that went all the way.
     *
     * The private window's profile is the one piece of browsing data no app-wide clear reaches: its cookies, its web
     * storage and its cache live inside the profile, so a wipe that skipped it kept a private session's cookies on the
     * phone and left this row's number where it was. Deleting it is safe in a way the app-wide clears are not - it holds
     * nothing of the user's own browsing - which is why it is the one delete that belongs here.
     */
    override suspend fun erase(): Int {
        var failed = SharedBrowserStore.real(context, patches = null).erase().size
        val deleted = runCatching { deletePrivateProfile() }.getOrDefault(false)
        if (!deleted && privateProfileOnDisk()) failed++
        return failed
    }

    /** Whether the private window's profile is still on the phone: the delete is only owed while it is. */
    private fun privateProfileOnDisk(): Boolean =
        context.applicationContext.filesDir.parentFile
            ?.let { File(it, "$PROFILE/${PrivateBrowserStores.PROFILE_NAME}") }
            ?.isDirectory == true

    /**
     * The WebView's own files, walked on a background thread: it is a directory tree, not a call.
     *
     * Three places, which is where Android System WebView writes what the wipe clears. The profile directory holds the
     * cookie database, localStorage, IndexedDB and the service workers; the app's cache directory holds the HTTP cache;
     * and the older WebView databases, still written by some builds, sit in `databases/` beside the profile. The
     * translated pages cache is a fourth directory and is deliberately not counted: it is the row under this one.
     */
    override suspend fun bytes(): Long = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val profile = app.filesDir.parentFile?.let { File(it, PROFILE) }
        val cache = CACHE_DIRS.map { File(app.cacheDir, it) }
        val databases = app.filesDir.parentFile?.let { File(it, "databases") }
        listOfNotNull(profile).plus(cache).sumOf { bytesUnder(it) } + (databases?.let { databaseBytes(it) } ?: 0L)
    }

    /** Every file under [root], or nothing when it is not there: a phone that never opened a page has no such folder. */
    private fun bytesUnder(root: File): Long =
        if (!root.isDirectory) 0L else root.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    /**
     * The WebView's database files, with their `-wal`, `-shm` and `-journal` companions: the same table can be spread
     * over four files, and a count that took only the first would be low by whatever the last page wrote.
     */
    private fun databaseBytes(dir: File): Long =
        dir.listFiles()?.filter { file -> DATABASES.any { file.name.startsWith(it) } }?.sumOf { it.length() } ?: 0L

    private companion object {
        /** The WebView's profile directory, under the app's own directory rather than its files. */
        const val PROFILE = "app_webview"

        /** Where the HTTP cache lands, by WebView version: the app's cache directory, in one of these two. */
        val CACHE_DIRS = listOf("WebView", "org.chromium.android_webview")

        /** The WebView's older databases; the ones a current build still writes live in the profile. */
        val DATABASES = listOf("webview.db", "webviewCookiesChromium.db", "webviewCookiesChromiumPrivate.db")
    }
}
