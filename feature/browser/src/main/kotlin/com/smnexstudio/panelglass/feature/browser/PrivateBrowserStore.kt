package com.smnexstudio.panelglass.feature.browser

import android.webkit.WebView

/**
 * One thing a private window can leave on the phone, named so a wipe can say which of them refused to go.
 *
 * The wipe used to be six `runCatching`s in a row: every surface was attempted, and nothing recorded which one threw.
 * "It is all gone" was therefore a claim nobody could check, and a surface that stopped clearing looked exactly like
 * one that cleared. This enum is the list the rest of the code is held to: [PrivateBrowserStore.erase] answers in these
 * terms, and a test walks the whole enum so a seventh surface cannot be added without being erased.
 *
 * [PROFILE] is the private window's own browsing store, which only a device that supports WebView profiles can have;
 * a store that shares the app's single jar has no profile of its own to delete and never reports it.
 */
enum class WipeSurface {
    /** The window's own browsing profile: cookies, web storage and cache for it alone. */
    PROFILE,

    /** Every cookie the app's WebView jar holds. */
    COOKIES,

    /** localStorage, IndexedDB and the rest of the app's web storage. */
    WEB_STORAGE,

    /** The WebView HTTP cache. */
    CACHE,

    /** The window's back/forward list. */
    HISTORY,

    /** Saved form entries (WebViewDatabase). */
    FORM_DATA,

    /** The translated pages of that window, in the private patch store. */
    PATCHES,
}

/**
 * Where a private window's traces live, and the one place that decides how they go.
 *
 * The window itself writes nothing of its own (every write in the reader asks `privateWindow` first), but a WebView
 * keeps its own store on the phone by itself, and which store that is depends on the device: a phone whose WebView
 * supports profiles can give the private window a store of its own, and one that does not can only share the app's
 * single jar. Those two are not the same promise, so they are not the same code: this interface is the seam, and the
 * two implementations ([SharedBrowserStore] today, the profile-backed one next) are what a close actually does.
 *
 * Everything here is called from the window's own screen or from the close that follows it, so the order of calls is
 * the caller's: [adopt] first, on a WebView that has had nothing else done to it; [cookiesFor] whenever a page image
 * needs the window's cookies; [erase] once, when the window goes away for good.
 */
interface PrivateBrowserStore {

    /**
     * Whether this device can keep a private window's browsing data apart from ordinary browsing.
     *
     * False means the private window shares the app's one cookie jar and cache, so a close has to clear them for every
     * site the user has open. That is a different promise to the one the window makes, and the screen above decides
     * what to do with it; the store only reports the fact.
     */
    val isolated: Boolean

    /**
     * Points [webView] at this store, before anything else is done with it.
     *
     * A profile has to be chosen before the WebView loads, evaluates a script or reports a setting: the platform
     * refuses the choice after that (IllegalStateException), so the caller's only obligation is to call this first.
     * A store that shares the app's jar has nothing to choose and does nothing.
     */
    fun adopt(webView: WebView)

    /**
     * The cookies this store would send to [url], or null when it has none or cannot say.
     *
     * A private window asks its own store here, not the app's jar: with a profile of its own the window starts with no
     * cookies at all, and a page image behind a login is fetched without them (and falls back to the screen path),
     * which is the whole point of the window.
     */
    fun cookiesFor(url: String): String?

    /**
     * Erases everything this store kept, and answers which surfaces did not go.
     *
     * An empty set means the window left nothing. A surface in the set did not clear, and the caller keeps its record
     * of the unfinished wipe so the next start tries again: a wipe that fails quietly is the one failure this window
     * cannot afford.
     *
     * Suspends because the work is not all instantaneous: deleting a profile and clearing a cache are both calls the
     * caller has to be able to wait for before it says the window is gone. Cancellation is not a wipe that failed, so
     * it is thrown and never reported as a surface.
     */
    suspend fun erase(): Set<WipeSurface>
}
