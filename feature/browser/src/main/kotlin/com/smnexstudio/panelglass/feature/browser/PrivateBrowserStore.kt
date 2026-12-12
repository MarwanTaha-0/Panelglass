package com.smnexstudio.panelglass.feature.browser

import android.webkit.WebView

/**
 * One thing a private window can leave on the phone, named so a wipe can say which of them refused to go.
 *
 * The wipe used to be six `runCatching`s in a row: every surface was attempted, and nothing recorded which one threw.
 * "It is all gone" was therefore a claim nobody could check, and a surface that stopped clearing looked exactly like
 * one that cleared. This enum is the list the rest of the code is held to: [PrivateBrowserStore.open] and
 * [PrivateBrowserStore.erase] answer in these terms, and a test walks the whole enum so a seventh surface cannot be
 * added without a store that clears it.
 *
 * [PROFILE] is the private window's own browsing store, which only a device that supports WebView profiles can have;
 * a store that shares the app's single jar has no profile of its own and never reports it.
 */
enum class WipeSurface {
    // Never reported: no store adds it to a failed set. Kept as the name of what the profile delete covers.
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

    /**
     * The usernames and passwords the WebView itself kept for an HTTP auth challenge (WebViewDatabase).
     *
     * It is the one surface the platform offers no per-window and no per-profile call for, so both stores clear the
     * app-wide database: a login a private page answered must not be the answer the app gives for the user's own
     * browsing afterwards. What is cleared is the WebView's own remembered reply to a 401, not a password the user
     * saved in a manager.
     */
    HTTP_AUTH,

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
 * two implementations ([SharedBrowserStore], [ProfileBrowserStore]) are what an open and a close actually do.
 * [PrivateBrowserStores] is the one place that picks between them, and it asks the platform at the moment of the open
 * rather than trusting anything written down.
 *
 * Everything here is called from the window's own screen or from the close that follows it, so the order of calls is
 * the caller's, and it is the same order for both stores: [recover] once at app start if a session was left behind; then
 * the WebView, and [adopt] on it before anything else is done to it, because a profile has to be chosen before the view
 * loads or reports a setting; then [open], which on a device with profiles is the delete of a leftover profile the
 * platform refuses once this process has loaded it, so in-app that delete is refused by design and the clears behind it
 * are what make the session anonymous; then [cookiesFor] whenever a page image needs the window's cookies; then [erase]
 * once when the window goes away for good.
 *
 * A temporary exit is none of these. Leaving the window for another screen and coming back is the same session, so it
 * calls nothing here and the caller keeps its record of the open window; the record is what turns a later kill into a
 * [recover] at the next start.
 */
/**
 * A surface a store could not reach because the window's own WebView is already gone.
 *
 * Not a failure, and not a clear. The cache and the back/forward list live inside a WebView, and a close lets go of that
 * view before it erases, so on that path those two surfaces are reached by nobody. Reported as its own outcome so that
 * "there was nothing to reach" and "it is gone" cannot read the same: a surface that silently reported success for a
 * no-op is how a wipe that never happened looks exactly like one that did. The pending-wipe marker treats it as
 * acceptable - keeping it would make every parked close owe a wipe nothing can ever finish.
 */
internal class NothingToClear : Exception("no window's WebView to reach this surface")

interface PrivateBrowserStore {

    /**
     * Whether this device can keep a private window's browsing data apart from ordinary browsing.
     *
     * False means the private window shares the app's one cookie jar and cache, so an open and a close have to clear
     * them for every site the user has open. That is a different promise to the one the window makes, and the screen
     * above decides what to say about it; the store only reports the fact.
     */
    val isolated: Boolean

    /**
     * The WebView settings this window runs with.
     *
     * Derived from [isolated] instead of being chosen by each store, so the two can never disagree about what a window
     * of theirs may write: a profile opens the storage because the profile is what the wipe deletes, a shared store
     * keeps it shut because there is nothing between the page and the user's own browsing. The caller applies these to
     * the WebView's settings once, before it loads anything.
     */
    val settings: PrivateWindowSettings get() = PrivateWindowSettings.forStore(isolated)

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
     * Runs at app start, when the last run may have been killed with a private window open, and answers which surfaces
     * did not go.
     *
     * This is the wipe the user never sees: no window exists yet, so whatever the killed session left is removed before
     * anything can show it. The caller runs it when its record says a session was left open, and clears that record
     * only when this returns empty, which is the same rule as [erase].
     *
     * What it costs differs by store, and that is why it is its own call rather than an [erase] the caller schedules: on
     * a shared jar this empties the cookies of ordinary browsing too, and on a profile of the window's own it is free.
     */
    suspend fun recover(): Set<WipeSurface>

    /**
     * Runs before the window opens, and answers which surfaces did not go.
     *
     * The window has to start with nothing that ties the page to the user's account, and on a device without profiles
     * the previous close is not enough on its own: the app's jar is shared with ordinary browsing, so a cookie written
     * by the app after the last private close is still there for the next private open. Clearing here is what makes
     * the window's first request an anonymous one. An empty set means the window opened clean; anything in the set did
     * not clear, and the caller shows the window anyway and keeps its record of the unfinished wipe.
     *
     * Runs before the WebView exists, so nothing here may need one.
     */
    suspend fun open(): Set<WipeSurface>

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
