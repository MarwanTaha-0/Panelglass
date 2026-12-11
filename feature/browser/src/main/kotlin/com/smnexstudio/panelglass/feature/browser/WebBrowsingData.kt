package com.smnexstudio.panelglass.feature.browser

import android.content.Context
import com.smnexstudio.panelglass.core.data.browser.BrowsingData
import dagger.hilt.android.qualifiers.ApplicationContext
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
 */
class WebBrowsingData @Inject constructor(@ApplicationContext private val context: Context) : BrowsingData {

    /** The surfaces that refused, counted: zero is a wipe that went all the way. */
    override suspend fun erase(): Int = SharedBrowserStore.real(context, patches = null).erase().size
}
