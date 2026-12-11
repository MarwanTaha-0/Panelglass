package com.smnexstudio.panelglass.core.data.browser

/**
 * What the reader's WebView keeps for the pages it opens, and the one way to empty it.
 *
 * Ordinary reading turns JavaScript and DOM storage on for every page, and a WebView then keeps what a page wrote by
 * itself: the app's own cookie jar, its web storage (localStorage, IndexedDB, service workers), its HTTP cache, its
 * saved form entries and the replies it gave to HTTP auth challenges. All of it accumulates per origin, for as long as
 * the app is installed. Until this existed, the only code that emptied any of it was the private window's close, which
 * ordinary reading never reaches, and no screen counted it either.
 *
 * The wipe is not written here. `feature:browser` binds this to the same `SharedBrowserStore` the private close runs,
 * over the app's jar instead of a window's, and Settings asks for it the way it asks for a block list update: without
 * depending on the reader's module.
 */
interface BrowsingData {
    /**
     * Empties every surface the store keeps, and answers how many of them refused.
     *
     * Zero means all of it went. Anything else is a surface the phone would not clear - the cookie jar while a page is
     * loading is the usual one - and it is counted rather than thrown, so the row that runs this can say the wipe was
     * not total instead of claiming one it cannot see.
     */
    suspend fun erase(): Int

    /**
     * What that data takes on this phone, in bytes, as it is now.
     *
     * The platform answers no size for any of these surfaces - there is no call for the jar, the web storage or the
     * cache - so the answer is the one that can be checked: the files the WebView keeps for them on disk. A number that
     * leaves this data out is the defect this row exists to fix, so it is measured here rather than estimated.
     */
    suspend fun bytes(): Long
}
