package com.smnexstudio.panelglass.feature.browser

import android.webkit.WebView

/**
 * A private window's store that records what was asked of it, so the screen's own decisions can be tested on the JVM.
 *
 * The real stores end in `android.webkit` calls a JVM test cannot make, and the profile-backed one cannot be exercised
 * at all off a device. What the tests actually need to know is which store was chosen, what was adopted, and what a
 * close erased, and all three are recorded here.
 */
class FakePrivateBrowserStore(
    override val isolated: Boolean = true,
    /** What [cookiesFor] answers; null is a store with no cookies, which is what a fresh profile looks like. */
    private val cookie: String? = null,
    /** The surfaces this store fails to erase, so a test can prove the caller keeps its record of an unfinished wipe. */
    private val fails: Set<WipeSurface> = emptySet(),
) : PrivateBrowserStore {

    /** Every WebView this store was pointed at, in order. */
    val adopted = mutableListOf<WebView>()

    /** Every url its cookies were asked for. */
    val asked = mutableListOf<String>()

    /** How many times a close asked it to erase. */
    var erases: Int = 0
        private set

    override fun adopt(webView: WebView) { adopted += webView }

    override fun cookiesFor(url: String): String? { asked += url; return cookie }

    override suspend fun erase(): Set<WipeSurface> { erases++; return fails }
}
