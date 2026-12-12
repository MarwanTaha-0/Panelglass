package com.smnexstudio.panelglass.feature.browser

import android.content.Context
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import com.smnexstudio.panelglass.core.data.cache.PatchCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

/**
 * The private window on a device whose WebView can keep more than one browsing profile: the window gets one of its own,
 * so its cookies, web storage and cache are its own and a close never touches the sites the user has open elsewhere.
 *
 * What this store clears, and why it is not the same list as [SharedBrowserStore]:
 *
 * - Cookies and web storage are cleared at the open and again at the close, from the profile's own managers. The close
 *   is not enough on its own, because a crash or a kill between the two leaves the session in the profile, and the open
 *   is the only moment that can be sure the window starts empty.
 * - The cache is cleared at the close through the window's own WebView, which belongs to this profile, so it is this
 *   profile's cache that goes.
 * - Form data is *not* cleared here. `WebViewDatabase` is one database for the whole app: emptying it from the private
 *   window would wipe the user's saved form entries for ordinary browsing, which is exactly the cross-contamination this
 *   store exists to stop. The profile's own form data goes with the profile itself (see [PROFILE] below).
 * - HTTP auth credentials are cleared here, and they are the one app-wide surface this store does clear. The platform
 *   has no per-profile call for them, and leaving them means the login a private page answered is served to the user's
 *   own browsing afterwards, which is the promise the window is made of. What goes is the WebView's own remembered
 *   reply to a 401 for the sites this app visited, not a saved password.
 * - The profile itself is deleted at the open, not at the close. The platform refuses `deleteProfile` for a profile this
 *   process has already loaded (IllegalStateException), and pointing a WebView at it loads it, so a delete at the close
 *   would be refused every time. The caller adopts the profile before it opens (see [PrivateBrowserStore]), which means
 *   an in-app open is refused by design and this delete does its work only on the app-start recovery ([recover]), where
 *   no view has loaded the profile yet and the leftover profile goes whole, cache and form data included. A refusal is
 *   therefore the normal case for an in-app open, not a failure: the clears below it are what protect that session.
 *
 * Every surface is a parameter for the same reason as in [SharedBrowserStore]: a sequence that quietly loses a line is
 * the bug this seam exists to make visible, and no JVM test can hold a real profile.
 */
