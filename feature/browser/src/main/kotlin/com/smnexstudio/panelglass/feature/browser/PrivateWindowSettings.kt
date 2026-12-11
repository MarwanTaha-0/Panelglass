package com.smnexstudio.panelglass.feature.browser

import android.webkit.WebSettings

/**
 * The WebView settings a private window runs with, decided by what its store can keep apart.
 *
 * Three of these four were the window's way of coping with a store it had to share: no HTTP cache, no DOM storage, no
 * database, because every one of them was the app's own and would have kept the page after the window closed. A profile
 * makes that reasoning obsolete for the window's own data (the profile is emptied at every open and deleted whole at the
 * next one, so what the page writes is already doomed), and keeping the settings shut there costs the pages that need
 * storage to render at all. So the settings follow the store rather than the window:
 *
 * - A window with a profile of its own browses normally ([WebSettings.LOAD_DEFAULT], DOM storage and database on). The
 *   storage it uses is the profile's, and the profile is what the wipe deletes.
 * - A window sharing the app's store keeps every write off ([WebSettings.LOAD_NO_CACHE], both off), because there is
 *   nothing standing between the page and the user's own browsing data.
 *
 * Form data is off in both cases. `saveFormData` writes to `WebViewDatabase`, which is one database for the whole app
 * and has no profile-scoped switch, so a private window that saved a form entry would be writing into the user's own.
 */
data class PrivateWindowSettings(
    val cacheMode: Int,
    val domStorageEnabled: Boolean,
    val databaseEnabled: Boolean,
    val saveFormData: Boolean,
) {
    companion object {

        /** What a window whose store is its own runs with: the storage works, because the wipe owns it. */
        val ISOLATED: PrivateWindowSettings = PrivateWindowSettings(
            cacheMode = WebSettings.LOAD_DEFAULT,
            domStorageEnabled = true,
            databaseEnabled = true,
            saveFormData = false,
        )

        /** What a window sharing the app's store runs with: nothing may be written where the user browses. */
        val SHARED: PrivateWindowSettings = PrivateWindowSettings(
            cacheMode = WebSettings.LOAD_NO_CACHE,
            domStorageEnabled = false,
            databaseEnabled = false,
            saveFormData = false,
        )

        /** The one mapping, so no caller can hand a window the pair that belongs to the other store. */
        fun forStore(isolated: Boolean): PrivateWindowSettings = if (isolated) ISOLATED else SHARED
    }
}
