package com.smnexstudio.panelglass.feature.browser

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewDatabase
import com.smnexstudio.panelglass.core.data.cache.PatchCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

/**
 * The private window on a device that has one browsing store for the whole app: it shares the app's cookie jar, its web
 * storage and its HTTP cache, and an open clears the cookies for every site, not only for the window.
 *
 * This is the behaviour the app shipped, moved behind [PrivateBrowserStore] without changing a line of what a close
 * does: the same surfaces, in the same order, with the same two ways of reaching the cache (the live window's
 * WebView when there is one, a throwaway one when the window is already gone). What it adds is the answer the old wipe
 * threw away: which surfaces refused to clear, so the caller can keep its record of the unfinished wipe instead of
 * deleting it.
 *
 * The open is the one thing that is new rather than moved. On this store the cookie jar outlives the window and belongs
 * to ordinary browsing too, so whatever the app wrote after the last private close is in it when the next window opens,
 * and the window's first request would carry it. Clearing cookies at the open is what makes that first request
 * anonymous. Only cookies: web storage and the cache are cleared by the close, and clearing them at every open would
 * empty the app's own cache for ordinary browsing as well, for no gain, since a cookie is what ties a request to an
 * account.
 *
 * Every surface is a parameter rather than a direct call so the sequence can be tested on the JVM: a wipe that loses a
 * line is the bug this class exists to make visible, and the test that walks [WipeSurface] cannot do that against a real
 * WebView. [real] is the only place that touches the platform.
 */
class SharedBrowserStore(
    private val cookies: suspend () -> Unit,
    private val webStorage: suspend () -> Unit,
    private val cache: suspend () -> Unit,
    private val history: suspend () -> Unit,
    private val formData: suspend () -> Unit,
    private val httpAuth: suspend () -> Unit,
    private val patches: (suspend () -> Unit)?,
    private val cookieFor: (String) -> String?,
) : PrivateBrowserStore {

    /** Two windows cannot have separate stores without a profile, so this one always shares. */
    override val isolated: Boolean = false

    /**
     * The surfaces the last wipe found nothing to reach, which is neither a clear nor a failure (see [NothingToClear]).
     * Exposed so the difference is observable rather than a comment.
     */
    val nothingToClear: Set<WipeSurface> get() = notReached.toSet()

    private val notReached = java.util.Collections.synchronizedSet(linkedSetOf<WipeSurface>())

    /** Nothing to choose: the window uses the app's own jar, which is what "not isolated" means. */
    override fun adopt(webView: WebView) = Unit

    /** The app's jar's answer, and null rather than an exception: a cookie store that cannot answer is no cookies. */
    override fun cookiesFor(url: String): String? = runCatching { cookieFor(url) }.getOrNull()

    /**
     * A session the last run was killed in the middle of. On this store a recovery is the same work as a close: the jar,
     * the web storage, the cache and the form database are the app's own and hold the killed session's traces, and the
     * cache is reached the same way a close reaches it, with a throwaway WebView because no window is left.
     *
     * Called only when the caller's record says a private session was left open, because here it empties what ordinary
     * browsing uses as well.
     */
    override suspend fun recover(): Set<WipeSurface> = erase()

    /** The jar is the one thing that can still hold the user's account when the window opens, so it is the one cleared. */
    override suspend fun open(): Set<WipeSurface> {
        val failed = linkedSetOf<WipeSurface>()
        attempt(WipeSurface.COOKIES, failed, cookies)
        return failed
    }

    override suspend fun erase(): Set<WipeSurface> {
        val failed = linkedSetOf<WipeSurface>()
        // The order the old wipe used, kept: cookies first, the translated pages last.
        attempt(WipeSurface.COOKIES, failed, cookies)
        attempt(WipeSurface.WEB_STORAGE, failed, webStorage)
        attempt(WipeSurface.CACHE, failed, cache)
        attempt(WipeSurface.HISTORY, failed, history)
        attempt(WipeSurface.FORM_DATA, failed, formData)
        // App-wide for the same reason as the cookies: this store is the app's own database, and a login a private page
        // answered would otherwise be the one the user's ordinary browsing is served.
        attempt(WipeSurface.HTTP_AUTH, failed, httpAuth)
        // The translated pages only when the caller has a patch store to give. A window always has one; Settings, which
        // clears this store from the outside, does not, and its row leaves the app's translated pages to the row that
        // counts them.
        patches?.let { attempt(WipeSurface.PATCHES, failed, it) }
        return failed
    }

    /**
     * Runs one surface and remembers its name if it threw.
     *
     * One surface failing must not stop the others: a window on its way out still leaves as little behind as it can.
     * Cancellation is the caller being cancelled, not a surface that failed, so it goes on up untouched.
     */
    private suspend fun attempt(surface: WipeSurface, failed: MutableSet<WipeSurface>, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: NothingToClear) {
            notReached += surface
        } catch (e: Exception) {
            failed += surface
        }
    }

    companion object {
        /**
         * The real store: the platform calls behind each surface.
         *
         * [currentWebView] is the private window's own WebView while it is still alive, and null once it is gone (a
         * window closed from the Sites screen). The cache is the only surface that needs an instance, so with no window
         * left one is built for the call and dropped, exactly as the close did before this class existed; the
         * back/forward list has no app-wide call and lives inside the instance, so with no window there is nothing left
         * to clear and nothing is reported.
         *
         * [patches] is the private patch store: the translated pages of the window, which are the one thing here that
         * is the app's own rather than the platform's. Null when there is none to give - Settings clears the store from
         * the outside, where the translated pages of ordinary reading are the patch cache and belong to their own row.
         */
        fun real(
            context: Context,
            patches: PatchCache?,
            currentWebView: () -> WebView? = { null },
        ): SharedBrowserStore {
            val app = context.applicationContext
            val clearPatches: (suspend () -> Unit)? = patches?.let { cache -> suspend { cache.clear() } }
            return SharedBrowserStore(
                cookies = {
                    CookieManager.getInstance().removeAllCookies(null)
                    // Cookies reach disk lazily: without the flush the removal is only in memory.
                    CookieManager.getInstance().flush()
                },
                webStorage = { WebStorage.getInstance().deleteAllData() },
                cache = {
                    withContext(Dispatchers.Main) {
                        val live = currentWebView()
                        // One built for the call and destroyed again, as the parked close already does: the WebView
                        // this used to build was never destroyed and stayed alive after the window it belonged to.
                        if (live != null) live.clearCache(true) else clearCacheWithAThrowawayWebView(app)
                    }
                },
                history = {
                    withContext(Dispatchers.Main) {
                        // With no window there is no back/forward list to empty: the store says so rather than
                        // reporting the surface as cleared (see [NothingToClear]).
                        (currentWebView() ?: throw NothingToClear()).clearHistory()
                    }
                },
                // The same database the window's own clearFormData() emptied: it is one store for the app, which is why
                // a profile of the window's own (when the device has one) is the only way to keep it apart.
                formData = { WebViewDatabase.getInstance(app).clearFormData() },
                httpAuth = { clearHttpAuth(app) },
                patches = clearPatches,
                cookieFor = { url -> CookieManager.getInstance().getCookie(url) },
            )
        }
    }
}