class ProfileBrowserStore(
    private val attachProfile: (WebView) -> Unit,
    private val deleteProfile: suspend () -> Unit,
    private val cookies: suspend () -> Unit,
    private val webStorage: suspend () -> Unit,
    private val cache: suspend () -> Unit,
    private val history: suspend () -> Unit,
    private val httpAuth: suspend () -> Unit,
    private val patches: suspend () -> Unit,
    private val cookieFor: (String) -> String?,
) : PrivateBrowserStore {

    /** The whole point of this store: the window's data is not the app's data. */
    override val isolated: Boolean = true

    /**
     * The surfaces the last wipe found nothing to reach, which is neither a clear nor a failure (see [NothingToClear]).
     * On this store that is the cache and the back/forward list whenever the close runs after the view was let go.
     */
    val nothingToClear: Set<WipeSurface> get() = notReached.toSet()

    private val notReached = java.util.Collections.synchronizedSet(linkedSetOf<WipeSurface>())

    override fun adopt(webView: WebView) = attachProfile(webView)

    /** The profile's own jar, which starts empty every session and is never the user's. */
    override fun cookiesFor(url: String): String? = runCatching { cookieFor(url) }.getOrNull()

    /**
     * A session the last run was killed in the middle of: the orphan profile is deleted whole, which is the only thing
     * that also removes the profile's cache and form data with no window to ask, so this is the same work the open does.
     *
     * Free to run at every start, unlike the shared store's: the profile is the private window's own, and deleting one
     * that is not there, or emptying the window's own store, never touches what the user browses with.
     */
    override suspend fun recover(): Set<WipeSurface> = open()

    override suspend fun open(): Set<WipeSurface> {
        val failed = linkedSetOf<WipeSurface>()
        // A profile the last run left behind, deleted whole while the platform still allows it. Refused when this
        // process has already loaded it, which is normal for a second window and is not a surface that failed: what is
        // left of the old session after that is cleared by the three surfaces below.
        try {
            deleteProfile()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Refused, and not a surface that failed: what is left of the old session is cleared below.
        }
        attempt(WipeSurface.COOKIES, failed, cookies)
        attempt(WipeSurface.WEB_STORAGE, failed, webStorage)
        // The cache and the back/forward list are inside the WebView, so these two do nothing when the open happens
        // without one (the parked-close path) and do the real work when the window's own view is already here. That
        // second case is the one that matters: the delete above is refused once this process has loaded the profile,
        // and without these two the next window would open with the previous session's cache and history.
        attempt(WipeSurface.CACHE, failed, cache)
        attempt(WipeSurface.HISTORY, failed, history)
        attempt(WipeSurface.PATCHES, failed, patches)
        return failed
    }

    override suspend fun erase(): Set<WipeSurface> {
        val failed = linkedSetOf<WipeSurface>()
        // The cache and the back/forward list live in the window's WebView, so the caller runs this while that WebView
        // is still alive; with no WebView both are already gone with it and nothing is reported.
        attempt(WipeSurface.COOKIES, failed, cookies)
        attempt(WipeSurface.WEB_STORAGE, failed, webStorage)
        attempt(WipeSurface.CACHE, failed, cache)
        attempt(WipeSurface.HISTORY, failed, history)
        // The one app-wide surface this store clears: a login the private page answered is not the app's to keep, and
        // the platform offers no per-profile call to clear it any other way.
        attempt(WipeSurface.HTTP_AUTH, failed, httpAuth)
        attempt(WipeSurface.PATCHES, failed, patches)
        return failed
    }

    /** Same rule as the shared store: one surface failing does not stop the others, and cancellation is not a failure. */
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
         * The real store, built from the platform's profile APIs.
         *
         * Only valid where `WebViewFeature.MULTI_PROFILE` is supported: [PrivateBrowserStores] checks that at runtime
         * and hands out this store only when the answer is yes. Every call here throws UnsupportedOperationException
         * otherwise, so nothing in this file may be reached on a device that has not passed that check.
         *
         * The profile is reached through the window's own WebView (`WebViewCompat.getProfile`) rather than created up
         * front with `getOrCreateProfile`, because a profile created that way can never be deleted in this process:
         * the delete at the next open is the only thing that removes the profile's cache and form data wholesale.
         */
        fun real(
            context: Context,
            patches: PatchCache,
            profileName: String,
            currentWebView: () -> WebView? = { null },
        ): ProfileBrowserStore {
            // The profile the window was opened on, kept from the moment the WebView was pointed at it. A close lets go
            // of that WebView before it erases (the reader is leaving and its view model destroys the view), and a
            // lookup through a WebView that is no longer there answered nothing: the cookies and the web storage were
            // then reported as cleared without being touched. This handle does not need the view.
            val opened = java.util.concurrent.atomic.AtomicReference<androidx.webkit.Profile?>(null)
            fun profile() = currentWebView()?.let { runCatching { WebViewCompat.getProfile(it) }.getOrNull() } ?: opened.get()
            return ProfileBrowserStore(
                attachProfile = { webView ->
                    WebViewCompat.setProfile(webView, profileName)
                    // Read back once, here, while the view is certainly alive: it is the handle every later wipe uses.
                    runCatching { opened.set(WebViewCompat.getProfile(webView)) }
                },
                deleteProfile = { ProfileStore.getInstance().deleteProfile(profileName) },
                cookies = {
                    // A surface that cannot be reached is a surface that did not clear, so it is reported as one: the
                    // marker that says the wipe finished is dropped on an empty answer, and an empty answer it did not
                    // earn is how a private window's cookies used to outlive it.
                    val jar = profile()?.cookieManager ?: throw IllegalStateException("no profile to clear")
                    jar.removeAllCookies(null)
                    // Cookies reach disk lazily: without the flush the removal is only in memory.
                    jar.flush()
                },
                webStorage = {
                    val store = profile()?.webStorage ?: throw IllegalStateException("no profile to clear")
                    store.deleteAllData()
                },
                // Both live inside the window's WebView, and a close lets go of that view before it erases. With no view
                // the store says there was nothing to reach rather than reporting the surface as cleared: the profile's
                // own cache is still on disk, and a wipe that could not reach it must not read as one that did.
                cache = { withContext(Dispatchers.Main) { (currentWebView() ?: throw NothingToClear()).clearCache(true) } },
                history = { withContext(Dispatchers.Main) { (currentWebView() ?: throw NothingToClear()).clearHistory() } },
                httpAuth = { clearHttpAuth(context) },
                patches = { patches.clear() },
                cookieFor = { url -> profile()?.cookieManager?.getCookie(url) },
            )
        }
    }
}
